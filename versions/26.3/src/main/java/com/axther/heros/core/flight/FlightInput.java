package com.axther.heros.core.flight;

import net.minecraft.world.entity.player.Input;

/**
 * One tick of flight input: the movement keys and where the player looks. The server rebuilds it from the key state
 * vanilla already sends ({@code ServerboundPlayerInputPacket}) and the player's rotation, so both sides run the
 * same step on the same input.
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

    public static FlightInput of(Input keys, boolean sprinting, float yaw, float pitch, FlightStyle style) {
        float f = (keys.forward() ? 1 : 0) - (keys.backward() ? 1 : 0);
        float s = (keys.right() ? 1 : 0) - (keys.left() ? 1 : 0);
        float v = (keys.jump() ? 1 : 0) - (keys.shift() ? 1 : 0);
        return new FlightInput(f, s, v, sprinting || keys.sprint(), yaw, pitch, style);
    }

    public boolean idle() {
        return forward == 0 && strafe == 0 && vertical == 0;
    }
}
