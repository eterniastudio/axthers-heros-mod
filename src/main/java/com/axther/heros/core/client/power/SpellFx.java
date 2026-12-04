package com.axther.heros.core.client.power;

import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.power.PowerPost.Kind;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
import com.axther.heros.core.power.ServerSpell;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * How every power looks and sounds on this client. A spell's look runs from the start time the server sent, so every
 * viewer sees the same beat together, and its gameplay beats ({@link ServerSpell}) land on the same ticks. Each frame
 * the spells describe their set pieces to {@link PowerPost}; each tick they add particles, chunks of ground, lights,
 * camera shake and sound.
 */
public final class SpellFx {
    private SpellFx() {}

    private static final class Cast {
        final PowerPayloads.Spell msg;
        final RandomSource random;
        final Set<Integer> fired = new HashSet<>();
        Vec3 base, baseFrom;
        long baseAt;
        Vec3 impact;
        long impactAt = -1;
        int restored = -1;

        Cast(PowerPayloads.Spell msg) {
            this.msg = msg;
            this.random = RandomSource.create(msg.seed());
            this.base = this.baseFrom = msg.target();
        }

        boolean once(int key) {
            return fired.add(key);
        }

        Vec3 target() {
            return msg.target();
        }
    }

    private static final List<Cast> CASTS = new ArrayList<>();
    private static final Map<Integer, Integer> GRIPS = new HashMap<>();
    /** The flight of something just thrown by telekinesis: entity id to ticks left. */
    private static final Map<Integer, Integer> THROWN = new HashMap<>();
    private static final long[] READY = new long[Power.values().length];
    /** Short refracting pops outside any spell (a grip's throw, a thrown body striking): where, colour, when, size. */
    private record Pop(Vec3 at, int rgb, long start, float size) {}
    private static final List<Pop> POPS = new ArrayList<>();

