package com.axther.heros.core.flight;

import com.axther.heros.api.service.FlightService;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/**
 * The flight model, one tick at a time. Pure and deterministic: the client predicts the local player with it, and the
 * server holds every reported move to {@link #maxSpeed} (the fastest this model can ever move, fuzzed by a GameTest) and
 * a glide to its energy (see {@link FlightManager}). The server does not re-run the model on the client's input: it
 * bounds it, so flight answers the keys at any ping and still cannot be sped up by a modified client.
 * <p>
 * Steady: the wanted velocity points where you look (Superman steering) and the body closes the gap at the
 * profile's response; once moving fast, the path may only bend toward the look at the turn rate, slower the faster
 * you go, so a surge draws long arcs instead of snapping. Sway: speed is kept, the strafe keys carve, diving gains
 * speed and climbing spends it. Glide: the look bends the path and gravity along it trades height for speed; energy
 * only ever pays out.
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

    /** One tick. {@code takeoffStrength} is the launch speed (config). */
    public static void step(FlightProfile p, FlightBody b, FlightInput in, double takeoffStrength) {
        move(p, b, in, takeoffStrength);
        bank(p, b, in);
    }

    public static void move(FlightProfile p, FlightBody b, FlightInput in, double takeoffStrength) {
        b.age++;
        boolean fluentHero = FlightService.HERO.equals(p.id()) && in.style() == FlightStyle.SWAY;
        b.carve = Mth.lerp(in.strafe() == 0 ? 0.32f : 0.22f, b.carve, fluentHero ? in.strafe() : 0);
        if (Math.abs(b.carve) < 0.001f) b.carve = 0;
        boolean held = b.takeoff >= 0 && takeoff(p, b, in, takeoffStrength);
        if (!held) {
            double bx = b.vx, by = b.vy, bz = b.vz;
            if (!p.powered()) glide(p, b, in);
            else if (in.style() == FlightStyle.SWAY && !heroReversing(p, in) && swayHolds(p, b, in)) sway(p, b, in);
            else steady(p, b, in);
            if (b.stagger > 0 && p.powered()) {
                // reeling from a blow: the momentum it gave carries, and the keys win control back over the stagger
                double grip = Mth.lerp(1.0 - b.stagger / (double) STAGGER_TICKS, STAGGER_GRIP, 1.0);
                b.vx = bx + (b.vx - bx) * grip;
                b.vy = by + (b.vy - by) * grip;
                b.vz = bz + (b.vz - bz) * grip;
            }
            if (b.takeoff > TAKEOFF_WINDUP) {
                // the launch carries through the recovery, the same for every profile
                double carry = takeoffStrength * Math.pow(0.8, b.takeoff - TAKEOFF_WINDUP);
                if (b.vy < carry) b.vy = carry;
                if (++b.takeoff >= TAKEOFF_TICKS) b.takeoff = -1;
            }
        }
        if (b.stagger > 0) b.stagger--;
        clampSpeed(p, b, takeoffStrength);
    }

    /**
     * The push a client should fold into the flight from a change of the player's velocity between two ticks
     * ({@code before}: the velocity at the end of the last tick; {@code now}: at the start of this one), or zero.
     * A knockback arrives as the server's velocity replacing the client's (the server's copy of a player's motion is
     * little more than the blow), which read literally would also cancel the flight's momentum, so the part of the
     * change that brakes the current path is held to a third of the speed. A server correction (the position moved
     * too: a put-back or a teleport) is not a blow at all.
     */
    public static Vec3 pushFrom(Vec3 before, Vec3 now, boolean positionMoved) {
        if (positionMoved) return Vec3.ZERO;
        Vec3 push = now.subtract(before);
        if (push.lengthSqr() < 0.03 * 0.03) return Vec3.ZERO;
        double speed = before.length();
        if (speed > 0.1) {
            Vec3 along = before.scale(1 / speed);
            double a = push.dot(along);
            if (a < 0) push = push.add(along.scale(Math.max(a, -(speed * 0.35 + 0.1)) - a));
        }
        return push.length() > 2.0 ? push.normalize().scale(2.0) : push;
    }

    /**
     * A blow, a blast or a launch from outside: the push joins the body's velocity, the flier staggers for a moment
     * (longer the harder the push, see {@link #STAGGER_TICKS}) and rolls away from the side it came from.
     */
    public static void knock(FlightBody b, Vec3 push) {
        double s = push.length();
        if (s < 1e-3) return;
        b.vx += push.x;
        b.vy += push.y;
        b.vz += push.z;
        b.stagger = Math.max(b.stagger, (int) Mth.clamp(4 + s * 14, 4, STAGGER_TICKS));
        double hs = b.horizontalSpeed();
        if (hs > 1e-3) {
            // the push's side relative to the path (positive: pushed to the right), and the body rolls with it
            double side = (push.x * -b.vz + push.z * b.vx) / hs;
            b.bankVel += (float) Mth.clamp(side * 60, -14, 14);
        }
    }

    /** The crouched gather and the launch. Returns true while the takeoff owns the velocity. */
    private static boolean takeoff(FlightProfile p, FlightBody b, FlightInput in, double strength) {
        int t = b.takeoff;
        if (t < TAKEOFF_WINDUP) {
            // the gather happens on the ground: a double-tap that left the player mid-hop settles back down first
            b.vx *= 0.5;
            b.vz *= 0.5;
            b.vy = b.grounded ? 0.0 : -0.3;
            b.takeoff++;
            return true;
        }
        if (t == TAKEOFF_WINDUP) {
            double yaw = Math.toRadians(in.yaw());
            b.vx = -Math.sin(yaw) * 0.1 * Math.max(0, in.forward());
            b.vz = Math.cos(yaw) * 0.1 * Math.max(0, in.forward());
            b.vy = strength;
            b.takeoff++;
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ steady

    static void steady(FlightProfile p, FlightBody b, FlightInput in) {
        double yaw = Math.toRadians(in.yaw()), pitch = Math.toRadians(in.pitch());
        double cp = Math.cos(pitch);
        double lx = -Math.sin(yaw) * cp, ly = -Math.sin(pitch), lz = Math.cos(yaw) * cp;
        double fx = -Math.sin(yaw), fz = Math.cos(yaw);
        double rx = -fz, rz = fx;
        boolean surging = in.surge() && p.canSurge() && in.forward() > 0;
        rampSurge(b, surging);
        double top = Mth.lerp(smooth(b.surge), p.cruise(), p.canSurge() ? p.surge() * (1 + SUSTAINED_BONUS * smooth(b.sustained)) : p.cruise());

        double tx = 0, ty = 0, tz = 0;
        if (in.forward() > 0) {
            tx = lx * top;
            ty = ly * top;
            tz = lz * top;
        } else if (in.forward() < 0) {
            double back = p.cruise() * 0.45;
            if (heroReversing(p, in)) {
                tx = -lx * back;
                ty = -ly * back;
                tz = -lz * back;
            } else {
                tx = -fx * back;
                tz = -fz * back;
            }
        }
        tx += rx * in.strafe() * p.strafe();
        tz += rz * in.strafe() * p.strafe();
        ty += in.vertical() > 0 ? in.vertical() * p.climb() : in.vertical() * p.sink();
        if (in.idle()) ty += Math.sin(b.age * 0.11) * 0.006; // a hover breathes

        double speed = b.speed();
        double tspeed = Math.sqrt(tx * tx + ty * ty + tz * tz);
        // speeding up at the profile's acceleration; letting go of forward above cruise coasts down (a surge carries on
        // for a dozen blocks); below cruise, on the back key and through the takeoff beat (the launch settles), the brake
        boolean coasting = in.forward() == 0 && speed > p.cruise() * 1.02 && b.takeoff < 0;
        double k = tspeed > speed ? p.accel() : coasting ? p.coast() : p.brake();
        if (in.forward() > 0 && speed > p.cruise() * 0.7 && tspeed > 1e-4) {
            // momentum: the path bends toward the look no faster than the turn rate
            double rate = Math.toRadians(turnRate(p, speed));
            Vec3 dir = rotateToward(new Vec3(b.vx / speed, b.vy / speed, b.vz / speed), new Vec3(tx / tspeed, ty / tspeed, tz / tspeed), rate);
            double mag = speed + (tspeed - speed) * k;
            b.setVelocity(dir.scale(mag));
        } else {
            b.vx += (tx - b.vx) * k;
            b.vy += (ty - b.vy) * k;
            b.vz += (tz - b.vz) * k;
        }
    }

    private static boolean heroReversing(FlightProfile p, FlightInput in) {
        return in.forward() < 0 && FlightService.HERO.equals(p.id());
    }

    // ------------------------------------------------------------------ sway

    /**
     * Sway needs way on: forward always sways; letting go or braking keeps swaying while there is speed, and a flier
     * slower than a third of cruise who is not pushing forward hovers like steady flight.
     */
    static boolean swayHolds(FlightProfile p, FlightBody b, FlightInput in) {
        return in.forward() > 0 || b.speed() > p.cruise() * 0.3;
    }

    static double swayCap(FlightProfile p, float surge) {
        double base = p.cruise() * 1.15;
        return Mth.lerp(smooth(surge), base, p.canSurge() ? Math.max(base, p.surge()) : base);
    }

    static void sway(FlightProfile p, FlightBody b, FlightInput in) {
        boolean surging = in.surge() && p.canSurge() && in.forward() > 0;
        rampSurge(b, surging);
        double cap = swayCap(p, b.surge) * (1 + SUSTAINED_BONUS * smooth(b.sustained));
        double speed = b.speed();
        double yaw = Math.toRadians(in.yaw());
        Vec3 dir = speed > 1e-3 ? new Vec3(b.vx / speed, b.vy / speed, b.vz / speed) : new Vec3(-Math.sin(yaw), 0, Math.cos(yaw));
        // the strafe keys swing the wanted heading off the look: a banked carve
        boolean hero = FlightService.HERO.equals(p.id());
        double wantYaw = Math.toRadians(in.yaw() + (hero ? 0 : in.strafe() * 40f));
        double pitch = Math.toRadians(in.pitch());
        Vec3 want = new Vec3(-Math.sin(wantYaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(wantYaw) * Math.cos(pitch));
        double rate = Math.toRadians(p.turn() * 0.8 * Mth.clamp(p.cruise() / Math.max(speed, 1e-3), 0.35, 1.2));
        if (hero && b.carve != 0 && in.forward() > 0) {
            double offset = Math.tan(Math.toRadians(b.carve * 48));
            want = want.add(-Math.cos(yaw) * offset, 0, -Math.sin(yaw) * offset).normalize();
        }
        if (hero && in.forward() == 0) dir = carveCourse(dir, b.carve, in.vertical(), in.yaw(), rate);
        else dir = rotateToward(dir, want, rate);
        // height and speed trade: a dive gains, a climb pays
        speed += -dir.y * 0.03;
        if (in.forward() > 0) speed += (cap - speed) * p.accel() * 0.35;
        else if (in.forward() < 0) speed *= 0.86;
        else speed *= 0.995;
        speed = Mth.clamp(speed, 0, cap * SWAY_OVERSPEED);
        // way is kept when level or diving; a climb with no thrust bleeds it until the flier drops into a hover
        if (in.forward() > 0 || (in.forward() == 0 && dir.y <= 0.05)) speed = Math.max(speed, p.cruise() * 0.35);
        double vx = dir.x * speed, vy = dir.y * speed, vz = dir.z * speed;
        if (!hero || in.forward() != 0) vy += in.vertical() * (in.vertical() > 0 ? p.climb() : p.sink()) * 0.3;
        // riding the air: a slow side-to-side sway of the path
        b.swayPhase += SWAY_RATE;
        double sway = hero ? 0 : Math.sin(b.swayPhase) * 0.015;
        vx += -Math.cos(yaw) * sway;
        vz += -Math.sin(yaw) * sway;
        b.vx = vx;
        b.vy = vy;
        b.vz = vz;
    }

    // ------------------------------------------------------------------ glide

    /**
     * A glider: the look bends the path (at the profile's turn rate, less as the glider slows toward a stall), always
     * a few degrees below the look (the glide ratio, about 8 to 1 at the default lift); gravity along the path trades
     * height for speed and back, so a dive builds speed and a pull-up zooms; air drag ({@link #glideDrag}) bleeds it.
     * Below about 0.6 blocks a tick the controls go soft and the nose falls. Energy can only ever be paid out (and is
     * clamped so, to be sure).
     */
    static void glide(FlightProfile p, FlightBody b, FlightInput in) {
        b.surge = Math.max(0, b.surge - SURGE_RAMP_DOWN);
        double e0 = 0.5 * (b.vx * b.vx + b.vy * b.vy + b.vz * b.vz);
        double speed = Math.sqrt(2 * e0);
        Vec3 dir = speed > 1e-4 ? new Vec3(b.vx / speed, b.vy / speed, b.vz / speed) : new Vec3(0, -1, 0);
        double lift = p.lift();
        double sink = Math.toRadians(4 + (1 - lift) * 20);
        double pitch = Math.toRadians(Mth.clamp(in.pitch(), -60f, 70f)) + sink;
        double yaw = Math.toRadians(in.yaw());
        Vec3 want = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
        double control = Mth.clamp((speed - 0.15) / 0.45, 0, 1);
        dir = rotateToward(dir, want, Math.toRadians(p.turn() * 0.7 * control));
        if (control < 1) dir = rotateToward(dir, new Vec3(0, -1, 0), Math.toRadians(5 * (1 - control)));
        speed -= GRAVITY * dir.y;
        speed = Math.max(0, speed * (1 - glideDrag(lift, speed)));
        b.setVelocity(dir.scale(speed));
        // energy: kinetic + height gained this tick may not exceed what the glide had (it only ever pays out)
        double e1 = 0.5 * speed * speed + GRAVITY * b.vy;
        if (e1 > e0 && e1 > 1e-9) {
            double budget = Math.max(0, e0 - GRAVITY * Math.max(0, b.vy));
            double kin = 0.5 * speed * speed;
            double k = kin > 1e-9 ? Math.sqrt(Math.min(1, budget / kin)) : 0;
            b.vx *= k;
            b.vy *= k;
            b.vz *= k;
        }
    }

    /** Share of a glide's speed the air takes each tick: a little always, a lot more fast (a dive tops out near 2). */
    public static double glideDrag(double lift, double speed) {
        return 0.003 + (1 - lift) * 0.008 + 0.0065 * speed * speed;
    }

    // ------------------------------------------------------------------ shared

    public static final float SUSTAINED_BONUS = 0.32f;

    private static void rampSurge(FlightBody b, boolean surging) {
        b.surge = approach(b.surge, surging ? 1f : 0f, surging ? SURGE_RAMP_UP : SURGE_RAMP_DOWN);
        boolean building = surging && b.surge >= 0.99f && b.stagger == 0;
        b.sustained = approach(b.sustained, building ? 1f : 0f, building ? 1f / 120f : 1f / 18f);
    }

    static void clampSpeed(FlightProfile p, FlightBody b, double takeoffStrength) {
        if (!p.powered()) return;
        double max = b.takeoff >= 0 ? takeoffCap(p, takeoffStrength) : maxSpeed(p, true);
        double s = b.speed();
        if (s > max) {
            double k = max / s;
            b.vx *= k;
            b.vy *= k;
            b.vz *= k;
        }
    }

    /**
     * Roll into the turn: a damped spring toward the bank a coordinated turn needs, {@code atan(v * omega / g')}, from
     * the path's speed and turn rate (so a fast carve banks hardest and a slow drift barely leans), plus the carve keys
     * and, in sway, a slow side-to-side roll. Also used for fliers seen from outside, from their observed motion.
     */
    public static void bank(FlightProfile p, FlightBody b, float strafe, boolean sway) {
        double hs = b.horizontalSpeed();
        float h = FlightBody.headingOf(b.velocity(), b.heading);
        float rate = hs > 0.04 ? Mth.wrapDegrees(h - b.heading) : 0f;
        // Crossing straight through a pole flips compass heading without a lateral turn.
        rate *= smooth((float)((hs / Math.max(b.speed(), 0.01) - 0.08) / 0.42));
        b.heading = h;
        b.turnRate = Mth.lerp(0.5f, b.turnRate, rate);
        double lateral = hs * Math.toRadians(b.turnRate);
        float target = (float) Math.toDegrees(Math.atan2(lateral * p.bankGain(), BANK_REFERENCE));
        float sf = (float) Mth.clamp(hs / Math.max(0.2, p.powered() ? p.cruise() : 0.8), 0, 1.6);
        target += strafe * (sway ? 0.45f : 0.18f) * p.bankMax() * Math.min(1f, sf + 0.3f);
        if (sway) target += Mth.sin(b.swayPhase) * 6f * Math.min(1f, sf);
        target = Mth.clamp(target, -p.bankMax(), p.bankMax());
        b.bankVel += (target - b.bank) * 0.16f;
        b.bankVel *= 0.55f;
        b.bank += b.bankVel;
    }

    public static void bank(FlightProfile p, FlightBody b, FlightInput in) {
        boolean fluent = in.style() == FlightStyle.SWAY && p.powered();
        bank(p, b, fluent && FlightService.HERO.equals(p.id()) ? b.carve : in.strafe(), fluent);
    }

    /**
     * How many degrees a tick a moving flier's path may bend: the profile's turn at cruise, less at speed (but less
     * than in proportion, so a surge carve turns slower yet pulls harder sideways than a cruise turn).
     */
    public static double turnRate(FlightProfile p, double speed) {
        return p.turn() * Math.pow(Mth.clamp(p.cruise() / Math.max(speed, 1e-3), 0.3, 1.0), 0.6);
    }

    /** Bank relative to the current course while coasting. Looking around leaves momentum alone. */
    public static Vec3 carveCourse(Vec3 direction, float strafe, float vertical, float pilotYaw, double turnRadians) {
        if (strafe == 0 && vertical == 0) return direction;
        Vec3 banked = direction.yRot((float)(-strafe * turnRadians));
        if (strafe != 0 && direction.horizontalDistanceSqr() < 0.0625) {
            // A straight dive has no compass bearing. Let the pilot's right axis start the turn.
            double pole = 1 - smooth((float)(direction.horizontalDistance() * 4));
            Vec3 right = Vec3.directionFromRotation(0, pilotYaw + 90);
            banked = banked.add(right.scale(strafe * pole * Math.sin(turnRadians))).normalize();
        }
        if (vertical == 0) return banked;
        return rotateToward(banked, new Vec3(0, Math.signum(vertical), 0), Math.abs(vertical) * turnRadians);
    }

    /**
     * Most blocks a tick a profile can move: the surge (or cruise) with the sway overspeed, plus a share of the
     * climb and strafe that can stack on top. The server allows this times its slack.
     */
    public static double maxSpeed(FlightProfile p, boolean surgeAllowed) {
        if (!p.powered()) return 3.5; // a glide is held to its energy instead (FlightManager)
        double top = surgeAllowed && p.canSurge() ? p.surge() * (1 + SUSTAINED_BONUS) : p.cruise();
        double model = top * SWAY_OVERSPEED + Math.max(p.climb(), p.sink()) * 0.5 + p.strafe() * 0.3;
        // the server's hard ceiling (chunks must keep up)
        return Math.min(model, FlightConfig.get(FlightConfig.SPEED_LIMIT));
    }

    /** The most a profile moves horizontally a tick without surging (steady with strafe, or a sway dive at cruise). */
    public static double nonSurgeHorizontal(FlightProfile p) {
        return Math.max(Math.sqrt(p.cruise() * p.cruise() + p.strafe() * p.strafe()), p.cruise() * 1.15 * SWAY_OVERSPEED);
    }

    /**
     * Most blocks a tick during the takeoff beat: the launch (straight up) with whatever the profile adds sideways on
     * top. The server allows this times its slack for a while after a takeoff.
     */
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
        // a slow straight rise or sink keeps the body upright (rising on the jump key is not a dive)
        if (Math.abs(vy) > hs && speed < Math.max(p.climb(), p.sink()) * 1.15 + 0.02) f = 0;
        f = smooth((float) f);
        double pathDown = Math.toDegrees(Math.atan2(-vy, Math.max(hs, 1e-4)));
        double aligned = Mth.clamp(90 + pathDown, 0, 165);
        double upright = 6 + 8 * Mth.clamp(hs / cruise, 0, 1);
        return (float) Math.min(p.leanMax(), Mth.lerp(f, upright, aligned));
    }

    /** Turns unit vector {@code a} toward unit vector {@code b} by at most {@code maxRad}. */
    public static Vec3 rotateToward(Vec3 a, Vec3 b, double maxRad) {
        double dot = Mth.clamp(a.dot(b), -1, 1);
        double ang = Math.acos(dot);
        if (ang <= maxRad || ang < 1e-6) return b;
        Vec3 tangent = b.subtract(a.scale(dot));
        if (tangent.lengthSqr() < 1e-12) {
            // Opposite targets have no unique arc. Use a horizontal turn, or south at a vertical pole.
            tangent = a.horizontalDistanceSqr() > 1e-8 ? new Vec3(-a.z, 0, a.x) : new Vec3(0, -a.z, a.y);
        }
        return a.scale(Math.cos(maxRad)).add(tangent.scale(Math.sin(maxRad) / tangent.length())).normalize();
    }

    public static float approach(float v, float target, float step) {
        return v < target ? Math.min(target, v + step) : Math.max(target, v - step);
    }

    public static float smooth(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * (3 - 2 * t);
    }
}
