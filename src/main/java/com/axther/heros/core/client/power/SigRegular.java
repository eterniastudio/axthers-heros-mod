package com.axther.heros.core.client.power;

import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.power.SpellFx.Cast;
import com.axther.heros.core.power.ImpactShapes;
import com.axther.heros.core.power.PowerSounds;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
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
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static com.axther.heros.core.client.power.SpellFx.count;
import static com.axther.heros.core.client.power.SpellFx.dust;
import static com.axther.heros.core.client.power.SpellFx.particle;
import static com.axther.heros.core.client.power.SpellFx.play;
import static com.axther.heros.core.client.power.SpellFx.ramp;
import static com.axther.heros.core.client.power.SpellFx.shake;
import static com.axther.heros.core.client.power.SpellFx.window;

/**
 * The three powers used most, made to feel expensive without the weight of an ultimate: Telekinesis (tension, not
 * fire), Ember (a bolt that blossoms against what it meets) and Frost (ice that grows over what the cone really
 * covers).
 */
final class SigRegular {
    private SigRegular() {}

    private static final int TK = Power.TELEKINESIS.color, FROST = 0xCFF4FF, EMBER_CORE = 0xFFE6A0;

    // ================================================================== Telekinesis: tension

    /** When each caster's grip took hold (game time), for the brackets pinching shut. */
    private static final Map<Integer, Long> GRIP_AT = new HashMap<>();
    /** A thrown body's contours: where its box was, when. */
    private record Contour(AABB box, long at) {}
    private static final Map<Integer, List<Contour>> TRAILS = new HashMap<>();
    private static final Map<Integer, Integer> FLYING = new HashMap<>();
    /** Short-lived marks outside any spell: a snapped line, a contact fan, a wake. */
    private record Snap(Vec3 a, Vec3 b, long at) {}
    private record Fan(Vec3 at, Vec3 normal, Vec3 along, byte kind, long when, float size) {}
    private static final List<Snap> SNAPS = new ArrayList<>();
    private static final List<Fan> FANS = new ArrayList<>();

    static boolean hasMarks() {
        return !GRIP_AT.isEmpty() || !TRAILS.isEmpty() || !SNAPS.isEmpty() || !FANS.isEmpty();
    }

    static void gripTaken(ClientLevel level, int caster, int target) {
        GRIP_AT.put(caster, level.getGameTime());
        Entity t = level.getEntity(target);
        if (t == null) return;
        // a string taking load: a taut creak, a low hum under it
        play(level, t.position(), PowerSounds.TK_TENSION.get(), 1f, 1f);
        play(level, t.position(), SoundEvents.CROSSBOW_LOADING_END.value(), 0.8f, 0.55f);
    }

    static void gripReleased(ClientLevel level, int caster, int held, boolean thrown) {
        GRIP_AT.remove(caster);
        Entity c = level.getEntity(caster), t = level.getEntity(held);
        if (c == null || t == null) return;
        Vec3 hand = hand(c, 1f), mid = t.position().add(0, t.getBbHeight() * 0.5, 0);
        // the tension lines snap straight, then go
        if (SNAPS.size() < 16) SNAPS.add(new Snap(hand, mid, level.getGameTime()));
        play(level, mid, PowerSounds.TK_SNAP.get(), 1.1f, thrown ? 1f : 0.85f);
        if (thrown) {
            FLYING.put(held, 30);
            TRAILS.put(held, new ArrayList<>());
        }
    }

    private static Vec3 hand(Entity caster, float pt) {
        Vec3 eye = caster.getEyePosition(pt);
        Vec3 look = caster.getViewVector(pt);
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        return eye.add(look.scale(0.55)).add(right.scale(0.3)).add(0, -0.35, 0);
    }

    static void tickGrips(ClientLevel level) {
        Minecraft mc = Minecraft.getInstance();
        long now = level.getGameTime();
        SpellFx.grips().entrySet().removeIf(e -> {
            Entity caster = level.getEntity(e.getKey()), held = level.getEntity(e.getValue());
            if (caster == null || held == null || !held.isAlive()) {
                GRIP_AT.remove(e.getKey());
                return true;
            }
            if (mc.player != null && caster == mc.player && now % 18 == 0) play(level, held.position(), PowerSounds.TK_TENSION.get(), 0.3f, 1.2f);
            return false;
        });
        FLYING.entrySet().removeIf(e -> {
            Entity t = level.getEntity(e.getKey());
            if (t == null || e.getValue() <= 0) {
                TRAILS.remove(e.getKey());
                return true;
            }
            e.setValue(e.getValue() - 1);
            if (e.getValue() % 2 == 0) {
                List<Contour> list = TRAILS.computeIfAbsent(e.getKey(), k -> new ArrayList<>());
                list.add(new Contour(t.getBoundingBox(), now));
                if (list.size() > 6) list.removeFirst();
            }
            return false;
        });
        SNAPS.removeIf(s -> now - s.at() > 4);
        FANS.removeIf(f -> now - f.when() > 40);
    }

