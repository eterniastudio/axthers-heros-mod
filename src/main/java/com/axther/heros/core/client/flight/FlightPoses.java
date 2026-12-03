package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightPayloads.EventKind;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightRegistry;
import com.axther.heros.core.flight.FlightStyle;
import com.axther.heros.core.flight.SonicPower;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

/**
 * How every flier in sight looks, tick by tick: lean, bank, heading, speed, wing phase and mode. The local player reads
 * its own predicted body; others are read from their observed motion (no extra packets). Lean, path and heading are
 * critically damped springs whose half-life grows with the profile's weight, so a heavy flier drifts into a pose and a
 * light one snaps into it without either overshooting. Installed as {@link FlightView} for other renderers.
 * <p>
 * One side effect: when the local player's safe fall (after a flight ends in the air) touches down, the landing beat
 * plays here, because the server tells only the others.
 */
public final class FlightPoses implements FlightView {
    public static final FlightPoses INSTANCE = new FlightPoses();

    /** How long each beat owns the body, in ticks. */
    static final int LAND_TICKS = 10, LAND_HARD_TICKS = 24, TAKEOFF_TICKS = FlightPhysics.TAKEOFF_TICKS, RELEASE_TICKS = 12;
    /** A landing recovery runs this much faster once the player walks off (the avatar clip speeds up to match). */
    static final int RUSH = 3;
    private static final float TICK = 0.05f;
    /** A hard landing at least this strong plays the hero's crater clip, and owns the body for the long beat. */
    public static final float CRATER_STRENGTH = 1.1f;

    static final class Track {
        ResourceLocation source = FlightData.NONE;
        @Nullable FlightProfile profile;
        @Nullable AfterimageMotion afterimage;
        /** Others: a body for running the same bank spring on their observed motion. */
        final FlightBody body = new FlightBody();
        @Nullable Vec3 prevPos;
        Vec3 vel = Vec3.ZERO;
        final Spring leanSpring = new Spring(), pathSpring = new Spring(), headingSpring = new Spring();
        float lean, leanO, bank, bankO, flap, flapO, speed01, speed01O, climb, path, pathO, heading, headingO;
        Mode mode = Mode.NONE;
        int modeTicks;
        boolean airborne;
        int idle;

        // one-off beats
        @Nullable EventKind event;
        int eventTicks = -1;
        float eventStrength;
        /** Horizontal speed (blocks/tick) of the motion going into the current beat. */
        double eventSpeed;
        /** The player walked off during a landing: its recovery is hurried to the standing pose. */
        boolean rush;
        /** Hard stops made so far (the avatar flares on each new one). */
        int brakes;
        /** A one-off gesture for the avatar to play over the pose (taken once). */
        @Nullable String gesture;

        // wings
        int heldWings;
        boolean correction;

        // local safe-fall touchdown
        int sinceSafeFall = 1000;
        boolean wasGrounded = true;

        boolean inEvent() {
            return eventTicks >= 0;
        }

        boolean landing() {
            return inEvent() && (event == EventKind.LAND || event == EventKind.LAND_HARD);
        }
    }

    private final Map<Integer, Track> tracks = new HashMap<>();

    private FlightPoses() {}

    // ------------------------------------------------------------------ FlightView

    @Override
    public Pose pose(int entityId, float pt) {
        Track t = tracks.get(entityId);
        if (t == null || t.mode == Mode.NONE) return Pose.NONE;
        float flap = t.flap < t.flapO ? Mth.lerp(pt, t.flapO, t.flap + 1f) % 1f : Mth.lerp(pt, t.flapO, t.flap);
        return new Pose(t.mode, Mth.lerp(pt, t.leanO, t.lean), Mth.lerp(pt, t.bankO, t.bank),
                Mth.lerp(pt, t.speed01O, t.speed01), flap, t.climb, (t.modeTicks + pt) / 20f, Mth.lerp(pt, t.pathO, t.path));
    }

    // ------------------------------------------------------------------ queries

    /** Body heading (degrees, Minecraft yaw) to draw the flier with, or {@code fallback} when not flying. */
    public float heading(int entityId, float pt, float fallback) {
        Track t = tracks.get(entityId);
        return t == null || t.mode == Mode.NONE ? fallback : Mth.rotLerp(pt, t.headingO, t.heading);
    }

