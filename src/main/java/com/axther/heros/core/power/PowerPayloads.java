package com.axther.heros.core.power;

import com.axther.heros.AxthersHeros;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

/** Power payloads. The server aims every cast itself; the client only says which power and when. */
public final class PowerPayloads {
    private PowerPayloads() {}

    static final StreamCodec<ByteBuf, Vec3> VEC3 = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, Vec3::x, ByteBufCodecs.DOUBLE, Vec3::y, ByteBufCodecs.DOUBLE, Vec3::z, Vec3::new);

    /**
     * Client to server: the cast key went down ({@link #PRESS}) or up ({@link #RELEASE}) with the power that was equipped
     * when it went down, or the press was abandoned ({@link #CANCEL}: the game lost focus, a screen opened, the world
     * changed). A cancel never casts: a charge is dropped and a grip lets go without a throw.
     */
    public record Cast(Power power, byte action) implements CustomPacketPayload {
        public static final byte PRESS = 0, RELEASE = 1, CANCEL = 2;
        public static final Type<Cast> TYPE = new Type<>(AxthersHeros.id("power_cast"));
        public static final StreamCodec<ByteBuf, Cast> CODEC = StreamCodec.composite(
                Power.CODEC, Cast::power, ByteBufCodecs.BYTE, Cast::action, Cast::new);

        public boolean pressed() {
            return action == PRESS;
        }

        @Override
        public Type<Cast> type() {
            return TYPE;
        }
    }

    /**
     * Server to a player: the rules the wheel shows (powers allowed at all, ultimates allowed, terrain destruction, the
     * full-charge multiplier). Sent on login and whenever the server config changes.
     */
    public record Rules(boolean enabled, boolean ultimates, boolean destructive, float overcharge) implements CustomPacketPayload {
        public static final Type<Rules> TYPE = new Type<>(AxthersHeros.id("power_rules"));
        public static final StreamCodec<ByteBuf, Rules> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Rules::enabled, ByteBufCodecs.BOOL, Rules::ultimates, ByteBufCodecs.BOOL, Rules::destructive,
                ByteBufCodecs.FLOAT, Rules::overcharge, Rules::new);

        @Override
        public Type<Rules> type() {
            return TYPE;
        }
    }

    /**
     * Server to clients nearby: a spell began. Its look runs on the clients from {@code start} (game time), so every
     * viewer sees the same beat at the same moment. {@code target} is where it lands; {@code aim} the caster's look; {@code real}: the server is breaking
     * terrain itself (clients then add no stand-in debris); {@code scale}: how many times an overcharge blew it up (1: not).
     */
    public record Spell(int id, Power power, int caster, Vec3 origin, Vec3 target, Vec3 aim, long start, int seed, boolean real, float scale)
            implements CustomPacketPayload {
        public static final Type<Spell> TYPE = new Type<>(AxthersHeros.id("power_spell"));
        public static final StreamCodec<ByteBuf, Spell> CODEC = new StreamCodec<>() {
            @Override
            public Spell decode(ByteBuf buf) {
                return new Spell(ByteBufCodecs.VAR_INT.decode(buf), Power.CODEC.decode(buf), ByteBufCodecs.VAR_INT.decode(buf),
                        VEC3.decode(buf), VEC3.decode(buf), VEC3.decode(buf), ByteBufCodecs.VAR_LONG.decode(buf), buf.readInt(), buf.readBoolean(),
                        Mth.clamp(buf.readFloat(), 1f, 8f));
            }

            @Override
            public void encode(ByteBuf buf, Spell s) {
                ByteBufCodecs.VAR_INT.encode(buf, s.id);
                Power.CODEC.encode(buf, s.power);
                ByteBufCodecs.VAR_INT.encode(buf, s.caster);
                VEC3.encode(buf, s.origin);
                VEC3.encode(buf, s.target);
                VEC3.encode(buf, s.aim);
                ByteBufCodecs.VAR_LONG.encode(buf, s.start);
                buf.writeInt(s.seed);
                buf.writeBoolean(s.real);
                buf.writeFloat(s.scale);
            }
        };

        @Override
        public Type<Spell> type() {
            return TYPE;
        }
    }

    /**
     * Server to clients nearby: {@code caster} began overcharging {@code power} at {@code start} (game time), or
     * ({@code on} false) let it go, or ({@code cancelled}) dropped it without casting: no release is shown.
     * {@code most} is the server's full-charge multiplier, for the HUD.
     */
    public record Charge(int caster, Power power, long start, float most, boolean on, boolean cancelled) implements CustomPacketPayload {
        public static final Type<Charge> TYPE = new Type<>(AxthersHeros.id("power_charge"));
        public static final StreamCodec<ByteBuf, Charge> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Charge::caster, Power.CODEC, Charge::power, ByteBufCodecs.VAR_LONG, Charge::start,
                ByteBufCodecs.FLOAT, Charge::most, ByteBufCodecs.BOOL, Charge::on, ByteBufCodecs.BOOL, Charge::cancelled, Charge::new);

        @Override
        public Type<Charge> type() {
            return TYPE;
        }
    }

    /** Server to clients: a moment inside a running spell that only the server knows (where a bolt struck). */
    public record Beat(int id, int beat, Vec3 at, float value) implements CustomPacketPayload {
        public static final int IMPACT = 1, RESTORED = 2, END = 3, MOVE = 4;
        public static final Type<Beat> TYPE = new Type<>(AxthersHeros.id("power_beat"));
        public static final StreamCodec<ByteBuf, Beat> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Beat::id, ByteBufCodecs.VAR_INT, Beat::beat, VEC3, Beat::at, ByteBufCodecs.FLOAT, Beat::value, Beat::new);

        @Override
        public Type<Beat> type() {
            return TYPE;
        }
    }

    /**
     * Server to the players watching one chunk: Rewind sent these blocks home at {@code start} (game time). Each lands
     * (is set on the server) {@code ticks & 63} ticks later at {@code pos}, flying in from {@code from}: the spot its
     * chunk landed ({@code ticks & 64}), the blast that took it, or {@link #NOWHERE} (it burnt: it re-forms in place).
     */
    public record Returns(long start, long[] pos, int[] state, long[] from, byte[] ticks) implements CustomPacketPayload {
        public static final long NOWHERE = Long.MIN_VALUE;
        public static final int LANDED = 64, MAX = 4096;
        public static final Type<Returns> TYPE = new Type<>(AxthersHeros.id("power_returns"));
        public static final StreamCodec<ByteBuf, Returns> CODEC = new StreamCodec<>() {
            @Override
            public Returns decode(ByteBuf buf) {
                long start = ByteBufCodecs.VAR_LONG.decode(buf);
                int n = ByteBufCodecs.VAR_INT.decode(buf);
                if (n < 0 || n > MAX) throw new IllegalArgumentException("too many returning blocks: " + n);
                long[] pos = new long[n], from = new long[n];
                int[] state = new int[n];
                byte[] ticks = new byte[n];
                for (int i = 0; i < n; i++) {
                    pos[i] = buf.readLong();
                    state[i] = ByteBufCodecs.VAR_INT.decode(buf);
                    from[i] = buf.readLong();
                    ticks[i] = buf.readByte();
                }
                return new Returns(start, pos, state, from, ticks);
            }

            @Override
            public void encode(ByteBuf buf, Returns r) {
                ByteBufCodecs.VAR_LONG.encode(buf, r.start);
                ByteBufCodecs.VAR_INT.encode(buf, r.pos.length);
                for (int i = 0; i < r.pos.length; i++) {
                    buf.writeLong(r.pos[i]);
                    ByteBufCodecs.VAR_INT.encode(buf, r.state[i]);
                    buf.writeLong(r.from[i]);
                    buf.writeByte(r.ticks[i]);
                }
            }
        };

        @Override
        public Type<Returns> type() {
            return TYPE;
        }
    }

    /** Server to clients: a telekinetic grip took hold of {@code target} (-1: let go; {@code thrown}: flung). */
    public record Grip(int caster, int target, boolean thrown) implements CustomPacketPayload {
        public static final Type<Grip> TYPE = new Type<>(AxthersHeros.id("power_grip"));
        public static final StreamCodec<ByteBuf, Grip> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Grip::caster, ByteBufCodecs.VAR_INT, Grip::target, ByteBufCodecs.BOOL, Grip::thrown, Grip::new);

        @Override
        public Type<Grip> type() {
            return TYPE;
        }
    }

    /** Server to the caster: a power is cooling down for {@code ticks} more ticks (0: ready; refused casts resend it). */
    public record Cooldown(Power power, int ticks) implements CustomPacketPayload {
        public static final Type<Cooldown> TYPE = new Type<>(AxthersHeros.id("power_cooldown"));
        public static final StreamCodec<ByteBuf, Cooldown> CODEC = StreamCodec.composite(
                Power.CODEC, Cooldown::power, ByteBufCodecs.VAR_INT, Cooldown::ticks, Cooldown::new);

        @Override
        public Type<Cooldown> type() {
            return TYPE;
        }
    }
}
