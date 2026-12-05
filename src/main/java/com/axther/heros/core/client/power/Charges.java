package com.axther.heros.core.client.power;

import com.axther.heros.core.client.flight.FlightCamera;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.power.PowerPost.Kind;
import com.axther.heros.core.power.Overcharge;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.Map;

/**
 * Limit break, as seen and heard here: a hero holding the cast key on a blast power gathers it. A flaming aura wraps
 * them with lightning crawling over it, a circle turns under their feet, rocks lift off the ground and hang round
 * them, the world darkens to the power's colour, and at full charge a pillar of light climbs to the sky and the
 * heartbeat starts. Letting go throws it all out in a ring. The charge is timed from the server's start tick, so every
 * viewer sees the same level ({@link Overcharge}).
 */
public final class Charges {
    private Charges() {}

    private static final int RELEASE_TICKS = 14;

    private static final class Gather {
        final int caster;
        final Power power;
        final long start;
        final float most;
        final RandomSource random;
        boolean on = true, full;
        long endAt = -1;
        float endLevel;
        Vec3 lastCenter, lastFeet;

        Gather(PowerPayloads.Charge msg) {
            caster = msg.caster();
            power = msg.power();
            start = msg.start();
            most = msg.most();
            random = RandomSource.create(msg.caster() * 31L + msg.start());
        }

        float level(float now) {
            return on ? Overcharge.level(now - start) : endLevel;
        }
    }

    private static final Map<Integer, Gather> LIVE = new HashMap<>();
    /** The local hero's last release, for the lens kick: when, and how hard. */
    private static long kickAt = -100;
    private static float kick;

    // ------------------------------------------------------------------ network

