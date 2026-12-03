package com.axther.heros.core.flight;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import com.axther.heros.AxthersHeros;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;

import java.util.Optional;

/**
 * A player's flight state as every client sees it: which source flies them (none, or e.g. {@code axthers_heros:bat}),
 * whether they are airborne under hero flight, their chosen style, whether the surge is out of reach (the resource
 * that pays for it ran out), and when the flight ends if that is soon (the warning). Only the style is saved; grants
 * are server-side and never saved (see {@link FlightManager}).
 */
public final class FlightData {
    public static final Identifier NONE = AxthersHeros.id("none");

    public Identifier source = NONE;
    public boolean airborne;
    public FlightStyle style = FlightStyle.STEADY;
    public boolean surgeLocked;
    /** Game time the flight in hand runs out, when that is within the warning window; 0 otherwise. */
    public long endsAt;
    /** The flight ended in the air and the player is in its safe fall until touchdown (the pose drifts down). */
    public boolean fading;

    public Optional<Identifier> activeSource() {
        return NONE.equals(source) ? Optional.empty() : Optional.of(source);
    }

    public boolean active() {
        return !NONE.equals(source);
    }

    /** Saved: the style only. */
    public static final Codec<FlightData> CODEC = RecordCodecBuilder.create(i -> i.group(
            FlightStyle.CODEC.optionalFieldOf("style", FlightStyle.STEADY).forGetter(d -> d.style)
    ).apply(i, style -> {
        FlightData d = new FlightData();
        d.style = style;
        return d;
    }));

    public static final StreamCodec<ByteBuf, FlightData> STREAM_CODEC = StreamCodec.composite(
            Identifier.STREAM_CODEC, d -> d.source,
            ByteBufCodecs.BOOL, d -> d.airborne,
            FlightStyle.STREAM_CODEC, d -> d.style,
            ByteBufCodecs.BOOL, d -> d.surgeLocked,
            ByteBufCodecs.VAR_LONG, d -> d.endsAt,
            ByteBufCodecs.BOOL, d -> d.fading,
            (src, air, style, locked, ends, fading) -> {
                FlightData d = new FlightData();
                d.source = src;
                d.airborne = air;
                d.style = style;
                d.surgeLocked = locked;
                d.endsAt = ends;
                d.fading = fading;
                return d;
            });

    public boolean sameAs(Identifier src, boolean air, FlightStyle st, boolean locked, long ends, boolean fade) {
        return source.equals(src) && airborne == air && style == st && surgeLocked == locked && endsAt == ends && fading == fade;
    }
}
