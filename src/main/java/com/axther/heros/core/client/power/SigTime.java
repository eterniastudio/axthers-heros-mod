package com.axther.heros.core.client.power;

import com.axther.heros.core.client.power.PowerPost.Kind;
import com.axther.heros.core.client.power.SpellFx.Cast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.PowerSounds;
import com.axther.heros.core.power.ServerSpell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

import java.util.List;

import static com.axther.heros.core.client.power.SpellFx.count;
import static com.axther.heros.core.client.power.SpellFx.dust;
import static com.axther.heros.core.client.power.SpellFx.particle;
import static com.axther.heros.core.client.power.SpellFx.play;
import static com.axther.heros.core.client.power.SpellFx.ramp;
import static com.axther.heros.core.client.power.SpellFx.shake;
import static com.axther.heros.core.client.power.SpellFx.smooth;
import static com.axther.heros.core.client.power.SpellFx.window;

/**
 * The powers about motion and time: Tempest (where the storm has been), Rewind (causality, from real progress),
 * Stasis (stillness made visible) and Horizon Cleave (one impossible level line).
 */
final class SigTime {
    private SigTime() {}

    private static final int GOLD = 0xFFD66B, STASIS = 0x9C7BFF, CLEAVE = 0xFFF1C9;

    private static Vec3 cam() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    // ================================================================== Tempest

    static Vec3 tempestBase(Cast c, long now, float pt) {
        float k = Mth.clamp((now - c.baseAt + pt) / 5f, 0, 1);
        return c.baseFrom.lerp(c.base, k);
    }