    /** A soft pulse round the held thing for the shader (the shape itself is the brackets). */
    static void gripFrame(ClientLevel level, long now, float pt) {
        for (Map.Entry<Integer, Integer> e : SpellFx.grips().entrySet()) {
            Entity held = level.getEntity(e.getValue());
            if (held == null) continue;
            Vec3 mid = held.getPosition(pt).add(0, held.getBbHeight() * 0.5, 0);
            PowerPost.add(PowerPost.Kind.SHELL, mid, held.getBbWidth() * 0.8f + held.getBbHeight() * 0.35f + 0.4f, 0.25f, 0.2f, 0, TK, 0);
        }
    }

    /** Brackets pinching shut on what is held, two broken tension lines bending with its lag, a thrown body's contours. */
    static void gripMarks(ClientLevel level, long now, float pt) {
        Minecraft mc = Minecraft.getInstance();
        boolean firstPerson = mc.options.getCameraType().isFirstPerson();
        for (Map.Entry<Integer, Integer> e : SpellFx.grips().entrySet()) {
            Entity caster = level.getEntity(e.getKey()), held = level.getEntity(e.getValue());
            if (caster == null || held == null) continue;
            AABB box = held.getBoundingBox().move(held.getPosition(pt).subtract(held.position()));
            float pinch = 1 - ramp(now - GRIP_AT.getOrDefault(e.getKey(), now) + pt, 0, 6);
            brackets(box, 0.15f + 0.7f * pinch, WorldMarks.argb(0.9f, TK));
            // the lines from the hand: bent back by how the held thing lags, broken into dashes
            Vec3 hand = hand(caster, pt);
            if (firstPerson && caster == mc.player) hand = hand.add(caster.getViewVector(pt).scale(0.6)).add(0, -0.25, 0);
            Vec3 mid = box.getCenter();
            Vec3 lag = held.getDeltaMovement().scale(-6);
            for (int side = -1; side <= 1; side += 2) {
                Vec3 off = mid.subtract(hand).cross(new Vec3(0, 1, 0));
                off = off.lengthSqr() < 1e-4 ? Vec3.ZERO : off.normalize().scale(0.12 * side);
                dashes(hand.add(off), hand.add(mid).scale(0.5).add(lag).add(off.scale(2)), mid.add(off), 0.03f, WorldMarks.argb(0.85f, TK));
            }
        }
        for (Snap s : SNAPS) {
            float k = 1 - (now - s.at() + pt) / 4f;
            if (k > 0) WorldMarks.glow(s.a(), s.b(), 0.025f, 0xFFFFFF, k);
        }
        for (Map.Entry<Integer, List<Contour>> e : TRAILS.entrySet()) {
            List<Contour> list = e.getValue();
            for (int i = 0; i < list.size(); i++) {
                Contour c = list.get(i);
                float age = now - c.at() + pt;
                float k = (1 - age / 14f) * (0.3f + 0.7f * i / list.size());
                if (k > 0) outline(c.box().deflate(0.1 * (list.size() - i) / list.size()), 0.03f, WorldMarks.argb(0.6f * k, TK));
            }
        }
        for (Fan f : FANS) fanMark(f, now, pt);
    }

    private static void brackets(AABB b, float out, int argb) {
        double[] xs = {b.minX - out, b.maxX + out}, zs = {b.minZ - out, b.maxZ + out};
        double y0 = b.minY + b.getYsize() * 0.25, y1 = b.maxY - b.getYsize() * 0.25;
        for (int i = 0; i < 4; i++) {
            double x = xs[i & 1], z = zs[i >> 1];
            double dx = (i & 1) == 0 ? 0.35 : -0.35, dz = (i >> 1) == 0 ? 0.35 : -0.35;
            for (double y : new double[]{y0, y1}) {
                Vec3 p = new Vec3(x, y, z);
                WorldMarks.line(true, p, p.add(dx, 0, 0), 0.05f, argb);
                WorldMarks.line(true, p, p.add(0, 0, dz), 0.05f, argb);
                WorldMarks.line(true, p, p.add(0, y == y0 ? 0.3 : -0.3, 0), 0.05f, argb);
            }
        }
    }

