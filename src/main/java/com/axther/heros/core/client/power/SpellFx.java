package com.axther.heros.core.client.power;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.power.Blast;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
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
 * viewer sees the same beat together, and its gameplay beats ({@code ServerSpell}) land on the same ticks. Each power's
 * own look lives in its signature ({@link Signatures}, {@link SigRegular}, {@link SigCosmic}, {@link SigTime}): every
 * frame it describes light to {@link PowerPost} and draws its shape as world geometry ({@link WorldMarks}); every tick
 * it adds particles, lights, shake and sound.
 */
public final class SpellFx {
    private SpellFx() {}

    static final class Cast {
        final PowerPayloads.Spell msg;
        final RandomSource random;
        final Set<Integer> fired = new HashSet<>();
        Vec3 base, baseFrom;
        /** The shape this cast hits, worked out once (the server works out the same one). */
        Object shape;
        long baseAt;
        Vec3 impact;
        long impactAt = -1;
        int restored = -1;
        /** Where and how a bolt met the world (the server's word). */
        PowerPayloads.Strike strike;
        /** Entities the server says this cast caught (Frost's cone, Stasis's hold), with when. */
        final List<Integer> marked = new ArrayList<>();
        long markedAt = -1;
        /** Stasis: where blows landed on held things. */
        final List<Vec3> notches = new ArrayList<>();
        /** Rewind: real progress (done, total, flying), when the last block landed, whether there was nothing. */
        float done, total, flying;
        long doneAt = -1;
        boolean empty;
        /** Tempest: where the funnel's foot has been (the track it leaves). */
        final List<Vec3> path = new ArrayList<>();
        /** Blocks a shaped look has already sampled (Cleave's cross-sections). */
        final Set<Long> seen = new HashSet<>();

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

        /** How long this cast's look may still need, past its timeline. */
        int tail() {
            return switch (msg.power()) {
                case REWIND -> doneAt >= 0 || empty ? 70 : 20 * 32;
                case STARFALL, ZENITH -> 160;
                default -> 80;
            };
        }
    }

    private static final List<Cast> CASTS = new ArrayList<>();
    private static final Map<Integer, Integer> GRIPS = new HashMap<>();
    private static final long[] READY = new long[Power.values().length];
    private static final int[] TOTAL = new int[Power.values().length];

    // ------------------------------------------------------------------ network

    public static void onSpell(PowerPayloads.Spell msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Cast c = new Cast(msg);
        CASTS.add(c);
        if (CASTS.size() > 24) CASTS.removeFirst();
        if (mc.level.getEntity(msg.caster()) instanceof Player p) Gestures.cast(p, msg.power(), msg.target());
    }

