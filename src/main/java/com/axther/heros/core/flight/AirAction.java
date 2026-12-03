package com.axther.heros.core.flight;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;

import java.util.Objects;

/** Hero flight's mid-air moves: the manual sonic boom, flips and rolls, and the end of a boost. */
public enum AirAction {
    BOOM, FRONT, BACK, LEFT_ROLL, RIGHT_ROLL, END_BOOST;

    /** Length of a flip or roll, ticks. */
    public static final int SPIN_TICKS = 36;
    /** Cooldown between manual booms, ticks. */
    public static final int BURST_COOLDOWN = 50;
    public static final StreamCodec<ByteBuf, AirAction> CODEC =
            ByteBufCodecs.idMapper(i -> values()[Objects.checkIndex(i, values().length)], Enum::ordinal);

    public boolean flip() {
        return this == FRONT || this == BACK;
    }

    /** Rotation of a flip or roll at {@code age} ticks, degrees, eased in and out (smootherstep). */
    public float angle(float age) {
        float t = Mth.clamp(age / SPIN_TICKS, 0, 1);
        float eased = t * t * t * (10 + t * (-15 + 6 * t));
        return (this == BACK || this == LEFT_ROLL ? -360 : 360) * eased;
    }
}
