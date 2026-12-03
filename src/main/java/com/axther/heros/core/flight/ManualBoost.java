package com.axther.heros.core.flight;

import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Speed limit and brake timing shared by client flight and server movement validation. */
public final class ManualBoost {
    public static final int BRAKE_TICKS = 10;
    public static final int FLASH_TICKS = 22;

    private ManualBoost() {}

    public static double limit(FlightProfile profile) {
        return Math.max(FlightPhysics.maxSpeed(profile, true),
                Math.min(FlightConfig.get(FlightConfig.BOOST_SPEED_LIMIT), profile.surge() * 3.2));
    }

    public static float strength(int ticksLeft) {
        float t = Mth.clamp(ticksLeft / (float) FLASH_TICKS, 0, 1);
        return t * t * (3 - 2 * t);
    }

    public static Vec3 steer(FlightProfile profile, Vec3 course, FlightInput input, float carve, double speed) {
        boolean fluent = input.style() == FlightStyle.SWAY;
        double rate = Math.toRadians(FlightPhysics.turnRate(profile, speed) * (fluent ? 1.15 : 1.5));
        float strafe = fluent ? carve : input.strafe();
        if (input.forward() <= 0) return FlightPhysics.carveCourse(course, strafe, input.vertical(), input.yaw(), rate);
        Vec3 forward = Vec3.directionFromRotation(input.pitch(), input.yaw());
        Vec3 right = Vec3.directionFromRotation(0, input.yaw() + 90);
        Vec3 target = forward.add(right.scale(strafe * (fluent ? 0.9 : 0.55))).add(0, input.vertical() * 0.55, 0);
        return FlightPhysics.rotateToward(course, target.normalize(), rate);
    }

    public static double brakeSpeed(double entry, double normal, int ticksLeft) {
        double t = Mth.clamp(ticksLeft / (double) BRAKE_TICKS, 0, 1);
        return Mth.lerp(t * t, normal, Math.max(entry, normal));
    }
}
