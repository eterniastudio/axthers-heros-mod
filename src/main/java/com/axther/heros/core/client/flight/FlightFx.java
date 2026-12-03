package com.axther.heros.core.client.flight;

import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.fx.FlightParticleOptions;
import com.axther.heros.core.fx.CoreParticles.FlightParticleType;
import com.axther.heros.core.fx.CoreParticles;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.SnowLayerBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.registries.DeferredHolder;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * Flight in the world. The ground answers a takeoff and a landing (a flattened ring of the ground's own dust, tinted
 * by its map color, and its chips, so sand kicks sand and a ring on snow sits on the snow); a hovering flier presses the
 * dust beneath it outward; a fast flier leaves a wake drawn along its path; the sonic burst leaves a ring of vapor
 * hanging across the path where it broke. Each source has its own signature: Sorcery presses rings of force into the
 * ground under its feet and sheds a shear line off its fist at a surge; a levitation lifts the dust instead of blasting
 * it; the lich sheds grey-green soul motes from its hems and lands without a grain of dust; a spirit trails pale motes
 * its projector sees rush past (seen by no one else: a spirit is invisible); wings throw air on each beat and a rook
 * sheds the odd feather; and every landing is voiced and drawn for the body that makes it. Air and dust are lit by the
 * world; only souls and spirits glow, faintly.
 */
public final class FlightFx {
    private FlightFx() {}

    private static final int DUST = 0xB0A8987E, VAPOR = 0x9CE4E8EC;
    /** Force: a cold grey-white pressure with a breath of blue, never a glow (the ring's shape carries it). */
    private static final int FORCE = 0x9CC8CCD4;
    /** A spirit's trail: pale cyan-grey (a spirit's motes may glow faintly: it is the one light source here). */
    private static final int SPIRIT = 0x90B8D8E8;
    /** The lich's soul motes glow faintly, grey-green. */
    private static final int SOUL_GLOW = 0xB08FB89A;
    /** The lich's motes by day: lit grey-green ash. */
    private static final int SOUL_ASH = 0x508FA890;
    /** BAT_WAKE: the bat's crimson wisps, dark (a bright red at partial alpha reads pink against the sky). */
    private static final int ROOK = 0xFF24222A, BAT_WAKE = 0xB03A0C10;
    /** Bare earth: what living ground (grass, podzol, mycelium, moss, leaves) throws up under its color. */
    private static final int EARTH = 0x976D4D;

    /** Where each flier was last tick, for wakes drawn along the path. */
    private static final Map<Integer, Vec3> LAST = new HashMap<>();

    /** Ground dust: a soft, noisy-edged puff (not the cumulus smoke puff), lit by the world. */
    private static FlightParticleOptions dust(int argb, float scale, int life, int flags) {
        return new FlightParticleOptions(CoreParticles.FLIGHT_DUST.get(), argb, scale, life, flags | FlightParticleOptions.NO_GLOW);
    }

    private static FlightParticleOptions of(DeferredHolder<ParticleType<?>, FlightParticleType> type, int argb, float scale, int life, int flags) {
        return new FlightParticleOptions(type.get(), argb, scale, life, flags | FlightParticleOptions.NO_GLOW);
    }

    /** A faintly glowing mote (spirits and souls only; everything else is lit by the world). */
    private static FlightParticleOptions mote(int argb, float scale, int life, int flags) {
        return new FlightParticleOptions(CoreParticles.LIGHT_MOTE.get(), argb, scale, life, flags);
    }

    /** {@code argb} with its alpha replaced (masking with AND would multiply the bits, not set them). */
    private static int withAlpha(int argb, int alpha) {
        return (argb & 0x00FFFFFF) | (Mth.clamp(alpha, 0, 255) << 24);
    }

    /**
     * The dust a ground throws: a hint of the block's own map color in a dry earth tone, lifted pale (dust is lighter than
     * the ground it leaves, so snow kicks white and sand kicks sand). Living ground throws the earth under it with only a
     * breath of its green (grass dust is earth, not a lime gas).
     */
    private static int dustOf(ClientLevel level, Ground g, int alpha) {
        int c = g.state().getMapColor(level, g.pos()).col;
        if (c == 0) return withAlpha(DUST, alpha);
        // powder grounds keep their own color: snow kicks white powder, sand kicks sand
        if (powder(g.state())) return (Mth.clamp(alpha, 0, 255) << 24) | mix(c, DUST & 0xFFFFFF, 0.12f);
        if (living(g.state())) c = mix(EARTH, c, 0.3f);
        int r = dustChannel((c >> 16) & 0xFF, (DUST >> 16) & 0xFF);
        int gr = dustChannel((c >> 8) & 0xFF, (DUST >> 8) & 0xFF);
        int b = dustChannel(c & 0xFF, DUST & 0xFF);
        return (Mth.clamp(alpha, 0, 255) << 24) | (r << 16) | (gr << 8) | b;
    }

