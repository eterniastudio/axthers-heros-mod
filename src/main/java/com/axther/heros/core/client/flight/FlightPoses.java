package com.axther.heros.core.client.flight;

import com.axther.heros.core.flight.SonicPower;
import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightRegistry;
import com.axther.heros.core.flight.FlightStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/**
 * How every flier in sight looks, tick by tick: the body's lean and bank, its speed, the wing-beat phase and the
 * current mode, smoothed with the profile's weight so a heavy lich drifts into a pose and a bat snaps into it. The
 * local player reads its own predicted body; others are read from their motion (no extra packets). Installed as
 * {@link FlightView} for other modules' renderers. One side effect: when the local player's safe fall (after a flight
 * ends in the air) touches down, it plays that landing beat here, pose, dust and sound (the server tells only the
 * others), so the faller never waits a round trip for its own landing.
 */
public final class FlightPoses implements FlightView {
    public static final FlightPoses INSTANCE = new FlightPoses();

    /** How long the landing clips own the body after touchdown, in ticks. */
    static final int LAND_TICKS = 10, LAND_HARD_TICKS = 24, TAKEOFF_TICKS = FlightPhysics.TAKEOFF_TICKS, RELEASE_TICKS = 12;

    /** How much faster a landing recovery runs once the player walks off (the avatar clip speeds up to match). */
    static final int RUSH = 3;

    static final class Track {
        ResourceLocation source = FlightData.NONE;
        FlightProfile profile;
        AfterimageMotion afterimage;
        final FlightBody body = new FlightBody();
        Vec3 prevPos;
        Vec3 vel = Vec3.ZERO;
        float lean, leanO, bank, bankO, flap, flapO, speed01, speed01O, climb, path, pathO;
        Mode mode = Mode.NONE;
        int modeTicks;
        int eventTicks = -1;
        /** The player walked off during a landing: its recovery is hurried to the standing pose. */
        boolean rush;
        /** How many hard stops (brake flares) this flier has made (the back key, or the server's beat for others). */
        int brakes;
        /** A one-off gesture to play over the pose (a flinch on a crash), taken by the avatar. */
        String gesture;
        /** Ticks the wings have been held still in a glide, and whether a single correction beat is running. */
        int heldWings;
        boolean correction;
        FlightPayloads.EventKind event;
        float eventStrength;
        boolean airborne;
        int idle;
        /** Heading the body faces (follows the path when moving fast), and last tick's. */
        float heading, headingO;
        /** The local player: ticks since it was last in a safe fall in the air, and whether it stood on the ground. */
        int sinceSafeFall = 1000;
        boolean wasGrounded = true;
    }

    private final Map<Integer, Track> tracks = new HashMap<>();

    private FlightPoses() {}

    // ------------------------------------------------------------------ FlightView

    @Override
    public Pose pose(int entityId, float pt) {
        Track t = tracks.get(entityId);
        if (t == null || t.mode == Mode.NONE) return Pose.NONE;
        float flap = t.flap < t.flapO ? Mth.lerp(pt, t.flapO, t.flap + 1f) % 1f : Mth.lerp(pt, t.flapO, t.flap);
        return new Pose(t.mode, Mth.lerp(pt, t.leanO, t.lean), Mth.lerp(pt, t.bankO, t.bank), Mth.lerp(pt, t.speed01O, t.speed01),
                flap, t.climb, (t.modeTicks + pt) / 20f, Mth.lerp(pt, t.pathO, t.path));
    }

    /** Body heading (degrees, Minecraft yaw) to draw the flier with, or {@code fallback} when not flying. */
    public float heading(int entityId, float pt, float fallback) {
        Track t = tracks.get(entityId);
        if (t == null || t.mode == Mode.NONE) return fallback;
        return Mth.rotLerp(pt, t.headingO, t.heading);
    }

    public ResourceLocation source(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? FlightData.NONE : t.source;
    }

    Vec3 velocity(int entityId) {
        Track track = tracks.get(entityId);
        return track == null ? Vec3.ZERO : track.vel;
    }

    public String travelClip(int entityId) {
        Track track = tracks.get(entityId);
        return track == null || track.afterimage == null ? "anime_hover" : track.afterimage.clip;
    }