    private static void dashes(Vec3 a, Vec3 ctrl, Vec3 b, float w, int argb) {
        int n = 14;
        for (int i = 0; i < n; i += 2) {
            Vec3 p0 = bezier(a, ctrl, b, i / (float) n), p1 = bezier(a, ctrl, b, (i + 1) / (float) n);
            WorldMarks.line(true, p0, p1, w, argb);
        }
    }

    private static Vec3 bezier(Vec3 a, Vec3 c, Vec3 b, float t) {
        float u = 1 - t;
        return a.scale(u * u).add(c.scale(2 * u * t)).add(b.scale(t * t));
    }

    private static void outline(AABB b, float w, int argb) {
        Vec3[] c = new Vec3[8];
        for (int i = 0; i < 8; i++) c[i] = new Vec3((i & 1) == 0 ? b.minX : b.maxX, (i & 2) == 0 ? b.minY : b.maxY, (i & 4) == 0 ? b.minZ : b.maxZ);
        int[][] edges = {{0, 1}, {2, 3}, {4, 5}, {6, 7}, {0, 2}, {1, 3}, {4, 6}, {5, 7}, {0, 4}, {1, 5}, {2, 6}, {3, 7}};
        for (int[] e : edges) WorldMarks.line(true, c[e[0]], c[e[1]], w, argb);
    }

    /**
     * A thrown body struck: dust pressed flat into a fan against the face it met (on a wall the fan lies on the wall),
     * along the way it was going; a body sheds a few sideways streaks; water takes a short pressure wake. Then the dry
     * snap and the sound of what was hit. No fire, no flash, no crater.
     */
    static void thrownImpact(ClientLevel level, PowerPayloads.Strike s) {
        RandomSource r = level.random;
        Vec3 n = s.normal().lengthSqr() < 1e-6 ? new Vec3(0, 1, 0) : s.normal().normalize();
        Vec3 along = s.incoming().subtract(n.scale(s.incoming().dot(n)));
        if (along.lengthSqr() < 1e-4) along = WorldMarks.basis(n)[0];
        along = along.normalize();
        Vec3 across = n.cross(along).normalize();
        float speed = Math.max(0.5f, s.value());
        if (FANS.size() < 12) FANS.add(new Fan(s.at(), n, along, s.kind(), level.getGameTime(), 1.2f + speed * 0.6f));
        BlockState material = s.material() >= 0 ? Block.stateById(s.material()) : null;
        switch (s.kind()) {
            case PowerPayloads.Strike.WATER -> {
                play(level, s.at(), SoundEvents.PLAYER_SPLASH_HIGH_SPEED, 1f, 0.9f);
                for (int i = 0; i < count(30); i++) {
                    Vec3 d = along.scale(0.4 + r.nextDouble() * 0.6).add(across.scale((r.nextDouble() - 0.5) * 0.8));
                    particle(level, i % 2 == 0 ? ParticleTypes.SPLASH : ParticleTypes.BUBBLE, s.at().add(d.scale(0.5)), d.scale(0.3).add(0, 0.15, 0));
                }
            }
            case PowerPayloads.Strike.BODY -> {
                for (int i = 0; i < count(10); i++) {
                    Vec3 d = across.scale(r.nextBoolean() ? 1 : -1).scale(0.4 + r.nextDouble() * 0.4);
                    particle(level, ParticleTypes.CRIT, s.at().add(d.scale(0.3)), d);
                }
                play(level, s.at(), SoundEvents.PLAYER_ATTACK_KNOCKBACK, 1.2f, 0.7f);
            }
            default -> {
                // the dust, flattened against the face and pushed along it
                for (int i = 0; i < count(26 + speed * 6); i++) {
                    double a = (r.nextDouble() - 0.5) * 1.6;
                    Vec3 d = along.scale(Math.cos(a)).add(across.scale(Math.sin(a))).scale(0.25 + r.nextDouble() * 0.45 * speed);
                    Vec3 p = s.at().add(n.scale(0.1));
                    if (material != null && i % 3 == 0) particle(level, new BlockParticleOption(ParticleTypes.BLOCK, material), p, d);
                    else particle(level, ParticleTypes.POOF, p, d.scale(0.6));
                }
                if (material != null) {
                    var sound = material.getSoundType();
                    play(level, s.at(), sound.getBreakSound(), 1.1f, sound.getPitch() * 0.7f);
                    play(level, s.at(), sound.getHitSound(), 1.2f, sound.getPitch() * 0.6f);
                }
            }
        }
        play(level, s.at(), PowerSounds.TK_SNAP.get(), 0.8f, 0.7f);
        shake(s.at(), 0.18f + speed * 0.04f, 6, 16);
    }

