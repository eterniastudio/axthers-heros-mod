package com.axther.heros.core.flight;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.StringRepresentable;
import com.mojang.serialization.Codec;

/**
 * The player's chosen way of flying (toggled with the flight style key). The surge is not a style: it is the sprint
 * key held while flying forward, in either style.
 * <ul>
 *   <li>{@link #STEADY}: fly where you look, stop and hover when you let go; strafe and rise freely.</li>
 *   <li>{@link #SWAY}: keep your momentum; the strafe keys carve banked turns, diving gains speed and climbing spends
 *   it, and the body rides the air with a slow sway. Letting go glides on; braking drops back to a hover.</li>
 * </ul>
 */
public enum FlightStyle implements StringRepresentable {
    STEADY("steady"),
    SWAY("sway");

    public static final Codec<FlightStyle> CODEC = StringRepresentable.fromEnum(FlightStyle::values);
    public static final StreamCodec<ByteBuf, FlightStyle> STREAM_CODEC = ByteBufCodecs.idMapper(i -> values()[Math.floorMod(i, values().length)], Enum::ordinal);

    private final String name;

    FlightStyle(String name) {
        this.name = name;
    }

    @Override
    public String getSerializedName() {
        return name;
    }

    public FlightStyle next() {
        return this == STEADY ? SWAY : STEADY;
    }
}