    /** A hard stop: the back key going down at speed (local), or the server's beat (others). The avatar flares. */
    public static void brake(int entityId) {
        Track t = INSTANCE.tracks.get(entityId);
        if (t != null && t.airborne && t.eventTicks < 0) t.brakes++;
    }

    /** A one-off gesture over the pose (a flinch on a crash). */
    public static void gesture(int entityId, String name) {
        Track t = INSTANCE.tracks.get(entityId);
        if (t != null) t.gesture = name;
    }

    /** The pending gesture of an entity, taken (null when none). */
    public String takeGesture(int entityId) {
        Track t = tracks.get(entityId);
        if (t == null || t.gesture == null) return null;
        String g = t.gesture;
        t.gesture = null;
        return g;
    }

    /** Observed flight speed also works for players who enter tracking range mid-surge. */
    public SonicPower sonicPower(int entityId) {
        Track t = tracks.get(entityId);
        if (t == null || t.profile == null || !t.profile.canSurge() || !t.airborne) {
            return SonicPower.CRUISE;
        }
        return SonicPower.at(t.vel.length() / t.profile.surge());
    }

    public int brakes(int entityId) {
        Track t = tracks.get(entityId);
        return t == null ? 0 : t.brakes;
    }

    /** Whether an entity's landing recovery is being hurried (it walked off). */
    public float eventStrength(int entityId) {
        Track track = tracks.get(entityId);
        return track == null ? 0 : track.eventStrength;
    }

    public boolean rushing(int entityId) {
        Track t = tracks.get(entityId);
        return t != null && t.eventTicks >= 0 && t.rush;
    }

    /** The current one-off beat of an entity (takeoff, landing) and its age in ticks, or null. */
    public FlightPayloads.EventKind event(int entityId) {
        Track t = tracks.get(entityId);
        return t == null || t.eventTicks < 0 ? null : t.event;
    }

    // ------------------------------------------------------------------ input

    /** A beat seen or predicted for an entity: it owns the pose for its clip. */
    public static void event(int entityId, FlightPayloads.EventKind kind, float strength) {
        if (kind != FlightPayloads.EventKind.TAKEOFF && kind != FlightPayloads.EventKind.LAND && kind != FlightPayloads.EventKind.LAND_HARD
                && kind != FlightPayloads.EventKind.RELEASE) return;
        Track t = INSTANCE.tracks.computeIfAbsent(entityId, k -> new Track());
        t.event = kind;
        t.eventTicks = 0;
        t.rush = false;
        // the takeoff clip opens on a downstroke: start the beat with it
        if (kind == FlightPayloads.EventKind.TAKEOFF) t.flap = t.flapO = 0f;
        t.eventStrength = strength;
    }

    public void tick() {
        Minecraft mc = Minecraft.getInstance();
        ClientLevel level = mc.level;
        if (level == null) {
            tracks.clear();
            return;
        }
        tracks.entrySet().removeIf(e -> {
            Track t = e.getValue();
            return !(level.getEntity(e.getKey()) instanceof Player) || (t.mode == Mode.NONE && !t.airborne && t.eventTicks < 0 && t.idle > 40);
        });
        for (Player p : level.players()) {
            FlightData d = p.getData(FlightRegistry.FLIGHT);
            Track t = tracks.get(p.getId());
            boolean local = p == mc.player;
            boolean mounted = mounted(p);
            boolean airborne = mounted || (local ? FlightController.engaged() : d.airborne);
            boolean falling = d.fading && !p.onGround() && !airborne;
            if (local && t != null) safeFallTouchdown(p, t, d, airborne);
            if (t == null) {
                if (!airborne || (!d.active() && !mounted)) continue;
                t = new Track();
                tracks.put(p.getId(), t);
            }
            update(p, t, d, local, airborne, mounted, falling);
        }
    }