    private static void fanMark(Fan f, long now, float pt) {
        float age = now - f.when() + pt;
        float k = 1 - ramp(age, 4, 40);
        if (k <= 0) return;
        Vec3 n = f.normal(), along = f.along(), across = n.cross(along).normalize();
        Vec3 o = f.at().add(n.scale(0.03));
        float grow = 0.4f + 0.6f * ramp(age, 0, 4);
        int argb = WorldMarks.argb(0.45f * k, f.kind() == PowerPayloads.Strike.WATER ? 0xD8F0FF : 0xC8BCA8);
        // a flat fan on the face, spread along the way the body was going
        int seg = 9;
        for (int i = 0; i < seg; i++) {
            double a0 = -0.8 + 1.6 * i / seg, a1 = -0.8 + 1.6 * (i + 1) / seg;
            Vec3 d0 = along.scale(Math.cos(a0)).add(across.scale(Math.sin(a0))), d1 = along.scale(Math.cos(a1)).add(across.scale(Math.sin(a1)));
            WorldMarks.quad(false, o, o, o.add(d1.scale(f.size() * grow)), o.add(d0.scale(f.size() * grow)), argb, WorldMarks.argb(0, 0xC8BCA8));
        }
    }

    // ---- the shove: nothing to grip, a palm of force

    static void shoveTick(ClientLevel level, Cast c, int a) {
        if (c.once(0)) {
            play(level, c.msg.origin(), SoundEvents.BREEZE_WIND_CHARGE_BURST.value(), 0.9f, 0.7f);
            for (int i = 0; i < count(18); i++) {
                Vec3 v = c.msg.aim().scale(0.5 + c.random.nextDouble() * 0.7).add(SpellFx.rand(c.random, 0.2));
                particle(level, ParticleTypes.POOF, c.msg.origin().add(c.msg.aim().scale(1.2)), v);
            }
        }
    }

    static void shoveFrame(Cast c, float a) {
    }

    /** A palm-shaped ripple pushing out down the aim: an open hand, not the brackets of a grip. */
    static void shoveMarks(Cast c, float a) {
        float k = ramp(a, 0, 9);
        if (k >= 1) return;
        Vec3 aim = c.msg.aim().normalize();
        Vec3[] uv = WorldMarks.basis(aim);
        Vec3 at = c.msg.origin().add(aim.scale(1.5 + 8 * k));
        float r = 0.6f + 2.2f * k;
        int argb = WorldMarks.argb(0.55f * (1 - k), TK);
        // the palm
        WorldMarks.ring(true, at, uv[0], uv[1], r * 0.82f, r, -Math.PI * 0.85, Math.PI * 0.15, argb, argb);
        // four fingers and a thumb
        for (int f = 0; f < 5; f++) {
            double ang = (f == 4 ? 0.55 : -1.85 + f * 0.42) * Math.PI / 2;
            Vec3 dir = uv[0].scale(Math.cos(ang)).add(uv[1].scale(Math.sin(ang)));
            WorldMarks.line(true, at.add(dir.scale(r)), at.add(dir.scale(r * (f == 4 ? 1.35 : 1.6))), 0.08f * (1 + k), argb);
        }
    }

    // ================================================================== Ember: the blossom

    static Vec3 emberHead(Cast c, float a) {
        if (c.impact != null) return c.impact;
        return c.msg.origin().add(c.msg.aim().scale(0.6 + ServerSpell.EMBER_SPEED * Math.max(a, 0)));
    }

