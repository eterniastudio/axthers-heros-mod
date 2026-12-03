package com.axther.heros.core.client.flight;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;

/**
 * A one-dimensional spring stepped in real seconds, so camera motion is identical at 30 and 240 fps. {@link #follow}
 * is critically damped (fastest approach with no overshoot, exact for any step); {@link #ring} is an underdamped
 * oscillator for impulses (jolts, punches) that settle back to zero.
 */
public final class Spring {
    private static final float LN2x4 = 4f * 0.6931472f;
    /** Longest step the oscillator integrates in one go; smaller substeps keep it stable at low frame rates. */
    private static final float MAX_SUBSTEP = 1f / 240f;

    public float value, velocity;

    /** Critically damped approach to {@code target}; {@code halfLife} is the seconds to close half the gap. */
    public float follow(float target, float halfLife, float dt) {
        if (dt <= 0f) return value;
        float y = LN2x4 / Math.max(halfLife, 1e-4f) * 0.5f;
        float j0 = value - target;
        float j1 = velocity + j0 * y;
        float e = (float) Math.exp(-y * dt);
        value = e * (j0 + j1 * dt) + target;
        velocity = e * (velocity - j1 * y * dt);
        return value;
    }

    /** {@link #follow} with separate half-lives for rising and falling, e.g. widen fast and settle slowly. */
    public float follow(float target, float riseHalfLife, float fallHalfLife, float dt) {
        return follow(target, target > value ? riseHalfLife : fallHalfLife, dt);
    }

    /** Damped oscillation about zero at {@code hertz} with damping ratio {@code zeta} (below 1 rings). */
    public float ring(float hertz, float zeta, float dt) {
        float omega = Mth.TWO_PI * hertz;
        while (dt > 0f) {
            float h = Math.min(dt, MAX_SUBSTEP);
            velocity += (-omega * omega * value - 2f * zeta * omega * velocity) * h;
            value += velocity * h;
            dt -= h;
        }
        return value;
    }

    /** Adds velocity in units per second. */
    public void kick(float unitsPerSecond) {
        velocity += unitsPerSecond;
    }

    public void reset() {
        value = velocity = 0f;
    }

    /** Real seconds between calls, zero while the game is paused, capped so a hitch never flings a spring. */
    public static final class Clock {
        private long last;

        public float step() {
            long now = System.nanoTime();
            float dt = last == 0 ? 0f : (now - last) * 1e-9f;
            last = now;
            if (Minecraft.getInstance().isPaused()) return 0f;
            return Mth.clamp(dt, 0f, 0.1f);
        }
    }
}
