package com.axther.heros.core.flight;

/**
 * One tick of camera-relative flight input, as the client predicts with it. The server never sees this record: it
 * checks the observed displacement and receives only forward, back, jump and sprint intent ({@link FlightPayloads.Keys}).
 *
 * @param forward  +1 forward key, -1 back key
 * @param strafe   +1 right key, -1 left key
 * @param vertical +1 jump key (rise), -1 sneak key (sink)
 * @param surge    the sprint key (or the player's sprint state)
 * @param yaw      degrees, Minecraft convention (0 = south, 90 = west)
 * @param pitch    degrees, positive looking down
 */
public record FlightInput(float forward, float strafe, float vertical, boolean surge, float yaw, float pitch, FlightStyle style) {
    public static final FlightInput IDLE = new FlightInput(0, 0, 0, false, 0, 0, FlightStyle.STEADY);

    public boolean idle() {
        return forward == 0 && strafe == 0 && vertical == 0;
    }

    /** This input with the surge released (a locked surge, a stagger). */
    public FlightInput withoutSurge() {
        return surge ? new FlightInput(forward, strafe, vertical, false, yaw, pitch, style) : this;
    }
}