    static void emberTick(ClientLevel level, Cast c, int a) {
        RandomSource r = level.random;
        if (c.strike == null) {
            Vec3 head = emberHead(c, a);
            if (c.once(0)) play(level, c.msg.origin(), SoundEvents.BLAZE_SHOOT, 0.8f, 1.15f);
            // the tail sheds split cinders, in pairs either side
            Vec3 side = c.msg.aim().cross(new Vec3(0, 1, 0));
            side = side.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : side.normalize();
            for (int i = 0; i < count(4); i++) {
                Vec3 v = side.scale((i % 2 == 0 ? 1 : -1) * (0.05 + r.nextDouble() * 0.06)).add(0, 0.02, 0).subtract(c.msg.aim().scale(0.1));
                particle(level, i % 2 == 0 ? ParticleTypes.SMALL_FLAME : dust(0xFF8A30, 0.7f), head.subtract(c.msg.aim().scale(0.4 + r.nextDouble())), v);
            }
            particle(level, ParticleTypes.FLAME, head, Vec3.ZERO);
            return;
        }
        if (!c.once(1)) {
            emberAfter(level, c);
            return;
        }
        PowerPayloads.Strike s = c.strike;
        Vec3 at = s.at();
        float scale = s.value();
        switch (s.kind()) {
            case PowerPayloads.Strike.WATER -> {
                // steam, not fire: a hiss and a fan of vapour off the water
                play(level, at, SoundEvents.FIRE_EXTINGUISH, 1.2f, 0.8f);
                for (int i = 0; i < count(40); i++) {
                    Vec3 d = new Vec3(r.nextDouble() - 0.5, 0.4 + r.nextDouble() * 0.6, r.nextDouble() - 0.5).scale(0.25);
                    particle(level, i % 2 == 0 ? ParticleTypes.CLOUD : ParticleTypes.POOF, at.add(0, 0.2, 0), d);
                }
            }
            default -> {
                play(level, at, SoundEvents.FIRECHARGE_USE, 0.9f, 1.05f);
                play(level, at, SoundEvents.FIRE_AMBIENT, 1.2f, 1.3f);
                FlightLights.flash(at.add(s.normal().scale(0.4)), 0xFF8A30, 1.6f + scale * 0.4f, 1.5f, 6f + 2f * scale, 8);
                shake(at, 0.15f + 0.1f * scale, 6, 14);
                // only a charged bolt earns a beat of ink
                if (scale > 1.6f) SpellFx.impactFrame(at, 0.35f + 0.15f * scale, 0xFF7A2E, 2);
                if (s.kind() == PowerPayloads.Strike.WALL) {
                    for (int i = 0; i < count(24); i++) {
                        Vec3 p = at.add(s.normal().scale(0.2)).add(SpellFx.rand(r, 0.8).multiply(1, 0.3, 1));
                        particle(level, ParticleTypes.FLAME, p, new Vec3(0, 0.12 + r.nextDouble() * 0.1, 0).add(s.normal().scale(0.02)));
                    }
                }
            }
        }
    }

    /** Black flakes drifting after a charged bloom. */
    private static void emberAfter(ClientLevel level, Cast c) {
        if (c.strike == null || c.strike.value() < 1.4f || c.strike.kind() == PowerPayloads.Strike.WATER) return;
        long since = level.getGameTime() - c.impactAt;
        if (since > 40) return;
        for (int i = 0; i < count(2); i++) {
            Vec3 p = c.strike.at().add(SpellFx.rand(level.random, 2.5)).add(0, 1.5, 0);
            particle(level, ParticleTypes.ASH, p, new Vec3(0, -0.02, 0));
            particle(level, ParticleTypes.LARGE_SMOKE, p, new Vec3(0, 0.02, 0));
        }
    }

    static void emberFrame(Cast c, float a) {
        if (c.strike == null) {
            Vec3 head = emberHead(c, a);
            PowerPost.add(PowerPost.Kind.SUN, head, 0.6f, 1f, 3f, 1.2f, Power.EMBER.color, 1.2f);
            PowerPost.light(head, Power.EMBER.color, 1.0f, 9f);
        } else {
            float since = Minecraft.getInstance().level.getGameTime() - c.impactAt + (a - (int) a);
            float k = 1 - ramp(since, 0, 8);
            if (k > 0 && c.strike.kind() != PowerPayloads.Strike.WATER) PowerPost.light(c.strike.at().add(c.strike.normal().scale(0.6)), 0xFF8A30, 1.5f * k, 10f);
        }
    }