    /**
     * The local player's safe fall touches down: it lands now, not a round trip later when the server's fall ends (the
     * server tells only the others), so the avatar goes straight from the fall into the landing. A safe fall is the
     * synced fade, the fall pose, or a release clip still playing (a set-down a block or two up lands inside it); the
     * touchdown counts once, on the tick the feet meet the ground within half a second of that fall, and never over a
     * landing the controller already played.
     */
    private static void safeFallTouchdown(Player p, Track t, FlightData d, boolean airborne) {
        boolean grounded = p.onGround();
        boolean safeFall = d.fading || t.mode == Mode.FALL
                || (t.event == FlightPayloads.EventKind.RELEASE && t.eventTicks >= 0);
        if (!grounded && safeFall) t.sinceSafeFall = 0;
        else if (t.sinceSafeFall < 1000) t.sinceSafeFall++;
        boolean landing = (t.event == FlightPayloads.EventKind.LAND || t.event == FlightPayloads.EventKind.LAND_HARD) && t.eventTicks >= 0;
        if (grounded && !t.wasGrounded && !airborne && t.sinceSafeFall <= 10 && !landing && t.source != null) {
            event(p.getId(), FlightPayloads.EventKind.LAND, 0.3f);
            FlightFx.land(p, t.source, false, 0.3f);
            FlightAudio.land(p, t.source, false, 0.3f);
            t.sinceSafeFall = 1000;
        }
        t.wasGrounded = grounded;
    }

