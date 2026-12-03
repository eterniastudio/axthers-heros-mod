package com.axther.heros.core.flight;

import net.minecraft.world.phys.Vec3;

/**
 * The simulated state of one flier: its velocity (blocks per tick) and the slow variables that give flight its weight
 * (the surge ramp, the bank spring, the sway phase). Mutable; one per flying player on each side.
 */
public final class FlightBody {
    public double vx, vy, vz;
    /** 0..1: how far into the surge (ramps up over about a second and a half, down faster). */
    public float surge;
    /** Roll into the turn in degrees (positive: right side down) and its rate, a damped spring. */
    public float bank, bankVel;
    /** Heading of the horizontal velocity last tick (degrees), for the turn rate. */
    public float heading;
    /** Turn rate of the path last tick, degrees per tick (positive: turning right). */
    public float turnRate;
    public float swayPhase;
    public int age;
    /** Ticks into the takeoff beat, or -1 when not taking off. */
    public int takeoff = -1;
    /** The surge hit top speed this run (the sonic burst plays once per surge). */
    public boolean burst;
    /** On the ground this tick (set by whoever steps the body; the takeoff gathers on the ground). */
    public boolean grounded;
    /** Ticks left of a stagger after a blow: steering is weak while it lasts. */
    public int stagger;

    public Vec3 velocity() {
        return new Vec3(vx, vy, vz);
    }

    public void setVelocity(Vec3 v) {
        vx = v.x;
        vy = v.y;
        vz = v.z;
    }

    public double speed() {
        return Math.sqrt(vx * vx + vy * vy + vz * vz);
    }

    public double horizontalSpeed() {
        return Math.sqrt(vx * vx + vz * vz);
    }

    public void reset(Vec3 v) {
        setVelocity(v);
        surge = 0;
        bank = bankVel = 0;
        turnRate = 0;
        takeoff = -1;
        burst = false;
        heading = headingOf(v, heading);
    }

    /** Minecraft yaw of a horizontal direction (0 = south), or {@code fallback} when it has no horizontal part. */
    public static float headingOf(Vec3 v, float fallback) {
        if (v.x * v.x + v.z * v.z < 1e-6) return fallback;
        return (float) Math.toDegrees(Math.atan2(-v.x, v.z));
    }

    public FlightBody copy() {
        FlightBody b = new FlightBody();
        b.vx = vx;
        b.vy = vy;
        b.vz = vz;
        b.surge = surge;
        b.bank = bank;
        b.bankVel = bankVel;
        b.heading = heading;
        b.turnRate = turnRate;
        b.swayPhase = swayPhase;
        b.age = age;
        b.takeoff = takeoff;
        b.burst = burst;
        b.grounded = grounded;
        b.stagger = stagger;
        return b;
    }
}
