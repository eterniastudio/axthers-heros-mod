package com.axther.heros.core.flight;

import net.minecraft.util.Mth;

/** Unfolded pilot angles for rendering through either pole. Vanilla movement uses the folded representation. */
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