    /**
     * The bolt's seed and tail; then the blossom opened against the face it met: a small core, three to five petals
     * peeling away from the surface round a dark centre, a fan of scorch ahead on a floor. A charged bolt (Cinder Bloom)
     * opens two staggered ranks inside the same front.
     */
    static void emberMarks(ClientLevel level, Cast c, float a) {
        if (c.strike == null) {
            Vec3 head = emberHead(c, a);
            Vec3 aim = c.msg.aim().normalize();
            WorldMarks.glow(head.subtract(aim.scale(1.6)), head, 0.12f, Power.EMBER.color, 0.8f);
            WorldMarks.glow(head.subtract(aim.scale(0.12)), head.add(aim.scale(0.12)), 0.22f, EMBER_CORE, 1f);
            return;
        }
        PowerPayloads.Strike s = c.strike;
        float since = level.getGameTime() - c.impactAt + (a - (int) a);
        if (s.kind() == PowerPayloads.Strike.WATER) return;
        Vec3 n = s.normal().normalize();
        Vec3[] uv = WorldMarks.basis(n);
        Vec3 o = s.at().add(n.scale(0.05));
        float scale = Math.max(1f, s.value());
        int petals = 3 + Math.floorMod(c.msg.seed(), 3);
        int ranks = scale > 1.4f ? 2 : 1;
        for (int rank = 0; rank < ranks; rank++) {
            float t = ramp(since, rank * 4, rank * 4 + 9);
            float fade = 1 - ramp(since, rank * 4 + 8, rank * 4 + 18);
            if (t <= 0 || fade <= 0) continue;
            float len = (1.1f + 0.5f * rank) * (float) Math.sqrt(scale) * (0.3f + 0.7f * t);
            for (int i = 0; i < petals; i++) {
                double ang = (i + rank * 0.5) * Math.PI * 2 / petals + c.msg.seed() * 0.01;
                Vec3 dir = uv[0].scale(Math.cos(ang)).add(uv[1].scale(Math.sin(ang)));
                // a petal peels: it lies along the surface, its tip curling up off it
                Vec3 base = o.add(dir.scale(0.2));
                Vec3 mid = o.add(dir.scale(len * 0.6)).add(n.scale(0.15 + 0.5 * t));
                Vec3 tip = o.add(dir.scale(len)).add(n.scale(0.5 + 0.9 * t));
                WorldMarks.glow(base, mid, 0.16f * (1 - 0.4f * t), Power.EMBER.color, fade);
                WorldMarks.glow(mid, tip, 0.1f * (1 - 0.4f * t), 0xFFB040, fade * 0.8f);
            }
        }
        // the dark heart, briefly bared
        float heart = window(since, 0, 2, 5, 10);
        if (heart > 0) WorldMarks.ring(false, o, uv[0], uv[1], 0, 0.35f * (float) Math.sqrt(scale), 0, Math.PI * 2, WorldMarks.argb(0.85f * heart, 0x200604), WorldMarks.argb(0.4f * heart, 0x200604));
        float core = 1 - ramp(since, 0, 5);
        if (core > 0) WorldMarks.glow(o.subtract(n.scale(0.05)), o.add(n.scale(0.3)), 0.5f * core, EMBER_CORE, core);
        // on a floor: a short fan of scorch ahead of the bolt, fading over seconds
        if (s.kind() == PowerPayloads.Strike.FLOOR) {
            float sc = 1 - ramp(since, 40, 100);
            Vec3 fwd = ImpactShapes.heading(s.incoming(), c.msg.seed());
            double reach = 2.2 + 1.3 * Math.sqrt(scale);
            for (int i = 0; i < 6; i++) {
                double a0 = -0.7 + 1.4 * i / 6, a1 = -0.7 + 1.4 * (i + 1) / 6;
                Vec3 d0 = new Vec3(fwd.x * Math.cos(a0) - fwd.z * Math.sin(a0), 0, fwd.x * Math.sin(a0) + fwd.z * Math.cos(a0));
                Vec3 d1 = new Vec3(fwd.x * Math.cos(a1) - fwd.z * Math.sin(a1), 0, fwd.x * Math.sin(a1) + fwd.z * Math.cos(a1));
                Vec3 g = o.add(0, 0.02, 0);
                WorldMarks.quad(false, g, g, g.add(d1.scale(reach)), g.add(d0.scale(reach)), WorldMarks.argb(0.55f * sc, 0x1A120E), WorldMarks.argb(0, 0x1A120E));
            }
        }
    }

    // ================================================================== Frost: ice grows

    /** Where the rime takes hold: the real surfaces inside the cone, found by rays the seed chooses. */
    private record Rime(Vec3 at, Vec3 normal, Vec3 trunk, float dist) {}

