package com.axther.heros.core.flight;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * How a flight source handles, from data ({@code data/<namespace>/axthers_heros/flight_profiles/<source path>.json}, written
 * by {@code tools/data/core/gen_flight_data.py}). Speeds live in the server config (cruise and surge, scaled per
 * source); this is everything else. Synced to clients, which predict with it.
 *
 * @param powered  false: an unpowered glide (no climbing; speed only from height)
 * @param climb    rise speed on the jump key, blocks a tick
 * @param sink     sink speed on the sneak key, blocks a tick
 * @param strafe   side-step speed as a share of cruise
 * @param accel    share of the gap to a faster wanted velocity closed each tick
 * @param brake    share of the gap to a slower wanted velocity closed each tick (the back key, and below cruise)
 * @param coast    share of the speed above cruise shed each tick after letting go of forward (a surge coasts down)
 * @param turn     how many degrees a tick the path may bend at cruise (less the faster it goes)
 * @param bankMax  deepest roll into a turn, degrees
 * @param bankGain how hard the body rolls for a given sideways acceleration (1 = coordinated flight)
 * @param flaps    winged: a wing beat drives the pose and the flap sounds
 * @param weight   0 light, 1 heavy: how slowly the pose follows the motion
 * @param leanMax  furthest the body lies forward, degrees (a float stays near upright)
 */
public record FlightFeel(boolean powered, double climb, double sink, double strafe, double accel, double brake, double coast,
                         double turn, float bankMax, float bankGain, boolean flaps, float weight, float leanMax) {

    /** A neutral, balanced flier (used for a source with no data). */
    public static final FlightFeel DEFAULT = new FlightFeel(true, 0.45, 0.5, 0.7, 0.16, 0.22, 0.06, 7, 55f, 1f, false, 0.5f, 165f);

    public static final Codec<FlightFeel> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("powered", true).forGetter(FlightFeel::powered),
            Codec.doubleRange(0, 3).optionalFieldOf("climb", DEFAULT.climb).forGetter(FlightFeel::climb),
            Codec.doubleRange(0, 3).optionalFieldOf("sink", DEFAULT.sink).forGetter(FlightFeel::sink),
            Codec.doubleRange(0, 2).optionalFieldOf("strafe", DEFAULT.strafe).forGetter(FlightFeel::strafe),
            Codec.doubleRange(0.01, 1).optionalFieldOf("accel", DEFAULT.accel).forGetter(FlightFeel::accel),
            Codec.doubleRange(0.01, 1).optionalFieldOf("brake", DEFAULT.brake).forGetter(FlightFeel::brake),
            Codec.doubleRange(0.005, 1).optionalFieldOf("coast", DEFAULT.coast).forGetter(FlightFeel::coast),
            Codec.doubleRange(0.5, 45).optionalFieldOf("turn", DEFAULT.turn).forGetter(FlightFeel::turn),
            Codec.floatRange(0, 90).optionalFieldOf("bank_max", DEFAULT.bankMax).forGetter(FlightFeel::bankMax),
            Codec.floatRange(0, 4).optionalFieldOf("bank_gain", DEFAULT.bankGain).forGetter(FlightFeel::bankGain),
            Codec.BOOL.optionalFieldOf("flaps", false).forGetter(FlightFeel::flaps),
            Codec.floatRange(0, 1).optionalFieldOf("weight", DEFAULT.weight).forGetter(FlightFeel::weight),
            Codec.floatRange(0, 180).optionalFieldOf("lean_max", DEFAULT.leanMax).forGetter(FlightFeel::leanMax)
    ).apply(i, FlightFeel::new));

    public static final StreamCodec<ByteBuf, FlightFeel> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public FlightFeel decode(ByteBuf b) {
            return new FlightFeel(b.readBoolean(), clamp(b.readDouble(), 0, 3), clamp(b.readDouble(), 0, 3), clamp(b.readDouble(), 0, 2),
                    clamp(b.readDouble(), 0.01, 1), clamp(b.readDouble(), 0.01, 1), clamp(b.readDouble(), 0.005, 1),
                    clamp(b.readDouble(), 0.5, 45),
                    (float) clamp(b.readFloat(), 0, 90), (float) clamp(b.readFloat(), 0, 4), b.readBoolean(),
                    (float) clamp(b.readFloat(), 0, 1), (float) clamp(b.readFloat(), 0, 180));
        }

        @Override
        public void encode(ByteBuf b, FlightFeel f) {
            b.writeBoolean(f.powered);
            b.writeDouble(f.climb);
            b.writeDouble(f.sink);
            b.writeDouble(f.strafe);
            b.writeDouble(f.accel);
            b.writeDouble(f.brake);
            b.writeDouble(f.coast);
            b.writeDouble(f.turn);
            b.writeFloat(f.bankMax);
            b.writeFloat(f.bankGain);
            b.writeBoolean(f.flaps);
            b.writeFloat(f.weight);
            b.writeFloat(f.leanMax);
        }
    };

    private static double clamp(double v, double lo, double hi) {
        return Double.isFinite(v) ? Math.max(lo, Math.min(hi, v)) : lo;
    }
}