    private static void update(Player p, Track t, FlightData d, boolean local, boolean airborne, boolean mounted, boolean falling) {
        if (mounted) {
            if (!FlightService.MOUNT.equals(t.source) || t.profile == null) {
                t.source = FlightService.MOUNT;
                t.profile = FlightProfile.of(FlightService.MOUNT);
            }
        } else if (d.active()) {
            if (!d.source.equals(t.source) || t.profile == null) {
                t.source = d.source;
                t.profile = FlightProfile.of(d.source);
            }
        }
        FlightProfile prof = t.profile;
        t.leanO = t.lean;
        t.bankO = t.bank;
        t.flapO = t.flap;
        t.speed01O = t.speed01;
        t.headingO = t.heading;
        t.pathO = t.path;
        Vec3 pos = p.position();
        Vec3 motion = t.prevPos == null ? Vec3.ZERO : pos.subtract(t.prevPos);
        t.prevPos = pos;
        if (motion.lengthSqr() > 64) motion = Vec3.ZERO;
        boolean wasAirborne = t.airborne;
        t.airborne = airborne;
        boolean hero = airborne && FlightService.HERO.equals(t.source);
        if (!hero) t.afterimage = null;
        // walking off a landing hurries its recovery (the clip plays faster and still ends on the standing pose)
        if (t.eventTicks > 4 && !airborne && t.event != FlightPayloads.EventKind.TAKEOFF && p.walkAnimation.speed() > 0.35f) t.rush = true;
        if (t.eventTicks >= 0) t.eventTicks += t.rush ? RUSH : 1;
        int clip = switch (t.event == null ? FlightPayloads.EventKind.TAKEOFF : t.event) {
            case LAND_HARD -> (!FlightService.HERO.equals(t.source) || t.eventStrength >= 1.1f) ? LAND_HARD_TICKS : LAND_TICKS;
            case LAND -> LAND_TICKS;
            case RELEASE -> RELEASE_TICKS;
            default -> TAKEOFF_TICKS;
        };
        if (t.eventTicks > clip) {
            t.eventTicks = -1;
            t.rush = false;
        }
        if (prof != null && falling && t.eventTicks < 0) {
            // the flight ended in the air: the body drifts down upright in its safe fall until the landing beat
            if (t.mode != Mode.FALL) t.modeTicks = 0;
            else t.modeTicks++;
            t.mode = Mode.FALL;
            t.lean *= 0.8f;
            t.bank *= 0.8f;
            t.path *= 0.8f;
            t.speed01 *= 0.9f;
            t.vel = motion;
            t.climb = (float) motion.y;
            t.heading = Mth.approachDegrees(t.heading, p.yBodyRot, 6f);
            t.idle = 0;
            return;
        }
        if (prof == null || (!airborne && t.eventTicks < 0)) {
            t.mode = Mode.NONE;
            t.lean *= 0.6f;
            t.bank *= 0.6f;
            t.idle++;
            t.heading = p.yBodyRot;
            return;
        }
        t.idle = 0;

        if (local && !mounted) {
            t.vel = FlightController.BODY.velocity();
            t.bank = FlightController.BODY.bank;
        } else {
            // others: smooth the observed motion, and run the same bank spring on it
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
        // lean follows the motion, slower for heavier fliers (overlap: the body arrives after the path)
        boolean reverse = hero && t.vel.dot(p.getLookAngle()) < -0.06
                && (local ? FlightController.lastInput().forward() < 0 : hs < prof.cruise() * 0.7);
        float target = !airborne ? 0f : reverse ? -12f * t.speed01 : FlightPhysics.lean(prof, t.vel.x, t.vel.y, t.vel.z);
        float follow = 0.32f - prof.weight() * 0.18f;
        t.lean += (target - t.lean) * follow;
        float pathTarget = airborne && speed > 0.08 ? (float) Math.toDegrees(Math.atan2(-t.vel.y, Math.max(hs, 1e-4))) : 0f;
        t.path += (pathTarget - t.path) * follow;
        // the body faces its path once it moves with purpose, else where the player faces
        float face = reverse ? p.getYRot()
                : hs > Math.max(0.12, prof.cruise() * 0.4) ? FlightBody.headingOf(t.vel, p.yBodyRot) : p.yBodyRot;
        t.heading = Mth.approachDegrees(t.heading, face, 12f + (1 - prof.weight()) * 10f);
        Mode mode = pick(t, prof, d, local, airborne, speed, hs);
        if (mode != t.mode) {
            t.mode = mode;
            t.modeTicks = 0;
        } else {
            t.modeTicks++;
        }
        if (hero && t.eventTicks < 0) {
            if (t.afterimage == null) t.afterimage = new AfterimageMotion();
            t.afterimage.tick(p, t, speed, reverse);
        }
        // wings beat only in the clips that beat (hover and cruise, and the takeoff's burst of three beats in 0.6 s,
        // started on the beat by event()); a surge, a dive, a sway and a glide hold the wings still (flap 0), so every
        // flap sound lands on a downstroke. A long glide or sway takes a single correction beat every 3 to 5 seconds
        // (the renderers show the beating clip while flap is above 0 in a gliding mode).
        if (prof.flaps()) {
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
    }

    private static Mode pick(Track t, FlightProfile prof, FlightData d, boolean local, boolean airborne, double speed, double hs) {
        if (t.eventTicks >= 0) {
            return switch (t.event) {
                case TAKEOFF -> Mode.TAKEOFF;
                // setting down by choice: the body hangs upright a moment for the release gesture
                case RELEASE -> Mode.HOVER;
                default -> Mode.LANDING;
            };
        }
        if (!prof.powered()) return Mode.GLIDE;
        FlightStyle style = local ? FlightController.style(d) : d.style;
        boolean fast = speed > prof.cruise() * 1.2 && prof.canSurge();
        // hysteresis: a mode holds until its signal clearly drops
        if (t.lean > (t.mode == Mode.DIVE ? 118 : 128) && speed > prof.cruise() * 0.9) return Mode.DIVE;
        if (fast || (t.mode == Mode.SURGE && speed > prof.cruise() * 1.05 && prof.canSurge())) return Mode.SURGE;
        if (style == FlightStyle.SWAY && hs > prof.cruise() * 0.45) return Mode.SWAY;
        if (speed > (t.mode == Mode.CRUISE ? 0.09 : 0.14)) return Mode.CRUISE;
        return Mode.HOVER;
    }

    public void clear() {
        tracks.clear();
    }

    /** A player riding a flying mount (an entity in {@code axthers_heros:flight_mounts}) that is off the ground. */
    public static boolean mounted(Player p) {
        var v = p.getVehicle();
        return v != null && v.getType().is(FlightRegistry.MOUNTS) && !v.onGround();
    }

    /** The local player is in the air under hero flight or on a flying mount. */
    public static boolean localFlying() {
        var p = Minecraft.getInstance().player;
        return p != null && (FlightController.engaged() || mounted(p));
    }

    /** Sources drawn as the jointed flight avatar (the others have their own creature or glide on the regular model). */
    public static boolean avatarSource(ResourceLocation source) {
        return FlightService.HERO.equals(source) || FlightService.LEVITATION.equals(source) || FlightService.LICH.equals(source)
                || FlightService.ASTRAL.equals(source);
    }
}