    public ResourceLocation source(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? FlightData.NONE : t.source;
    }

    Vec3 velocity(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? Vec3.ZERO : t.vel;
    }

    /** The hero's sustained travel clip (chosen with hysteresis from the path). */
    public String travelClip(int entityId) {
        Track t = tracks.get(entityId);
        return t == null || t.afterimage == null ? AfterimageMotion.HOVER : t.afterimage.clip;
    }

    /** Observed speed tier; also right for players who come into view mid-surge. */
    public SonicPower sonicPower(int entityId) {
        Track t = tracks.get(entityId);
        if (t == null || t.profile == null || !t.profile.canSurge() || !t.airborne) return SonicPower.CRUISE;
        return SonicPower.at(t.vel.length() / t.profile.surge());
    }

    public int brakes(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? 0 : t.brakes;
    }

    public float eventStrength(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? 0 : t.eventStrength;
    }

    /** How high a skimming flier's hitbox is over the water (blocks), or a large number when not skimming. */
    public static double heightOverWater(Player p) {
        return WaterWake.height(p);
    }

    /** Horizontal speed (blocks/tick) going into the current beat, so a fast touchdown can run itself out. */
    public double eventSpeed(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? 0 : t.eventSpeed;
    }

    /** Whether an entity's landing recovery is being hurried (it walked off). */
    public boolean rushing(int entityId) {
        Track t = tracks.get(entityId);
        return t != null && t.inEvent() && t.rush;
    }

    /** The current one-off beat of an entity (takeoff, landing, release), or null. */
    public @Nullable EventKind event(int entityId) {
        Track t = tracks.get(entityId);
        return t == null || !t.inEvent() ? null : t.event;
    }

    /** The pending gesture of an entity, taken (null when none). */
    public @Nullable String takeGesture(int entityId) {
        Track t = tracks.get(entityId);
        if (t == null || t.gesture == null) return null;
        String g = t.gesture;
        t.gesture = null;
        return g;
    }

    // ------------------------------------------------------------------ input

    /** A hard stop: the back key going down at speed (local), or the server's beat (others). The avatar flares. */
    public static void brake(int entityId) {
        Track t = INSTANCE.tracks.get(entityId);
        if (t != null && t.airborne && !t.inEvent()) t.brakes++;
    }

    /** A one-off gesture over the pose (a flinch on a crash, a sonic break). */
    public static void gesture(int entityId, String name) {
        Track t = INSTANCE.tracks.get(entityId);
        if (t != null) t.gesture = name;
    }

    /** A beat seen or predicted for an entity: it owns the pose for its clip. */
    public static void event(int entityId, EventKind kind, float strength) {
        switch (kind) {
            case TAKEOFF, LAND, LAND_HARD, RELEASE, WATER_ENTRY, WATER_EXIT -> {}
            default -> {
                return;
            }
        }
        Track t = INSTANCE.tracks.computeIfAbsent(entityId, k -> new Track());
        t.event = kind;
        t.eventTicks = 0;
        t.eventStrength = strength;
        t.eventSpeed = t.vel.horizontalDistance();
        t.rush = false;
        // the takeoff clip opens on a downstroke: start the wing beat with it
        if (kind == EventKind.TAKEOFF) t.flap = t.flapO = 0f;
    }

