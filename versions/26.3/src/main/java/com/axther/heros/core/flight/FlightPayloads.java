package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;

/** Flight payloads ({@code axthers_heros:core/flight_*}). Values are clamped on decode. */
public final class FlightPayloads {
    private FlightPayloads() {}

    public record ToggleRequest() implements CustomPacketPayload {
        public static final ToggleRequest INSTANCE = new ToggleRequest();
        public static final Type<ToggleRequest> TYPE = new Type<>(AxthersHeros.id("core/flight_toggle"));
        public static final StreamCodec<ByteBuf, ToggleRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<ToggleRequest> type() {
            return TYPE;
        }
    }

    /** Client to server: the player toggled their flight style. Rate limited and checked on the server. */
    public record StyleRequest(FlightStyle style) implements CustomPacketPayload {
        public static final Type<StyleRequest> TYPE = new Type<>(AxthersHeros.id("core/flight_style"));
        public static final StreamCodec<ByteBuf, StyleRequest> CODEC = FlightStyle.STREAM_CODEC.map(StyleRequest::new, StyleRequest::style);

        @Override
        public Type<StyleRequest> type() {
            return TYPE;
        }
    }

    /** What happened, for the beat played to everyone who sees it (the flier predicted it already). */
    public enum EventKind {
        TAKEOFF, LAND, LAND_HARD, BURST, CRASH, FADE, RELEASE, BRAKE;

        public static final StreamCodec<ByteBuf, EventKind> STREAM_CODEC = ByteBufCodecs.idMapper(
                i -> values()[Mth.clamp(i, 0, values().length - 1)], Enum::ordinal);
    }

    /** Server to client: a flight beat of entity {@code entity} at (x, y, z), {@code strength} 0..2. */
    public record Event(int entity, EventKind kind, float strength, double x, double y, double z) implements CustomPacketPayload {
        public static final Type<Event> TYPE = new Type<>(AxthersHeros.id("core/flight_event"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Event> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Event::entity,
                EventKind.STREAM_CODEC, Event::kind,
                ByteBufCodecs.FLOAT, Event::strength,
                ByteBufCodecs.DOUBLE, Event::x,
                ByteBufCodecs.DOUBLE, Event::y,
                ByteBufCodecs.DOUBLE, Event::z,
                (e, k, s, x, y, z) -> new Event(e, k, Mth.clamp(s, 0f, 2f), x, y, z));

        @Override
        public Type<Event> type() {
            return TYPE;
        }
    }
}
