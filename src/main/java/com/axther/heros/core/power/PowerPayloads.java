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

    /**
     * Server to clients: a moment inside a running spell that only the server knows. {@link #NOTCH}: a blow landed on
     * something Stasis holds, at {@code at}. {@link #PROGRESS}: Rewind's real work so far ({@code at} = done, total,
     * still flying). {@link #DONE}: Rewind has put the last block back. {@link #EMPTY}: Rewind found nothing to undo.
     */
    public record Beat(int id, int beat, Vec3 at, float value) implements CustomPacketPayload {
        public static final int IMPACT = 1, RESTORED = 2, END = 3, MOVE = 4, NOTCH = 5, PROGRESS = 6, DONE = 7, EMPTY = 8;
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

    /**
     * Server to clients: where a moving thing struck, and how it met the world. {@code normal} is the face it met (pointing
     * back out of it), {@code incoming} its direction of travel just before (kept from before the collision stopped it),
     * {@code kind} what it met ({@link #AIR} for a bolt spent in mid-air, then floor, wall, ceiling, water or a body), and
     * {@code material} the struck block's state id (-1: none), for the sound of what was hit. {@code id} is the spell
     * (0: a body thrown by telekinesis).
     */
    public record Strike(int id, Power power, Vec3 at, Vec3 normal, Vec3 incoming, byte kind, int material, float value) implements CustomPacketPayload {
        public static final byte AIR = 0, FLOOR = 1, WALL = 2, CEILING = 3, WATER = 4, BODY = 5;
        public static final Type<Strike> TYPE = new Type<>(AxthersHeros.id("power_strike"));
        public static final StreamCodec<ByteBuf, Strike> CODEC = new StreamCodec<>() {
            @Override
            public Strike decode(ByteBuf buf) {
                return new Strike(ByteBufCodecs.VAR_INT.decode(buf), Power.CODEC.decode(buf), VEC3.decode(buf), VEC3.decode(buf), VEC3.decode(buf),
                        buf.readByte(), ByteBufCodecs.VAR_INT.decode(buf), buf.readFloat());
            }

            @Override
            public void encode(ByteBuf buf, Strike s) {
                ByteBufCodecs.VAR_INT.encode(buf, s.id);
                Power.CODEC.encode(buf, s.power);
                VEC3.encode(buf, s.at);
                VEC3.encode(buf, s.normal);
                VEC3.encode(buf, s.incoming);
                buf.writeByte(s.kind);
                ByteBufCodecs.VAR_INT.encode(buf, s.material);
                buf.writeFloat(s.value);
            }
        };

        @Override
        public Type<Strike> type() {
            return TYPE;
        }
    }

    /**
     * Server to clients: the entities a spell really caught ({@link #FROSTED}: inside Frost's cone and slowed;
     * {@link #FROZEN}: held by Stasis), so the look marks exactly those and implies nothing about the rest.
     */
    public record Marked(int id, byte what, int[] entities) implements CustomPacketPayload {
        public static final byte FROSTED = 1, FROZEN = 2;
        public static final int MAX = 512;
        public static final Type<Marked> TYPE = new Type<>(AxthersHeros.id("power_marked"));
        public static final StreamCodec<ByteBuf, Marked> CODEC = new StreamCodec<>() {
            @Override
            public Marked decode(ByteBuf buf) {
                int id = ByteBufCodecs.VAR_INT.decode(buf);
                byte what = buf.readByte();
                int n = ByteBufCodecs.VAR_INT.decode(buf);
                if (n < 0 || n > MAX) throw new IllegalArgumentException("too many marked entities: " + n);
                int[] e = new int[n];
                for (int i = 0; i < n; i++) e[i] = ByteBufCodecs.VAR_INT.decode(buf);
                return new Marked(id, what, e);
            }

            @Override
            public void encode(ByteBuf buf, Marked m) {
                ByteBufCodecs.VAR_INT.encode(buf, m.id);
                buf.writeByte(m.what);
                int n = Math.min(MAX, m.entities.length);
                ByteBufCodecs.VAR_INT.encode(buf, n);
                for (int i = 0; i < n; i++) ByteBufCodecs.VAR_INT.encode(buf, m.entities[i]);
            }
        };

        @Override
        public Type<Marked> type() {
            return TYPE;
        }
    }

    /**
     * Server to a distant player (past the range spells are drawn at, yet inside a front's reach): a front set off at
     * {@code at} at {@code start} (game time) and runs {@code reach} blocks at {@link Blast#WAVE_SPEED}. The client shows a
     * marker on the horizon and plays the boom when the front really reaches it. Sent once per player per front, also
     * to a player who comes into reach after it started.
     */
    public record Front(int id, Power power, Vec3 at, long start, float reach, float size) implements CustomPacketPayload {
        public static final Type<Front> TYPE = new Type<>(AxthersHeros.id("power_front"));
        public static final StreamCodec<ByteBuf, Front> CODEC = new StreamCodec<>() {
            @Override
            public Front decode(ByteBuf buf) {
                return new Front(ByteBufCodecs.VAR_INT.decode(buf), Power.CODEC.decode(buf), VEC3.decode(buf), ByteBufCodecs.VAR_LONG.decode(buf),
                        Mth.clamp(buf.readFloat(), 0f, Blast.MAX_WAVE), Mth.clamp(buf.readFloat(), 0f, 200f));
            }

            @Override
            public void encode(ByteBuf buf, Front f) {
                ByteBufCodecs.VAR_INT.encode(buf, f.id);
                Power.CODEC.encode(buf, f.power);
                VEC3.encode(buf, f.at);
                ByteBufCodecs.VAR_LONG.encode(buf, f.start);
                buf.writeFloat(f.reach);
                buf.writeFloat(f.size);
            }
        };

        @Override
        public Type<Front> type() {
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
