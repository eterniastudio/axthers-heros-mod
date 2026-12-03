package com.axther.heros.core.fx;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Mth;

/**
 * Options shared by every flight particle type. All fields are optional in data and commands:
 * <pre>
 * /particle axthers_heros:flight_dust{color:-26368,scale:1.5f,lifetime:30,flags:0} ~ ~1 ~
 * </pre>
 * Other modules that cannot import this class can build one from JSON with
 * {@code ParticleTypes.CODEC.parse(JsonOps.INSTANCE, json)} using the same field names.
 *
 * @param color    ARGB tint multiplied with the painted sprite ({@code -1} = untinted white)
 * @param scale    size multiplier (1 = the type's natural size)
 * @param lifetime ticks; 0 = the type's natural random lifetime
 * @param flags    {@link #FLAT} lays the quad on the ground plane (rings, ripples); {@link #STILL} ignores velocity;
 *                 {@link #NO_GLOW} renders lit by the world instead of fullbright; {@link #HEAVY} makes chips fall with at least vanilla block-crumb gravity
 */
public record FlightParticleOptions(ParticleType<FlightParticleOptions> type, int color, float scale, int lifetime, int flags)
        implements ParticleOptions {
    public static final int FLAT = 1;
    public static final int STILL = 2;
    public static final int NO_GLOW = 4;
    public static final int HEAVY = 32;

    public FlightParticleOptions {
        scale = Mth.clamp(Float.isFinite(scale) ? scale : 1f, 0.01f, 64f);
        lifetime = Mth.clamp(lifetime, 0, 2400);
    }

    @Override
    public ParticleType<FlightParticleOptions> getType() {
        return type;
    }

    public boolean has(int flag) {
        return (flags & flag) != 0;
    }

    public FlightParticleOptions withColor(int argb) { return new FlightParticleOptions(type, argb, scale, lifetime, flags); }

    public FlightParticleOptions withScale(float s) { return new FlightParticleOptions(type, color, s, lifetime, flags); }

    public FlightParticleOptions withLifetime(int ticks) { return new FlightParticleOptions(type, color, scale, ticks, flags); }

    public FlightParticleOptions withFlags(int f) { return new FlightParticleOptions(type, color, scale, lifetime, f); }

    public static MapCodec<FlightParticleOptions> codec(ParticleType<FlightParticleOptions> type) {
        return RecordCodecBuilder.mapCodec(i -> i.group(
                ExtraCodecs.ARGB_COLOR_CODEC.optionalFieldOf("color", -1).forGetter(FlightParticleOptions::color),
                Codec.FLOAT.optionalFieldOf("scale", 1f).forGetter(FlightParticleOptions::scale),
                Codec.INT.optionalFieldOf("lifetime", 0).forGetter(FlightParticleOptions::lifetime),
                Codec.INT.optionalFieldOf("flags", 0).forGetter(FlightParticleOptions::flags)
        ).apply(i, (c, s, l, f) -> new FlightParticleOptions(type, c, s, l, f)));
    }

    public static StreamCodec<RegistryFriendlyByteBuf, FlightParticleOptions> streamCodec(ParticleType<FlightParticleOptions> type) {
        return StreamCodec.composite(
                ByteBufCodecs.INT, FlightParticleOptions::color,
                ByteBufCodecs.FLOAT, FlightParticleOptions::scale,
                ByteBufCodecs.VAR_INT, FlightParticleOptions::lifetime,
                ByteBufCodecs.VAR_INT, FlightParticleOptions::flags,
                (c, s, l, f) -> new FlightParticleOptions(type, c, s, l, f));
    }
}