    // ------------------------------------------------------------------ tick

    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            tracks.clear();
            return;
        }
        tracks.entrySet().removeIf(e -> {
            Track t = e.getValue();
            boolean stale = t.mode == Mode.NONE && !t.airborne && !t.inEvent() && t.idle > 40;
            return !(level.getEntity(e.getKey()) instanceof Player) || stale;
        });
        for (Player p : level.players()) {
            FlightData d = p.getData(FlightRegistry.FLIGHT);
            boolean local = p == mc.player;
            boolean mounted = mounted(p);
            boolean airborne = mounted || (local ? FlightController.engaged() : d.airborne);
            Track t = tracks.get(p.getId());
            if (local && t != null) safeFallTouchdown(p, t, d, airborne);
            if (t == null) {
                if (!airborne || (!d.active() && !mounted)) continue;
                t = new Track();
                tracks.put(p.getId(), t);
            }
            update(p, t, d, local, airborne, mounted);
        }
    }

    /**
     * The local player's safe fall touches down: it lands now rather than a round trip later, so the avatar goes
     * straight from the fall into the landing. Counts once, on the tick the feet meet the ground within half a second
     * of that fall, and never over a landing the controller already played.
     */
    private static void safeFallTouchdown(Player p, Track t, FlightData d, boolean airborne) {
        boolean grounded = p.onGround();
        boolean safeFall = d.fading || t.mode == Mode.FALL || (t.event == EventKind.RELEASE && t.inEvent());
        if (!grounded && safeFall) t.sinceSafeFall = 0;
        else if (t.sinceSafeFall < 1000) t.sinceSafeFall++;
        if (grounded && !t.wasGrounded && !airborne && t.sinceSafeFall <= 10 && !t.landing()) {
            event(p.getId(), EventKind.LAND, 0.3f);
            FlightFx.land(p, t.source, false, 0.3f);
            FlightAudio.land(p, t.source, false, 0.3f);
            t.sinceSafeFall = 1000;
        }
        t.wasGrounded = grounded;
    }

    private static void update(Player p, Track t, FlightData d, boolean local, boolean airborne, boolean mounted) {
        adoptSource(t, d, mounted);
        t.leanO = t.lean;
        t.bankO = t.bank;
        t.flapO = t.flap;
        t.speed01O = t.speed01;
        t.headingO = t.heading;
        t.pathO = t.path;

        Vec3 pos = p.position();
        if (t.prevPos == null) {
            // first sight: face the way the player already faces instead of swinging round from south
            t.heading = t.headingO = t.headingSpring.value = Mth.wrapDegrees(p.yBodyRot);
        }
        Vec3 motion = t.prevPos == null ? Vec3.ZERO : pos.subtract(t.prevPos);
        t.prevPos = pos;
        if (motion.lengthSqr() > 64) motion = Vec3.ZERO;
        t.airborne = airborne;
        boolean hero = airborne && FlightService.HERO.equals(t.source);
        if (!hero) t.afterimage = null;
        advanceEvent(p, t, airborne);

        FlightProfile prof = t.profile;
        boolean falling = d.fading && !p.onGround() && !airborne;
        if (prof != null && falling && !t.inEvent()) {
            fall(p, t, motion);
            return;
        }
        if (prof == null || (!airborne && !t.inEvent())) {
            rest(p, t);
            return;
        }
        t.idle = 0;
        fly(p, t, d, prof, local && !mounted, airborne, hero, motion);
        if (prof.flaps()) wings(p, t, prof, airborne);
    }

    private static void adoptSource(Track t, FlightData d, boolean mounted) {
        ResourceLocation src = mounted ? FlightService.MOUNT : d.active() ? d.source : null;
        if (src != null && (!src.equals(t.source) || t.profile == null)) {
            t.source = src;
            t.profile = FlightProfile.of(src);
        }
    }

    private static void advanceEvent(Player p, Track t, boolean airborne) {
        // walking off a landing hurries its recovery (the clip plays faster and still ends on the standing pose)
        if (t.eventTicks > 4 && !airborne && t.event != EventKind.TAKEOFF && p.walkAnimation.speed() > 0.35f) t.rush = true;
        if (t.inEvent()) t.eventTicks += t.rush ? RUSH : 1;
        int length = switch (t.event == null ? EventKind.TAKEOFF : t.event) {
            case LAND_HARD -> !FlightService.HERO.equals(t.source) || t.eventStrength >= CRATER_STRENGTH ? LAND_HARD_TICKS : LAND_TICKS;
            case LAND -> LAND_TICKS;
            case RELEASE -> RELEASE_TICKS;
            default -> TAKEOFF_TICKS;
        };
        if (t.eventTicks > length) {
            t.eventTicks = -1;
            t.rush = false;
        }
    }

    /** The flight ended in the air: the body drifts down upright in its safe fall until the landing beat. */
    private static void fall(Player p, Track t, Vec3 motion) {
        enter(t, Mode.FALL);
        float settle = settleHalfLife(t.profile);
        t.lean = t.leanSpring.follow(0f, settle, TICK);
        t.path = t.pathSpring.follow(0f, settle, TICK);
        t.bank *= 0.8f;
        t.speed01 *= 0.9f;
        t.vel = motion;
        t.climb = (float) motion.y;
        t.heading = turnHeading(t, p.yBodyRot, settle * 1.5f);
        t.idle = 0;
    }

    private static void rest(Player p, Track t) {
        t.mode = Mode.NONE;
        t.lean = t.leanSpring.follow(0f, 0.06f, TICK);
        t.path = t.pathSpring.follow(0f, 0.06f, TICK);
        t.bank *= 0.6f;
        t.idle++;
        t.heading = Mth.wrapDegrees(p.yBodyRot);
        t.headingSpring.value = t.heading;
        t.headingSpring.velocity = 0f;
    }

    private static void fly(Player p, Track t, FlightData d, FlightProfile prof, boolean predicted, boolean airborne, boolean hero, Vec3 motion) {
        if (predicted) {
            t.vel = FlightController.BODY.velocity();
            t.bank = FlightController.BODY.bank;
        } else {
            // observed: smooth the motion and run the same bank spring the pilot's client runs
            t.vel = t.vel.lerp(motion, 0.5);
            t.body.setVelocity(t.vel);
            boolean sway = d.style == FlightStyle.SWAY && prof.powered();
            if (sway) t.body.swayPhase += FlightPhysics.SWAY_RATE;
            FlightPhysics.bank(prof, t.body, 0f, sway);
            t.bank = t.body.bank;
        }
        if (!airborne) t.bank *= 0.7f;
        double speed = t.vel.length();
        double hs = t.vel.horizontalDistance();
        float top = (float) Math.max(prof.powered() ? Math.max(prof.cruise(), prof.surge()) : 1.5, 0.2);
        t.speed01 = Mth.clamp((float) (speed / top), 0f, 1f);
        t.climb = (float) t.vel.y;

        boolean reverse = hero && t.vel.dot(p.getLookAngle()) < -0.06
                && (predicted ? FlightController.lastInput().forward() < 0 : hs < prof.cruise() * 0.7);
        float settle = settleHalfLife(prof);
        float leanTarget = !airborne ? 0f : reverse ? -12f * t.speed01 : FlightPhysics.lean(prof, t.vel.x, t.vel.y, t.vel.z);
        t.lean = t.leanSpring.follow(leanTarget, settle, TICK);
        float pathTarget = airborne && speed > 0.08 ? (float) Math.toDegrees(Math.atan2(-t.vel.y, Math.max(hs, 1e-4))) : 0f;
        t.path = t.pathSpring.follow(pathTarget, settle, TICK);
        // the body faces its path once it moves with purpose, else where the player faces
        boolean purposeful = hs > Math.max(0.12, prof.cruise() * 0.4);
        float face = reverse ? p.getYRot() : purposeful ? FlightBody.headingOf(t.vel, p.yBodyRot) : p.yBodyRot;
        t.heading = turnHeading(t, face, settle * 0.6f);

        Mode mode = pick(t, prof, d, predicted, airborne, speed, hs);
        enter(t, mode);
        if (hero && !t.inEvent()) {
            if (t.afterimage == null) t.afterimage = new AfterimageMotion();
            t.afterimage.tick(p, t, speed, reverse);
        }
    }

    /** Seconds for the pose to close half the gap: light fliers snap, heavy ones drift. */
    private static float settleHalfLife(@Nullable FlightProfile prof) {
        float weight = prof == null ? 0.5f : prof.weight();
        return 0.07f + 0.14f * weight;
    }

    private static float turnHeading(Track t, float face, float halfLife) {
        Spring s = t.headingSpring;
        float target = s.value + Mth.wrapDegrees(face - s.value);
        s.follow(target, halfLife, TICK);
        // keep the stored angle bounded; the spring is relative, so a whole turn is invisible to it
        float wrapped = Mth.wrapDegrees(s.value);
        s.value = wrapped;
        return wrapped;
    }

    private static void enter(Track t, Mode mode) {
        if (mode != t.mode) {
            t.mode = mode;
            t.modeTicks = 0;
        } else {
            t.modeTicks++;
        }
    }

    private static Mode pick(Track t, FlightProfile prof, FlightData d, boolean predicted, boolean airborne, double speed, double hs) {
        if (t.inEvent()) {
            return switch (t.event) {
                case TAKEOFF -> Mode.TAKEOFF;
                // setting down by choice: the body hangs upright a moment for the release gesture
                case RELEASE -> Mode.HOVER;
                default -> Mode.LANDING;
            };
        }
        if (!prof.powered()) return Mode.GLIDE;
        FlightStyle style = predicted ? FlightController.style(d) : d.style;
        double cruise = prof.cruise();
        // each mode holds until its signal clearly drops (hysteresis)
        if (t.lean > (t.mode == Mode.DIVE ? 118 : 128) && speed > cruise * 0.9) return Mode.DIVE;
        if (prof.canSurge() && (speed > cruise * 1.2 || (t.mode == Mode.SURGE && speed > cruise * 1.05))) return Mode.SURGE;
        if (style == FlightStyle.SWAY && hs > cruise * 0.45) return Mode.SWAY;
        if (speed > (t.mode == Mode.CRUISE ? 0.09 : 0.14)) return Mode.CRUISE;
        return Mode.HOVER;
    }

    /**
     * Wing beats for winged profiles: hover and cruise beat (and the takeoff's quick burst), surge, dive, sway and glide
     * hold the wings still, so every flap sound lands on a downstroke. A long glide takes a single correction beat
     * every 3 to 5 seconds.
     */
    private static void wings(Player p, Track t, FlightProfile prof, boolean airborne) {
        boolean gliding = airborne && (t.mode == Mode.GLIDE || t.mode == Mode.SWAY);
        if (gliding && !t.correction && ++t.heldWings > 60 + Math.floorMod(p.getId() * 31 + t.brakes, 40)) {
            t.correction = true;
            t.flap = t.flapO = 0f;
            FlightAudio.flap(p, prof, 0.8f);
            FlightFx.beat(p, t.source);
        }
        if (!gliding) {
            t.heldWings = 0;
            t.correction = false;
        }
        double hs = t.vel.horizontalDistance();
        float rate = switch (t.mode) {
            case TAKEOFF -> 5f;
            case HOVER -> 2.6f;
            case CRUISE -> t.vel.y > 0.08 || hs < 0.15 ? 2.6f : 1.4f + 0.8f * (float) Mth.clamp(prof.cruise() / Math.max(hs, 0.05), 0, 1);
            case GLIDE, SWAY -> t.correction ? 2.6f : 0f;
            default -> 0f;
        };
        if (!airborne && t.mode != Mode.TAKEOFF) rate = 0f;
        float next = t.flap + rate / 20f;
        if (t.correction && next >= 1f) {
            // the single beat is done: wings held again
            t.correction = false;
            t.heldWings = 0;
            t.flap = t.flapO = 0f;
        } else if (rate <= 0f) {
            t.flap = t.flapO = 0f;
        } else {
            if (next >= 1f) {
                FlightAudio.flap(p, prof, t.vel.y > 0.08 || t.mode == Mode.TAKEOFF ? 1.0f : 0.7f);
                FlightFx.beat(p, t.source);
            }
            t.flap = next % 1f;
        }
    }

    public void clear() {
        tracks.clear();
    }

    // ------------------------------------------------------------------ static helpers

    /** A player riding a flying mount (an entity in {@code axthers_heros:flight_mounts}) that is off the ground. */
    public static boolean mounted(Player p) {
        Entity v = p.getVehicle();
        return v != null && v.getType().is(FlightRegistry.MOUNTS) && !v.onGround();
    }

    /** The local player is in the air under flight or on a flying mount. */
    public static boolean localFlying() {
        LocalPlayer p = Minecraft.getInstance().player;
        return p != null && (FlightController.engaged() || mounted(p));
    }

    /** Sources drawn as the jointed flight avatar (the others have their own creature or glide on the regular model). */
    public static boolean avatarSource(ResourceLocation source) {
        return FlightService.HERO.equals(source) || FlightService.LEVITATION.equals(source)
                || FlightService.LICH.equals(source) || FlightService.ASTRAL.equals(source);
    }
}
