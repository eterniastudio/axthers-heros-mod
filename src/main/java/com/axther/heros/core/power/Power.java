package com.axther.heros.core.power;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.Mth;

/**
 * Every power on the wheel, in wheel order. Cooldowns and timelines are in ticks; {@code range} is how far the cast
 * reaches along the aim. Ultimates can be switched off as a group on a server.
 */
public enum Power {
    TELEKINESIS("telekinesis", 0xB57BFF, 8, 0, 48, false),
    EMBER("ember", 0xFF7A2E, 16, 44, 64, false),
    FROST("frost", 0x8FE3FF, 30, 8, 22, false),
    CRIMSON_RIFT("crimson_rift", 0xFF1E3C, 240, 72, 48, true),
    BLACK_SUN("black_sun", 0xFF2A6A, 400, 132, 56, true),
    DETONATION("detonation", 0xFFB347, 320, 70, 64, true),
    SINGULARITY("singularity", 0xA24BFF, 260, 112, 44, true),
    TEMPEST("tempest", 0xC9D6E8, 300, 172, 44, true),
    REWIND("rewind", 0xFFD66B, 200, 64, 0, true),
    STASIS("stasis", 0x9C7BFF, 360, 142, 0, true),
    HORIZON_CLEAVE("horizon_cleave", 0xFFF1C9, 240, 60, 0, true),
    STARFALL("starfall", 0xFF8A3D, 440, 152, 80, true),
    ZENITH("zenith", 0xFFC233, 600, 212, 96, true);

    public static final StreamCodec<ByteBuf, Power> CODEC = ByteBufCodecs.idMapper(
            i -> values()[Mth.clamp(i, 0, values().length - 1)], Power::ordinal);

    public final String id;
    public final int color;
    public final int cooldown;
    /** Server timeline length (0: instant or held). */
    public final int duration;
    public final int range;
    public final boolean ultimate;

    Power(String id, int color, int cooldown, int duration, int range, boolean ultimate) {
        this.id = id;
        this.color = color;
        this.cooldown = cooldown;
        this.duration = duration;
        this.range = range;
        this.ultimate = ultimate;
    }

    public String langKey() {
        return "axthers_heros.power." + id;
    }

    public static Power byIndex(int i) {
        return values()[Math.floorMod(i, values().length)];
    }
}