    private static void pop(Vec3 at, int rgb, float size) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && POPS.size() < 16) POPS.add(new Pop(at, rgb, mc.level.getGameTime(), size));
    }
    private static final int[] TOTAL = new int[Power.values().length];

    // ------------------------------------------------------------------ network

    public static void onSpell(PowerPayloads.Spell msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Cast c = new Cast(msg);
        CASTS.add(c);
        if (CASTS.size() > 24) CASTS.removeFirst();
        if (mc.level.getEntity(msg.caster()) instanceof Player p) {
            if (FlightPoses.INSTANCE.pose(p.getId(), 1f).active()) FlightPoses.gesture(p.getId(), "cast");
            else p.swing(InteractionHand.MAIN_HAND);
        }
    }

    public static void onBeat(PowerPayloads.Beat msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (msg.id() == 0 && msg.beat() == PowerPayloads.Beat.IMPACT) {
            // a telekinetic throw struck something
            thrownImpact(mc.level, msg.at(), msg.value());
            return;
        }
        for (Cast c : CASTS) {
            if (c.msg.id() != msg.id()) continue;
            switch (msg.beat()) {
                case PowerPayloads.Beat.IMPACT -> {
                    c.impact = msg.at();
                    c.impactAt = mc.level.getGameTime();
                }
                case PowerPayloads.Beat.MOVE -> {
                    c.baseFrom = c.base;
                    c.base = msg.at();
                    c.baseAt = mc.level.getGameTime();
                }
                case PowerPayloads.Beat.RESTORED -> c.restored = Math.round(msg.value());
                default -> {}
            }
        }
    }

    public static void onGrip(PowerPayloads.Grip msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Integer held = GRIPS.remove(msg.caster());
        if (msg.target() >= 0) {
            GRIPS.put(msg.caster(), msg.target());
            Entity t = mc.level.getEntity(msg.target());
            if (t != null) {
                play(mc.level, t.position(), SoundEvents.ILLUSIONER_PREPARE_MIRROR, 0.8f, 1.5f);
                play(mc.level, t.position(), SoundEvents.AMETHYST_BLOCK_RESONATE, 1f, 0.7f);
            }
        } else if (held != null && msg.thrown()) {
            THROWN.put(held, 30);
            Entity t = mc.level.getEntity(held);
            if (t != null) {
                play(mc.level, t.position(), SoundEvents.BREEZE_WIND_CHARGE_BURST, 1f, 0.8f);
                pop(t.position().add(0, t.getBbHeight() * 0.5, 0), Power.TELEKINESIS.color, 3);
            }
        }
    }

    public static void onCooldown(PowerPayloads.Cooldown msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        READY[msg.power().ordinal()] = mc.level.getGameTime() + msg.ticks();
        TOTAL[msg.power().ordinal()] = Math.max(1, msg.ticks());
    }

    /** 0 ready .. 1 just cast. */
    static float cooldown(Power power, float pt) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 0;
        float left = READY[power.ordinal()] - (mc.level.getGameTime() + pt);
        return left <= 0 ? 0 : Mth.clamp(left / TOTAL[power.ordinal()], 0, 1);
    }

    static float secondsLeft(Power power) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return 0;
        return Math.max(0, READY[power.ordinal()] - mc.level.getGameTime()) / 20f;
    }

    /** Whether the local player holds something with telekinesis. */
    static boolean gripping() {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && GRIPS.containsKey(mc.player.getId());
    }

    // ------------------------------------------------------------------ helpers

    private static float ramp(float a, float from, float to) {
        return Mth.clamp((a - from) / (to - from), 0f, 1f);
    }

    /** In over [in0, in1], out over [out0, out1]. */
    private static float window(float a, float in0, float in1, float out0, float out1) {
        return ramp(a, in0, in1) * (1f - ramp(a, out0, out1));
    }

    private static float smooth(float x) {
        return x * x * (3 - 2 * x);
    }

    private static void play(ClientLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }

    private static void play(ClientLevel level, Vec3 at, Holder<SoundEvent> sound, float volume, float pitch) {
        play(level, at, sound.value(), volume, pitch);
    }

    private static double camDist(Vec3 at) {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(at);
    }

    /** Camera shake falling off over {@code reach} blocks. */
    private static void shake(Vec3 at, float intensity, int ticks, float reach) {
        float k = 1f - Mth.clamp((float) camDist(at) / reach, 0f, 1f);
        if (k > 0) ClientFx.addShake(intensity * k * k, ticks);
    }

    /** How much of a domain the viewer is in: full within {@code radius}, gone past twice it. */
    private static float near(Vec3 at, float radius) {
        return 1f - ramp((float) camDist(at), radius, radius * 2);
    }

    private static DustParticleOptions dust(int rgb, float size) {
        return new DustParticleOptions(new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f), size);
    }

    private static void particle(ClientLevel level, ParticleOptions p, Vec3 at, Vec3 v) {
        level.addParticle(p, true, at.x, at.y, at.z, v.x, v.y, v.z);
    }

    private static int count(float n) {
        float d = ClientFx.particleDensity();
        float scaled = n * d;
        int whole = (int) scaled;
        return whole + (Math.random() < scaled - whole ? 1 : 0);
    }

    private static Vec3 rand(RandomSource r, double scale) {
        return new Vec3(r.nextDouble() - 0.5, r.nextDouble() - 0.5, r.nextDouble() - 0.5).scale(scale * 2);
    }

    private static void shards(ClientLevel level, Cast c, ShardField.Mode mode, Vec3 center, float radius, int n, float speed, Vec3 into, int life) {
        if (c.msg.real() && mode != ShardField.Mode.RETURN) return;
        ShardField.spawn(level, mode, center, radius, Math.max(1, Math.round(n * ClientFx.particleDensity())), speed, into, life, c.random);
    }

    /**
     * An anime impact: a few frames of ink (for those near enough to feel it), the world held for a beat, the lens
     * slamming in, shock rings through the air and over the ground, and a wave of dust thrown out along it.
     */
    private static void impact(ClientLevel level, Vec3 at, float strength, int tint, int hitStopTicks) {
        float k = strength * near(at, 70);
        if (k <= 0.02f) return;
        if (PowerClientConfig.impactFrames()) PowerPost.impact(at, k, tint);
        if (PowerClientConfig.hitStop() && k > 0.4f && hitStopTicks > 0) ClientFx.hitStop(Math.round(hitStopTicks * Math.min(1f, k)));
        com.axther.heros.core.client.flight.FlightCamera.impactPunch(k);
        com.axther.heros.core.client.fx.FlightPost.shockwave(at.add(0, 1.2, 0), com.axther.heros.core.client.fx.FlightPost.WaveKind.AIR_SHELL,
                12 + 30 * strength, 1.2f * strength, 1.6f, 18 + Math.round(10 * strength));
        com.axther.heros.core.client.fx.FlightPost.shockwave(at.add(0, 0.1, 0), com.axther.heros.core.client.fx.FlightPost.WaveKind.GROUND_WARM,
                10 + 34 * strength, 0.9f * strength, 1.2f, 22 + Math.round(12 * strength));
        com.axther.heros.core.client.fx.FlightPost.flash(at, 0.5f * strength, 90, 8);
        // the dust wave: a ring of grit running out along the ground
        int n = count(40 + 80 * strength);
        for (int i = 0; i < n; i++) {
            double a = level.random.nextDouble() * Math.PI * 2;
            Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 p = at.add(dir.scale(1.5 + level.random.nextDouble() * 2)).add(0, 0.3 + level.random.nextDouble() * 1.2, 0);
            particle(level, i % 3 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, p,
                    dir.scale(0.6 + 1.4 * strength * level.random.nextDouble()).add(0, 0.05, 0));
        }
    }

    /** A blast's light, flash, shake, rings and fire, sized by {@code scale}. */
    private static void boom(ClientLevel level, Vec3 at, int rgb, float scale, int whiteRgb) {
        FlightLights.flash(at.add(0, 1.5, 0), rgb, 3f + scale, 5f, 16f + 14f * scale, 20 + Math.round(12 * scale));
        shake(at, 0.8f + 0.6f * scale, 22 + Math.round(18 * scale), 60 + 50 * scale);
        RandomSource r = level.random;
        int n = count(10 + 14 * scale);
        for (int i = 0; i < n; i++) particle(level, ParticleTypes.EXPLOSION_EMITTER, at.add(rand(r, 2 + 4 * scale)), Vec3.ZERO);
        for (int i = 0; i < count(60 * scale); i++) {
            particle(level, ParticleTypes.FLAME, at.add(0, 1, 0), rand(r, 0.6 + 0.4 * scale).add(0, 0.3, 0));
        }
        for (int i = 0; i < count(40 * scale); i++) {
            particle(level, ParticleTypes.LARGE_SMOKE, at.add(rand(r, 2 * scale)), rand(r, 0.25).add(0, 0.2, 0));
        }
    }

    // ------------------------------------------------------------------ tick

    public static void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            clear();
            return;
        }
        long now = level.getGameTime();
        CASTS.removeIf(c -> {
            int a = (int) (now - c.msg.start());
            if (a > c.msg.power().duration + 80 || a < -40) return true;
            tickCast(level, c, a);
            return false;
        });
        tickGrips(level);
        ShardField.tick(level);
    }

    private static void tickCast(ClientLevel level, Cast c, int a) {
        Vec3 t = c.target();
        RandomSource r = level.random;
        int color = c.msg.power().color;
        switch (c.msg.power()) {
            case TELEKINESIS -> {
                if (c.once(0)) {
                    play(level, c.msg.origin(), SoundEvents.BREEZE_WIND_CHARGE_BURST, 1f, 0.9f);
                    for (int i = 0; i < count(28); i++) {
                        Vec3 v = c.msg.aim().scale(0.6 + r.nextDouble() * 0.9).add(rand(r, 0.25));
                        particle(level, dust(color, 1.4f), c.msg.origin().add(c.msg.aim().scale(1.2)), v);
                    }
                }
            }
            case EMBER -> {
                Vec3 head = emberHead(c, a);
                if (c.impactAt < 0) {
                    if (c.once(0)) play(level, c.msg.origin(), SoundEvents.BLAZE_SHOOT, 1f, 0.8f);
                    for (int i = 0; i < count(5); i++) particle(level, ParticleTypes.FLAME, head.add(rand(r, 0.25)), rand(r, 0.04));
                    particle(level, ParticleTypes.LARGE_SMOKE, head, Vec3.ZERO);
                } else if (c.once(1)) {
                    play(level, c.impact, SoundEvents.GENERIC_EXPLODE, 1.2f, 1.3f);
                    play(level, c.impact, SoundEvents.FIRECHARGE_USE, 1f, 0.6f);
                    FlightLights.flash(c.impact, color, 3f, 2f, 9f, 12);
                    shake(c.impact, 0.45f, 12, 24);
                    impact(level, c.impact, 0.38f, 0xFF7A2E, 1);
                    for (int i = 0; i < count(40); i++) particle(level, ParticleTypes.FLAME, c.impact, rand(r, 0.3));
                    for (int i = 0; i < count(10); i++) particle(level, ParticleTypes.LARGE_SMOKE, c.impact, rand(r, 0.12));
                    shards(level, c, ShardField.Mode.BURST, c.impact, 1.5f, 6, 0.5f, c.impact, 24);
                }
            }
            case FROST -> {
                if (c.once(0)) {
                    play(level, c.msg.origin(), SoundEvents.PLAYER_HURT_FREEZE, 1f, 0.6f);
                    play(level, c.msg.origin(), SoundEvents.GLASS_BREAK, 1f, 1.6f);
                    play(level, c.msg.origin(), SoundEvents.AMETHYST_BLOCK_CHIME, 1.5f, 0.5f);
                    impact(level, c.msg.origin().add(c.msg.aim().scale(4)), 0.5f, 0x9FE8FF, 1);
                }
                if (a < 6) {
                    for (int i = 0; i < count(30); i++) {
                        Vec3 dir = c.msg.aim().add(rand(r, 0.45)).normalize();
                        Vec3 v = dir.scale(0.6 + r.nextDouble() * 0.8);
                        particle(level, i % 3 == 0 ? ParticleTypes.SNOWFLAKE : dust(0xCFF4FF, 1.2f), c.msg.origin().add(dir), v);
                    }
                    for (int i = 0; i < count(6); i++) particle(level, ParticleTypes.ITEM_SNOWBALL, c.msg.origin().add(c.msg.aim().scale(2)), c.msg.aim().scale(0.8).add(rand(r, 0.3)));
                }
            }
            case CRIMSON_RIFT -> {
                if (c.once(0)) {
                    play(level, t, SoundEvents.WARDEN_SONIC_CHARGE, 3f, 0.6f);
                    play(level, t, SoundEvents.ELDER_GUARDIAN_CURSE, 1.5f, 0.6f);
                }
                if (a < ServerSpell.RIFT_SLASH && a % 2 == 0) {
                    for (int i = 0; i < count(6); i++) {
                        Vec3 p = t.add(rand(r, 10).multiply(1, 0.05, 1));
                        particle(level, dust(0xFF1030, 1.8f), p, new Vec3(0, 0.08 + r.nextDouble() * 0.1, 0));
                    }
                }
                if (a >= ServerSpell.RIFT_SLASH - 4 && c.once(1)) play(level, t, SoundEvents.PLAYER_ATTACK_SWEEP, 3f, 0.5f);
                if (a >= ServerSpell.RIFT_SLASH && c.once(2)) {
                    play(level, t, SoundEvents.TRIDENT_THUNDER, 4f, 0.6f);
                    play(level, t, SoundEvents.WARDEN_SONIC_BOOM, 3f, 0.7f);
                    boom(level, t, 0xFF2030, 1.4f, 0xFF3040);
                    impact(level, t, 1f, 0xFF1A30, 4);
                    shards(level, c, ShardField.Mode.BURST, t, 7, 46, 1.2f, t, 60);
                    for (int i = 0; i < count(60); i++) {
                        Vec3 v = new Vec3(r.nextDouble() - 0.5, r.nextDouble() * 0.9, r.nextDouble() - 0.5).scale(1.6);
                        particle(level, dust(0xFF1A30, 2.4f), t.add(0, 0.5, 0), v);
                    }
                }
            }
            case BLACK_SUN -> {
                Vec3 orb = t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0);
                if (c.once(0)) {
                    play(level, orb, SoundEvents.WITHER_SPAWN, 2.5f, 0.5f);
                    play(level, t, SoundEvents.AMBIENT_CAVE.value(), 3f, 0.6f);
                }
                if (a >= 30 && c.once(1)) play(level, orb, SoundEvents.ENDER_DRAGON_GROWL, 3f, 0.5f);
                if (a >= 30 && a < ServerSpell.SUN_COLLAPSE) {
                    if (a % 20 == 0) play(level, orb, SoundEvents.WARDEN_HEARTBEAT, 4f, 0.5f);
                    if (a % 3 == 0) shards(level, c, ShardField.Mode.PULL, t, 11, 1, 0, orb, 60);
                    for (int i = 0; i < count(5); i++) {
                        Vec3 p = orb.add(rand(r, 14));
                        Vec3 v = orb.subtract(p).normalize().scale(0.6).add(orb.subtract(p).cross(new Vec3(0, 1, 0)).normalize().scale(0.3));
                        particle(level, dust(0xFF3A6A, 2.2f), p, v);
                    }
                }
                if (a >= ServerSpell.SUN_COLLAPSE && c.once(2)) {
                    play(level, orb, SoundEvents.GENERIC_EXPLODE, 4f, 0.5f);
                    play(level, orb, SoundEvents.WARDEN_SONIC_BOOM, 4f, 0.5f);
                    boom(level, orb, 0xFF2A6A, 1.8f, 0xFFFFFF);
                    impact(level, orb, 1f, 0xFF2A6A, 4);
                }
            }
            case DETONATION -> {
                if (c.once(0)) {
                    play(level, t, SoundEvents.BEACON_ACTIVATE, 3f, 0.7f);
                    play(level, t, SoundEvents.RESPAWN_ANCHOR_CHARGE, 2f, 0.6f);
                }
                if (a >= 24 && c.once(1)) play(level, t, SoundEvents.BEACON_POWER_SELECT, 3f, 0.5f);
                if (a < ServerSpell.DETONATE && a % 2 == 0) {
                    for (int i = 0; i < count(4); i++) particle(level, ParticleTypes.END_ROD, t.add(rand(r, 6).multiply(1, 0.02, 1)), new Vec3(0, 0.3, 0));
                }
                if (a >= ServerSpell.DETONATE && c.once(2)) {
                    play(level, t, SoundEvents.GENERIC_EXPLODE, 6f, 0.55f);
                    play(level, t, SoundEvents.LIGHTNING_BOLT_THUNDER, 4f, 0.7f);
                    play(level, t, SoundEvents.DRAGON_FIREBALL_EXPLODE, 4f, 0.6f);
                    boom(level, t, 0xFF9A3A, 2.6f, 0xFFE7C0);
                    impact(level, t, 1f, 0xFFB040, 5);
                    shards(level, c, ShardField.Mode.BURST, t, 6, 50, 1.4f, t, 60);
                    for (int i = 0; i < count(80); i++) particle(level, ParticleTypes.FLAME, t.add(0, 1, 0), rand(r, 0.8).add(0, 0.3, 0));
                }
                if (a > ServerSpell.DETONATE && a < ServerSpell.DETONATE + 60) {
                    // the mushroom: a rising column, then a spreading cap
                    float k = (a - ServerSpell.DETONATE) / 60f;
                    for (int i = 0; i < count(5); i++) {
                        Vec3 p = t.add(rand(r, 1.6).multiply(1, 0, 1)).add(0, 2 + k * 20, 0);
                        particle(level, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, p, new Vec3(0, 0.12, 0));
                    }
                    for (int i = 0; i < count(3); i++) {
                        Vec3 p = t.add(rand(r, 4 + 8 * k).multiply(1, 0, 1)).add(0, 18 + k * 6, 0);
                        particle(level, ParticleTypes.LARGE_SMOKE, p, rand(r, 0.05));
                    }
                    if (a % 3 == 0) particle(level, ParticleTypes.LAVA, t.add(rand(r, 3)), Vec3.ZERO);
                }
            }
            case SINGULARITY -> {
                if (c.once(0)) {
                    play(level, t, SoundEvents.PORTAL_AMBIENT, 3f, 0.5f);
                    play(level, t, SoundEvents.ENDERMAN_TELEPORT, 2f, 0.5f);
                }
                if (a >= 15 && a < ServerSpell.SINGULARITY_IMPLODE) {
                    if (a % 30 == 0) play(level, t, SoundEvents.PORTAL_AMBIENT, 2f, 0.6f);
                    if (a % 4 == 0) shards(level, c, ShardField.Mode.PULL, t, 9, 1, 0, t, 50);
                    for (int i = 0; i < count(8); i++) {
                        Vec3 p = t.add(rand(r, 9));
                        Vec3 in = t.subtract(p);
                        particle(level, i % 2 == 0 ? ParticleTypes.REVERSE_PORTAL : dust(0xB45CFF, 1.6f), p,
                                in.normalize().scale(0.35).add(in.cross(new Vec3(0, 1, 0)).normalize().scale(0.4)));
                    }
                }
                if (a >= ServerSpell.SINGULARITY_IMPLODE && c.once(1)) {
                    play(level, t, SoundEvents.GENERIC_EXPLODE, 4f, 1.4f);
                    play(level, t, SoundEvents.END_PORTAL_SPAWN, 1.5f, 1.2f);
                    boom(level, t, 0xB45CFF, 1.6f, 0xF0E0FF);
                    impact(level, t, 0.9f, 0xB45CFF, 3);
                    for (int i = 0; i < count(70); i++) particle(level, dust(0xD8A8FF, 2f), t, rand(r, 1.2));
                }
            }
            case TEMPEST -> {
                Vec3 b = tempestBase(c, level.getGameTime(), 1f);
                if (c.once(0)) play(level, b, SoundEvents.ILLUSIONER_CAST_SPELL, 2f, 0.6f);
                if (a >= ServerSpell.TEMPEST_END && c.once(5)) {
                    play(level, b, SoundEvents.BREEZE_WIND_CHARGE_BURST, 4f, 0.5f);
                    impact(level, b.add(0, 8, 0), 0.6f, 0xD8E4F4, 2);
                }
                if (a >= ServerSpell.TEMPEST_RISE && a < ServerSpell.TEMPEST_END) {
                    if (c.once(1)) play(level, b, SoundEvents.LIGHTNING_BOLT_THUNDER, 2f, 1.3f);
                    if (a % 20 == 0) {
                        play(level, b, SoundEvents.ELYTRA_FLYING, 3f, 0.5f);
                        play(level, b, SoundEvents.BREEZE_IDLE_AIR, 3f, 0.6f);
                    }
                    if (a % 6 == 0) shards(level, c, ShardField.Mode.ORBIT, b, 6, 1, 0, b, 70);
                    for (int i = 0; i < count(6); i++) {
                        double ang = r.nextDouble() * Math.PI * 2, h = r.nextDouble() * 18;
                        double rad = 1 + h * 0.3;
                        Vec3 p = b.add(Math.cos(ang) * rad, h, Math.sin(ang) * rad);
                        particle(level, i % 2 == 0 ? ParticleTypes.CLOUD : ParticleTypes.POOF, p,
                                new Vec3(-Math.sin(ang), 0.15, Math.cos(ang)).scale(0.5));
                    }
                }
            }
            case REWIND -> {
                Vec3 at = c.msg.origin().subtract(0, 1.6, 0);
                if (c.once(0)) {
                    play(level, at, SoundEvents.BELL_RESONATE, 2f, 0.8f);
                    play(level, at, SoundEvents.BEACON_POWER_SELECT, 2f, 1.4f);
                }
                if (a >= ServerSpell.REWIND_FROM && a <= ServerSpell.REWIND_TO) {
                    if (a % 4 == 0) play(level, at, SoundEvents.NOTE_BLOCK_HAT, 1.2f, 2f - (a - ServerSpell.REWIND_FROM) / 40f);
                    if (a == ServerSpell.REWIND_FROM) shards(level, c, ShardField.Mode.RETURN, at, 12, 40, 0, at, 30);
                    for (int i = 0; i < count(10); i++) {
                        Vec3 p = at.add(rand(r, 14).multiply(1, 0.4, 1)).add(0, 3, 0);
                        particle(level, ParticleTypes.END_ROD, p, at.add(0, 1, 0).subtract(p).scale(0.06));
                    }
                }
                if (a >= ServerSpell.REWIND_TO && c.once(1)) play(level, at, SoundEvents.AMETHYST_BLOCK_RESONATE, 2f, 1.6f);
            }
            case STASIS -> {
                if (c.once(0)) {
                    play(level, t, SoundEvents.BEACON_ACTIVATE, 3f, 0.5f);
                    play(level, t, SoundEvents.BELL_RESONATE, 2f, 0.5f);
                }
                if (a >= ServerSpell.STASIS_FROM && a < ServerSpell.STASIS_TO) {
                    if (a % 20 == 0) play(level, t, SoundEvents.NOTE_BLOCK_HAT, 1.5f, 0.5f);
                    for (int i = 0; i < count(4); i++) {
                        Vec3 p = t.add(rand(r, ServerSpell.STASIS_RADIUS * 0.8));
                        particle(level, ParticleTypes.ENCHANT, p, Vec3.ZERO);
                    }
                }
                if (a >= ServerSpell.STASIS_TO && c.once(1)) {
                    play(level, t, SoundEvents.GLASS_BREAK, 3f, 0.6f);
                    play(level, t, SoundEvents.BELL_RESONATE, 2f, 1.5f);
                    shake(t, 0.6f, 14, 30);
                    impact(level, t, 0.8f, 0x9C7BFF, 2);
                }
            }
            case HORIZON_CLEAVE -> {
                if (c.once(0)) {
                    play(level, t, SoundEvents.ILLUSIONER_CAST_SPELL, 2f, 1.2f);
                    play(level, t, SoundEvents.BELL_RESONATE, 1.5f, 1.4f);
                }
                if (a >= ServerSpell.CLEAVE_FROM && c.once(1)) {
                    play(level, t, SoundEvents.PLAYER_ATTACK_SWEEP, 3f, 0.5f);
                    play(level, t, SoundEvents.WARDEN_SONIC_BOOM, 2.5f, 1.3f);
                    play(level, t, SoundEvents.TRIDENT_THUNDER, 3f, 1.2f);
                    shake(t, 0.9f, 18, 50);
                    impact(level, t, 0.9f, 0xFFE9A0, 3);
                }
                if (a >= ServerSpell.CLEAVE_FROM && a <= ServerSpell.CLEAVE_TO + 6) {
                    float radius = (a - ServerSpell.CLEAVE_FROM) * (float) ServerSpell.CLEAVE_SPEED;
                    for (int i = 0; i < count(26); i++) {
                        double ang = r.nextDouble() * Math.PI * 2;
                        Vec3 p = t.add(Math.cos(ang) * radius, 0, Math.sin(ang) * radius);
                        particle(level, i % 3 == 0 ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.END_ROD, p, new Vec3(Math.cos(ang), 0, Math.sin(ang)).scale(0.2));
                    }
                }
            }
            case STARFALL -> {
                Vec3 sky = t.add(0, ServerSpell.STARFALL_HEIGHT, 0);
                if (c.once(0)) {
                    play(level, t, SoundEvents.BEACON_ACTIVATE, 3f, 0.6f);
                    play(level, sky, SoundEvents.WITHER_SPAWN, 2f, 0.7f);
                }
                if (a >= 20 && a < 70 && a % 2 == 0) shards(level, c, ShardField.Mode.PULL, t, 14, 2, 0, sky, 60);
                if (a >= 70 && a < ServerSpell.STARFALL_FALL) {
                    for (int i = 0; i < count(4); i++) particle(level, ParticleTypes.LAVA, sky.add(rand(r, 4)), Vec3.ZERO);
                }
                if (a >= ServerSpell.STARFALL_FALL && c.once(1)) {
                    play(level, sky, SoundEvents.ENDER_DRAGON_GROWL, 4f, 0.4f);
                    play(level, sky, SoundEvents.FIRECHARGE_USE, 4f, 0.4f);
                }
                if (a >= ServerSpell.STARFALL_FALL && a < ServerSpell.STARFALL_IMPACT) {
                    Vec3 rock = starfallRock(c, a);
                    for (int i = 0; i < count(10); i++) particle(level, i % 2 == 0 ? ParticleTypes.FLAME : ParticleTypes.LARGE_SMOKE, rock.add(rand(r, 4)), new Vec3(0, 0.6, 0));
                }
                if (a >= ServerSpell.STARFALL_IMPACT && c.once(2)) {
                    play(level, t, SoundEvents.GENERIC_EXPLODE, 8f, 0.45f);
                    play(level, t, SoundEvents.LIGHTNING_BOLT_THUNDER, 6f, 0.5f);
                    play(level, t, SoundEvents.WARDEN_SONIC_BOOM, 5f, 0.5f);
                    boom(level, t, 0xFF7A2A, 3.4f, 0xFFD8A0);
                    impact(level, t, 1f, 0xFF6A1A, 6);
                    shards(level, c, ShardField.Mode.BURST, t, 8, 70, 1.7f, t, 70);
                    for (int i = 0; i < count(90); i++) particle(level, ParticleTypes.LAVA, t.add(rand(r, 4)), Vec3.ZERO);
                }
                if (a > ServerSpell.STARFALL_IMPACT && a % 2 == 0) {
                    for (int i = 0; i < count(4); i++) particle(level, ParticleTypes.CAMPFIRE_SIGNAL_SMOKE, t.add(rand(r, 6).multiply(1, 0, 1)), new Vec3(0, 0.1, 0));
                }
            }
            case ZENITH -> {
                Vec3 sun = ServerSpell.zenithSun(c.msg.origin(), t, a);
                float radius = ServerSpell.zenithRadius(a);
                if (c.once(0)) {
                    play(level, sun, SoundEvents.BEACON_ACTIVATE, 4f, 0.4f);
                    play(level, sun, SoundEvents.BLAZE_SHOOT, 3f, 0.4f);
                }
                if (a < ServerSpell.ZENITH_IMPACT) {
                    if (a % 25 == 0) play(level, sun, SoundEvents.FIRE_AMBIENT, 4f, 0.5f);
                    for (int i = 0; i < count(4); i++) {
                        Vec3 dir = rand(r, 1).normalize();
                        particle(level, ParticleTypes.FLAME, sun.add(dir.scale(radius * 1.05)), dir.scale(0.2));
                    }
                    if (a % 2 == 0) FlightLights.flash(sun, 0xFFC040, 2f + radius * 0.2f, radius, radius * 3 + 8, 4);
                }
                if (a >= ServerSpell.ZENITH_DESCEND && c.once(1)) play(level, sun, SoundEvents.ENDER_DRAGON_GROWL, 5f, 0.4f);
                if (a >= ServerSpell.ZENITH_IMPACT && c.once(2)) {
                    play(level, t, SoundEvents.GENERIC_EXPLODE, 10f, 0.4f);
                    play(level, t, SoundEvents.LIGHTNING_BOLT_THUNDER, 8f, 0.4f);
                    play(level, t, SoundEvents.WARDEN_SONIC_BOOM, 6f, 0.4f);
                    play(level, t, SoundEvents.DRAGON_FIREBALL_EXPLODE, 6f, 0.4f);
                    boom(level, t, 0xFFB030, 4.5f, 0xFFF2C0);
                    impact(level, t, 1.2f, 0xFFC233, 7);
                    shards(level, c, ShardField.Mode.BURST, t, 10, 90, 2f, t, 80);
                    for (int i = 0; i < count(120); i++) particle(level, ParticleTypes.FLAME, t.add(0, 2, 0), rand(r, 1.4).add(0, 0.5, 0));
                }
            }
        }
    }

    private static void tickGrips(ClientLevel level) {
        Minecraft mc = Minecraft.getInstance();
        GRIPS.entrySet().removeIf(e -> {
            Entity caster = level.getEntity(e.getKey()), held = level.getEntity(e.getValue());
            if (caster == null || held == null || !held.isAlive()) return true;
            Vec3 hand = caster.getEyePosition().add(caster.getLookAngle().scale(0.6)).add(0, -0.35, 0);
            Vec3 mid = held.position().add(0, held.getBbHeight() * 0.5, 0);
            Vec3 span = mid.subtract(hand);
            int n = count(10);
            for (int i = 0; i < n; i++) {
                double k = level.random.nextDouble();
                Vec3 p = hand.add(span.scale(k)).add(rand(level.random, 0.08 + 0.15 * Math.sin(k * Math.PI)));
                particle(level, dust(Power.TELEKINESIS.color, 0.9f), p, Vec3.ZERO);
            }
            for (int i = 0; i < count(4); i++) {
                double ang = level.random.nextDouble() * Math.PI * 2;
                double rad = held.getBbWidth() * 0.9 + 0.3;
                Vec3 p = mid.add(Math.cos(ang) * rad, (level.random.nextDouble() - 0.5) * held.getBbHeight(), Math.sin(ang) * rad);
                particle(level, ParticleTypes.REVERSE_PORTAL, p, new Vec3(0, 0.02, 0));
            }
            if (mc.player != null && caster == mc.player && level.getGameTime() % 16 == 0) {
                play(level, mid, SoundEvents.AMETHYST_BLOCK_RESONATE, 0.4f, 1.6f);
            }
            return false;
        });
        THROWN.entrySet().removeIf(e -> {
            Entity t = level.getEntity(e.getKey());
            if (t == null || e.getValue() <= 0) return true;
            e.setValue(e.getValue() - 1);
            for (int i = 0; i < count(3); i++) particle(level, dust(Power.TELEKINESIS.color, 1.6f), t.position().add(0, t.getBbHeight() * 0.5, 0).add(rand(level.random, 0.3)), Vec3.ZERO);
            return false;
        });
    }

    private static void thrownImpact(ClientLevel level, Vec3 at, float strength) {
        play(level, at, SoundEvents.GENERIC_EXPLODE, 1.2f, 1.1f);
        impact(level, at, Math.min(0.75f, 0.3f + strength * 0.03f), Power.TELEKINESIS.color, 2);
        FlightLights.flash(at, Power.TELEKINESIS.color, 1.5f, 1f, 6f, 8);
        shake(at, 0.25f, 8, 18);
        for (int i = 0; i < count(24); i++) particle(level, dust(Power.TELEKINESIS.color, 1.8f), at, rand(level.random, 0.4));
        pop(at, Power.TELEKINESIS.color, 4);
    }

    // ------------------------------------------------------------------ positions shared by tick and frame

    private static Vec3 emberHead(Cast c, float a) {
        if (c.impact != null) return c.impact;
        return c.msg.origin().add(c.msg.aim().scale(0.6 + ServerSpell.EMBER_SPEED * Math.max(a, 0)));
    }

    private static Vec3 tempestBase(Cast c, long now, float pt) {
        float k = Mth.clamp((now - c.baseAt + pt) / 5f, 0, 1);
        return c.baseFrom.lerp(c.base, k);
    }

    private static Vec3 starfallRock(Cast c, float a) {
        Vec3 sky = c.target().add(0, ServerSpell.STARFALL_HEIGHT, 0);
        float k = ramp(a, ServerSpell.STARFALL_FALL, ServerSpell.STARFALL_IMPACT);
        return sky.lerp(c.target().add(0, 3, 0), k * k);
    }

    // ------------------------------------------------------------------ frame

    /** Describes this frame's set pieces to the shader. */
    public static void frame(float pt) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        PowerPost.begin();
        if (level == null) return;
        long now = level.getGameTime();
        for (Cast c : CASTS) frameCast(c, now - c.msg.start() + pt, now, pt);
        for (Map.Entry<Integer, Integer> e : GRIPS.entrySet()) {
            Entity held = level.getEntity(e.getValue());
            if (held == null) continue;
            Vec3 mid = held.getPosition(pt).add(0, held.getBbHeight() * 0.5, 0);
            float pulse = 0.55f + 0.15f * Mth.sin((now + pt) * 0.4f);
            PowerPost.add(Kind.SHELL, mid, held.getBbWidth() * 0.8f + held.getBbHeight() * 0.35f + 0.4f, pulse, 0.25f, 0, Power.TELEKINESIS.color, 0);
        }
        POPS.removeIf(p -> now - p.start() > 10);
        for (Pop p : POPS) {
            float k = ramp(now - p.start() + pt, 0, 10);
            PowerPost.add(Kind.SHELL, p.at(), 0.5f + p.size() * k, (1 - k) * 0.9f, 0.45f, 0, p.rgb(), 0);
        }
        PowerPost.render(pt);
    }

    private static void frameCast(Cast c, float a, long now, float pt) {
        Vec3 t = c.target();
        int color = c.msg.power().color;
        float time = (now + pt) / 20f;
        switch (c.msg.power()) {
            case TELEKINESIS -> {
                float k = ramp(a, 0, 8);
                if (k < 1) PowerPost.add(Kind.SHELL, c.msg.origin().add(c.msg.aim().scale(1 + 6 * k)), 1 + 4 * k, (1 - k) * 0.9f, 0.5f, 0, color, 0);
            }
            case EMBER -> {
                if (c.impact == null) {
                    Vec3 head = emberHead(c, a);
                    PowerPost.add(Kind.SUN, head, 0.38f, 1f, 3f, 0.5f, color, 0.8f);
                } else {
                    float k = ramp(now + pt - c.impactAt, 0, 8);
                    PowerPost.add(Kind.SUN, c.impact, 0.5f + 2.2f * smooth(k), 1 - k, 4f, 0.6f, color, 1f);
                    PowerPost.add(Kind.SHELL, c.impact, 1 + 5 * k, (1 - k) * 0.8f, 0.4f, 0, 0xFFC080, 0);
                }
            }
            case FROST -> {
                float k = ramp(a, 0, 10);
                PowerPost.add(Kind.SHELL, c.msg.origin().add(c.msg.aim().scale(2 + 6 * k)), 1.5f + 4 * k, (1 - k) * 0.9f, 0.5f, 0, color, 0);
                Minecraft mc = Minecraft.getInstance();
                if (mc.player != null && mc.player.getId() == c.msg.caster()) PowerPost.domain(6, window(a, 0, 2, 8, 24) * 0.6f);
            }
            case CRIMSON_RIFT -> {
                float in = window(a, 0, 8, 58, 72) * near(t, 40);
                PowerPost.domain(1, in);
                float slash = ramp(a, ServerSpell.RIFT_SLASH - 4, ServerSpell.RIFT_SLASH);
                float split = ramp(a, ServerSpell.RIFT_SLASH, ServerSpell.RIFT_SLASH + 3) * (1 - ramp(a, 52, 66));
                PowerPost.rune(window(a, 4, 14, 46, 58) * near(t, 40), slash, split, 0.62f + (c.msg.seed() & 7) * 0.06f);
                PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 11, window(a, 2, 12, 44, 56), time * 0.25f, 0, 0xFF1A30, 0);
                PowerPost.add(Kind.CAGE, t.add(0, 3, 0), 13, window(a, ServerSpell.RIFT_SLASH, 44, 52, 60), 0.006f, 0, 0xFF2840, 0);
                PowerPost.add(Kind.SHELL, t.add(0, 1, 0), 2 + 22 * ramp(a, 40, 52), window(a, 40, 41, 46, 52), 0.8f, 0, 0xFF3040, 0);
                if (a >= ServerSpell.RIFT_SLASH) PowerPost.whiteout(0xFF2030, 0.45f * (1 - ramp(a, 40, 47)) * near(t, 40));
            }
            case BLACK_SUN -> {
                Vec3 orb = t.add(0, ServerSpell.BLACK_SUN_HEIGHT, 0);
                PowerPost.domain(2, window(a, 0, 30, 116, 132) * near(t, 64));
                float grow = smooth(ramp(a, 8, 32));
                float collapse = ramp(a, ServerSpell.SUN_COLLAPSE - 6, ServerSpell.SUN_COLLAPSE);
                float radius = (0.3f + 5.4f * grow + 0.4f * Mth.sin(a * 0.3f)) * (1 - collapse * 0.85f);
                float amt = ramp(a, 6, 14) * (1 - ramp(a, ServerSpell.SUN_COLLAPSE, ServerSpell.SUN_COLLAPSE + 4));
                PowerPost.add(Kind.HOLE, orb, radius, amt, 0.9f, 0.4f, 0xFF2A6A, 1.1f * ramp(a, 30, 60));
                PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 12, window(a, 0, 20, 100, 115), -time * 0.2f, 2, 0xFF2A6A, 0);
                float s = ramp(a, ServerSpell.SUN_COLLAPSE, ServerSpell.SUN_COLLAPSE + 16);
                PowerPost.add(Kind.SHELL, orb, 1 + 30 * s, (1 - s) * (a >= ServerSpell.SUN_COLLAPSE ? 1 : 0), 1.2f, 0, 0xFFC0D0, 0);
                if (a >= ServerSpell.SUN_COLLAPSE) PowerPost.whiteout(0xFFFFFF, 0.9f * (1 - ramp(a, 110, 118)) * near(orb, 48));
            }
            case DETONATION -> {
                float[] rings = {0.06f, 10f, 18f};
                float[] sizes = {7.5f, 5.5f, 4f};
                for (int i = 0; i < 3; i++) {
                    float in = window(a, i * 6, i * 6 + 10, ServerSpell.DETONATE, ServerSpell.DETONATE + 4);
                    float bright = 1f + 1.5f * ramp(a, 24, ServerSpell.DETONATE);
                    PowerPost.add(Kind.SIGIL, t.add(0, rings[i], 0), sizes[i], in * bright, (i % 2 == 0 ? 1 : -1) * time * (0.4f + i * 0.2f), 0, 0xFFC060, 0);
                }
                float beam = window(a, 24, 30, ServerSpell.DETONATE, ServerSpell.DETONATE + 3);
                PowerPost.add(Kind.PILLAR, t, 0.3f + 0.9f * ramp(a, 24, ServerSpell.DETONATE), beam * 1.4f, 44f, 0, 0xFFD27A, 0);
                if (a >= ServerSpell.DETONATE) {
                    float k = ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 10);
                    float fade = 1 - ramp(a, ServerSpell.DETONATE + 16, ServerSpell.DETONATE + 34);
                    PowerPost.add(Kind.SUN, t.add(0, 1 + 4 * k, 0), 1 + 9 * smooth(k), fade, 2.5f, 1f, 0xFF6A1A, 1.2f * fade);
                    float s = ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 14);
                    PowerPost.add(Kind.SHELL, t.add(0, 1, 0), 2 + 34 * s, 1 - s, 1.4f, 0, 0xFFE0B0, 0);
                    PowerPost.whiteout(0xFFE7C0, 0.95f * (1 - ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 10)) * near(t, 60));
                    PowerPost.domain(5, (1 - ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 36)) * 0.8f * near(t, 40));
                    PowerPost.shimmer((1 - ramp(a, ServerSpell.DETONATE, ServerSpell.DETONATE + 30)) * near(t, 30));
                }
            }
            case SINGULARITY -> {
                float open = smooth(ramp(a, 0, 15));
                float implode = ramp(a, ServerSpell.SINGULARITY_IMPLODE - 5, ServerSpell.SINGULARITY_IMPLODE);
                float radius = (2.1f * open + 0.25f * Mth.sin(a * 0.5f) * open) * (1 - implode * 0.9f);
                float amt = open * (1 - ramp(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 3));
                PowerPost.add(Kind.HOLE, t, radius, amt, 0.8f, 1f, 0xA24BFF, 0.35f + 0.25f * Mth.sin(time * 0.6f));
                PowerPost.add(Kind.SIGIL, groundUnder(t), 6, window(a, 4, 16, 94, 104), time * 0.5f, 0, 0xB45CFF, 0);
                if (a >= ServerSpell.SINGULARITY_IMPLODE) {
                    float s = ramp(a, ServerSpell.SINGULARITY_IMPLODE, ServerSpell.SINGULARITY_IMPLODE + 12);
                    PowerPost.add(Kind.SHELL, t, 1 + 24 * s, 1 - s, 1f, 0, 0xE0C0FF, 0);
                    PowerPost.whiteout(0xF0E0FF, 0.55f * (1 - ramp(a, 100, 106)) * near(t, 30));
                }
            }
            case TEMPEST -> {
                Vec3 b = tempestBase(c, now, pt);
                float rise = smooth(ramp(a, ServerSpell.TEMPEST_RISE - 5, ServerSpell.TEMPEST_RISE + 15));
                float fade = 1 - ramp(a, ServerSpell.TEMPEST_END - 6, ServerSpell.TEMPEST_END + 8);
                PowerPost.add(Kind.SIGIL, b.add(0, 22, 0), 10, window(a, 0, 15, 40, 70), time * 0.3f, 0, 0xDDE8FF, 0);
                PowerPost.add(Kind.SIGIL, b.add(0, 16, 0), 6.5f, window(a, 5, 18, 40, 70), -time * 0.5f, 2, 0xDDE8FF, 0);
                PowerPost.add(Kind.TORNADO, b, 3.4f, rise * fade, 24 * Math.max(rise, 0.15f), 2.2f, 0xD8DCE4, 0);
            }
            case REWIND -> {
                Vec3 at = c.msg.origin().subtract(0, 1.6, 0);
                Minecraft mc = Minecraft.getInstance();
                Entity caster = mc.level == null ? null : mc.level.getEntity(c.msg.caster());
                if (caster != null) at = caster.getPosition(pt);
                float in = window(a, 0, 14, 52, 64);
                PowerPost.add(Kind.SIGIL, at.add(0, 0.06, 0), 14, in * 1.2f, -time * 0.6f, 1, 0xFFD66B, 0);
                PowerPost.add(Kind.SIGIL, at.add(0, 18, 0), 24, in, time * 0.2f, 1, 0xFFD66B, 0);
                PowerPost.domain(4, in * 0.85f * near(at, 40));
                PowerPost.add(Kind.SHELL, at.add(0, 1, 0), 40 * (1 - ramp(a, 20, 52)), window(a, 20, 24, 46, 52) * 0.8f, 1f, 0, 0xFFE8A0, 0);
            }
            case STASIS -> {
                float grow = 1 - (float) Math.pow(1 - ramp(a, 0, ServerSpell.STASIS_FROM), 3);
                float flicker = a > ServerSpell.STASIS_TO - 10 ? 0.75f + 0.25f * Mth.sin(a * 2.5f) : 1f;
                float end = ramp(a, ServerSpell.STASIS_TO, ServerSpell.STASIS_TO + 8);
                float radius = (float) ServerSpell.STASIS_RADIUS * grow * (1 - end);
                PowerPost.add(Kind.BUBBLE, t.add(0, 1, 0), radius, flicker * (1 - end), 0, 0, 0x9C7BFF, 0);
                PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 7, window(a, 0, 10, ServerSpell.STASIS_TO, ServerSpell.STASIS_TO + 6), time * 0.05f, 0, 0xB89CFF, 0);
                if (a >= ServerSpell.STASIS_TO) {
                    PowerPost.add(Kind.SHELL, t.add(0, 1, 0), (float) ServerSpell.STASIS_RADIUS * (1 + end * 0.5f), 1 - end, 1.2f, 0, 0xD8C8FF, 0);
                    PowerPost.whiteout(0xE8E0FF, 0.35f * (1 - ramp(a, ServerSpell.STASIS_TO, ServerSpell.STASIS_TO + 5)) * near(t, 24));
                }
            }
            case HORIZON_CLEAVE -> {
                float charge = window(a, 0, 10, ServerSpell.CLEAVE_FROM + 2, ServerSpell.CLEAVE_FROM + 10);
                PowerPost.add(Kind.SIGIL, t, 3, charge * 1.4f, time * 2.2f, 1, 0xFFF1C9, 0);
                PowerPost.add(Kind.SIGIL, groundUnder(t), 5, charge, -time * 0.8f, 0, 0xFFE4A0, 0);
                if (a >= ServerSpell.CLEAVE_FROM) {
                    float radius = (a - ServerSpell.CLEAVE_FROM) * (float) ServerSpell.CLEAVE_SPEED;
                    float amt = 1 - ramp(a, ServerSpell.CLEAVE_TO, ServerSpell.CLEAVE_TO + 12);
                    PowerPost.add(Kind.BLADE, t, Math.max(radius, 0.5f), amt * 1.2f, 0.1f, 0, 0xFFF1C9, 0);
                    PowerPost.whiteout(0xFFF6E0, 0.12f * (1 - ramp(a, ServerSpell.CLEAVE_FROM, ServerSpell.CLEAVE_FROM + 4)) * near(t, 20));
                }
            }
            case STARFALL -> {
                Vec3 sky = t.add(0, ServerSpell.STARFALL_HEIGHT, 0);
                PowerPost.add(Kind.SIGIL, t.add(0, 0.06, 0), 7, window(a, 0, 10, ServerSpell.STARFALL_FALL, ServerSpell.STARFALL_IMPACT), time * 0.4f, 2, 0xFF7A3A, 0);
                PowerPost.add(Kind.PILLAR, t, 0.25f + 0.5f * ramp(a, 0, 20), window(a, 0, 6, 40, 60) * 1.3f, (float) ServerSpell.STARFALL_HEIGHT + 8, 0, 0xFFF0D0, 0);
                float hole = window(a, 18, 40, ServerSpell.STARFALL_FALL - 6, ServerSpell.STARFALL_FALL + 4);
                PowerPost.add(Kind.HOLE, sky, 1 + 3.2f * smooth(ramp(a, 18, 45)), hole, 0.35f, 0.3f, 0xFFE8C0, 0);
                float gather = smooth(ramp(a, 38, 72));
                if (a < ServerSpell.STARFALL_IMPACT) {
                    Vec3 rock = a < ServerSpell.STARFALL_FALL ? sky : starfallRock(c, a);
                    float heat = ramp(a, 70, ServerSpell.STARFALL_FALL);
                    PowerPost.add(Kind.BOULDER, rock, 0.5f + 4.6f * gather, gather > 0.01f ? 1f : 0f, heat, 0, 0xFF6A1A, 0);
                } else {
                    float k = ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 10);
                    float fade = 1 - ramp(a, ServerSpell.STARFALL_IMPACT + 12, ServerSpell.STARFALL_IMPACT + 27);
                    PowerPost.add(Kind.SUN, t.add(0, 2 + 4 * k, 0), 2 + 10 * smooth(k), fade, 2.5f, 1f, 0xFF5A14, 1.3f * fade);
                    float s = ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 16);
                    PowerPost.add(Kind.SHELL, t.add(0, 1, 0), 2 + 40 * s, 1 - s, 1.6f, 0, 0xFFD0A0, 0);
                    PowerPost.whiteout(0xFFD8A0, 0.9f * (1 - ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 12)) * near(t, 80));
                    PowerPost.domain(5, (1 - ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 27)) * near(t, 50));
                    PowerPost.shimmer((1 - ramp(a, ServerSpell.STARFALL_IMPACT, ServerSpell.STARFALL_IMPACT + 27)) * near(t, 40));
                }
            }
            case ZENITH -> {
                Vec3 sun = ServerSpell.zenithSun(c.msg.origin(), t, a);
                float radius = ServerSpell.zenithRadius(a);
                if (a < ServerSpell.ZENITH_IMPACT) {
                    float heat = 0.3f + 0.7f * ramp(a, 0, ServerSpell.ZENITH_IMPACT);
                    PowerPost.add(Kind.SUN, sun, radius, ramp(a, 0, 6), 0.7f, 0.9f, 0xFF8A10, heat);
                    PowerPost.add(Kind.SIGIL, c.msg.origin().subtract(0, 30, 0).add(0, 0.06, 0), 9, window(a, 0, 15, 90, 120), time * 0.4f, 0, 0xFFC233, 0);
                    PowerPost.domain(5, ramp(a, 20, ServerSpell.ZENITH_IMPACT) * 0.5f * near(sun, 60));
                    PowerPost.shimmer(ramp(a, 40, ServerSpell.ZENITH_IMPACT) * 0.8f * near(sun, 40));
                } else {
                    float k = ramp(a, ServerSpell.ZENITH_IMPACT, ServerSpell.ZENITH_IMPACT + 14);
                    float fade = 1 - ramp(a, ServerSpell.ZENITH_IMPACT + 14, ServerSpell.ZENITH_IMPACT + 40);
                    PowerPost.add(Kind.SUN, t.add(0, 4 + 6 * k, 0), 12 + 14 * smooth(k), fade, 2f, 1.2f, 0xFF7010, 1.5f * fade);
                    float s = ramp(a, ServerSpell.ZENITH_IMPACT, ServerSpell.ZENITH_IMPACT + 18);
                    PowerPost.add(Kind.SHELL, t.add(0, 2, 0), 4 + 56 * s, 1 - s, 2f, 0, 0xFFE0A0, 0);
                    PowerPost.whiteout(0xFFF2C0, (1 - ramp(a, ServerSpell.ZENITH_IMPACT, ServerSpell.ZENITH_IMPACT + 20)) * near(t, 120));
                    PowerPost.domain(5, fade * near(t, 70));
                    PowerPost.shimmer(fade * near(t, 50));
                }
            }
        }
    }

    /** The ground under a point (or the point itself over a void). */
    private static Vec3 groundUnder(Vec3 at) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return at;
        ShardField.BlockHit g = ShardField.ground(mc.level, new Vec3(at.x, at.y, at.z));
        if (g == null) {
            for (int dy = 3; dy < 40; dy += 3) {
                g = ShardField.ground(mc.level, at.subtract(0, dy, 0));
                if (g != null) break;
            }
        }
        return g == null ? at : g.top().add(0, 0.06, 0);
    }

    /** Spells this client is drawing (for the test harness). */
    public static int running() {
        return CASTS.size();
    }

    public static int shards() {
        return ShardField.count();
    }

    public static void clear() {
        CASTS.clear();
        GRIPS.clear();
        THROWN.clear();
        POPS.clear();
        ShardField.clear();
        java.util.Arrays.fill(READY, 0);
        PowerPost.reset();
    }
}
