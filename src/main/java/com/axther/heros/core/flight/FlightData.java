package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceLocation;

import java.util.Optional;

/**
 * A player's flight state as every client sees it. Only {@link #style} is saved: grants are server-side and never
 * persisted (see {@link FlightManager}), so everything else starts empty on login.
 */
public final class FlightData {
    public static final ResourceLocation NONE = AxthersHeros.id("none");

    /** The source flying the player, or {@link #NONE}. */
    public ResourceLocation source = NONE;
    /** Airborne under that source (powered flight or an open glide). */
    public boolean airborne;
    public FlightStyle style = FlightStyle.STEADY;
    /** Hero flight looped past a pole: observers draw the body upside down. */
    public boolean inverted;
    /** The resource that pays for the surge ran out. */
    public boolean surgeLocked;
    /** Game time the flight runs out, when that is within the warning window; 0 otherwise. */
    public long endsAt;
    /** The flight ended in the air and the player is in its safe fall until touchdown. */
    public boolean fading;

    public boolean active() {
        return !NONE.equals(source);
    }

    public Optional<ResourceLocation> activeSource() {
        return active() ? Optional.of(source) : Optional.empty();
    }

    /** Saved form. Unknown keys (an older save's pose choice) are ignored and dropped on the next save. */
    public static final Codec<FlightData> CODEC = RecordCodecBuilder.create(i -> i.group(
            FlightStyle.CODEC.optionalFieldOf("style", FlightStyle.STEADY).forGetter(d -> d.style)
    ).apply(i, style -> {
        FlightData d = new FlightData();
        d.style = style;
        return d;
    }));

    // Style and inversion share a byte: the style ordinal in the low bit, inversion in bit 3.
    private static final int STYLE_MASK = 1;
    private static final int INVERTED_BIT = 8;

    public static final StreamCodec<ByteBuf, FlightData> STREAM_CODEC = StreamCodec.composite(
            ResourceLocation.STREAM_CODEC, d -> d.source,
            ByteBufCodecs.BOOL, d -> d.airborne,
            ByteBufCodecs.BYTE, d -> (byte) (d.style.ordinal() | (d.inverted ? INVERTED_BIT : 0)),
            ByteBufCodecs.BOOL, d -> d.surgeLocked,
            ByteBufCodecs.VAR_LONG, d -> d.endsAt,
            ByteBufCodecs.BOOL, d -> d.fading,
            (source, airborne, styleBits, locked, endsAt, fading) -> {
                FlightData d = new FlightData();
                d.source = source;
                d.airborne = airborne;
                d.style = FlightStyle.values()[styleBits & STYLE_MASK];
                d.inverted = (styleBits & INVERTED_BIT) != 0;
                d.surgeLocked = locked;
                d.endsAt = endsAt;
                d.fading = fading;
                return d;
            });

    public boolean sameAs(ResourceLocation source, boolean airborne, FlightStyle style, boolean locked, long endsAt, boolean fading) {
        return this.source.equals(source) && this.airborne == airborne && this.style == style
                && surgeLocked == locked && this.endsAt == endsAt && this.fading == fading;
    }
}
