package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightGlow;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.fx.FlightPost;
import com.axther.heros.core.client.fx.SourceLook;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.fx.CoreParticles;
import com.axther.heros.core.fx.FlightParticleOptions;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Flight in the world: what the ground throws up on takeoff and touchdown, the downwash of a hover, each source's
 * signature, the sonic boom, and the per-frame hand-off to the Veil layer (glow, lights and screen effects).
 * <p>
 * Particles are lit by the world (dust is never brighter than the ground it leaves); only energy glows, and it glows
 * through {@link FlightGlow} so it blooms in HDR instead of being an additive sprite.
 */
public final class FlightFx {
    private FlightFx() {}

    private static final int DUST = 0xB0A8987E, VAPOR = 0x9CE4E8EC;
    /** Force: cold grey-white pressure with a breath of blue. */
    private static final int FORCE = 0x9CC8CCD4;
    private static final int SPIRIT = 0x90B8D8E8, SOUL_GLOW = 0xB08FB89A, SOUL_ASH = 0x508FA890;
    private static final int ROOK = 0xFF24222A, BAT_WAKE = 0xB03A0C10;
    /** Bare earth: what living ground throws up under its colour. */
    private static final int EARTH = 0x976D4D;
    private static final int BOOM_LIGHT = 0xCFE6FF, IMPACT_LIGHT = 0xFFD7A8;

    private record Ground(double top, BlockState state, BlockPos pos) {}

    /** Where each flier was last tick, for wakes drawn along the path. */
    private static final Map<Integer, Vec3> LAST = new HashMap<>();
    /** The local pilot's smoothed speed effect (0..1) for this tick and the last. */
    private static float speedFx, speedFxO;

    // ------------------------------------------------------------------ particle helpers

    private static FlightParticleOptions dust(int argb, float scale, int life, int flags) {
        return new FlightParticleOptions(CoreParticles.FLIGHT_DUST.get(), argb, scale, life, flags | FlightParticleOptions.NO_GLOW);
    }

    /** A faintly glowing mote (spirits and souls only). */
    private static FlightParticleOptions mote(int argb, float scale, int life, int flags) {
        return new FlightParticleOptions(CoreParticles.LIGHT_MOTE.get(), argb, scale, life, flags);
    }

    private static int withAlpha(int argb, int alpha) {
        return (argb & 0x00FFFFFF) | (Mth.clamp(alpha, 0, 255) << 24);
    }

    private static int count(int n) {
        return Math.max(0, Math.round(n * ClientFx.particleDensity()));
    }

