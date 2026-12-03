package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Flight payloads. Values from the network are clamped on decode or validated by the handler. */
public final class FlightPayloads {
    private FlightPayloads() {}

    private static final StreamCodec<ByteBuf, Vec3> VEC3 = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);

    /**
     * Client to server: the flight keys the server cannot see (the 1.21.1 movement packet omits them), sent on change.
     */
    public record Keys(byte mask) implements CustomPacketPayload {
        public static final int FORWARD = 1, BACK = 2, JUMP = 4, SPRINT = 8, INVERTED = 16;
        /** The keys the server acts on as movement intent (inversion is only relayed to observers). */
        public static final int MOVEMENT = FORWARD | BACK | JUMP | SPRINT;

        public static final Type<Keys> TYPE = new Type<>(AxthersHeros.id("core/flight_keys"));
        public static final StreamCodec<ByteBuf, Keys> CODEC = ByteBufCodecs.BYTE.map(Keys::new, Keys::mask);

        public static Keys of(boolean forward, boolean back, boolean jump, boolean sprint, boolean inverted) {
            return new Keys(mask(forward, back, jump, sprint, inverted));
        }

        public static byte mask(boolean forward, boolean back, boolean jump, boolean sprint, boolean inverted) {
            return (byte) ((forward ? FORWARD : 0) | (back ? BACK : 0) | (jump ? JUMP : 0) | (sprint ? SPRINT : 0)
                    | (inverted ? INVERTED : 0));
        }

        public boolean has(int key) {
            return (mask & key) != 0;
        }

        @Override
        public Type<Keys> type() {
            return TYPE;
        }
    }

    /** Client to server: start a mid-air move, aimed along the pilot's unfolded look. */
    public record Command(AirAction action, float yaw, float pitch) implements CustomPacketPayload {
        public static final Type<Command> TYPE = new Type<>(AxthersHeros.id("air_command"));
        public static final StreamCodec<ByteBuf, Command> CODEC = StreamCodec.composite(
                AirAction.CODEC, Command::action, ByteBufCodecs.FLOAT, Command::yaw, ByteBufCodecs.FLOAT, Command::pitch, Command::new);

        public Command(AirAction action) {
            this(action, 0, 0);
        }

        /** The aim as a unit vector, or {@code fallback} when the client sent garbage. */
        public Vec3 aim(Vec3 fallback) {
            if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) return fallback;
            return Vec3.directionFromRotation(Mth.clamp(pitch, -90, 90), Mth.wrapDegrees(yaw));
        }

        @Override
        public Type<Command> type() {
            return TYPE;
        }
    }

    /** Server to clients: a flier started a mid-air move. */
    public record ActionStarted(int entity, AirAction action) implements CustomPacketPayload {
        public static final Type<ActionStarted> TYPE = new Type<>(AxthersHeros.id("air_action"));
        public static final StreamCodec<ByteBuf, ActionStarted> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, ActionStarted::entity, AirAction.CODEC, ActionStarted::action, ActionStarted::new);

        @Override
        public Type<ActionStarted> type() {
            return TYPE;
        }
    }

    /** Client to server: the hero flight key. */
    public record ToggleRequest() implements CustomPacketPayload {
        public static final ToggleRequest INSTANCE = new ToggleRequest();
        public static final Type<ToggleRequest> TYPE = new Type<>(AxthersHeros.id("core/flight_toggle"));
        public static final StreamCodec<ByteBuf, ToggleRequest> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<ToggleRequest> type() {
            return TYPE;
        }
    }

    /** Server to clients: a speed-band crossing or a manual boost, from where the shock wave began. */
    public record SonicBoom(int entity, SonicPower power, Vec3 center, Vec3 direction, boolean manual) implements CustomPacketPayload {
        public static final Type<SonicBoom> TYPE = new Type<>(AxthersHeros.id("sonic_boom"));
        private static final StreamCodec<ByteBuf, SonicPower> POWER = ByteBufCodecs.idMapper(
                i -> SonicPower.values()[Mth.clamp(i, 0, SonicPower.values().length - 1)], SonicPower::ordinal);
        public static final StreamCodec<ByteBuf, SonicBoom> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SonicBoom::entity,
                POWER, SonicBoom::power,
                VEC3, SonicBoom::center,
                VEC3, SonicBoom::direction,
                ByteBufCodecs.BOOL, SonicBoom::manual,
                SonicBoom::new);

        @Override
        public Type<SonicBoom> type() {
            return TYPE;
        }
    }

    /** Client to server: the player toggled their flight style. Rate limited on the server. */
    public record StyleRequest(FlightStyle style) implements CustomPacketPayload {
        public static final Type<StyleRequest> TYPE = new Type<>(AxthersHeros.id("core/flight_style"));
        public static final StreamCodec<ByteBuf, StyleRequest> CODEC = FlightStyle.STREAM_CODEC.map(StyleRequest::new, StyleRequest::style);

        @Override
        public Type<StyleRequest> type() {
            return TYPE;
        }
    }

    /** A flight beat played to everyone who sees it (the flier usually predicted it already). */
    public enum EventKind {
        TAKEOFF, LAND, LAND_HARD, CRASH, FADE, RELEASE, BRAKE, WATER_ENTRY, WATER_EXIT;

        public static final StreamCodec<ByteBuf, EventKind> STREAM_CODEC = ByteBufCodecs.idMapper(
                i -> values()[Mth.clamp(i, 0, values().length - 1)], Enum::ordinal);
    }

    /** Server to clients: a flight beat of {@code entity} at (x, y, z), {@code strength} 0..2. */
    public record Event(int entity, EventKind kind, float strength, double x, double y, double z) implements CustomPacketPayload {
        public static final float MAX_STRENGTH = 2f;
        public static final Type<Event> TYPE = new Type<>(AxthersHeros.id("core/flight_event"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Event> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Event::entity,
                EventKind.STREAM_CODEC, Event::kind,
                ByteBufCodecs.FLOAT, Event::strength,
                ByteBufCodecs.DOUBLE, Event::x,
                ByteBufCodecs.DOUBLE, Event::y,
                ByteBufCodecs.DOUBLE, Event::z,
                (e, k, s, x, y, z) -> new Event(e, k, Mth.clamp(s, 0f, MAX_STRENGTH), x, y, z));

        @Override
        public Type<Event> type() {
            return TYPE;
        }
    }
}
