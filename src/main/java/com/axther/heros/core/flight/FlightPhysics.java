package com.axther.heros.core.flight;

import com.axther.heros.api.service.FlightService;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The flight model, one tick at a time. Pure and deterministic: the client predicts the local player with it, and the
 * server bounds every reported move by {@link #maxSpeed} (the fastest this model can ever move) and a glide by its
 * energy (see {@link FlightManager}). The server never re-runs the model, so flight answers the keys at any ping and
 * still cannot be sped up by a modified client.
 * <ul>
 *   <li>Steady: the wanted velocity points where you look and the body closes the gap at the profile's response; once
 *   moving fast, the path bends toward the look no faster than the turn rate, so a surge draws long arcs.</li>
 *   <li>Sway: speed is kept, the strafe keys carve, diving gains speed and climbing spends it.</li>
 *   <li>Glide: the look bends the path and gravity along it trades height for speed; energy only ever pays out.</li>
 * </ul>
 */
public final class FlightPhysics {
    private FlightPhysics() {}

    public static final double GRAVITY = 0.08;
    /** A sway dive may run this far past its cap. */
    public static final double SWAY_OVERSPEED = 1.25;
    /** Ticks of crouched gathering before the launch, and ticks of the whole takeoff beat. */
    public static final int TAKEOFF_WINDUP = 4;
    public static final int TAKEOFF_TICKS = 16;
    public static final float SURGE_RAMP_UP = 1f / 28f;
    public static final float SURGE_RAMP_DOWN = 1f / 10f;
    /** Extra top speed a fully sustained surge adds, as a share of the surge speed. */
    public static final float SUSTAINED_BONUS = 0.32f;
    /**
     * Sideways acceleration (blocks a tick squared) that banks a flier 45 degrees: the bank is the angle a coordinated
     * turn needs, {@code atan(lateral acceleration / this)}, so the fastest, tightest turns bank hardest.
     */
    public static final double BANK_REFERENCE = 0.06;
    /** How fast the sway style's slow side-to-side roll cycles, radians a tick (about 7 seconds a swing). */
    public static final float SWAY_RATE = 0.045f;
    /** Longest stagger after a blow, in ticks; while it lasts the keys only steer with {@link #STAGGER_GRIP} of their grip. */
    public static final int STAGGER_TICKS = 12;
    public static final double STAGGER_GRIP = 0.22;

    // Steady flight.
    /** Back-key speed as a share of cruise. */
    private static final double REVERSE_SHARE = 0.45;
    /**
     * Between these shares of cruise, steady flight blends from free steering (the velocity eases straight toward the
     * wanted one) into momentum (the path only bends at the turn rate), so speeding up never snaps the handling.
     */
    private static final double MOMENTUM_FROM = 0.55, MOMENTUM_FULL = 0.85;
    /** Above this share of cruise, letting go of forward coasts instead of braking. */
    private static final double COAST_ABOVE = 1.02;
    private static final double HOVER_BREATH = 0.006, HOVER_BREATH_RATE = 0.11;

    // Sway.
    private static final double SWAY_CAP = 1.15;
    /** Below this share of cruise without forward held, sway gives way to a steady hover. */
    private static final double SWAY_MIN_WAY = 0.3;
    /** The least speed sway keeps while thrusting, or coasting level or downhill. */
    private static final double SWAY_KEPT_WAY = 0.35;
    private static final double SWAY_DIVE_GAIN = 0.03;
    private static final float SWAY_CARVE_YAW = 40f, HERO_CARVE_DEGREES = 48f;

    // Takeoff.
    private static final double TAKEOFF_CARRY_DECAY = 0.8, TAKEOFF_DRIFT = 0.1;

    // Glide.
    private static final double GLIDE_STALL = 0.15, GLIDE_CONTROL_RANGE = 0.45;

    /** One tick of motion and bank. {@code takeoffStrength} is the launch speed (config). */
    public static void step(FlightProfile p, FlightBody b, FlightInput in, double takeoffStrength) {
        move(p, b, in, takeoffStrength);
        bank(p, b, in);
    }

    /** One tick of motion only (the client banks separately, after its own adjustments). */
    public static void move(FlightProfile p, FlightBody b, FlightInput in, double takeoffStrength) {
        b.age++;
        boolean heroSway = isHero(p) && in.style() == FlightStyle.SWAY;
        b.carve = Mth.lerp(in.strafe() == 0 ? 0.32f : 0.22f, b.carve, heroSway ? in.strafe() : 0);
        if (Math.abs(b.carve) < 0.001f) b.carve = 0;

        boolean launching = b.takeoff >= 0 && takeoff(b, in, takeoffStrength);
        if (!launching) {
            double vx0 = b.vx, vy0 = b.vy, vz0 = b.vz;
            if (!p.powered()) glide(p, b, in);
            else if (in.style() == FlightStyle.SWAY && !heroReversing(p, in) && swayHolds(p, b, in)) sway(p, b, in);
            else steady(p, b, in);
            if (b.stagger > 0 && p.powered()) {
                // Reeling from a blow: its momentum carries and the keys win control back as the stagger fades.
                double grip = Mth.lerp(1.0 - b.stagger / (double) STAGGER_TICKS, STAGGER_GRIP, 1.0);
                b.vx = vx0 + (b.vx - vx0) * grip;
                b.vy = vy0 + (b.vy - vy0) * grip;
                b.vz = vz0 + (b.vz - vz0) * grip;
            }
            if (b.takeoff > TAKEOFF_WINDUP) {
                // The launch carries through the recovery, the same for every profile.
                double carry = takeoffStrength * Math.pow(TAKEOFF_CARRY_DECAY, b.takeoff - TAKEOFF_WINDUP);
                if (b.vy < carry) b.vy = carry;
                if (++b.takeoff >= TAKEOFF_TICKS) b.takeoff = -1;
            }
        }
        if (b.stagger > 0) b.stagger--;
        clampSpeed(p, b, takeoffStrength);
    }

    /**
     * The push a client should fold into the flight from a change of the player's velocity between two ticks
     * ({@code before}: at the end of the last tick; {@code now}: at the start of this one), or zero. A knockback arrives
     * as the server's velocity replacing the client's, which read literally would also cancel the flight's momentum, so
     * the part that brakes the current path is held to about a third of the speed. A server correction (the position
     * moved too) is not a blow at all.
     */
    public static Vec3 pushFrom(Vec3 before, Vec3 now, boolean positionMoved) {
        if (positionMoved) return Vec3.ZERO;
        Vec3 push = now.subtract(before);
        if (push.lengthSqr() < 0.03 * 0.03) return Vec3.ZERO;
        double speed = before.length();
        if (speed > 0.1) {
            Vec3 along = before.scale(1 / speed);
            double braking = push.dot(along);
            if (braking < 0) push = push.add(along.scale(Math.max(braking, -(speed * 0.35 + 0.1)) - braking));
        }
        return push.length() > 2.0 ? push.normalize().scale(2.0) : push;
    }

    /**
     * A blow, a blast or a launch from outside: the push joins the body's velocity, the flier staggers (longer the
     * harder the push) and rolls away from the side it came from.
     */
    public static void knock(FlightBody b, Vec3 push) {
        double strength = push.length();
        if (strength < 1e-3) return;
        b.vx += push.x;
        b.vy += push.y;
        b.vz += push.z;
        b.stagger = Math.max(b.stagger, (int) Mth.clamp(4 + strength * 14, 4, STAGGER_TICKS));
        double hs = b.horizontalSpeed();
        if (hs > 1e-3) {
            // The push's side relative to the path (positive: pushed to the right).
            double side = (push.x * -b.vz + push.z * b.vx) / hs;
            b.bankVel += (float) Mth.clamp(side * 60, -14, 14);
        }
    }

    /** The crouched gather and the launch. Returns true while the takeoff owns the velocity. */
    private static boolean takeoff(FlightBody b, FlightInput in, double strength) {
        if (b.takeoff < TAKEOFF_WINDUP) {
            // The gather happens on the ground: a takeoff started mid-hop settles back down first.
            b.vx *= 0.5;
            b.vz *= 0.5;
            b.vy = b.grounded ? 0.0 : -0.3;
            b.takeoff++;
            return true;
        }
        if (b.takeoff == TAKEOFF_WINDUP) {
            double yaw = Math.toRadians(in.yaw());
            double drift = TAKEOFF_DRIFT * Math.max(0, in.forward());
            b.vx = -Math.sin(yaw) * drift;
            b.vz = Math.cos(yaw) * drift;
            b.vy = strength;
            b.takeoff++;
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ steady

    private static void steady(FlightProfile p, FlightBody b, FlightInput in) {
        double yaw = Math.toRadians(in.yaw()), pitch = Math.toRadians(in.pitch());
        double cosPitch = Math.cos(pitch);
        double lookX = -Math.sin(yaw) * cosPitch, lookY = -Math.sin(pitch), lookZ = Math.cos(yaw) * cosPitch;
        double flatX = -Math.sin(yaw), flatZ = Math.cos(yaw);
        double rightX = -flatZ, rightZ = flatX;

        rampSurge(b, in.surge() && p.canSurge() && in.forward() > 0);
        double top = Mth.lerp(smooth(b.surge), p.cruise(), p.canSurge() ? p.surge() * sustainedScale(b) : p.cruise());

        // The wanted velocity.
        double tx = 0, ty = 0, tz = 0;
        if (in.forward() > 0) {
            tx = lookX * top;
            ty = lookY * top;
            tz = lookZ * top;
        } else if (in.forward() < 0) {
            double back = p.cruise() * REVERSE_SHARE;
            if (heroReversing(p, in)) {
                // Hero flight backs away along the full look, so looking up while reversing descends.
                tx = -lookX * back;
                ty = -lookY * back;
                tz = -lookZ * back;
            } else {
                tx = -flatX * back;
                tz = -flatZ * back;
            }
        }
        tx += rightX * in.strafe() * p.strafe();
        tz += rightZ * in.strafe() * p.strafe();
        ty += in.vertical() > 0 ? in.vertical() * p.climb() : in.vertical() * p.sink();
        if (in.idle()) ty += Math.sin(b.age * HOVER_BREATH_RATE) * HOVER_BREATH;

        double speed = b.speed();
        double wanted = Math.sqrt(tx * tx + ty * ty + tz * tz);
        // Faster: the profile's acceleration. Letting go above cruise coasts down (a surge carries on for a dozen
        // blocks). Otherwise, including the back key and the takeoff settling, the brake.
        boolean coasting = in.forward() == 0 && speed > p.cruise() * COAST_ABOVE && b.takeoff < 0;
        double k = wanted > speed ? p.accel() : coasting ? p.coast() : p.brake();

        double freeX = b.vx + (tx - b.vx) * k;
        double freeY = b.vy + (ty - b.vy) * k;
        double freeZ = b.vz + (tz - b.vz) * k;
        double momentum = in.forward() > 0 && wanted > 1e-4
                ? smooth((float) ((speed / p.cruise() - MOMENTUM_FROM) / (MOMENTUM_FULL - MOMENTUM_FROM))) : 0;
        if (momentum <= 0) {
            b.vx = freeX;
            b.vy = freeY;
            b.vz = freeZ;
            return;
        }
        // Momentum: the path bends toward the look no faster than the turn rate, and the speed eases on its own.
        Vec3 heading = new Vec3(b.vx / speed, b.vy / speed, b.vz / speed);
        Vec3 dir = rotateToward(heading, new Vec3(tx / wanted, ty / wanted, tz / wanted), Math.toRadians(turnRate(p, speed)));
        Vec3 arc = dir.scale(speed + (wanted - speed) * k);
        b.vx = Mth.lerp(momentum, freeX, arc.x);
        b.vy = Mth.lerp(momentum, freeY, arc.y);
        b.vz = Mth.lerp(momentum, freeZ, arc.z);
    }

    private static boolean isHero(FlightProfile p) {
        return FlightService.HERO.equals(p.id());
    }

    private static boolean heroReversing(FlightProfile p, FlightInput in) {
        return in.forward() < 0 && isHero(p);
    }

    // ------------------------------------------------------------------ sway

    /** Sway needs way on: forward always sways; otherwise it holds while there is speed, then hovers like steady. */
    private static boolean swayHolds(FlightProfile p, FlightBody b, FlightInput in) {
        return in.forward() > 0 || b.speed() > p.cruise() * SWAY_MIN_WAY;
    }

    private static double swayCap(FlightProfile p, float surge) {
        double base = p.cruise() * SWAY_CAP;
        return Mth.lerp(smooth(surge), base, p.canSurge() ? Math.max(base, p.surge()) : base);
    }

    private static void sway(FlightProfile p, FlightBody b, FlightInput in) {
        rampSurge(b, in.surge() && p.canSurge() && in.forward() > 0);
        double cap = swayCap(p, b.surge) * sustainedScale(b);
        double speed = b.speed();
        double yaw = Math.toRadians(in.yaw());
        double pitch = Math.toRadians(in.pitch());
        boolean hero = isHero(p);
        Vec3 dir = speed > 1e-3 ? new Vec3(b.vx / speed, b.vy / speed, b.vz / speed) : new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));

        // Other sources carve by swinging the wanted heading off the look; hero flight carves around its own course.
        double wantYaw = Math.toRadians(in.yaw() + (hero ? 0 : in.strafe() * SWAY_CARVE_YAW));
        Vec3 want = new Vec3(-Math.sin(wantYaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(wantYaw) * Math.cos(pitch));
        double rate = Math.toRadians(p.turn() * 0.8 * Mth.clamp(p.cruise() / Math.max(speed, 1e-3), 0.35, 1.2));
        if (hero && b.carve != 0 && in.forward() > 0) {
            double offset = Math.tan(Math.toRadians(b.carve * HERO_CARVE_DEGREES));
            want = want.add(-Math.cos(yaw) * offset, 0, -Math.sin(yaw) * offset).normalize();
        }
        dir = hero && in.forward() == 0 ? carveCourse(dir, b.carve, in.vertical(), in.yaw(), rate) : rotateToward(dir, want, rate);

        // Height and speed trade: a dive gains, a climb pays.
        speed -= dir.y * SWAY_DIVE_GAIN;
        if (in.forward() > 0) speed += (cap - speed) * p.accel() * 0.35;
        else if (in.forward() < 0) speed *= 0.86;
        else speed *= 0.995;
        speed = Mth.clamp(speed, 0, cap * SWAY_OVERSPEED);
        // Way is kept when thrusting, or coasting level or diving; a coasting climb bleeds into a hover.
        if (in.forward() > 0 || (in.forward() == 0 && dir.y <= 0.05)) speed = Math.max(speed, p.cruise() * SWAY_KEPT_WAY);

        double vx = dir.x * speed, vy = dir.y * speed, vz = dir.z * speed;
        if (!hero || in.forward() != 0) vy += in.vertical() * (in.vertical() > 0 ? p.climb() : p.sink()) * 0.3;
        // Riding the air: a slow side-to-side sway of the path (hero flight holds its line).
        b.swayPhase += SWAY_RATE;
        double drift = hero ? 0 : Math.sin(b.swayPhase) * 0.015;
        b.vx = vx - Math.cos(yaw) * drift;
        b.vy = vy;
        b.vz = vz - Math.sin(yaw) * drift;
    }

    // ------------------------------------------------------------------ glide

    /**
     * A glider: the look bends the path (at the profile's turn rate, less as it slows toward a stall), always a few
     * degrees below the look (about 8 to 1 at the default lift); gravity along the path trades height for speed and
     * back, so a dive builds speed and a pull-up zooms; air drag ({@link #glideDrag}) bleeds it. Near a stall the
     * controls go soft and the nose falls. Energy can only ever be paid out, and is clamped so to be sure.
     */
    private static void glide(FlightProfile p, FlightBody b, FlightInput in) {
        b.surge = Math.max(0, b.surge - SURGE_RAMP_DOWN);
        double energy = 0.5 * (b.vx * b.vx + b.vy * b.vy + b.vz * b.vz);
        double speed = Math.sqrt(2 * energy);
        Vec3 down = new Vec3(0, -1, 0);
        Vec3 dir = speed > 1e-4 ? new Vec3(b.vx / speed, b.vy / speed, b.vz / speed) : down;
        double lift = p.lift();
        double glideAngle = Math.toRadians(4 + (1 - lift) * 20);
        double pitch = Math.toRadians(Mth.clamp(in.pitch(), -60f, 70f)) + glideAngle;
        double yaw = Math.toRadians(in.yaw());
        Vec3 want = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        double control = Mth.clamp((speed - GLIDE_STALL) / GLIDE_CONTROL_RANGE, 0, 1);
        dir = rotateToward(dir, want, Math.toRadians(p.turn() * 0.7 * control));
        if (control < 1) dir = rotateToward(dir, down, Math.toRadians(5 * (1 - control)));
        speed -= GRAVITY * dir.y;
        speed = Math.max(0, speed * (1 - glideDrag(lift, speed)));
        b.setVelocity(dir.scale(speed));
        // Kinetic energy plus height gained this tick may not exceed what the glide had.
        double after = 0.5 * speed * speed + GRAVITY * b.vy;
        if (after > energy && after > 1e-9) {
            double budget = Math.max(0, energy - GRAVITY * Math.max(0, b.vy));
            double kinetic = 0.5 * speed * speed;
            b.scaleVelocity(kinetic > 1e-9 ? Math.sqrt(Math.min(1, budget / kinetic)) : 0);
        }
    }

    /** Share of a glide's speed the air takes each tick: a little always, a lot more fast (a dive tops out near 2). */
    public static double glideDrag(double lift, double speed) {
        return 0.003 + (1 - lift) * 0.008 + 0.0065 * speed * speed;
    }

    // ------------------------------------------------------------------ shared

    private static double sustainedScale(FlightBody b) {
        return 1 + SUSTAINED_BONUS * smooth(b.sustained);
    }

    private static void rampSurge(FlightBody b, boolean surging) {
        b.surge = approach(b.surge, surging ? 1f : 0f, surging ? SURGE_RAMP_UP : SURGE_RAMP_DOWN);
        boolean building = surging && b.surge >= 0.99f && b.stagger == 0;
        b.sustained = approach(b.sustained, building ? 1f : 0f, building ? 1f / 120f : 1f / 18f);
    }

    private static void clampSpeed(FlightProfile p, FlightBody b, double takeoffStrength) {
        if (!p.powered()) return;
        double max = b.takeoff >= 0 ? takeoffCap(p, takeoffStrength) : maxSpeed(p, true);
        double speed = b.speed();
        if (speed > max) b.scaleVelocity(max / speed);
    }

    /**
     * Roll into the turn: a damped spring toward the bank a coordinated turn needs, {@code atan(v * omega / g')}, from
     * the path's speed and turn rate (a fast carve banks hardest, a slow drift barely leans), plus the carve keys and,
     * in sway, a slow side-to-side roll. Also used for fliers seen from outside, from their observed motion.
     */
    public static void bank(FlightProfile p, FlightBody b, float strafe, boolean sway) {
        double hs = b.horizontalSpeed();
        float heading = FlightBody.headingOf(b.velocity(), b.heading);
        float rate = hs > 0.04 ? Mth.wrapDegrees(heading - b.heading) : 0f;
        // Passing straight through a pole flips the compass heading without any lateral turn: fade it out near vertical.
        rate *= smooth((float) ((hs / Math.max(b.speed(), 0.01) - 0.08) / 0.42));
        b.heading = heading;
        b.turnRate = Mth.lerp(0.5f, b.turnRate, rate);
        double lateral = hs * Math.toRadians(b.turnRate);
        float target = (float) Math.toDegrees(Math.atan2(lateral * p.bankGain(), BANK_REFERENCE));
        float speedShare = (float) Mth.clamp(hs / Math.max(0.2, p.powered() ? p.cruise() : 0.8), 0, 1.6);
        target += strafe * (sway ? 0.45f : 0.18f) * p.bankMax() * Math.min(1f, speedShare + 0.3f);
        if (sway) target += Mth.sin(b.swayPhase) * 6f * Math.min(1f, speedShare);
        target = Mth.clamp(target, -p.bankMax(), p.bankMax());
        b.bankVel += (target - b.bank) * 0.16f;
        b.bankVel *= 0.55f;
        b.bank += b.bankVel;
    }

    public static void bank(FlightProfile p, FlightBody b, FlightInput in) {
        boolean sway = in.style() == FlightStyle.SWAY && p.powered();
        bank(p, b, sway && isHero(p) ? b.carve : in.strafe(), sway);
    }

    /**
     * Degrees a tick a moving flier's path may bend: the profile's turn at cruise, less at speed (but less than in
     * proportion, so a surge carve turns slower yet pulls harder sideways than a cruise turn).
     */
    public static double turnRate(FlightProfile p, double speed) {
        return p.turn() * Math.pow(Mth.clamp(p.cruise() / Math.max(speed, 1e-3), 0.3, 1.0), 0.6);
    }

    /** Bends a coasting course by the carve and vertical keys only; looking around leaves momentum alone. */
    public static Vec3 carveCourse(Vec3 direction, float strafe, float vertical, float pilotYaw, double turnRadians) {
        if (strafe == 0 && vertical == 0) return direction;
        Vec3 banked = direction.yRot((float) (-strafe * turnRadians));
        if (strafe != 0 && direction.horizontalDistanceSqr() < 0.0625) {
            // A near-vertical course has no reliable compass bearing: the pilot's right axis starts the turn.
            double pole = 1 - smooth((float) (direction.horizontalDistance() * 4));
            Vec3 right = Vec3.directionFromRotation(0, pilotYaw + 90);
            banked = banked.add(right.scale(strafe * pole * Math.sin(turnRadians))).normalize();
        }
        if (vertical == 0) return banked;
        return rotateToward(banked, new Vec3(0, Math.signum(vertical), 0), Math.abs(vertical) * turnRadians);
    }

    /**
     * Most blocks a tick a profile can move: the sustained surge (or cruise) with the sway overspeed, plus a share of
     * the climb and strafe that can stack on top, under the configured hard limit. The server allows this times its slack.
     */
    public static double maxSpeed(FlightProfile p, boolean surgeAllowed) {
        if (!p.powered()) return 3.5; // a glide is held to its energy instead
        double top = surgeAllowed && p.canSurge() ? p.surge() * (1 + SUSTAINED_BONUS) : p.cruise();
        double model = top * SWAY_OVERSPEED + Math.max(p.climb(), p.sink()) * 0.5 + p.strafe() * 0.3;
        return Math.min(model, FlightConfig.get(FlightConfig.SPEED_LIMIT));
    }

    /** The most a profile moves horizontally a tick without surging (steady with strafe, or a sway dive at cruise). */
    public static double nonSurgeHorizontal(FlightProfile p) {
        return Math.max(Math.sqrt(p.cruise() * p.cruise() + p.strafe() * p.strafe()), p.cruise() * SWAY_CAP * SWAY_OVERSPEED);
    }

    /** Most blocks a tick during the takeoff beat: the launch straight up plus what the profile adds sideways. */
    public static double takeoffCap(FlightProfile p, double strength) {
        return Math.max(maxSpeed(p, true), strength + p.strafe() * 0.3 + 0.1);
    }

    /**
     * How far the body lies forward from upright, in degrees, for a flier moving at this velocity: near upright in a
     * hover or a straight climb, flat at cruise, nose down in a dive.
     */
    public static float lean(FlightProfile p, double vx, double vy, double vz) {
        double hs = Math.sqrt(vx * vx + vz * vz);
        double speed = Math.sqrt(hs * hs + vy * vy);
        double cruise = Math.max(0.2, p.powered() ? p.cruise() : 0.8);
        double f = Mth.clamp((speed - 0.08) / (cruise * 0.85), 0, 1);
        // A slow straight rise or sink keeps the body upright: rising on the jump key is not a dive.
        if (Math.abs(vy) > hs && speed < Math.max(p.climb(), p.sink()) * 1.15 + 0.02) f = 0;
        f = smooth((float) f);
        double pathDown = Math.toDegrees(Math.atan2(-vy, Math.max(hs, 1e-4)));
        double aligned = Mth.clamp(90 + pathDown, 0, 165);
        double upright = 6 + 8 * Mth.clamp(hs / cruise, 0, 1);
        return (float) Math.min(p.leanMax(), Mth.lerp(f, upright, aligned));
    }

    /**
     * How hard a touchdown at velocity {@code v} hits, blocks a tick: the speed into the ground, plus a fifth of the
     * speed along it. A fast skim onto a beach is a skid, a dive into it is an impact.
     */
    public static double landingImpact(Vec3 v) {
        return Math.max(-v.y, 0) + v.horizontalDistance() * 0.2;
    }

    /** Turns unit vector {@code a} toward unit vector {@code b} by at most {@code maxRad}. */
    public static Vec3 rotateToward(Vec3 a, Vec3 b, double maxRad) {
        double dot = Mth.clamp(a.dot(b), -1, 1);
        double angle = Math.acos(dot);
        if (angle <= maxRad || angle < 1e-6) return b;
        Vec3 tangent = b.subtract(a.scale(dot));
        if (tangent.lengthSqr() < 1e-12) {
            // Opposite vectors have no unique arc: turn horizontally, or toward south at a vertical pole.
            tangent = a.horizontalDistanceSqr() > 1e-8 ? new Vec3(-a.z, 0, a.x) : new Vec3(0, -a.z, a.y);
        }
        return a.scale(Math.cos(maxRad)).add(tangent.scale(Math.sin(maxRad) / tangent.length())).normalize();
    }

    public static float approach(float v, float target, float step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }

    /** Smoothstep of {@code t} clamped to 0..1. */
    public static float smooth(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * (3 - 2 * t);
    }
}