    @SuppressWarnings("unchecked")
    private static List<Rime> rime(ClientLevel level, Cast c) {
        if (c.shape instanceof List<?> l) return (List<Rime>) l;
        List<Rime> out = new ArrayList<>();
        ImpactShapes.Cone cone = ImpactShapes.Cone.frost(c.msg.origin(), c.msg.aim(), Power.FROST.range);
        RandomSource r = RandomSource.create(c.msg.seed());
        Vec3[] uv = WorldMarks.basis(cone.aim());
        for (int i = 0; i < 46; i++) {
            double ang = r.nextDouble() * Math.PI * 2, off = Math.sqrt(r.nextDouble()) * Math.tan(cone.halfAngle());
            Vec3 dir = cone.aim().add(uv[0].scale(Math.cos(ang) * off)).add(uv[1].scale(Math.sin(ang) * off)).normalize();
            Vec3 end = cone.origin().add(dir.scale(cone.range()));
            BlockHitResult hit = level.clip(new ClipContext(cone.origin(), end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, net.minecraft.world.phys.shapes.CollisionContext.empty()));
            if (hit.getType() == HitResult.Type.MISS) continue;
            Vec3 n = Vec3.atLowerCornerOf(hit.getDirection().getNormal());
            Vec3 trunk = dir.subtract(n.scale(dir.dot(n)));
            if (trunk.lengthSqr() < 1e-4) trunk = WorldMarks.basis(n)[0];
            out.add(new Rime(hit.getLocation().add(n.scale(0.03)), n, trunk.normalize(), (float) hit.getLocation().distanceTo(cone.origin())));
        }
        c.shape = out;
        return out;
    }

    static void frostTick(ClientLevel level, Cast c, int a) {
        RandomSource r = level.random;
        Vec3 o = c.msg.origin(), aim = c.msg.aim().normalize();
        if (c.once(0)) {
            play(level, o, SoundEvents.PLAYER_HURT_FREEZE, 0.8f, 0.9f);
            rime(level, c);
        }
        // a brittle crackle racing ahead with the front, never a boom
        if (a < 8 && a % 2 == 0) {
            Vec3 p = o.add(aim.scale(2 + a * 2.6));
            play(level, p, a % 4 == 0 ? SoundEvents.AMETHYST_CLUSTER_BREAK : SoundEvents.GLASS_BREAK, 0.5f + a * 0.05f, 1.4f + a * 0.05f);
        }
        if (a < 6) {
            for (int i = 0; i < count(30); i++) {
                Vec3 dir = aim.add(SpellFx.rand(r, 0.42)).normalize();
                particle(level, i % 3 == 0 ? ParticleTypes.SNOWFLAKE : dust(0xE8FAFF, 1.1f), o.add(dir), dir.scale(0.5 + r.nextDouble() * 0.7));
            }
        }
        // the caught ones crust over; fire that was burning sizzles out
        if (c.markedAt >= 0 && c.once(2)) {
            for (int id : c.marked) {
                Entity e = level.getEntity(id);
                if (e != null) play(level, e.position(), SoundEvents.SKELETON_CONVERTED_TO_STRAY, 0.6f, 1.6f);
            }
        }
        if (a == 3) {
            for (Rime rm : rime(level, c)) {
                BlockPos b = BlockPos.containing(rm.at().add(rm.normal().scale(0.5)));
                if (level.getBlockState(b).is(net.minecraft.tags.BlockTags.FIRE)) {
                    play(level, rm.at(), SoundEvents.FIRE_EXTINGUISH, 0.8f, 1.2f);
                    break;
                }
            }
        }
        // a few needles fall into silence
        if (a > 40 && a < 70 && a % 6 == 0) {
            List<Rime> rm = rime(level, c);
            if (!rm.isEmpty()) {
                Rime one = rm.get(r.nextInt(rm.size()));
                particle(level, ParticleTypes.SNOWFLAKE, one.at().add(0, 0.6, 0), new Vec3(0, -0.05, 0));
            }
        }
    }