    /**
     * The dust a ground throws: its map colour lifted pale in a dry earth tone. Powder grounds (snow, sand) kick
     * themselves; living ground (grass, moss, leaves) kicks the earth under it.
     */
    private static int dustOf(ClientLevel level, Ground g, int alpha) {
        int c = g.state().getMapColor(level, g.pos()).col;
        if (c == 0) return withAlpha(DUST, alpha);
        BlockState s = g.state();
        if (s.is(BlockTags.SNOW) || s.is(BlockTags.SAND)) return withAlpha(SourceLook.mix(c, DUST & 0xFFFFFF, 0.12f), alpha);
        if (s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.MOSS_BLOCK) || s.is(BlockTags.LEAVES)) c = SourceLook.mix(EARTH, c, 0.3f);
        int mixed = SourceLook.mix(c, DUST & 0xFFFFFF, 0.6f);
        // dust is lighter than the ground it leaves
        return withAlpha(SourceLook.mix(mixed, 0xFFFFFF, 0.25f), alpha);
    }

    /** The ground under {@code at} within {@code depth} blocks, or null over air or water. Snow layers count. */
    private static @Nullable Ground ground(ClientLevel level, Vec3 at, double depth) {
        BlockPos.MutableBlockPos m = BlockPos.containing(at).mutable();
        for (int i = 0; i <= depth; i++) {
            BlockState s = level.getBlockState(m);
            if (s.getBlock() instanceof SnowLayerBlock) return new Ground(m.getY() + s.getShape(level, m).max(Direction.Axis.Y), s, m.immutable());
            var shape = s.getCollisionShape(level, m);
            if (!s.isAir() && !shape.isEmpty()) return new Ground(m.getY() + shape.max(Direction.Axis.Y), s, m.immutable());
            if (!s.getFluidState().isEmpty()) return null;
            m.move(0, -1, 0);
        }
        return null;
    }

    private static double groundY(Player p) {
        Ground g = ground((ClientLevel) p.level(), p.position().add(0, 0.2, 0), 2.5);
        return g == null ? p.getY() : g.top();
    }

    /** A flat ring of dust and chips thrown out from where the flier left or met the ground. */
    private static void groundRing(Player p, float strength, int puffs, int chips) {
        ClientLevel level = (ClientLevel) p.level();
        Ground g = ground(level, p.position().add(0, 0.2, 0), 2.5);
        if (g == null) return;
        RandomSource r = p.getRandom();
        double y = g.top() + 0.05;
        int dust = dustOf(level, g, DUST >>> 24);
        int n = count(Math.max(4, puffs * 2 / 3));
        for (int i = 0; i < n; i++) {
            double a = (i + r.nextDouble() * 0.6) / Math.max(1, n) * Mth.TWO_PI;
            double sp = (0.18 + r.nextDouble() * 0.12) * (0.7 + strength * 0.4);
            double lift = i % 4 == 0 ? 0.035 + r.nextDouble() * 0.03 : 0.008;
            level.addParticle(dust(dust, 0.9f + r.nextFloat() * 0.5f + strength * 0.3f, 26 + r.nextInt(16), 0),
                    p.getX() + Math.cos(a) * 0.4, y + 0.1, p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * sp, lift, Math.sin(a) * sp);
        }
        BlockParticleOption chip = new BlockParticleOption(ParticleTypes.BLOCK, g.state());
        for (int i = 0, c = count(chips); i < c; i++) {
            double a = r.nextDouble() * Mth.TWO_PI;
            double sp = 0.1 + r.nextDouble() * 0.2 * (0.6 + strength);
            level.addParticle(chip, p.getX() + Math.cos(a) * 0.5, y + 0.1, p.getZ() + Math.sin(a) * 0.5,
                    Math.cos(a) * sp, 0.15 + r.nextDouble() * 0.2 * strength, Math.sin(a) * sp);
        }
    }

    /** A ring of something (motes, wisps, force) at the feet, with no dust. */
    private static void softRing(Player p, ParticleOptions o, int n, double speed, double rise) {
        ClientLevel level = (ClientLevel) p.level();
        RandomSource r = p.getRandom();
        int k = count(n);
        for (int i = 0; i < k; i++) {
            double a = (i + r.nextDouble() * 0.5) / Math.max(1, k) * Mth.TWO_PI;
            level.addParticle(o, p.getX() + Math.cos(a) * 0.35, p.getY() + 0.1, p.getZ() + Math.sin(a) * 0.35,
                    Math.cos(a) * speed, rise * (0.5 + r.nextDouble()), Math.sin(a) * speed);
        }
    }

    /** A ring of force pressed into the ground at the feet, with an emissive rim. */
    private static void forceRing(Player p, double y, float scale, float glow) {
        FlightTrails.movingRing(new Vec3(p.getX(), y + 0.02, p.getZ()), Vec3.ZERO, scale * 0.6f, FORCE & 0xFFFFFF,
                new Vec3(1, 0, 0), new Vec3(0, 0, -1), 0f, 14, 0, glow);
    }

    private static boolean hero(ResourceLocation src) {
        return FlightService.HERO.equals(src);
    }

    // ------------------------------------------------------------------ beats

    public static void takeoff(Player p, ResourceLocation src, float strength) {
        if (FlightService.LICH.equals(src)) {
            softRing(p, mote(SOUL_GLOW, 2.0f, 40, 0), 14, 0.06, 0.03);
        } else if (FlightService.ASTRAL.equals(src)) {
            softRing(p, mote(SPIRIT, 1.6f, 30, 0), 10, 0.03, 0.05);
        } else if (FlightService.LEVITATION.equals(src)) {
            // lifted, not thrust: the dust rises with the body instead of blasting out
            softRing(p, dust(withAlpha(DUST, 0x90), 0.8f, 30, 0), 8, 0.02, 0.05);
        } else {
            groundRing(p, strength, 14, 10);
            if (hero(src)) {
                double y = groundY(p);
                forceRing(p, y + 0.06, 2.2f, 0.7f);
                Vec3 feet = new Vec3(p.getX(), y + 0.05, p.getZ());
                FlightPost.shockwave(feet, FlightPost.WaveKind.GROUND_COOL, 5f, 0.45f, 0.5f, 14);
                FlightLights.flash(feet.add(0, 0.5, 0), SourceLook.HERO.light(), 1.4f, 2f, 6f, 9);
            }
        }
    }

    /** Touchdown, drawn for the body that makes it. */
    public static void land(Player p, ResourceLocation src, boolean hard, float strength) {
        boolean me = p == Minecraft.getInstance().player;
        FlightTrails.cut(p.getId());
        if (FlightService.LICH.equals(src)) {
            softRing(p, mote(SOUL_GLOW, 2.0f, 44, 0), 16, 0.07, 0.02);
            return;
        }
        if (FlightService.LEVITATION.equals(src)) {
            softRing(p, dust(withAlpha(DUST, 0x90), 0.8f, 36, 0), 10, 0.035, 0.0);
            return;
        }
        if (FlightService.ASTRAL.equals(src)) {
            softRing(p, mote(SPIRIT, 1.6f, 30, 0), 10, 0.05, 0.01);
            return;
        }
        if (FlightService.BAT.equals(src) || FlightService.BIRD.equals(src)) {
            // wings brake the fall: a small puff of air, never a crater
            groundRing(p, 0.4f + strength * 0.2f, 8, 2);
            if (FlightService.BIRD.equals(src)) feather(p);
            return;
        }
        if (hero(src)) {
            LandingNova.start(p, strength);
            groundRing(p, 0.6f + strength * 0.45f, Math.round(5 + strength * 5), 4);
            forceRing(p, groundY(p) + 0.06, 2.4f + 2.2f * strength, 0.5f + strength);
            if (hard && me) ClientFx.addShake(0.35f + 0.25f * strength, 10);
            return;
        }
        if (hard) {
            groundRing(p, 1.2f + strength * 0.5f, 26, 30);
            ClientLevel level = (ClientLevel) p.level();
            RandomSource r = p.getRandom();
            for (int i = 0, n = count(10); i < n; i++) {
                level.addParticle(new FlightParticleOptions(CoreParticles.EARTH_DEBRIS.get(), 0xFF6E6358, 1.2f, 0,
                                FlightParticleOptions.NO_GLOW | FlightParticleOptions.HEAVY),
                        p.getX(), p.getY() + 0.1, p.getZ(), (r.nextDouble() - 0.5) * 0.45, 0.15 + r.nextDouble() * 0.2, (r.nextDouble() - 0.5) * 0.45);
            }
            if (me) ClientFx.addShake(0.35f + 0.25f * strength, 10);
        } else {
            groundRing(p, strength * 0.6f, 8, 4);
        }
    }

    public static void onSonicBoom(FlightPayloads.SonicBoom beat) {
        var mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        var power = beat.power();
        if (level == null || mc.player == null || power.rings == 0) return;
        Vec3 c = beat.center();
        Vec3 dir = beat.direction();
        if (dir.lengthSqr() < 1e-6) return;
        boolean manual = beat.manual();
        int waves = manual ? 4 : power.rings;
        float radius = manual ? 18f : power.radius;
        boolean local = mc.player.getId() == beat.entity();

        FlightAudio.burst(level, c, power.rings, manual, local);
        if (level.getEntity(beat.entity()) instanceof Player pilot && hero(FlightManager.data(pilot).source)) {
            FlightPoses.gesture(pilot.getId(), power.gesture);
        }
        if (local) FlightCamera.burstPunch(waves, manual);
        float proximity = Math.max(0f, 1f - (float) mc.player.position().distanceTo(c) / (10 + 5 * waves));
        if (proximity > 0) ClientFx.addShake(proximity * (0.125f + 0.055f * waves), 5 + 2 * waves);

        // the Veil layer: a refracting shell, a flash that lights the terrain, and an exposure punch
        float shell = manual ? 1.0f : 0.45f + 0.15f * waves;
        FlightPost.shockwave(c, FlightPost.WaveKind.AIR_SHELL, radius * 1.5f, shell, 0.7f + 0.3f * waves, 14 + 4 * waves);
        if (manual) FlightPost.shockwave(c.add(dir.scale(2)), FlightPost.WaveKind.AIR_SHELL, radius * 2.4f, 0.55f, 1.6f, 26);
        FlightLights.flash(c, BOOM_LIGHT, 2.0f + 0.8f * waves, 4f, radius * 1.1f, 8 + 2 * waves);
        FlightPost.flash(c, manual ? 0.35f : 0.08f + 0.05f * waves, 48f, manual ? 8 : 5);
        double sea = waterBelow(level, c, 8);
        if (!Double.isNaN(sea)) {
            // over water the shock meets the surface: a pressure ring on the water and a sheet of spray thrown off it
            float closeness = (float) Mth.clamp(1 - (c.y - sea) / 9.0, 0, 1);
            Vec3 floor = new Vec3(c.x, sea + 0.03, c.z);
            FlightPost.shockwave(floor, FlightPost.WaveKind.GROUND_COOL, radius * 1.1f, 0.75f * closeness, 0.9f, 22);
            FlightTrails.movingRing(floor, Vec3.ZERO, radius * 0.9f, 0xE4F2F6, new Vec3(1, 0, 0), new Vec3(0, 0, -1), 0f, 20, 1, 0.5f * closeness);
            RandomSource sr = level.random;
            for (int i = 0, n = count(Math.round(40 * closeness) + 6); i < n; i++) {
                double a = sr.nextDouble() * Mth.TWO_PI;
                double ring = radius * (0.15 + 0.25 * sr.nextDouble());
                level.addParticle(ParticleTypes.SPLASH, c.x + Math.cos(a) * ring, sea + 0.05, c.z + Math.sin(a) * ring,
                        Math.cos(a) * 0.3, 0.2 + sr.nextDouble() * 0.4 * closeness, Math.sin(a) * 0.3);
            }
            for (int i = 0, n = count(Math.round(18 * closeness)); i < n; i++) {
                double a = sr.nextDouble() * Mth.TWO_PI;
                level.addParticle(ParticleTypes.CLOUD, c.x + Math.cos(a) * 1.5, sea + 0.3, c.z + Math.sin(a) * 1.5,
                        Math.cos(a) * 0.18, 0.04, Math.sin(a) * 0.18);
            }
        }
        Ground below = Double.isNaN(sea) ? ground(level, c, 7) : null;
        if (below != null) {
            // close to the ground the shock hits the terrain too
            float closeness = 1f - (float) ((c.y - below.top()) / 8.0);
            Vec3 floor = new Vec3(c.x, below.top() + 0.05, c.z);
            FlightPost.shockwave(floor, FlightPost.WaveKind.GROUND_COOL, radius * 0.9f, 0.6f * closeness, 0.8f, 18);
            FlightTrails.movingRing(floor, Vec3.ZERO, radius * 0.7f, FORCE & 0xFFFFFF, new Vec3(1, 0, 0), new Vec3(0, 0, -1), 0f, 16, 1, 0.4f * closeness);
        }

        Vec3 up = Math.abs(dir.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(up).normalize();
        Vec3 v = dir.cross(u).normalize();
        RandomSource r = level.random;
        float tear = 0.5f + r.nextFloat() * 5f;
        FlightTrails.condensation(beat.entity(), 0.55f + 0.40f * waves, dir, tear);
        double reach = 6 + radius * 3.0;
        var hit = level.clip(new ClipContext(c, c.add(dir.scale(reach)), ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, mc.player));
        double clear = hit.getType() == HitResult.Type.BLOCK ? Math.max(0, c.distanceTo(hit.getLocation()) - 0.12) : reach;
        for (int i = 0; i < waves; i++) {
            double lead = Math.min(clear * 0.30, 0.55 + i * radius * 0.11);
            double travel = Math.min(clear - lead, (1f - 0.13f * i) * reach);
            int color = i == 0 ? 0xECF7F9 : 0xBDCDE0;
            FlightTrails.movingRing(c.add(dir.scale(lead)), dir.scale(travel), radius * (1f - 0.16f * i), color, u, v,
                    tear + 0.65f * i, 16 + 5 * waves, i * 2, i == 0 ? 1.3f : 0.55f);
        }
        double gap = FlightTrails.tearAngle(tear);
        for (int i = 0, wisps = count(18 + 10 * waves); i < wisps; i++) {
            double angle = (i + r.nextDouble()) / wisps * Mth.TWO_PI;
            if (Math.cos(angle - gap) > 0.84) continue;
            Vec3 radial = u.scale(Math.cos(angle)).add(v.scale(Math.sin(angle)));
            Vec3 pos = c.add(radial.scale(radius * (0.13 + r.nextFloat() * 0.14))).add(dir.scale(r.nextDouble() * 0.95 - 0.6));
            Vec3 vel = radial.scale(0.12 + 0.06 * waves + r.nextFloat() * 0.26).add(dir.scale(0.17 + r.nextDouble() * 0.25));
            level.addParticle(dust(withAlpha(VAPOR, 104 + r.nextInt(44)), 0.75f + r.nextFloat() * 0.95f, 20 + r.nextInt(12), 0),
                    pos.x, pos.y, pos.z, vel.x, vel.y, vel.z);
        }
    }

    /** A deliberate dive through the surface: a crown of spray, a ring on the water and a column of bubbles. */
    public static void waterEntry(Player p, float speed) {
        ClientLevel level = (ClientLevel) p.level();
        RandomSource r = p.getRandom();
        float k = Mth.clamp(speed / 3f, 0.2f, 1f);
        double surface = waterTop(level, p);
        Vec3 at = new Vec3(p.getX(), surface, p.getZ());
        for (int i = 0, n = count(18 + Math.round(30 * k)); i < n; i++) {
            double a = r.nextDouble() * Mth.TWO_PI;
            double out = 0.08 + r.nextDouble() * 0.22 * k;
            level.addParticle(ParticleTypes.SPLASH, at.x + Math.cos(a) * 0.4, at.y + 0.05, at.z + Math.sin(a) * 0.4,
                    Math.cos(a) * out, 0.25 + r.nextDouble() * 0.45 * k, Math.sin(a) * out);
        }
        for (int i = 0, n = count(12 + Math.round(16 * k)); i < n; i++) {
            level.addParticle(ParticleTypes.BUBBLE, at.x + (r.nextDouble() - 0.5) * 0.8, at.y - 0.3 - r.nextDouble() * 1.5,
                    at.z + (r.nextDouble() - 0.5) * 0.8, 0, 0.05, 0);
        }
        FlightTrails.movingRing(at.add(0, 0.03, 0), Vec3.ZERO, 1.8f + 2.4f * k, 0xD8ECF0, new Vec3(1, 0, 0), new Vec3(0, 0, -1), 0f, 18, 0, 0f);
        FlightPost.shockwave(at, FlightPost.WaveKind.GROUND_COOL, 3f + 4f * k, 0.3f + 0.3f * k, 0.5f, 16);
        FlightAudio.waterEntry(p, k);
    }

    /** Bursting out of the water back into flight: spray thrown up around the body. */
    public static void waterExit(Player p) {
        ClientLevel level = (ClientLevel) p.level();
        RandomSource r = p.getRandom();
        double surface = waterTop(level, p);
        for (int i = 0, n = count(26); i < n; i++) {
            double a = r.nextDouble() * Mth.TWO_PI;
            level.addParticle(ParticleTypes.SPLASH, p.getX() + Math.cos(a) * 0.5, surface + 0.05, p.getZ() + Math.sin(a) * 0.5,
                    Math.cos(a) * 0.12, 0.35 + r.nextDouble() * 0.4, Math.sin(a) * 0.12);
        }
        FlightTrails.movingRing(new Vec3(p.getX(), surface + 0.03, p.getZ()), Vec3.ZERO, 2.6f, 0xD8ECF0,
                new Vec3(1, 0, 0), new Vec3(0, 0, -1), 0f, 16, 0, 0f);
        FlightAudio.waterExit(p);
    }

    /** Exposed water within {@code depth} blocks under {@code at}, or NaN (a solid block first means none). */
    private static double waterBelow(ClientLevel level, Vec3 at, int depth) {
        BlockPos.MutableBlockPos m = BlockPos.containing(at).mutable();
        for (int i = 0; i <= depth; i++, m.move(0, -1, 0)) {
            var state = level.getBlockState(m);
            var fluid = state.getFluidState();
            if (fluid.is(FluidTags.WATER) && level.getFluidState(m.above()).isEmpty()) return m.getY() + fluid.getHeight(level, m);
            if (!state.getCollisionShape(level, m).isEmpty()) return Double.NaN;
        }
        return Double.NaN;
    }

    /** The water surface at the flier's column (its feet when none is found nearby). */
    private static double waterTop(ClientLevel level, Player p) {
        BlockPos.MutableBlockPos m = BlockPos.containing(p.getX(), p.getY() + 2, p.getZ()).mutable();
        for (int i = 0; i < 6; i++, m.move(0, -1, 0)) {
            var fluid = level.getFluidState(m);
            if (fluid.is(FluidTags.WATER) && level.getFluidState(m.above()).isEmpty()) {
                return m.getY() + fluid.getHeight(level, m);
            }
        }
        return p.getY();
    }

    /** A crash into a wall: chips of the wall, a jolt, and a spark of impact light. */
    public static void crash(Player p, float strength) {
        ClientLevel level = (ClientLevel) p.level();
        FlightTrails.cut(p.getId());
        Vec3 look = p.getLookAngle();
        Vec3 at = p.position().add(0, 1, 0).add(look.x * 0.6, 0, look.z * 0.6);
        BlockState s = level.getBlockState(BlockPos.containing(at.add(look.x * 0.5, 0, look.z * 0.5)));
        RandomSource r = p.getRandom();
        if (!s.isAir()) {
            BlockParticleOption chip = new BlockParticleOption(ParticleTypes.BLOCK, s);
            for (int i = 0, n = count(18); i < n; i++) {
                level.addParticle(chip, at.x, at.y + (r.nextDouble() - 0.5), at.z, (r.nextDouble() - 0.5) * 0.4 - look.x * 0.2,
                        r.nextDouble() * 0.3, (r.nextDouble() - 0.5) * 0.4 - look.z * 0.2);
            }
        }
        float k = Mth.clamp(strength / 2f, 0f, 1f);
        FlightPost.shockwave(at, FlightPost.WaveKind.AIR_SHELL, 3f + 4f * k, 0.35f + 0.4f * k, 0.5f, 10);
        FlightLights.flash(at, IMPACT_LIGHT, 1.2f + 1.5f * k, 2f, 5f + 4f * k, 8);
        FlightAudio.crash(p, strength);
        FlightPoses.gesture(p.getId(), "flinch");
        if (p == Minecraft.getInstance().player) {
            ClientFx.addShake(0.4f + strength * 0.3f, 12);
            FlightCamera.crashJolt(strength);
            FlightPost.flash(at, 0.18f + 0.2f * k, 12f, 5);
            if (FlightClientConfig.get(FlightClientConfig.LANDING_HITCH)) ClientFx.hitStop(2);
        }
    }

    /** Setting down by choice, drawn for the body that lets go. */
    private static void release(Player p, ResourceLocation src) {
        if (hero(src)) {
            forceRing(p, p.getY() + 0.1, 1.6f, 0.35f);
            softRing(p, dust(withAlpha(FORCE, 0x90), 0.7f, 24, 0), 10, 0.05, 0.02);
        } else if (FlightService.LICH.equals(src)) {
            softRing(p, mote(SOUL_GLOW, 2.0f, 40, 0), 12, 0.05, 0.02);
        } else if (FlightService.ASTRAL.equals(src)) {
            softRing(p, mote(SPIRIT, 1.6f, 30, 0), 10, 0.05, 0.02);
        } else if (FlightService.BAT.equals(src)) {
            FlightAudio.squeak(p, 0.5f);
        } else {
            ClientLevel level = (ClientLevel) p.level();
            Ground g = ground(level, p.position().add(0, 0.2, 0), 2.5);
            if (g == null) return;
            RandomSource r = p.getRandom();
            for (int i = 0, n = count(8); i < n; i++) {
                double a = (i + r.nextDouble() * 0.5) / n * Mth.TWO_PI;
                level.addParticle(dust(dustOf(level, g, 0x80), 0.7f, 28, 0), p.getX() + Math.cos(a) * 0.4, g.top() + 0.08,
                        p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * 0.03, 0.005, Math.sin(a) * 0.03);
            }
        }
    }

    private static void feather(Player p) {
        RandomSource r = p.getRandom();
        ((ClientLevel) p.level()).addParticle(new FlightParticleOptions(CoreParticles.LIFE_LEAF.get(), ROOK, 1.6f, 70, FlightParticleOptions.NO_GLOW),
                p.getX() + (r.nextDouble() - 0.5) * 0.6, p.getY() + 0.6, p.getZ() + (r.nextDouble() - 0.5) * 0.6, 0, -0.03, 0);
    }

    /** A wing beat (each downstroke): air pushed down off the wings, and now and then a feather. */
    public static void beat(Player p, ResourceLocation src) {
        if (FlightService.BIRD.equals(src) && p.getRandom().nextFloat() < 0.12f * ClientFx.particleDensity()) feather(p);
        ClientLevel level = (ClientLevel) p.level();
        Ground g = ground(level, p.position(), 3.0);
        if (g == null) return;
        float near = (float) Mth.clamp(1 - (p.getY() - g.top()) / 3.0, 0, 1);
        if (near <= 0.2f) return;
        RandomSource r = p.getRandom();
        for (int i = 0, n = count(4); i < n; i++) {
            double a = i * Mth.HALF_PI + r.nextDouble() * 0.8;
            level.addParticle(dust(dustOf(level, g, (int) (0xA0 * near)), 0.6f + near * 0.35f, 20, 0),
                    p.getX() + Math.cos(a) * 0.4, g.top() + 0.06, p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * 0.12, 0.005, Math.sin(a) * 0.12);
        }
    }

    // ------------------------------------------------------------------ every tick

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused()) return;
        tickSpeedEffect(mc);
        FlightPost.tick();
        for (Player p : level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            Vec3 pos = p.position();
            Vec3 last = LAST.put(p.getId(), pos);
            // an invisible flier (an astral spirit) leaves nothing for others
            if (!pose.active() || (p.isInvisible() && p != mc.player)) continue;
            ResourceLocation src = FlightPoses.INSTANCE.source(p.getId());
            RandomSource r = p.getRandom();
            Vec3 step = last == null ? Vec3.ZERO : pos.subtract(last);
            if (step.lengthSqr() > 64) step = Vec3.ZERO;
            Ground g = p.tickCount % 3 == 0 ? ground(level, pos, 3.5) : null;
            if (g != null) downwash(level, p, pose, src, g, r);
            signature(level, p, pose, src, step, r);
            batWake(level, p, pose, src, step, r);
        }
        LAST.keySet().removeIf(id -> level.getEntity(id) == null);
    }

    /** The speed effect follows the surge and the boost, rising fast and settling slowly. */
    private static void tickSpeedEffect(Minecraft mc) {
        speedFxO = speedFx;
        float target = 0f;
        FlightProfile prof = FlightController.profile();
        if (prof != null && prof.canSurge()) {
            float surge = FlightController.BODY.surge;
            float speed = (float) (FlightController.BODY.speed() / Math.max(0.2, prof.surge()));
            target = Mth.clamp((Math.min(surge, speed) - 0.35f) / 0.55f, 0f, 1f);
        } else if (mc.player != null && FlightPoses.mounted(mc.player)) {
            float sp = FlightPoses.INSTANCE.pose(mc.player.getId(), 1f).speed01();
            target = Mth.clamp((sp - 0.55f) / 0.4f, 0f, 1f);
        }
        target = Math.max(target, Math.min(1f, Aerobatics.boostIntensity() * 1.55f));
        speedFx += (target - speedFx) * (target > speedFx ? 0.2f : 0.12f);
    }

    /** The local pilot's speed effect at {@code partialTick}, 0..1. */
    public static float speedEffect(float partialTick) {
        return Mth.lerp(partialTick, speedFxO, speedFx);
    }

    /** Held up in the air close to the ground, the body presses the dust beneath it outward (a float lifts it). */
    private static void downwash(ClientLevel level, Player p, FlightView.Pose pose, ResourceLocation src, Ground g, RandomSource r) {
        if (pose.mode() == FlightView.Mode.GLIDE || pose.mode() == FlightView.Mode.LANDING || pose.mode() == FlightView.Mode.FALL) return;
        float near = (float) Mth.clamp(1 - (p.getY() - g.top()) / 3.5, 0, 1);
        if (near <= 0.1f || r.nextFloat() >= near * ClientFx.particleDensity()) return;
        double a = r.nextDouble() * Mth.TWO_PI;
        boolean lifted = FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src) || FlightService.LICH.equals(src);
        if (lifted) {
            if (FlightService.LICH.equals(src)) return;
            level.addParticle(dust(dustOf(level, g, (int) (0x80 * near)), 0.55f + near * 0.35f, 40, 0),
                    p.getX() + Math.cos(a) * 0.6, g.top() + 0.1, p.getZ() + Math.sin(a) * 0.6, 0, 0.02 + near * 0.02, 0);
        } else {
            double sp = 0.05 + near * 0.08;
            level.addParticle(dust(dustOf(level, g, (int) (0x98 * near)), 0.65f + near * 0.55f, 28, 0),
                    p.getX() + Math.cos(a) * 0.3, g.top() + 0.08, p.getZ() + Math.sin(a) * 0.3, Math.cos(a) * sp, 0.004, Math.sin(a) * sp);
        }
    }

    private static void signature(ClientLevel level, Player p, FlightView.Pose pose, ResourceLocation src, Vec3 step, RandomSource r) {
        float density = ClientFx.particleDensity();
        if (hero(src)) {
            // a hover presses rings of force into the ground under the feet (or into the air when high)
            if (pose.mode() == FlightView.Mode.HOVER && p.tickCount % 14 == 0 && r.nextFloat() < density) {
                Ground under = ground(level, p.position(), 3.5);
                double y = under != null ? under.top() + 0.05 : p.getY() - 0.15;
                forceRing(p, y, 1.2f + 0.5f * (1 - pose.speed01()), 0.25f);
            }
        } else if (FlightService.LICH.equals(src)) {
            // soul motes glow only in the dark; by day they are lit grey-green ash
            if (r.nextFloat() >= 0.3f * density) return;
            boolean dark = level.getMaxLocalRawBrightness(p.blockPosition()) < 8;
            double x = p.getX() + (r.nextDouble() - 0.5) * 0.6, y = p.getY() + 0.2 + r.nextDouble() * 0.4;
            double z = p.getZ() + (r.nextDouble() - 0.5) * 0.6;
            for (int i = 0; i < 2; i++) {
                float size = r.nextFloat();
                int life = 36 + r.nextInt(16);
                level.addParticle(dark ? mote(withAlpha(SOUL_GLOW, 0x70), 2.6f + size * 0.6f, life, 0)
                                : dust(SOUL_ASH, 0.22f + size * 0.08f, life, FlightParticleOptions.STILL),
                        x + (r.nextDouble() - 0.5) * 0.2, y + (r.nextDouble() - 0.5) * 0.15, z + (r.nextDouble() - 0.5) * 0.2,
                        -step.x * 0.08, -0.012, -step.z * 0.08);
            }
        } else if (FlightService.ASTRAL.equals(src)) {
            if (r.nextFloat() < 0.6f * density) {
                level.addParticle(mote(SPIRIT, 1.6f + pose.speed01() * 0.8f, 26, FlightParticleOptions.STILL),
                        p.getX() + (r.nextDouble() - 0.5) * 0.5, p.getY() + 0.3 + r.nextDouble() * 1.2, p.getZ() + (r.nextDouble() - 0.5) * 0.5, 0, 0, 0);
            }
            if (p == Minecraft.getInstance().player && pose.speed01() > 0.3f) {
                Vec3 look = p.getLookAngle();
                for (int i = 0, n = count(1 + Math.round(pose.speed01() * 3)); i < n; i++) {
                    // seeded ahead of the eye and left in place: the spirit flies through them
                    Vec3 ahead = p.getEyePosition().add(look.scale(3 + r.nextDouble() * 6))
                            .add((r.nextDouble() - 0.5) * 4, (r.nextDouble() - 0.5) * 2.5, (r.nextDouble() - 0.5) * 4);
                    level.addParticle(mote(SPIRIT, 1.4f, 14, FlightParticleOptions.STILL), ahead.x, ahead.y, ahead.z, 0, 0, 0);
                }
            }
        }
    }

    /** Now and then a crimson wisp peels off a fast bat's wake and sinks. */
    private static void batWake(ClientLevel level, Player p, FlightView.Pose pose, ResourceLocation src, Vec3 step, RandomSource r) {
        if (pose.speed01() <= 0.55f || !FlightService.BAT.equals(src) || step.lengthSqr() < 1e-4) return;
        if (r.nextFloat() > 0.45f * ClientFx.particleDensity()) return;
        float fade = Mth.clamp((pose.speed01() - 0.55f) / 0.45f, 0f, 1f);
        Vec3 at = p.position().add(0, p.getBbHeight() * 0.45, 0).subtract(step.normalize().scale(0.8 + r.nextDouble() * 1.6));
        Vec3 drift = new Vec3(r.nextDouble() - 0.5, -0.5 - r.nextDouble() * 0.5, r.nextDouble() - 0.5).scale(0.035);
        level.addParticle(dust(withAlpha(BAT_WAKE, (int) (0x58 + 0x30 * fade)), 0.9f + r.nextFloat() * 0.6f, 18 + r.nextInt(12), 0),
                at.x, at.y, at.z, drift.x, drift.y, drift.z);
    }

    // ------------------------------------------------------------------ every frame (Veil layer)

    /** One listener for every render stage flight draws in. */
    public static void render(RenderLevelStageEvent e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        float pt = e.getPartialTick().getGameTimeDeltaPartialTick(false);
        var stage = e.getStage();
        if (stage == RenderLevelStageEvent.Stage.AFTER_SKY) {
            if (FlightTrails.hasWork() || FlightGlow.exists()) FlightGlow.beginFrame();
            auras(mc, pt);
            FlightLights.frame(pt);
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_PARTICLES) {
            FlightTrails.render(e.getPoseStack(), e.getCamera().getPosition(), pt);
        } else if (stage == RenderLevelStageEvent.Stage.AFTER_WEATHER) {
            com.axther.heros.core.client.fx.HeroCamera.capture(e);
            FlightPost.render(feel(mc, e, pt), pt);
            FlightGlow.endFrame();
        }
    }

    /** Fast heroes carry a light with them that lights the terrain they skim. */
    private static void auras(Minecraft mc, float pt) {
        if (!FlightLights.enabled()) return;
        for (Player p : mc.level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), pt);
            SourceLook look = SourceLook.of(FlightPoses.INSTANCE.source(p.getId()));
            if (!pose.active() || p.isInvisible() || look.light() == 0) continue;
            float intensity = Mth.clamp((pose.speed01() - 0.55f) / 0.4f, 0f, 1f) * 0.6f;
            if (p == mc.player) intensity = Math.max(intensity, Aerobatics.boostIntensity());
            Vec3 at = p.getPosition(pt).add(0, p.getBbHeight() * 0.5, 0);
            FlightLights.aura(p.getId(), at, look.light(), intensity);
        }
    }

    private static FlightPost.Feel feel(Minecraft mc, RenderLevelStageEvent e, float pt) {
        if (!FlightPoses.INSTANCE.pose(mc.player.getId(), pt).active() && speedFx < 0.01f) return FlightPost.Feel.NONE;
        float speed = speedEffect(pt);
        float streaks = speed * (float) FlightClientConfig.get(FlightClientConfig.SPEED_LINES);
        float boost = Aerobatics.boostIntensity();
        float turn = FlightCamera.turnIntensity(pt);
        float bank = Mth.clamp(FlightCamera.screenBank(pt) / 60f, -1f, 1f);
        float lean = FlightPoses.INSTANCE.pose(mc.player.getId(), pt).pitch();
        float dive = Mth.clamp(Math.max((lean - 110f) / 40f, (Math.abs(mc.player.getXRot()) - 50f) / 30f), 0f, 1f) * speed;
        Vec3 velocity = mc.player.getDeltaMovement();
        float[] focus = FlightPost.focus(velocity, e.getModelViewMatrix(), e.getProjectionMatrix());
        int wind = SourceLook.of(FlightController.source()).lines();
        return new FlightPost.Feel(speed, boost, turn, bank, dive, streaks, mc.options.getCameraType().isFirstPerson(),
                focus[0], focus[1], wind);
    }

    // ------------------------------------------------------------------ server beats for other fliers

    /** A beat the server reported for someone else (the flier predicted its own). */
    public static void onEvent(FlightPayloads.Event e) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(e.entity()) instanceof Player p)) return;
        ResourceLocation src = FlightPoses.INSTANCE.source(p.getId());
        FlightPoses.event(e.entity(), e.kind(), e.strength());
        switch (e.kind()) {
            case TAKEOFF -> {
                takeoff(p, src, e.strength());
                FlightAudio.takeoff(p, src);
            }
            case LAND, LAND_HARD -> {
                boolean hard = e.kind() == FlightPayloads.EventKind.LAND_HARD;
                land(p, src, hard, e.strength());
                FlightAudio.land(p, src, hard, e.strength());
            }
            case CRASH -> {
                if (p != mc.player) crash(p, e.strength());
            }
            case FADE -> {
                if (!FlightAudio.releasedRecently(p)) FlightAudio.fade(p);
            }
            case RELEASE -> {
                FlightAudio.release(p);
                release(p, src);
            }
            case BRAKE -> FlightPoses.brake(p.getId());
            case WATER_ENTRY -> waterEntry(p, e.strength());
            case WATER_EXIT -> waterExit(p);
        }
    }

    public static void reset() {
        LAST.clear();
        speedFx = speedFxO = 0;
        FlightPost.reset();
        FlightLights.reset();
        FlightGlow.release();
    }
}
