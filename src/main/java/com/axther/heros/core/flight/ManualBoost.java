package com.axther.heros.core.flight;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** The manual sonic boost: its speed limit, steering and brake taper, shared by client flight and the server check. */
public final class ManualBoost {
    /** Ticks a boost takes to taper back to sprint speed once it ends. */
    public static final int BRAKE_TICKS = 10;
    /** Ticks of the boost's visual flash. */
    public static final int FLASH_TICKS = 22;
    /** A boost reaches this multiple of the surge speed (under the configured boost limit). */
    private static final double SURGE_MULTIPLE = 3.2;

    private ManualBoost() {}

    public static double limit(FlightProfile profile) {
        return Math.max(FlightPhysics.maxSpeed(profile, true),
                Math.min(FlightConfig.get(FlightConfig.BOOST_SPEED_LIMIT), profile.surge() * SURGE_MULTIPLE));
    }

    /** Flash intensity, 0..1, with {@code ticksLeft} of the flash to go. */
    public static float strength(int ticksLeft) {
        return FlightPhysics.smooth(ticksLeft / (float) FLASH_TICKS);
    }

    /**
     * Turns a boost's course toward the pilot's intent at a bounded rate. Speed is not touched: a boost holds its speed
     * and only its heading bends. Without forward held, looking around leaves the course alone and only the strafe and
     * vertical keys carve.
     */
    public static Vec3 steer(FlightProfile profile, Vec3 course, FlightInput input, float carve, double speed) {
        boolean sway = input.style() == FlightStyle.SWAY;
        double rate = Math.toRadians(FlightPhysics.turnRate(profile, speed) * (sway ? 1.15 : 1.5));
        float strafe = sway ? carve : input.strafe();
        if (input.forward() <= 0) return FlightPhysics.carveCourse(course, strafe, input.vertical(), input.yaw(), rate);
        Vec3 forward = Vec3.directionFromRotation(input.pitch(), input.yaw());
        Vec3 right = Vec3.directionFromRotation(0, input.yaw() + 90);
        Vec3 target = forward.add(right.scale(strafe * (sway ? 0.9 : 0.55))).add(0, input.vertical() * 0.55, 0);
        return FlightPhysics.rotateToward(course, target.normalize(), rate);
    }

    /** Speed during the brake taper: eases from the boost's {@code entry} speed down to {@code normal}. */
    public static double brakeSpeed(double entry, double normal, int ticksLeft) {
        double t = Mth.clamp(ticksLeft / (double) BRAKE_TICKS, 0, 1);
        return Mth.lerp(t * t, normal, Math.max(entry, normal));
    }
}