    static void frostFrame(Cast c, float a) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null && mc.player.getId() == c.msg.caster()) PowerPost.domain(6, window(a, 0, 2, 6, 18) * 0.4f);
    }

    /**
     * The breath front showing the real cone as it runs out; then rime racing over the surfaces inside it, trunk first,
     * needles second, melting away over seconds; sharp facets on the bodies the server says were caught.
     */
    static void frostMarks(ClientLevel level, Cast c, float a, float pt) {
        ImpactShapes.Cone cone = ImpactShapes.Cone.frost(c.msg.origin(), c.msg.aim(), Power.FROST.range);
        Vec3[] uv = WorldMarks.basis(cone.aim());
        double tan = Math.tan(cone.halfAngle());
        float front = (float) cone.range() * Math.min(1f, a / 7f);
        float breath = 1 - ramp(a, 6, 14);
        if (breath > 0) {
            Vec3 center = cone.origin().add(cone.aim().scale(front));
            float r = (float) (front * tan);
            WorldMarks.ring(true, center, uv[0], uv[1], r * 0.86f, r, 0, Math.PI * 2, WorldMarks.argb(0.5f * breath, FROST), WorldMarks.argb(0.1f * breath, FROST));
            WorldMarks.ring(false, center, uv[0], uv[1], 0, r * 0.86f, 0, Math.PI * 2, WorldMarks.argb(0.03f * breath, 0xFFFFFF), WorldMarks.argb(0.07f * breath, 0xFFFFFF));
            // the cone's edge, so what was just outside it reads as spared
            for (int k = 0; k < 6; k++) {
                double ang = k * Math.PI / 3;
                Vec3 edge = cone.aim().add(uv[0].scale(Math.cos(ang) * tan)).add(uv[1].scale(Math.sin(ang) * tan)).normalize();
                WorldMarks.line(true, cone.origin().add(edge.scale(1)), cone.origin().add(edge.scale(front / Math.cos(cone.halfAngle()))), 0.04f,
                        WorldMarks.argb(0.45f * breath, FROST), WorldMarks.argb(0.1f * breath, FROST));
            }
        }
        float melt = 1 - ramp(a, 60, 110);
        if (melt <= 0) return;
        for (Rime rm : rime(level, c)) {
            float reach = ramp(a, rm.dist() / (float) cone.range() * 6f, rm.dist() / (float) cone.range() * 6f + 4f);
            if (reach <= 0) continue;
            Vec3 side = rm.normal().cross(rm.trunk()).normalize();
            float len = 0.9f + (c.msg.seed() ^ (int) (rm.dist() * 13)) % 7 * 0.12f;
            Vec3 tip = rm.at().add(rm.trunk().scale(len * reach));
            WorldMarks.line(true, rm.at(), tip, 0.05f, WorldMarks.argb(0.85f * melt, 0xF4FCFF));
            float needles = ramp(a, rm.dist() / (float) cone.range() * 6f + 2f, rm.dist() / (float) cone.range() * 6f + 7f);
            for (int k = 1; k <= 3 && needles > 0; k++) {
                Vec3 p = rm.at().add(rm.trunk().scale(len * k / 4f));
                for (int s = -1; s <= 1; s += 2) {
                    Vec3 q = p.add(rm.trunk().scale(0.18).add(side.scale(s * 0.26)).scale(needles * (1.1f - k * 0.2f)));
                    WorldMarks.line(true, p, q, 0.03f, WorldMarks.argb(0.7f * melt, FROST));
                }
            }
        }
        // facets on the bodies really caught (slowed, not stopped)
        float facets = c.markedAt < 0 ? 0 : 1 - ramp(level.getGameTime() - c.markedAt + pt, 80, 120);
        if (facets > 0) {
            for (int id : c.marked) {
                Entity e = level.getEntity(id);
                if (e == null) continue;
                AABB b = e.getBoundingBox().move(e.getPosition(pt).subtract(e.position()));
                RandomSource r = RandomSource.create(id * 977L);
                for (int k = 0; k < 6; k++) {
                    Vec3 p = new Vec3(Mth.lerp(r.nextDouble(), b.minX, b.maxX), Mth.lerp(r.nextDouble(), b.minY, b.maxY), Mth.lerp(r.nextDouble(), b.minZ, b.maxZ));
                    Vec3 d1 = SpellFx.rand(r, 0.3), d2 = SpellFx.rand(r, 0.3);
                    WorldMarks.tri(false, p, p.add(d1), p.add(d2), WorldMarks.argb(0.5f * facets, 0xDDF6FF));
                    WorldMarks.line(true, p, p.add(d1), 0.02f, WorldMarks.argb(0.6f * facets, 0xFFFFFF));
                }
            }
        }
    }

    static void clear() {
        GRIP_AT.clear();
        TRAILS.clear();
        FLYING.clear();
        SNAPS.clear();
        FANS.clear();
    }
}
