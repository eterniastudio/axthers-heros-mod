package com.axther.heros.core.flight;

import net.minecraft.util.Mth;

/**
 * Pilot angles unfolded past the poles: pitch runs the full circle so a loop renders continuously. Vanilla movement uses
 * the folded form (pitch within +-90, yaw flipped while inverted).
 */
public record FlightAim(float yaw, float pitch) {
    public static FlightAim unfold(float yaw, float pitch, boolean inverted) {
        return inverted ? new FlightAim(yaw - 180, Mth.wrapDegrees(180 - pitch)) : new FlightAim(yaw, pitch);
    }

    public FlightAim turn(float yawDelta, float pitchDelta) {
        return new FlightAim(yaw + yawDelta, Mth.wrapDegrees(pitch + pitchDelta));
    }

    public FlightAim interpolate(FlightAim next, float partial) {
        return new FlightAim(Mth.rotLerp(partial, yaw, next.yaw), Mth.rotLerp(partial, pitch, next.pitch));
    }

    /** Past a pole: the pilot is upside down. */
    public boolean inverted() {
        return Math.abs(pitch) > 90;
    }

    public float vanillaPitch() {
        return inverted() ? Math.copySign(180 - Math.abs(pitch), pitch) : pitch;
    }

    public float vanillaYaw() {
        return inverted() ? yaw + 180 : yaw;
    }
}