    /** Snow, powder snow and sand: their dust is the ground itself. */
    private static boolean powder(BlockState s) {
        return s.is(BlockTags.SNOW) || s.is(BlockTags.SAND);
    }

    /** Ground that grows (grass, podzol, mycelium, moss, leaves): its dust is the earth under it. */
    private static boolean living(BlockState s) {
        return s.is(net.minecraft.world.level.block.Blocks.GRASS_BLOCK) || s.is(net.minecraft.world.level.block.Blocks.MOSS_BLOCK) || s.is(BlockTags.LEAVES);
    }

    /** {@code a} with {@code f} of {@code b} mixed in, per channel. */
    private static int mix(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 0xFF) * (1 - f) + ((b >> 16) & 0xFF) * f);
        int g = Math.round(((a >> 8) & 0xFF) * (1 - f) + ((b >> 8) & 0xFF) * f);
        int bl = Math.round((a & 0xFF) * (1 - f) + (b & 0xFF) * f);
        return (r << 16) | (g << 8) | bl;
    }

    private static int dustChannel(int ground, int dust) {
        double mix = ground * 0.4 + dust * 0.6;
        return (int) (mix + (255 - mix) * 0.25);
    }

    private static int count(int n) {
        return Math.max(0, Math.round(n * ClientFx.particleDensity()));
    }

    /**
     * The ground under {@code at} within {@code depth} blocks: its drawn top, its block and where it is, or null over air
     * or water. A thin snow layer (no collision box) is the ground itself, so rings sit on top of the snow.
     */
    private static @Nullable Ground ground(ClientLevel level, Vec3 at, double depth) {
        BlockPos.MutableBlockPos m = BlockPos.containing(at).mutable();
        for (int i = 0; i <= depth; i++) {
            BlockState s = level.getBlockState(m);
            if (s.getBlock() instanceof SnowLayerBlock) {
                return new Ground(m.getY() + s.getShape(level, m).max(Direction.Axis.Y), s, m.immutable());
            }
            if (!s.isAir() && !s.getCollisionShape(level, m).isEmpty()) {
                return new Ground(m.getY() + s.getCollisionShape(level, m).max(Direction.Axis.Y), s, m.immutable());
            }
            if (!s.getFluidState().isEmpty()) return null;
            m.move(0, -1, 0);
        }
        return null;
    }

    private record Ground(double top, BlockState state, BlockPos pos) {}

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
            // soft dust rolling out low, a few lifting
            double lift = i % 4 == 0 ? 0.035 + r.nextDouble() * 0.03 : 0.008;
            level.addParticle(dust(dust, 0.9f + r.nextFloat() * 0.5f + strength * 0.3f, 26 + r.nextInt(16), 0),
                    p.getX() + Math.cos(a) * 0.4, y + 0.1, p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * sp, lift, Math.sin(a) * sp);
        }
        BlockParticleOption chip = new BlockParticleOption(ParticleTypes.BLOCK, g.state());
        int c = count(chips);
        for (int i = 0; i < c; i++) {
            double a = r.nextDouble() * Mth.TWO_PI;
            double sp = 0.1 + r.nextDouble() * 0.2 * (0.6 + strength);
            level.addParticle(chip, p.getX() + Math.cos(a) * 0.5, y + 0.1, p.getZ() + Math.sin(a) * 0.5,
                    Math.cos(a) * sp, 0.15 + r.nextDouble() * 0.2 * strength, Math.sin(a) * sp);
        }
    }

    /** A ring of something (motes, wisps, force) on the ground or at the feet, with no dust. */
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

    /** The height of the ground's drawn top under the flier (or its feet when there is none near). */
    private static double groundY(Player p) {
        Ground g = ground((ClientLevel) p.level(), p.position().add(0, 0.2, 0), 2.5);
        return g == null ? p.getY() : g.top();
    }

    /** A flat ring of force pressed into the ground (or the air) at the feet: one clean band (FlightTrails). */
    private static void forceRing(Player p, double y, float scale) {
        FlightTrails.ring(new Vec3(p.getX(), y + 0.02, p.getZ()), scale * 0.6f, FORCE & 0xFFFFFF);
    }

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
            if (FlightService.HERO.equals(src)) forceRing(p, groundY(p) + 0.06, 2.2f);
        }
    }

    /** Touchdown, drawn for the body that makes it (a bat flutters down; the lich and a float settle with no dust). */
    public static void land(Player p, ResourceLocation src, boolean hard, float strength) {
        boolean me = p == Minecraft.getInstance().player;
        // the wake runs out at touchdown: no column of air left standing over a dive
        FlightTrails.cut(p.getId());
        if (FlightService.LICH.equals(src)) {
            softRing(p, mote(SOUL_GLOW, 2.0f, 44, 0), 16, 0.07, 0.02);
            return;
        }
        if (FlightService.LEVITATION.equals(src)) {
            // set down on the toes: the dust the float lifted settles back around the feet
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
        if (FlightService.HERO.equals(src)) {
            LandingNova.start(p, strength);
            groundRing(p, 0.6f + strength * 0.45f, Math.round(5 + strength * 5), 4);
            if (hard && me) ClientFx.addShake(0.35f + 0.25f * strength, 10);
            return;
        }
        if (hard) {
            groundRing(p, 1.2f + strength * 0.5f, 26, 30);
            ClientLevel level = (ClientLevel) p.level();
            RandomSource r = p.getRandom();
            int n = count(10);
            for (int i = 0; i < n; i++) {
                // chips of the ground: they arc out and fall back within a block or two (heavy, like block crumbs)
                level.addParticle(of(CoreParticles.EARTH_DEBRIS, 0xFF6E6358, 1.2f, 0, FlightParticleOptions.HEAVY),
                        p.getX(), p.getY() + 0.1, p.getZ(), (r.nextDouble() - 0.5) * 0.45, 0.15 + r.nextDouble() * 0.2, (r.nextDouble() - 0.5) * 0.45);
            }
            if (FlightService.HERO.equals(src)) forceRing(p, groundY(p) + 0.06, 3.0f + strength);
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
        if (level.getEntity(beat.entity()) instanceof Player pilot
                && FlightService.HERO.equals(FlightManager.data(pilot).source)) {
            FlightPoses.gesture(pilot.getId(), power.gesture);
        }
        if (local) FlightCamera.burstPunch(waves, manual);
        float proximity = Math.max(0f, 1f - (float)mc.player.position().distanceTo(c) / (10 + 5 * waves));
        if (proximity > 0) ClientFx.addShake(proximity * (0.125f + 0.055f * waves), 5 + 2 * waves);
        Vec3 up = Math.abs(dir.y) > 0.9 ? new Vec3(1, 0, 0) : new Vec3(0, 1, 0);
        Vec3 u = dir.cross(up).normalize();
        Vec3 v = dir.cross(u).normalize();
        RandomSource r = level.random;
        float tear = 0.5f + r.nextFloat() * 5f;
        FlightTrails.condensation(beat.entity(), 0.55f + 0.40f * waves, dir, tear);
        double reach = 6 + radius * 3.0;
        var hit = level.clip(new ClipContext(c, c.add(dir.scale(reach)), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, mc.player));
        double clear = hit.getType() == HitResult.Type.BLOCK
                ? Math.max(0, c.distanceTo(hit.getLocation()) - 0.12) : reach;
        for (int i = 0; i < waves; i++) {
            double lead = Math.min(clear * 0.30, 0.55 + i * radius * 0.11);
            double travel = Math.min(clear - lead, (1f - 0.13f * i) * reach);
            Vec3 at = c.add(dir.scale(lead));
            int color = i == 0 ? 0xECF7F9 : 0xBDCDE0;
            FlightTrails.movingRing(at, dir.scale(travel), radius * (1f - 0.16f * i), color, u, v,
                    tear + 0.65f * i, 16 + 5 * waves, i * 2);
        }
        double gap = FlightTrails.tearAngle(tear);
        int wisps = count(18 + 10 * waves);
        for (int i = 0; i < wisps; i++) {
            double angle = (i + r.nextDouble()) / wisps * Mth.TWO_PI;
            if (Math.cos(angle - gap) > 0.84) continue;
            Vec3 radial = u.scale(Math.cos(angle)).add(v.scale(Math.sin(angle)));
            Vec3 pos = c.add(radial.scale(radius * (0.13 + r.nextFloat() * 0.14)))
                    .add(dir.scale(r.nextDouble() * 0.95 - 0.6));
            Vec3 vel = radial.scale(0.12 + 0.06 * waves + r.nextFloat() * 0.26)
                    .add(dir.scale(0.17 + r.nextDouble() * 0.25));
            level.addParticle(dust(withAlpha(VAPOR, 104 + r.nextInt(44)), 0.75f + r.nextFloat() * 0.95f,
                            20 + r.nextInt(12), 0),
                    pos.x, pos.y, pos.z, vel.x, vel.y, vel.z);
        }
    }

    /** A crash into a wall: chips of the wall and a jolt. */
    public static void crash(Player p, float strength) {
        ClientLevel level = (ClientLevel) p.level();
        FlightTrails.cut(p.getId());
        Vec3 look = p.getLookAngle();
        Vec3 at = p.position().add(0, 1, 0).add(look.x * 0.6, 0, look.z * 0.6);
        BlockState s = level.getBlockState(BlockPos.containing(at.add(look.x * 0.5, 0, look.z * 0.5)));
        RandomSource r = p.getRandom();
        if (!s.isAir()) {
            BlockParticleOption chip = new BlockParticleOption(ParticleTypes.BLOCK, s);
            for (int i = 0; i < count(18); i++) {
                level.addParticle(chip, at.x, at.y + (r.nextDouble() - 0.5), at.z, (r.nextDouble() - 0.5) * 0.4 - look.x * 0.2,
                        r.nextDouble() * 0.3, (r.nextDouble() - 0.5) * 0.4 - look.z * 0.2);
            }
        }
        FlightAudio.crash(p, strength);
        // the body recoils from the wall (never the brake flare)
        FlightPoses.gesture(p.getId(), "flinch");
        if (p == Minecraft.getInstance().player) {
            ClientFx.addShake(0.4f + strength * 0.3f, 12);
            FlightCamera.crashJolt(strength);
            if (FlightClientConfig.get(FlightClientConfig.LANDING_HITCH)) ClientFx.hitStop(2);
        }
    }

    /** Setting down by choice, drawn for the body that lets go (a Force ring only for Sorcery). */
    private static void release(Player p, ResourceLocation src) {
        if (FlightService.HERO.equals(src)) {
            // the air let go of: a ring of force loosening at the feet, and its breath spreading out
            forceRing(p, p.getY() + 0.1, 1.6f);
            softRing(p, dust(withAlpha(FORCE, 0x90), 0.7f, 24, 0), 10, 0.05, 0.02);
        } else if (FlightService.LICH.equals(src)) {
            softRing(p, mote(SOUL_GLOW, 2.0f, 40, 0), 12, 0.05, 0.02);
        } else if (FlightService.ASTRAL.equals(src)) {
            softRing(p, mote(SPIRIT, 1.6f, 30, 0), 10, 0.05, 0.02);
        } else if (FlightService.BAT.equals(src)) {
            FlightAudio.squeak(p, 0.5f);
        } else {
            Ground g = ground((ClientLevel) p.level(), p.position().add(0, 0.2, 0), 2.5);
            if (g == null) return;
            ClientLevel level = (ClientLevel) p.level();
            RandomSource r = p.getRandom();
            for (int i = 0; i < count(8); i++) {
                double a = (i + r.nextDouble() * 0.5) / 8 * Mth.TWO_PI;
                level.addParticle(dust(dustOf(level, g, 0x80), 0.7f, 28, 0), p.getX() + Math.cos(a) * 0.4, g.top() + 0.08,
                        p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * 0.03, 0.005, Math.sin(a) * 0.03);
            }
        }
    }

    /** A loose rook feather spiralling down. */
    private static void feather(Player p) {
        RandomSource r = p.getRandom();
        ((ClientLevel) p.level()).addParticle(of(CoreParticles.LIFE_LEAF, ROOK, 1.6f, 70, 0),
                p.getX() + (r.nextDouble() - 0.5) * 0.6, p.getY() + 0.6, p.getZ() + (r.nextDouble() - 0.5) * 0.6, 0, -0.03, 0);
    }

    /** A wing beat (called on each downstroke): air pushed down off the wings, and now and then a feather. */
    public static void beat(Player p, ResourceLocation src) {
        if (FlightService.BIRD.equals(src) && p.getRandom().nextFloat() < 0.12f * ClientFx.particleDensity()) feather(p);
        ClientLevel level = (ClientLevel) p.level();
        Ground g = ground(level, p.position(), 3.0);
        if (g == null) return;
        // close to the ground each beat pushes a little dust out from under the flier
        double h = p.getY() - g.top();
        float near = (float) Mth.clamp(1 - h / 3.0, 0, 1);
        if (near > 0.2f) {
            RandomSource r = p.getRandom();
            int n = count(4);
            for (int i = 0; i < n; i++) {
                double a = i * Mth.HALF_PI + r.nextDouble() * 0.8;
                level.addParticle(dust(dustOf(level, g, (int) (0xA0 * near)), 0.6f + near * 0.35f, 20, 0),
                        p.getX() + Math.cos(a) * 0.4, g.top() + 0.06, p.getZ() + Math.sin(a) * 0.4, Math.cos(a) * 0.12, 0.005, Math.sin(a) * 0.12);
            }
        }
    }

    /** Every client tick: each source's signature, the hover downwash, and the wake along the path. */
    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null || mc.isPaused()) return;
        for (Player p : level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            Vec3 pos = p.position();
            Vec3 last = LAST.put(p.getId(), pos);
            // an invisible flier (an astral spirit) leaves nothing for others; its projector still sees its own signature
            if (!pose.active() || (p.isInvisible() && p != mc.player)) continue;
            ResourceLocation src = FlightPoses.INSTANCE.source(p.getId());
            RandomSource r = p.getRandom();
            Vec3 step = last == null ? Vec3.ZERO : pos.subtract(last);
            if (step.lengthSqr() > 64) step = Vec3.ZERO;
            boolean lifted = FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src) || FlightService.LICH.equals(src);
            Ground g = p.tickCount % 3 == 0 ? ground(level, pos, 3.5) : null;
            // downwash: only while held up in the air (not a glide, not the landing clip after touchdown)
            if (g != null && pose.mode() != FlightView.Mode.GLIDE && pose.mode() != FlightView.Mode.LANDING && pose.mode() != FlightView.Mode.FALL) {
                double h = p.getY() - g.top();
                float near = (float) Mth.clamp(1 - h / 3.5, 0, 1);
                if (near > 0.1f && r.nextFloat() < near * ClientFx.particleDensity()) {
                    double a = r.nextDouble() * Mth.TWO_PI;
                    if (lifted) {
                        // a float lifts the dust beneath it rather than blasting it away
                        if (!FlightService.LICH.equals(src)) {
                            level.addParticle(dust(dustOf(level, g, (int) (0x80 * near)), 0.55f + near * 0.35f, 40, 0),
                                    p.getX() + Math.cos(a) * 0.6, g.top() + 0.1, p.getZ() + Math.sin(a) * 0.6, 0, 0.02 + near * 0.02, 0);
                        }
                    } else {
                        double sp = 0.05 + near * 0.08;
                        level.addParticle(dust(dustOf(level, g, (int) (0x98 * near)), 0.65f + near * 0.55f, 28, 0),
                                p.getX() + Math.cos(a) * 0.3, g.top() + 0.08, p.getZ() + Math.sin(a) * 0.3, Math.cos(a) * sp, 0.004, Math.sin(a) * sp);
                    }
                }
            }
            signature(level, p, pose, src, step, g, r);
            wake(level, p, pose, src, step, r);
        }
        LAST.keySet().removeIf(id -> level.getEntity(id) == null);
    }

    private static void signature(ClientLevel level, Player p, FlightView.Pose pose, ResourceLocation src, Vec3 step, @Nullable Ground g, RandomSource r) {
        float density = ClientFx.particleDensity();
        if (FlightService.HERO.equals(src)) {
            // a hover presses rings of force into the ground under the feet (or into the air when high)
            if (pose.mode() == FlightView.Mode.HOVER && p.tickCount % 14 == 0 && r.nextFloat() < density) {
                Ground under = ground(level, p.position(), 3.5);
                double y = under != null ? under.top() + 0.05 : p.getY() - 0.15;
                forceRing(p, y, 1.2f + 0.5f * (1 - pose.speed01()));
            }
            // a surge's shear line off the leading fist is a ribbon (FlightTrails)
        } else if (FlightService.LICH.equals(src)) {
            // soul motes slip off the hems in pairs, soft and faint, and sink behind as they fade: they glow only in the
            // dark; by day they are lit grey-green ash, never brighter than the sky behind them
            if (r.nextFloat() < 0.3f * density) {
                boolean dark = level.getMaxLocalRawBrightness(p.blockPosition()) < 8;
                double x = p.getX() + (r.nextDouble() - 0.5) * 0.6, y = p.getY() + 0.2 + r.nextDouble() * 0.4;
                double z = p.getZ() + (r.nextDouble() - 0.5) * 0.6;
                for (int i = 0; i < 2; i++) {
                    // in the dark a faintly glowing mote; by day a small lit puff of ash (blended, so never brighter than
                    // the sky behind it, where an additive mote always is)
                    float size = r.nextFloat();
                    int life = 36 + r.nextInt(16);
                    level.addParticle(dark ? mote(withAlpha(SOUL_GLOW, 0x70), 2.6f + size * 0.6f, life, 0)
                                    : dust(SOUL_ASH, 0.22f + size * 0.08f, life, FlightParticleOptions.STILL),
                            x + (r.nextDouble() - 0.5) * 0.2, y + (r.nextDouble() - 0.5) * 0.15, z + (r.nextDouble() - 0.5) * 0.2,
                            -step.x * 0.08, -0.012, -step.z * 0.08);
                }
            }
        } else if (FlightService.ASTRAL.equals(src)) {
            // a spirit trails pale, faintly glowing motes; its projector sees a stream of them rush past at speed
            if (r.nextFloat() < 0.6f * density) {
                level.addParticle(mote(SPIRIT, 1.6f + pose.speed01() * 0.8f, 26, FlightParticleOptions.STILL),
                        p.getX() + (r.nextDouble() - 0.5) * 0.5, p.getY() + 0.3 + r.nextDouble() * 1.2, p.getZ() + (r.nextDouble() - 0.5) * 0.5, 0, 0, 0);
            }
            if (p == Minecraft.getInstance().player && pose.speed01() > 0.3f) {
                int n = count(1 + Math.round(pose.speed01() * 3));
                for (int i = 0; i < n; i++) {
                    // seeded in a cone ahead of the eye, left where they are: the spirit flies through them
                    Vec3 look = p.getLookAngle();
                    Vec3 ahead = p.getEyePosition().add(look.scale(3 + r.nextDouble() * 6))
                            .add((r.nextDouble() - 0.5) * 4, (r.nextDouble() - 0.5) * 2.5, (r.nextDouble() - 0.5) * 4);
                    level.addParticle(mote(SPIRIT, 1.4f, 14, FlightParticleOptions.STILL), ahead.x, ahead.y, ahead.z, 0, 0, 0);
                }
            }
        }
    }

    /**
     * A bat's wake: its line is a thin dark ribbon (FlightTrails); now and then a crimson wisp peels off it, somewhere
     * along the last stretch of the path, and sinks and spreads.
     */
    private static void wake(ClientLevel level, Player p, FlightView.Pose pose, ResourceLocation src, Vec3 step, RandomSource r) {
        if (pose.speed01() <= 0.55f || !FlightService.BAT.equals(src) || step.lengthSqr() < 1e-4) return;
        if (r.nextFloat() > 0.45f * ClientFx.particleDensity()) return;
        float fade = Mth.clamp((pose.speed01() - 0.55f) / 0.45f, 0f, 1f);
        Vec3 back = step.normalize();
        Vec3 at = p.position().add(0, p.getBbHeight() * 0.45, 0).subtract(back.scale(0.8 + r.nextDouble() * 1.6));
        Vec3 drift = new Vec3(r.nextDouble() - 0.5, -0.5 - r.nextDouble() * 0.5, r.nextDouble() - 0.5).scale(0.035);
        level.addParticle(dust(withAlpha(BAT_WAKE, (int) (0x58 + 0x30 * fade)), 0.9f + r.nextFloat() * 0.6f, 18 + r.nextInt(12), 0),
                at.x, at.y, at.z, drift.x, drift.y, drift.z);
    }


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
                // a deliberate set-down already voiced the end
                if (!FlightAudio.releasedRecently(p)) FlightAudio.fade(p);
            }
            case RELEASE -> {
                FlightAudio.release(p);
                release(p, src);
            }
            case BRAKE -> FlightPoses.brake(p.getId());
        }
    }

    public static void reset() {
        LAST.clear();
    }
}
