package com.axther.heros.core.flight;

import net.minecraft.world.phys.Vec3;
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

    /** The 1.21.1 movement packet omits on-foot keys. Send changed flight intent only. */
    public record Keys(byte mask) implements CustomPacketPayload {
        public static final Type<Keys> TYPE = new Type<>(AxthersHeros.id("core/flight_keys"));
        public static final StreamCodec<ByteBuf, Keys> CODEC = ByteBufCodecs.BYTE.map(Keys::new, Keys::mask);
        public Type<Keys> type() { return TYPE; }
    }

    public record Command(AirAction action, float yaw, float pitch) implements CustomPacketPayload {
        public static final Type<Command> TYPE = new Type<>(AxthersHeros.id("air_command"));
        public static final StreamCodec<ByteBuf, Command> CODEC = StreamCodec.composite(
                AirAction.CODEC, Command::action, ByteBufCodecs.FLOAT, Command::yaw, ByteBufCodecs.FLOAT, Command::pitch, Command::new);
        public Command(AirAction action) { this(action, 0, 0); }
        public Vec3 aim(Vec3 fallback) {
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return fallback;
            return Vec3.directionFromRotation(Mth.clamp(pitch, -90, 90), Mth.wrapDegrees(yaw));
        }
        public Type<Command> type() { return TYPE; }
    }

    public record ActionStarted(int entity, AirAction action) implements CustomPacketPayload {
        public static final Type<ActionStarted> TYPE = new Type<>(AxthersHeros.id("air_action"));
        public static final StreamCodec<ByteBuf, ActionStarted> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ActionStarted::entity, AirAction.CODEC, ActionStarted::action, ActionStarted::new);
        public Type<ActionStarted> type() { return TYPE; }
    }

    public record ToggleRequest() implements CustomPacketPayload {
        public static final ToggleRequest INSTANCE = new ToggleRequest();
        public static final Type<ToggleRequest> TYPE = new Type<>(AxthersHeros.id("core/flight_toggle"));
        public static final StreamCodec<ByteBuf, ToggleRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<ToggleRequest> type() {
            return TYPE;
        }
    }

    /** A threshold crossing or a manual boost, sent at the point where the shock wave began. */
    public record SonicBoom(int entity, SonicPower power, Vec3 center,
                            Vec3 direction, boolean manual) implements CustomPacketPayload {
        public static final Type<SonicBoom> TYPE = new Type<>(AxthersHeros.id("sonic_boom"));
        private static final StreamCodec<ByteBuf, Vec3> VECTOR = StreamCodec.composite(
                ByteBufCodecs.DOUBLE, v -> v.x, ByteBufCodecs.DOUBLE, v -> v.y, ByteBufCodecs.DOUBLE, v -> v.z,
                Vec3::new);
        public static final StreamCodec<ByteBuf, SonicBoom> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SonicBoom::entity, ByteBufCodecs.idMapper(
                        i -> SonicPower.values()[Mth.clamp(i, 0, 3)], SonicPower::ordinal), SonicBoom::power,
                VECTOR, SonicBoom::center, VECTOR, SonicBoom::direction, ByteBufCodecs.BOOL, SonicBoom::manual, SonicBoom::new);
        @Override public Type<SonicBoom> type() { return TYPE; }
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
        TAKEOFF, LAND, LAND_HARD, CRASH, FADE, RELEASE, BRAKE;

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