    public static void onBeat(PowerPayloads.Beat msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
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
                    if (c.path.size() < 64) c.path.add(msg.at());
                }
                case PowerPayloads.Beat.RESTORED -> c.restored = Math.round(msg.value());
                case PowerPayloads.Beat.NOTCH -> {
                    if (c.notches.size() < 32) c.notches.add(msg.at());
                    SigTime.notchHit(mc.level, msg.at());
                }
                case PowerPayloads.Beat.PROGRESS -> {
                    c.done = (float) msg.at().x;
                    c.total = (float) msg.at().y;
                    c.flying = (float) msg.at().z;
                }
                case PowerPayloads.Beat.DONE -> {
                    c.doneAt = mc.level.getGameTime();
                    c.done = c.total = msg.value();
                    c.flying = 0;
                }
                case PowerPayloads.Beat.EMPTY -> c.empty = true;
                default -> {}
            }
        }
    }

    public static void onStrike(PowerPayloads.Strike msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        if (msg.power() == Power.TELEKINESIS) {
            SigRegular.thrownImpact(mc.level, msg);
            return;
        }
        for (Cast c : CASTS) {
            if (c.msg.id() != msg.id()) continue;
            c.strike = msg;
            c.impact = msg.at();
            c.impactAt = mc.level.getGameTime();
        }
    }

    public static void onMarked(PowerPayloads.Marked msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        for (Cast c : CASTS) {
            if (c.msg.id() != msg.id()) continue;
            for (int e : msg.entities()) if (!c.marked.contains(e) && c.marked.size() < 256) c.marked.add(e);
            if (c.markedAt < 0) c.markedAt = mc.level.getGameTime();
        }
    }

    public static void onGrip(PowerPayloads.Grip msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        Integer held = GRIPS.remove(msg.caster());
        if (msg.target() >= 0) {
            GRIPS.put(msg.caster(), msg.target());
            SigRegular.gripTaken(mc.level, msg.caster(), msg.target());
            // a grip sends no spell, so the guiding hand is played here
            Entity gripped = mc.level.getEntity(msg.target());
            if (mc.level.getEntity(msg.caster()) instanceof Player p && gripped != null) Gestures.cast(p, Power.TELEKINESIS, gripped.position());
        } else if (held != null) {
            SigRegular.gripReleased(mc.level, msg.caster(), held, msg.thrown());
        }
    }

    public static void onCooldown(PowerPayloads.Cooldown msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        int i = msg.power().ordinal();
        long now = mc.level.getGameTime();
        long left = READY[i] - now;
        // a refused cast re-sends what is left: the sweep carries on where it was instead of starting over
        boolean same = left > 0 && Math.abs(left - msg.ticks()) <= 2;
        READY[i] = now + msg.ticks();
        if (!same) TOTAL[i] = Math.max(1, msg.ticks());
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

    static Map<Integer, Integer> grips() {
        return GRIPS;
    }

    // ------------------------------------------------------------------ helpers

    static float ramp(float a, float from, float to) {
        return Mth.clamp((a - from) / (to - from), 0f, 1f);
    }

    /** In over [in0, in1], out over [out0, out1]. */
    static float window(float a, float in0, float in1, float out0, float out1) {
        return ramp(a, in0, in1) * (1f - ramp(a, out0, out1));
    }

    static float smooth(float x) {
        return x * x * (3 - 2 * x);
    }

    static void play(ClientLevel level, Vec3 at, SoundEvent sound, float volume, float pitch) {
        level.playLocalSound(at.x, at.y, at.z, sound, SoundSource.PLAYERS, volume, pitch, false);
    }

    static void play(ClientLevel level, Vec3 at, Holder<SoundEvent> sound, float volume, float pitch) {
        play(level, at, sound.value(), volume, pitch);
    }

    static double camDist(Vec3 at) {
        return Minecraft.getInstance().gameRenderer.getMainCamera().getPosition().distanceTo(at);
    }

    /** Camera shake falling off over {@code reach} blocks. */
    static void shake(Vec3 at, float intensity, int ticks, float reach) {
        float k = 1f - Mth.clamp((float) camDist(at) / reach, 0f, 1f);
        if (k > 0) ClientFx.addShake(intensity * k * k * PowerClientConfig.shake(), ticks);
    }

    /** How much of a domain the viewer is in: full within {@code radius}, gone past twice it. */
    static float near(Vec3 at, float radius) {
        return 1f - ramp((float) camDist(at), radius, radius * 2);
    }

    static DustParticleOptions dust(int rgb, float size) {
        return new DustParticleOptions(new Vector3f(((rgb >> 16) & 255) / 255f, ((rgb >> 8) & 255) / 255f, (rgb & 255) / 255f), size);
    }

    static void particle(ClientLevel level, ParticleOptions p, Vec3 at, Vec3 v) {
        level.addParticle(p, true, at.x, at.y, at.z, v.x, v.y, v.z);
    }

    static int count(float n) {
        float d = ClientFx.particleDensity();
        float scaled = n * d;
        int whole = (int) scaled;
        return whole + (Math.random() < scaled - whole ? 1 : 0);
    }

    static Vec3 rand(RandomSource r, double scale) {
        return new Vec3(r.nextDouble() - 0.5, r.nextDouble() - 0.5, r.nextDouble() - 0.5).scale(scale * 2);
    }

    static void shards(ClientLevel level, Cast c, ShardField.Mode mode, Vec3 center, float radius, int n, float speed, Vec3 into, int life) {
        if (c.msg.real() && mode != ShardField.Mode.RETURN) return;
        ShardField.spawn(level, mode, center, radius, Math.max(1, Math.round(n * ClientFx.particleDensity())), speed, into, life, c.random);
    }

    /**
     * A radial hit: a few frames of ink (for those near enough to feel it), the world held for a beat, the lens slamming
     * in, shock rings through the air and over the ground, and a wave of dust thrown out along it.
     */
    static void impact(ClientLevel level, Vec3 at, float strength, int tint, int hitStopTicks) {
        float k = strength * near(at, 70);
        if (k <= 0.02f) return;
        if (PowerClientConfig.impactFrames()) PowerPost.impact(at, k, tint);
        if (PowerClientConfig.hitStop() && k > 0.4f && hitStopTicks > 0) ClientFx.hitStop(Math.round(hitStopTicks * Math.min(1f, k)));
        if (PowerClientConfig.fovEffects()) com.axther.heros.core.client.flight.FlightCamera.impactPunch(k);
        com.axther.heros.core.client.fx.FlightPost.shockwave(at.add(0, 1.2, 0), com.axther.heros.core.client.fx.FlightPost.WaveKind.AIR_SHELL,
                12 + 30 * strength, 1.2f * strength, 1.6f, 18 + Math.round(10 * strength));
        com.axther.heros.core.client.fx.FlightPost.shockwave(at.add(0, 0.1, 0), com.axther.heros.core.client.fx.FlightPost.WaveKind.GROUND_WARM,
                10 + 34 * strength, 0.9f * strength, 1.2f, 22 + Math.round(12 * strength));
        if (PowerClientConfig.flashes()) com.axther.heros.core.client.fx.FlightPost.flash(at, 0.5f * strength, 90, 8);
        int n = count(40 + 80 * strength);
        for (int i = 0; i < n; i++) {
            double a = level.random.nextDouble() * Math.PI * 2;
            Vec3 dir = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 p = at.add(dir.scale(1.5 + level.random.nextDouble() * 2)).add(0, 0.3 + level.random.nextDouble() * 1.2, 0);
            particle(level, i % 3 == 0 ? ParticleTypes.CAMPFIRE_COSY_SMOKE : ParticleTypes.POOF, p,
                    dir.scale(0.6 + 1.4 * strength * level.random.nextDouble()).add(0, 0.05, 0));
        }
    }

    /**
     * A shaped hit's beat: the ink frame, the hit-stop and the lens, without the round shock rings and ground dust that
     * belong to a radial blast (a planar cut or a level wafer must not draw an outward ring).
     */
    static void impactFrame(Vec3 at, float strength, int tint, int hitStopTicks) {
        float k = strength * near(at, 70);
        if (k <= 0.02f) return;
        if (PowerClientConfig.impactFrames()) PowerPost.impact(at, k, tint);
        if (PowerClientConfig.hitStop() && k > 0.4f && hitStopTicks > 0) ClientFx.hitStop(Math.round(hitStopTicks * Math.min(1f, k)));
        if (PowerClientConfig.fovEffects()) com.axther.heros.core.client.flight.FlightCamera.impactPunch(k * 0.7f);
    }

    /** A big hit: its light and flash, the shock wave and its delayed boom (and the fireball or mushroom, if it has one). */
    static void blast(ClientLevel level, Cast c, Vec3 at, Blast spec) {
        Nukes.detonate(level, at, spec.scaled(c.msg.scale()), c.msg.seed());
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
            if (a > c.msg.power().duration + c.tail() || a < -40) return true;
            tickCast(level, c, a);
            return false;
        });
        SigRegular.tickGrips(level);
        Charges.tick(level);
        Nukes.tick(level);
        ShardField.tick(level);
        Returns.tick(level);
        Distant.tick(level);
    }

    private static void tickCast(ClientLevel level, Cast c, int a) {
        switch (c.msg.power()) {
            case TELEKINESIS -> SigRegular.shoveTick(level, c, a);
            case EMBER -> SigRegular.emberTick(level, c, a);
            case FROST -> SigRegular.frostTick(level, c, a);
            case CRIMSON_RIFT -> Signatures.riftTick(level, c, a);
            case BLACK_SUN -> SigCosmic.blackSunTick(level, c, a);
            case DETONATION -> Signatures.detonationTick(level, c, a);
            case SINGULARITY -> SigCosmic.singularityTick(level, c, a);
            case TEMPEST -> SigTime.tempestTick(level, c, a);
            case REWIND -> SigTime.rewindTick(level, c, a);
            case STASIS -> SigTime.stasisTick(level, c, a);
            case HORIZON_CLEAVE -> SigTime.cleaveTick(level, c, a);
            case STARFALL -> SigCosmic.starfallTick(level, c, a);
            case ZENITH -> SigCosmic.zenithTick(level, c, a);
        }
    }

    // ------------------------------------------------------------------ frame

    /** Describes this frame's light to the shader. */
    public static void frame(float pt) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        PowerPost.begin();
        if (level == null) return;
        long now = level.getGameTime();
        float time = (now + pt) / 20f;
        for (Cast c : CASTS) {
            PowerPost.scope(c.msg.scale());
            try {
                float a = now - c.msg.start() + pt;
                switch (c.msg.power()) {
                    case TELEKINESIS -> SigRegular.shoveFrame(c, a);
                    case EMBER -> SigRegular.emberFrame(c, a);
                    case FROST -> SigRegular.frostFrame(c, a);
                    case CRIMSON_RIFT -> Signatures.riftFrame(c, a, time);
                    case BLACK_SUN -> SigCosmic.blackSunFrame(c, a, time);
                    case DETONATION -> Signatures.detonationFrame(c, a, time);
                    case SINGULARITY -> SigCosmic.singularityFrame(c, a, time);
                    case TEMPEST -> SigTime.tempestFrame(c, a, time, now, pt);
                    case REWIND -> SigTime.rewindFrame(c, a, time, pt);
                    case STASIS -> SigTime.stasisFrame(c, a, time);
                    case HORIZON_CLEAVE -> SigTime.cleaveFrame(c, a, time);
                    case STARFALL -> SigCosmic.starfallFrame(c, a, time);
                    case ZENITH -> SigCosmic.zenithFrame(c, a, time);
                }
            } finally {
                PowerPost.scope(1f);
            }
        }
        Nukes.frame(now, pt);
        Charges.frame(now, pt);
        SigRegular.gripFrame(level, now, pt);
        PowerPost.render(pt);
    }

    /** Draws every power's world-space shapes (called at the particles stage, depth-tested against the world). */
    public static void marks(com.mojang.blaze3d.vertex.PoseStack pose, Vec3 cam, float pt) {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) return;
        boolean any = !CASTS.isEmpty() || !GRIPS.isEmpty() || SigRegular.hasMarks() || Distant.hasMarks() || Returns.hasMarks();
        if (!any) return;
        long now = level.getGameTime();
        WorldMarks.begin(pose, cam);
        try {
            for (Cast c : CASTS) {
                float a = now - c.msg.start() + pt;
                switch (c.msg.power()) {
                    case TELEKINESIS -> SigRegular.shoveMarks(c, a);
                    case EMBER -> SigRegular.emberMarks(level, c, a);
                    case FROST -> SigRegular.frostMarks(level, c, a, pt);
                    case CRIMSON_RIFT -> Signatures.riftMarks(c, a);
                    case BLACK_SUN -> SigCosmic.blackSunMarks(c, a);
                    case DETONATION -> Signatures.detonationMarks(c, a);
                    case SINGULARITY -> SigCosmic.singularityMarks(c, a);
                    case TEMPEST -> SigTime.tempestMarks(c, a, now, pt);
                    case REWIND -> SigTime.rewindMarks(level, c, a, pt);
                    case STASIS -> SigTime.stasisMarks(level, c, a, pt);
                    case HORIZON_CLEAVE -> SigTime.cleaveMarks(level, c, a);
                    case STARFALL -> SigCosmic.starfallMarks(c, a);
                    case ZENITH -> SigCosmic.zenithMarks(c, a);
                }
            }
            SigRegular.gripMarks(level, now, pt);
            Distant.marks(level, now, pt);
            Returns.marks(now, pt);
        } finally {
            WorldMarks.end();
        }
    }

    /** The ground under a point (or the point itself over a void). */
    static Vec3 groundUnder(Vec3 at) {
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

    /** How many times the newest cast was overcharged (for the test harness). */
    public static float lastScale() {
        return CASTS.isEmpty() ? 0f : CASTS.getLast().msg.scale();
    }

    /** Spells this client is drawing (for the test harness). */
    public static int running() {
        return CASTS.size();
    }

    /** Casts of one power this client is drawing (for the test harness). */
    public static int running(Power power) {
        int n = 0;
        for (Cast c : CASTS) if (c.msg.power() == power) n++;
        return n;
    }

    /** The newest Rewind's real progress: done, total, flying, and whether it finished (for the HUD and the harness). */
    static Cast lastRewind() {
        for (int i = CASTS.size() - 1; i >= 0; i--) if (CASTS.get(i).msg.power() == Power.REWIND) return CASTS.get(i);
        return null;
    }

    public static int shards() {
        return ShardField.count();
    }

    public static void clear() {
        CASTS.clear();
        GRIPS.clear();
        SigRegular.clear();
        ShardField.clear();
        Returns.clear();
        Nukes.clear();
        Charges.clear();
        Distant.clear();
        java.util.Arrays.fill(READY, 0);
        PowerPost.reset();
    }
}