    public static void onCharge(PowerPayloads.Charge msg) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        if (msg.on()) {
            Gather g = new Gather(msg);
            LIVE.put(msg.caster(), g);
            Entity e = level.getEntity(msg.caster());
            if (e != null) {
                play(level, e.position(), SoundEvents.BEACON_ACTIVATE, 1.2f, 0.7f);
                play(level, e.position(), SoundEvents.RESPAWN_ANCHOR_CHARGE, 1f, 0.6f);
            }
            return;
        }
        Gather g = LIVE.get(msg.caster());
        if (g == null || !g.on) return;
        if (msg.cancelled()) {
            // dropped, not let go: it simply fades, with no release thrown out
            LIVE.remove(msg.caster());
            return;
        }
        g.endLevel = Overcharge.level(level.getGameTime() - g.start);
        g.on = false;
        g.endAt = level.getGameTime();
        release(level, g);
    }

    // ------------------------------------------------------------------ what the HUD and the lens read

    private static Gather local() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        Gather g = LIVE.get(mc.player.getId());
        return g != null && g.on ? g : null;
    }

    /** The local hero's charge (0..1), or -1 while not charging. */
    static float localLevel(float pt) {
        Minecraft mc = Minecraft.getInstance();
        Gather g = local();
        if (g == null || mc.level == null) return -1;
        return g.level(mc.level.getGameTime() + pt);
    }

    /** How many times bigger the local hero's blast would be if let go now. */
    static float localMultiplier(float pt) {
        Gather g = local();
        float k = localLevel(pt);
        return g == null || k < 0 ? 1f : Overcharge.multiplier(k, g.most);
    }

    static Power localPower() {
        Gather g = local();
        return g == null ? null : g.power;
    }

    /** The lens narrows as the hero gathers, and is thrown wide as they let go. */
    public static float fovScale(float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 1f;
        float now = mc.level.getGameTime() + pt;
        float k = localLevel(pt);
        float scale = k > 0 ? 1f - 0.1f * k * k : 1f;
        float since = now - kickAt;
        if (since >= 0 && since < 12) {
            float t = since / 12f;
            scale *= 1f + 0.18f * kick * (1 - t) * (1 - t);
        }
        return scale;
    }

    // ------------------------------------------------------------------ helpers

    private static float ramp(float a, float from, float to) {
        return Mth.clamp((a - from) / (to - from), 0f, 1f);
    }

    private static void play(ClientLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }

    private static void play(ClientLevel level, Vec3 at, net.minecraft.core.Holder<SoundEvent> sound, float volume, float pitch) {
        play(level, at, sound.value(), volume, pitch);
    }

    private static Vec3 cam() {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
    }

    private static float near(Vec3 at, float radius) {
        return 1f - ramp((float) cam().distanceTo(at), radius, radius * 2);
    }

    private static int count(float n) {
        float scaled = n * ClientFx.particleDensity();
        int whole = (int) scaled;
        return whole + (Math.random() < scaled - whole ? 1 : 0);
    }

    private static void particle(ClientLevel level, ParticleOptions p, Vec3 at, Vec3 v) {
        level.addParticle(p, true, at.x, at.y, at.z, v.x, v.y, v.z);
    }

    private static DustParticleOptions dust(int rgb, float size) {
        return new DustParticleOptions(new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f), size);
    }

    private static Vec3 center(Entity e, float pt) {
        return e.getPosition(pt).add(0, e.getBbHeight() * 0.55, 0);
    }

    // ------------------------------------------------------------------ tick

    static void tick(ClientLevel level) {
        long now = level.getGameTime();
        LIVE.values().removeIf(g -> {
            if (!g.on) return now - g.endAt > RELEASE_TICKS;
            if (now - g.start > Overcharge.LIMIT + 40) return true;
            Entity e = level.getEntity(g.caster);
            if (e == null || !e.isAlive()) return false;
            gather(level, g, e, now);
            return false;
        });
    }

    private static void gather(ClientLevel level, Gather g, Entity e, long now) {
        int age = (int) (now - g.start);
        float k = Overcharge.level(age);
        RandomSource r = level.random;
        int tint = g.power.color;
        Vec3 feet = e.position();
        Vec3 mid = center(e, 1f);
        g.lastCenter = mid;
        g.lastFeet = feet;
        boolean mine = Minecraft.getInstance().player == e;
        float close = mine ? 1f : near(mid, 24);
        boolean inside = mine && Minecraft.getInstance().options.getCameraType().isFirstPerson();
        if (g.power == Power.EMBER) {
            emberGather(level, g, e, age, k, inside);
            return;
        }

        // the ground trembles more and more
        if (age % 2 == 0 && close > 0) ClientFx.addShake((0.02f + 0.13f * k * k) * close * PowerClientConfig.shake(), 4);

        // the sound of it building
        if (age % 5 == 0) play(level, feet, SoundEvents.BEACON_AMBIENT, 0.6f + 1.6f * k, 0.5f + 1.3f * k);
        if (k > 0.3f && age % 11 == 0) play(level, mid, SoundEvents.LIGHTNING_BOLT_THUNDER, 0.25f + 0.5f * k, 1.5f + 0.4f * r.nextFloat());
        if (k > 0.15f && age % 7 == 0) play(level, feet, SoundEvents.RESPAWN_ANCHOR_AMBIENT, 0.8f + k, 0.6f);
        if (k >= 1f && !g.full) {
            g.full = true;
            play(level, mid, SoundEvents.BEACON_POWER_SELECT, 2f, 0.6f);
            play(level, mid, SoundEvents.WARDEN_SONIC_CHARGE, 2.5f, 0.7f);
            play(level, mid, SoundEvents.TOTEM_USE, 0.8f, 1.5f);
            if (close > 0) ClientFx.addShake(0.5f * close * PowerClientConfig.shake(), 14);
        }
        if (g.full && age % 20 == 0) play(level, mid, SoundEvents.WARDEN_HEARTBEAT, 3f, 0.7f);

        // power drawn in from all round, in a spiral
        float reach = 4f + 7f * k;
        for (int i = 0; i < count(3 + 8 * k); i++) {
            double a = r.nextDouble() * Math.PI * 2, d = reach * (0.6 + 0.4 * r.nextDouble());
            Vec3 at = mid.add(Math.cos(a) * d, (r.nextDouble() - 0.4) * 3 * (1 + k), Math.sin(a) * d);
            Vec3 in = (inside ? feet : mid).subtract(at).scale(0.09);
            Vec3 swirl = new Vec3(-Math.sin(a), 0, Math.cos(a)).scale(0.25 + 0.3 * k);
            particle(level, dust(i % 3 == 0 ? 0xFFFFFF : tint, 0.6f + 0.5f * k), at, in.add(swirl));
        }
        // sparks crawling over the hero, light rising off them (not seen from inside the hero's own head)
        for (int i = 0; i < (inside ? 0 : count(1 + 9 * k)); i++) {
            Vec3 at = mid.add((r.nextDouble() - 0.5) * (1.2 + 2 * k), (r.nextDouble() - 0.5) * (2 + 2 * k), (r.nextDouble() - 0.5) * (1.2 + 2 * k));
            particle(level, ParticleTypes.ELECTRIC_SPARK, at, new Vec3((r.nextDouble() - 0.5) * 0.6, r.nextDouble() * 0.4, (r.nextDouble() - 0.5) * 0.6));
        }
        for (int i = 0; i < count(2 + 6 * k); i++) {
            double a = r.nextDouble() * Math.PI * 2, d = 0.6 + r.nextDouble() * (1 + 2 * k);
            particle(level, ParticleTypes.END_ROD, feet.add(Math.cos(a) * d, 0.1, Math.sin(a) * d), new Vec3(0, 0.15 + 0.35 * k, 0));
        }
        // the pressure blows dust out along the ground
        if (k > 0.1f) {
            for (int i = 0; i < count(4 * k); i++) {
                double a = r.nextDouble() * Math.PI * 2;
                Vec3 out = new Vec3(Math.cos(a), 0, Math.sin(a));
                particle(level, i % 2 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF,
                        feet.add(out.scale(1.2 + 2 * k)).add(0, 0.2, 0), out.scale(0.25 + 0.5 * k).add(0, 0.02, 0));
            }
        }
        // rocks lift off the ground and hang round the hero
        if (k > 0.1f && age % 3 == 0) {
            ShardField.spawn(level, ShardField.Mode.HOVER, feet, 2.5f + 8f * k, count(1 + 3 * k), 0, feet, Overcharge.LIMIT + 60, g.random, 0.7f + 0.8f * k);
        }
    }

    /** Where the hero's knuckles are (in first person, off to the side of the aim, not in the line of it). */
    private static Vec3 knuckles(Entity e, float pt) {
        Vec3 look = e.getViewVector(pt);
        Vec3 right = look.cross(new Vec3(0, 1, 0));
        right = right.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : right.normalize();
        return e.getEyePosition(pt).add(look.scale(0.6)).add(right.scale(0.38)).add(0, -0.42, 0);
    }

    /**
     * Ember gathers small: sparks creep in toward the hero's knuckles and the hand glows hotter. No circle underfoot,
     * no rocks, no darkened world: a charged Ember is still a bolt, not an ultimate.
     */
    private static void emberGather(ClientLevel level, Gather g, Entity e, int age, float k, boolean inside) {
        RandomSource r = level.random;
        Vec3 hand = knuckles(e, 1f);
        for (int i = 0; i < count(2 + 6 * k); i++) {
            Vec3 from = hand.add(SpellFx.rand(r, 1.2 + 1.5 * k));
            particle(level, i % 3 == 0 ? ParticleTypes.SMALL_FLAME : dust(0xFF9A40, 0.5f + 0.4f * k), from, hand.subtract(from).scale(0.18));
        }
        if (!inside) particle(level, ParticleTypes.FLAME, hand, new Vec3(0, 0.01, 0));
        if (age % 6 == 0) play(level, hand, SoundEvents.FIRE_AMBIENT, 0.3f + 0.6f * k, 1.2f + 0.6f * k);
        if (k >= 1f && !g.full) {
            g.full = true;
            play(level, hand, SoundEvents.FIRECHARGE_USE, 0.8f, 1.6f);
        }
    }

    /** Let go: the rocks thrown out, a ring of force, the lens kicked open, and for a big charge an impact frame. */
    private static void release(ClientLevel level, Gather g) {
        Entity e = level.getEntity(g.caster);
        Vec3 mid = e != null ? center(e, 1f) : g.lastCenter;
        Vec3 feet = e != null ? e.position() : g.lastFeet;
        if (mid == null) return;
        float k = g.endLevel;
        if (g.power == Power.EMBER) {
            // a flick, not a release of the heavens
            play(level, mid, SoundEvents.BLAZE_SHOOT, 0.6f + 0.4f * k, 1.4f);
            return;
        }
        ShardField.fling(feet, 0.6f + 1.6f * k);
        if (Minecraft.getInstance().player == e) {
            kickAt = level.getGameTime();
            kick = k;
        }
        if (k < 0.1f) return;
        float close = Minecraft.getInstance().player == e ? 1f : near(mid, 40);
        play(level, mid, SoundEvents.WARDEN_SONIC_BOOM, 1f + 2f * k, 1.3f - 0.5f * k);
        play(level, mid, SoundEvents.TRIDENT_THUNDER, 0.6f + 1.4f * k, 0.8f);
        if (close > 0) {
            ClientFx.addShake((0.25f + 0.7f * k) * close * PowerClientConfig.shake(), 16);
            if (PowerClientConfig.fovEffects()) FlightCamera.impactPunch((0.3f + 0.9f * k) * close);
            if (k > 0.55f && PowerClientConfig.impactFrames()) PowerPost.impact(mid, (0.5f + 0.5f * k) * close, g.power.color);
        }
        RandomSource r = level.random;
        for (int i = 0; i < count(60 * k); i++) {
            double a = r.nextDouble() * Math.PI * 2;
            Vec3 out = new Vec3(Math.cos(a), (r.nextDouble() - 0.3) * 0.4, Math.sin(a));
            particle(level, i % 2 == 0 ? dust(g.power.color, 2f) : ParticleTypes.POOF, mid, out.scale(0.8 + 1.6 * k));
        }
    }

    // ------------------------------------------------------------------ frame

    /** Describes every gathering hero to the shader. */
    static void frame(long now, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || LIVE.isEmpty()) return;
        float t = now + pt;
        float time = t / 20f;
        for (Gather g : LIVE.values()) {
            Entity e = mc.level.getEntity(g.caster);
            Vec3 mid = e != null ? center(e, pt) : g.lastCenter;
            if (mid == null) continue;
            Vec3 feet = e != null ? e.getPosition(pt) : g.lastFeet;
            int tint = g.power.color;
            if (g.power == Power.EMBER) {
                // only the hand glows, hotter as it fills
                if (g.on && e != null) PowerPost.light(knuckles(e, pt), 0xFF8A30, 0.4f + 1.6f * g.level(t), 6f);
                continue;
            }
            if (!g.on) {
                // the ring of force thrown out on release
                float s = ramp(t - g.endAt, 0, RELEASE_TICKS);
                float k = g.endLevel;
                if (k < 0.05f) continue;
                PowerPost.add(Kind.SHELL, mid, 1.5f + (6 + 26 * k) * s, (1 - s) * (0.5f + 0.6f * k), 0.6f + 1.2f * k, 0, tint, 0);
                PowerPost.add(Kind.AURA, mid, (1f + 2f * k) * (1 + s), (1 - s) * (1 - s), k, 0, tint, e == null ? 1.8f : e.getBbHeight());
                PowerPost.whiteout(tint, 0.3f * k * (1 - ramp(t - g.endAt, 0, 4)) * near(mid, 30));
                continue;
            }
            float k = g.level(t);
            float in = ramp(t - g.start, 0, 6);
            boolean firstPerson = e == mc.player && mc.options.getCameraType().isFirstPerson();
            float height = e == null ? 1.8f : e.getBbHeight();
            // the aura, wrapping the hero (seen from inside, it burns round the edges of the screen)
            PowerPost.add(Kind.AURA, mid, 0.9f + 1.9f * k, in, k, firstPerson ? 1 : 0, tint, height);
            // the circles under the hero's feet
            Vec3 ground = SpellFx.groundUnder(feet.add(0, 0.5, 0));
            PowerPost.add(Kind.SIGIL, ground, 2.5f + 8f * k, in * (0.5f + 0.9f * k), time * (0.6f + 2.4f * k), g.power.ordinal() % 3, tint, 0);
            if (k > 0.4f) PowerPost.add(Kind.SIGIL, ground, 6f + 14f * k, ramp(k, 0.4f, 0.7f) * 0.7f, -time * (0.3f + k), (g.power.ordinal() + 1) % 3, tint, 0);
            // at full, a pillar of light to the sky
            if (k > 0.75f && !firstPerson) {
                // seen from close by it would fill the screen, so it is faint until the camera stands off
                double off = Math.hypot(cam().x - feet.x, cam().z - feet.z);
                float clear = 0.25f + 0.75f * ramp((float) off, 4f, 16f);
                PowerPost.add(Kind.PILLAR, feet, 0.15f + 0.55f * ramp(k, 0.75f, 1f), ramp(k, 0.75f, 0.9f) * clear, 220f, 0, tint, 0);
            }
            // the hero lights the land round them (not from inside: its shadows would be marched toward the lens), and
            // the world darkens to their colour
            if (!firstPerson) PowerPost.light(mid, mix(0xFFFFFF, tint, 0.6f), 0.25f + 0.9f * k * k, 6f + 14f * k);
            FlightLights.aura(0x40000000 | g.caster, mid, tint, 0.3f + 0.7f * k);
            float sway = mc.player == e ? 1f : near(mid, 36);
            PowerPost.domain(7, (0.25f + 0.65f * k) * sway);
            PowerPost.domainTint(tint);
            PowerPost.shimmer((0.2f + 0.6f * k) * sway);
            if (g.full) {
                // the heartbeat: the picture pulses with it
                float beat = (t - g.start) % 20f;
                PowerPost.exposure(0.06f * (float) Math.exp(-beat * 0.5f) * sway);
            }
        }
    }

    private static int mix(int a, int b, float t) {
        int r = Math.round(Mth.lerp(t, (a >> 16) & 255, (b >> 16) & 255));
        int g = Math.round(Mth.lerp(t, (a >> 8) & 255, (b >> 8) & 255));
        int bl = Math.round(Mth.lerp(t, a & 255, b & 255));
        return r << 16 | g << 8 | bl;
    }

    /** Heroes gathering now (for the test harness). */
    public static int gathering() {
        int n = 0;
        for (Gather g : LIVE.values()) if (g.on) n++;
        return n;
    }

    static void clear() {
        LIVE.clear();
        kickAt = -100;
    }
}