    static void tempestTick(ClientLevel level, Cast c, int a) {
        long now = level.getGameTime();
        Vec3 b = tempestBase(c, now, 1f);
        RandomSource r = level.random;
        if (c.once(0)) play(level, b, SoundEvents.ILLUSIONER_CAST_SPELL, 1.5f, 0.6f);
        if (a >= ServerSpell.TEMPEST_RISE && a < ServerSpell.TEMPEST_END) {
            if (c.once(1)) play(level, b, SoundEvents.LIGHTNING_BOLT_THUNDER, 1.5f, 1.3f);
            // grit and wind heard turning round the base, not jumping with each server step
            if (a % 5 == 0) {
                double ang = a * 0.55;
                Vec3 p = b.add(Math.cos(ang) * 7, 2, Math.sin(ang) * 7);
                play(level, p, a % 10 == 0 ? SoundEvents.BREEZE_IDLE_AIR : SoundEvents.SAND_BREAK, a % 10 == 0 ? 2f : 1.2f, a % 10 == 0 ? 0.6f : 0.7f);
            }
            if (a % 20 == 0) play(level, b, SoundEvents.ELYTRA_FLYING, 2.5f, 0.5f);
            if (a % 3 == 0) SpellFx.shards(level, c, ShardField.Mode.ORBIT, b, 9, 1, 0, b, 70);
            if (a % 8 == 0) shake(b, 0.3f, 10, 40);
            Vec3 heading = c.base.subtract(c.baseFrom).multiply(1, 0, 1);
            heading = heading.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : heading.normalize();
            // gravel skipping off the leading toe
            for (int i = 0; i < count(4); i++) {
                Vec3 p = b.add(heading.scale(4 + r.nextDouble() * 2)).add(SpellFx.rand(r, 2).multiply(1, 0, 1)).add(0, 0.2, 0);
                particle(level, new BlockParticleOption(ParticleTypes.BLOCK, Blocks.GRAVEL.defaultBlockState()), p, heading.scale(0.3).add(0, 0.25, 0));
            }
            // leaves climbing the outer wall
            for (int i = 0; i < count(3); i++) {
                double ang = r.nextDouble() * Math.PI * 2, h = r.nextDouble() * 20;
                Vec3 p = b.add(Math.cos(ang) * (2 + h * 0.4), h, Math.sin(ang) * (2 + h * 0.4));
                particle(level, new BlockParticleOption(ParticleTypes.BLOCK, Blocks.OAK_LEAVES.defaultBlockState()), p,
                        new Vec3(-Math.sin(ang), 0.3, Math.cos(ang)).scale(0.5));
            }
            // water under the lowest turn throws a spray band
            if (level.getFluidState(BlockPos.containing(b.x, b.y - 0.5, b.z)).isSource() || level.getFluidState(BlockPos.containing(b)).isSource()) {
                for (int i = 0; i < count(12); i++) {
                    double ang = r.nextDouble() * Math.PI * 2;
                    particle(level, ParticleTypes.SPLASH, b.add(Math.cos(ang) * 4, 0.1, Math.sin(ang) * 4), new Vec3(-Math.sin(ang), 0.3, Math.cos(ang)).scale(0.4));
                }
            }
            for (int i = 0; i < count(6); i++) {
                double ang = r.nextDouble() * Math.PI * 2, h = r.nextDouble() * 26;
                double rad = 1.5 + h * 0.4;
                particle(level, i % 2 == 0 ? ParticleTypes.CLOUD : ParticleTypes.POOF, b.add(Math.cos(ang) * rad, h, Math.sin(ang) * rad),
                        new Vec3(-Math.sin(ang), 0.15, Math.cos(ang)).scale(0.5));
            }
        }
        if (a >= ServerSpell.TEMPEST_END && c.once(5)) {
            play(level, b, SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), 2.5f, 0.6f);
            shake(b, 0.6f, 20, 60);
        }
    }

    static void tempestFrame(Cast c, float a, float time, long now, float pt) {
        Vec3 b = tempestBase(c, now, pt);
        float rise = smooth(ramp(a, ServerSpell.TEMPEST_RISE - 5, ServerSpell.TEMPEST_RISE + 15));
        float fade = 1 - ramp(a, ServerSpell.TEMPEST_END - 6, ServerSpell.TEMPEST_END + 8);
        PowerPost.add(Kind.SIGIL, b.add(0, 22, 0), 10, window(a, 0, 15, 40, 70), time * 0.3f, 0, 0xDDE8FF, 0);
        PowerPost.add(Kind.TORNADO, b, 4.8f, rise * fade, 34 * Math.max(rise, 0.15f), 2.4f, 0xD8DCE4, 0);
    }

    /**
     * Where the storm has been: a broad ragged ribbon along the path its foot really took (from above it shows the
     * caster's turn), and a tight fast spiral for the lift. At the end the spiral unthreads from the bottom up.
     */
    static void tempestMarks(Cast c, float a, long now, float pt) {
        Vec3 b = tempestBase(c, now, pt);
        List<Vec3> path = c.path;
        float trail = 1 - ramp(a, ServerSpell.TEMPEST_END + 20, ServerSpell.TEMPEST_END + 70);
        for (int i = 1; i < path.size() && trail > 0; i++) {
            Vec3 p0 = path.get(i - 1), p1 = path.get(i);
            Vec3 d = p1.subtract(p0).multiply(1, 0, 1);
            if (d.lengthSqr() < 1e-4) continue;
            Vec3 side = d.normalize().cross(new Vec3(0, 1, 0)).scale(3.2 + Math.sin(i * 1.7) * 0.8);
            float age = (path.size() - i) / (float) path.size();
            int argb = WorldMarks.argb(0.42f * trail * (1 - age * 0.6f), 0x2A2620);
            WorldMarks.quad(false, p0.add(side).add(0, 0.06, 0), p0.subtract(side).add(0, 0.06, 0), p1.subtract(side).add(0, 0.06, 0), p1.add(side).add(0, 0.06, 0), argb);
        }
        float lift = window(a, ServerSpell.TEMPEST_RISE, ServerSpell.TEMPEST_RISE + 15, ServerSpell.TEMPEST_END, ServerSpell.TEMPEST_END + 20);
        if (lift <= 0) return;
        // unthreading: the spiral's bottom goes first
        float gone = ramp(a, ServerSpell.TEMPEST_END, ServerSpell.TEMPEST_END + 20);
        Vec3 prev = null;
        for (int s = 0; s <= 80; s++) {
            double h = s * 0.32;
            if (h / 26 < gone) {
                prev = null;
                continue;
            }
            double ang = s * 0.55 + (now + pt) * 0.7;
            double rad = 1.2 + h * 0.18;
            Vec3 p = b.add(Math.cos(ang) * rad, h, Math.sin(ang) * rad);
            if (prev != null) WorldMarks.line(true, prev, p, 0.07f, WorldMarks.argb(0.45f * lift, 0xF0F4FA));
            prev = p;
        }
    }

    // ================================================================== Rewind

    static void rewindTick(ClientLevel level, Cast c, int a) {
        Vec3 at = c.msg.origin().subtract(0, 1.6, 0);
        if (c.once(0)) {
            play(level, at, PowerSounds.REWIND_HAND.get(), 1.6f, 1f);
            play(level, at, SoundEvents.BELL_RESONATE, 1.2f, 0.8f);
        }
        if (a >= ServerSpell.REWIND_FROM && a <= ServerSpell.REWIND_TO && c.doneAt < 0 && !c.empty) {
            for (int i = 0; i < count(5); i++) {
                Vec3 p = at.add(SpellFx.rand(level.random, 12).multiply(1, 0.3, 1)).add(0, 2, 0);
                particle(level, ParticleTypes.END_ROD, p, at.add(0, 1, 0).subtract(p).scale(0.05));
            }
        }
        // one forward tick, when the work has really ended (or, with nothing to undo, when the clock closes)
        if ((c.doneAt >= 0 || (c.empty && a >= ServerSpell.REWIND_TO)) && c.once(1)) {
            play(level, at, PowerSounds.REWIND_TICK.get(), 1.6f, 1f);
        }
    }

    static void rewindFrame(Cast c, float a, float time, float pt) {
        Vec3 at = casterFeet(c, pt);
        float end = c.doneAt >= 0 ? ramp(Minecraft.getInstance().level.getGameTime() - c.doneAt + pt, 0, 14) : 0;
        float in = ramp(a, 0, 14) * (1 - end) * (c.empty ? 1 - ramp(a, ServerSpell.REWIND_TO - 10, ServerSpell.REWIND_TO + 6) : 1);
        PowerPost.add(Kind.SIGIL, at.add(0, 0.06, 0), 14, in * 1.2f, -time * 0.6f, 1, GOLD, 0);
        PowerPost.domain(4, in * 0.7f * SpellFx.near(at, 40));
    }

    private static Vec3 casterFeet(Cast c, float pt) {
        Minecraft mc = Minecraft.getInstance();
        Entity caster = mc.level == null ? null : mc.level.getEntity(c.msg.caster());
        return caster != null ? caster.getPosition(pt) : c.msg.origin().subtract(0, 1.6, 0);
    }

    /**
     * A clock at the caster whose hand sweeps backward while the real work runs, its ring filling with the real share
     * done; distant damage answers with pinpricks (drawn by {@link Returns}); with nothing to undo the clock opens empty
     * and closes. It closes on the server's word that the last block has landed, never on a fixed tick.
     */
    static void rewindMarks(ClientLevel level, Cast c, float a, float pt) {
        Vec3 at = casterFeet(c, pt).add(0, 0.1, 0);
        float end = c.doneAt >= 0 ? ramp(level.getGameTime() - c.doneAt + pt, 0, 14) : 0;
        float in = ramp(a, 0, 10) * (1 - end) * (c.empty ? 1 - ramp(a, ServerSpell.REWIND_TO - 10, ServerSpell.REWIND_TO + 6) : 1);
        if (in <= 0) return;
        float r = 3.2f;
        WorldMarks.groundRing(true, at, r * 0.92f, r, WorldMarks.argb(0.8f * in, GOLD), WorldMarks.argb(0.4f * in, GOLD));
        for (int k = 0; k < 12; k++) {
            double ang = k * Math.PI / 6;
            Vec3 d = new Vec3(Math.cos(ang), 0, Math.sin(ang));
            WorldMarks.line(true, at.add(d.scale(r * 0.78)), at.add(d.scale(r * 0.88)), 0.07f, WorldMarks.argb(0.7f * in, GOLD));
        }
        // the real share done, filling the rim the way the hand turns
        float share = c.total > 0 ? Mth.clamp(c.done / c.total, 0, 1) : (c.doneAt >= 0 ? 1 : 0);
        if (share > 0) WorldMarks.ring(true, at.add(0, 0.02, 0), new Vec3(0, 0, -1), new Vec3(-1, 0, 0), r, r * 1.08f, 0, -Math.PI * 2 * share,
                WorldMarks.argb(0.9f * in, 0xFFF4D0), WorldMarks.argb(0.6f * in, GOLD));
        if (share > 0) WorldMarks.ring(true, at.add(0, 0.02, 0), new Vec3(0, 0, -1), new Vec3(-1, 0, 0), r, r * 1.08f, -Math.PI * 2 * share, 0,
                WorldMarks.argb(0.9f * in, 0xFFF4D0), WorldMarks.argb(0.6f * in, GOLD));
        // the hand turns counter to the clock while work remains
        boolean working = a >= ServerSpell.REWIND_FROM && c.doneAt < 0 && !c.empty;
        double hand = -Math.PI / 2 - (working ? (a - ServerSpell.REWIND_FROM) * 0.25 : 0);
        Vec3 dir = new Vec3(Math.cos(hand), 0, Math.sin(hand));
        WorldMarks.glow(at.add(0, 0.05, 0), at.add(dir.scale(r * 0.8)).add(0, 0.05, 0), 0.1f, 0xFFF4D0, in);
    }

    // ================================================================== Stasis

    static void notchHit(ClientLevel level, Vec3 at) {
        play(level, at, SoundEvents.AMETHYST_BLOCK_HIT, 1f, 0.45f);
        particle(level, ParticleTypes.ENCHANTED_HIT, at, Vec3.ZERO);
    }

    static void stasisTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        if (c.once(0)) play(level, t, PowerSounds.STASIS_ESCAPEMENT.get(), 2f, 1f);
        if (a >= ServerSpell.STASIS_FROM && a < ServerSpell.STASIS_TO && a % 40 == 0) play(level, t, SoundEvents.BEACON_AMBIENT, 0.6f, 0.5f);
        if (a >= ServerSpell.STASIS_TO && c.once(1)) {
            play(level, t, PowerSounds.STASIS_RESTART.get(), 2f, 1f);
            shake(t, 0.3f, 8, 30);
        }
    }

    static void stasisFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        float grow = 1 - (float) Math.pow(1 - ramp(a, 0, ServerSpell.STASIS_FROM), 3);
        float end = ramp(a, ServerSpell.STASIS_TO, ServerSpell.STASIS_TO + 8);
        float radius = (float) ServerSpell.STASIS_RADIUS * grow * (1 - end);
        PowerPost.add(Kind.BUBBLE, t.add(0, 1, 0), radius, 0.6f * (1 - end), 0, 0, STASIS, 0);
    }

    /**
     * A faceted boundary running out to the real 20 blocks; flecks hanging still inside; stopped projectiles with thin
     * echoes behind them; restrained notches where blows landed. At release the notches go dark together and the pane
     * comes apart in triangles.
     */
    static void stasisMarks(ClientLevel level, Cast c, float a, float pt) {
        Vec3 center = c.target().add(0, 1, 0);
        float grow = 1 - (float) Math.pow(1 - ramp(a, 0, ServerSpell.STASIS_FROM), 3);
        float r = (float) ServerSpell.STASIS_RADIUS * grow;
        float release = ramp(a, ServerSpell.STASIS_TO, ServerSpell.STASIS_TO + 14);
        float on = ramp(a, 0, 4) * (1 - release);
        int lat = 6, lon = 12;
        RandomSource rs = RandomSource.create(c.msg.seed());
        for (int i = 0; i < lat; i++) {
            for (int j = 0; j < lon; j++) {
                Vec3 p00 = sphere(center, r, i, j, lat, lon), p01 = sphere(center, r, i, j + 1, lat, lon);
                Vec3 p10 = sphere(center, r, i + 1, j, lat, lon), p11 = sphere(center, r, i + 1, j + 1, lat, lon);
                if (release > 0) {
                    // the pane unlocks: each triangle drifts out from the middle and fades
                    Vec3 out = p00.add(p11).scale(0.5).subtract(center).normalize().scale(release * (3 + rs.nextDouble() * 4));
                    float k = 1 - release;
                    WorldMarks.tri(false, p00.add(out), p01.add(out), p11.add(out), WorldMarks.argb(0.18f * k, 0xD8C8FF));
                    WorldMarks.line(true, p00.add(out), p11.add(out), 0.04f, WorldMarks.argb(0.6f * k, STASIS));
                    continue;
                }
                if (on <= 0) continue;
                WorldMarks.line(true, p00, p01, 0.05f, WorldMarks.argb(0.4f * on, STASIS));
                WorldMarks.line(true, p00, p10, 0.05f, WorldMarks.argb(0.4f * on, STASIS));
                WorldMarks.line(true, p00, p11, 0.03f, WorldMarks.argb(0.25f * on, 0xC8B8FF));
            }
        }
        if (on <= 0) return;
        // flecks hanging still
        for (int i = 0; i < 70; i++) {
            Vec3 p = center.add(new Vec3(rs.nextDouble() - 0.5, rs.nextDouble() - 0.5, rs.nextDouble() - 0.5).scale(r * 1.4));
            if (p.distanceTo(center) > r) continue;
            WorldMarks.line(true, p, p.add(0, 0.06, 0), 0.06f, WorldMarks.argb(0.7f * on, 0xEDE6FF));
        }
        // the held: projectiles get echoes trailing back along their line
        for (int id : c.marked) {
            Entity e = level.getEntity(id);
            if (!(e instanceof Projectile)) continue;
            Vec3 dir = e.getViewVector(pt).scale(-1);
            for (int k = 1; k <= 3; k++) {
                Vec3 p = e.getPosition(pt).add(dir.scale(k * 0.45));
                WorldMarks.line(true, p, p.add(dir.scale(0.3)), 0.03f, WorldMarks.argb(0.5f * on / k, 0xFFFFFF));
            }
        }
        // notches where blows landed, dark at release together
        for (Vec3 n : c.notches) {
            Vec3[] uv = WorldMarks.basis(cam().subtract(n).normalize());
            Vec3 a1 = uv[0].add(uv[1]).scale(0.12), a2 = uv[0].subtract(uv[1]).scale(0.12);
            WorldMarks.line(true, n.subtract(a1), n.add(a1), 0.05f, WorldMarks.argb(0.9f * on, 0xE0D0FF));
            WorldMarks.line(true, n.subtract(a2), n.add(a2), 0.05f, WorldMarks.argb(0.9f * on, 0xE0D0FF));
        }
    }

    private static Vec3 sphere(Vec3 c, float r, int i, int j, int lat, int lon) {
        double th = Math.PI * i / lat, ph = Math.PI * 2 * j / lon + (i % 2) * Math.PI / lon;
        return c.add(Math.sin(th) * Math.cos(ph) * r, Math.cos(th) * r, Math.sin(th) * Math.sin(ph) * r);
    }

    // ================================================================== Horizon Cleave

    static void cleaveTick(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        if (c.once(0)) play(level, t, SoundEvents.ILLUSIONER_CAST_SPELL, 1.2f, 1.4f);
        if (a >= ServerSpell.CLEAVE_FROM && c.once(1)) {
            play(level, t, PowerSounds.CLEAVE_WIRE.get(), 3f, 1f);
            play(level, t, SoundEvents.PLAYER_ATTACK_SWEEP, 1.5f, 1.6f);
            SpellFx.impactFrame(t, 0.6f, 0xFFE9A0, 2);
        }
        // grass below the plane stirs as the front passes over it, nothing more
        if (a >= ServerSpell.CLEAVE_FROM && a <= ServerSpell.CLEAVE_TO) {
            float radius = (a - ServerSpell.CLEAVE_FROM) * (float) ServerSpell.CLEAVE_SPEED;
            RandomSource r = level.random;
            for (int i = 0; i < count(10); i++) {
                double ang = r.nextDouble() * Math.PI * 2;
                Vec3 g = SpellFx.groundUnder(t.add(Math.cos(ang) * radius, 0, Math.sin(ang) * radius));
                particle(level, ParticleTypes.WHITE_ASH, g.add(0, 0.2, 0), new Vec3(Math.cos(ang), 0.05, Math.sin(ang)).scale(0.08));
            }
        }
    }

    static void cleaveFrame(Cast c, float a, float time) {
        Vec3 t = c.target();
        if (a >= ServerSpell.CLEAVE_FROM) {
            float radius = (a - ServerSpell.CLEAVE_FROM) * (float) ServerSpell.CLEAVE_SPEED;
            float amt = 1 - ramp(a, ServerSpell.CLEAVE_TO, ServerSpell.CLEAVE_TO + 12);
            PowerPost.add(Kind.BLADE, t, Math.max(radius, 0.5f), amt * 0.9f, 0.1f, 0, CLEAVE, 0);
        }
    }

    /**
     * The hand flattens: an edge-on glint at chest height; then a thin wafer running out level, a light ribbon from
     * above and a razor from below; bright cross-sections where the plane passes through solid blocks, left behind as a
     * line of same-height cuts across every post it went through.
     */
    @SuppressWarnings("unchecked")
    static void cleaveMarks(ClientLevel level, Cast c, float a) {
        Vec3 t = c.target();
        ImpactShapes.Wafer w = ImpactShapes.Wafer.cleave(t);
        float glint = window(a, 4, 10, ServerSpell.CLEAVE_FROM, ServerSpell.CLEAVE_FROM + 2);
        if (glint > 0) {
            Vec3 aim = c.msg.aim().multiply(1, 0, 1);
            aim = aim.lengthSqr() < 1e-4 ? new Vec3(0, 0, 1) : aim.normalize();
            Vec3 side = aim.cross(new Vec3(0, 1, 0)).normalize();
            Vec3 p = t.add(aim.scale(0.8));
            WorldMarks.glow(p.subtract(side.scale(1.2 * glint)), p.add(side.scale(1.2 * glint)), 0.05f, 0xFFFFFF, glint);
        }
        if (a < ServerSpell.CLEAVE_FROM) return;
        float front = (a - ServerSpell.CLEAVE_FROM) * (float) ServerSpell.CLEAVE_SPEED;
        float fade = 1 - ramp(a, ServerSpell.CLEAVE_TO, ServerSpell.CLEAVE_TO + 8);
        Vec3 plane = new Vec3(t.x, w.height(), t.z);
        if (fade > 0) {
            float band = Math.max(0.4f, front * 0.08f);
            WorldMarks.groundRing(true, plane, Math.max(0, front - band), front, WorldMarks.argb(0, CLEAVE), WorldMarks.argb(0.55f * fade, CLEAVE));
            WorldMarks.groundRing(true, plane.add(0, 0.01, 0), front * 0.995f, front, WorldMarks.argb(0.95f * fade, 0xFFFFFF), WorldMarks.argb(0.95f * fade, 0xFFFFFF));
        }
        // the cuts: where the front met solid blocks at the plane's height, a bright cross-section left behind
        List<Vec3> cuts;
        if (c.shape instanceof List<?> l) cuts = (List<Vec3>) l;
        else {
            cuts = new java.util.ArrayList<>();
            c.shape = cuts;
        }
        int y = Mth.floor(w.height());
        // sampled a little ahead of the front (the server cuts as its front arrives), lit as the front reaches them
        double ahead = front + 4.5;
        if (a <= ServerSpell.CLEAVE_TO + 1 && cuts.size() < 600) {
            int steps = Mth.clamp((int) (ahead * 2.2f), 12, 420);
            for (int s = 0; s < steps; s++) {
                double ang = s * Math.PI * 2 / steps;
                BlockPos b = BlockPos.containing(t.x + Math.cos(ang) * ahead, y, t.z + Math.sin(ang) * ahead);
                if (ahead < 2.2 || level.getBlockState(b).isAir() || !c.seen.add(b.asLong())) continue;
                cuts.add(Vec3.atCenterOf(b).add(0, w.height() - y - 0.5, 0));
            }
        }
        float stay = 1 - ramp(a, ServerSpell.CLEAVE_TO + 40, ServerSpell.CLEAVE_TO + 110);
        if (stay <= 0) return;
        for (Vec3 p : cuts) {
            if (Math.hypot(p.x - t.x, p.z - t.z) > front + 0.5) continue;
            Vec3 out = new Vec3(p.x - t.x, 0, p.z - t.z).normalize();
            Vec3 side = out.cross(new Vec3(0, 1, 0)).scale(0.55);
            WorldMarks.line(true, p.subtract(side), p.add(side), 0.06f, WorldMarks.argb(0.85f * stay, 0xFFF8E0));
            WorldMarks.line(true, p.subtract(out.scale(0.5)), p.add(out.scale(0.5)), 0.04f, WorldMarks.argb(0.5f * stay, CLEAVE));
        }
    }
}
