package com.axther.heros.core.flight;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.StreamCodec;

/**
 * How a flight source handles, from data ({@code data/<namespace>/axthers_heros/flight_profiles/<source path>.json}).
 * Speeds live in the server config; this is everything else. Synced to clients, which predict with it.
 *
 * @param powered  false: an unpowered glide (no climbing; speed only from height)
 * @param climb    rise speed on the jump key, blocks a tick
 * @param sink     sink speed on the sneak key, blocks a tick
 * @param strafe   side-step speed as a share of cruise
 * @param accel    share of the gap to a faster wanted velocity closed each tick
 * @param brake    share of the gap to a slower wanted velocity closed each tick (the back key, and below cruise)
 * @param coast    share of the speed above cruise shed each tick after letting go of forward
 * @param turn     degrees a tick the path may bend at cruise (less the faster it goes)
 * @param bankMax  deepest roll into a turn, degrees
 * @param bankGain how hard the body rolls for a given sideways acceleration (1 = coordinated flight)
 * @param flaps    winged: a wing beat drives the pose and the flap sounds
 * @param weight   0 light, 1 heavy: how slowly the pose follows the motion
 * @param leanMax  furthest the body lies forward, degrees
 */
public record FlightFeel(boolean powered, double climb, double sink, double strafe, double accel, double brake, double coast,
                         double turn, float bankMax, float bankGain, boolean flaps, float weight, float leanMax) {

    /** A neutral, balanced flier, used for a source with no data. */
    public static final FlightFeel DEFAULT = new FlightFeel(true, 0.45, 0.5, 0.7, 0.16, 0.22, 0.06, 7, 55f, 1f, false, 0.5f, 165f);

    // Valid ranges, shared by the data codec (rejects) and the network codec (clamps).
    private static final double MAX_VERTICAL = 3, MAX_STRAFE = 2;
    private static final double MIN_RESPONSE = 0.01, MIN_COAST = 0.005, MAX_RESPONSE = 1;
    private static final double MIN_TURN = 0.5, MAX_TURN = 45;
    private static final float MAX_BANK = 90, MAX_BANK_GAIN = 4, MAX_LEAN = 180;

    public static final Codec<FlightFeel> CODEC = RecordCodecBuilder.create(i -> i.group(
            Codec.BOOL.optionalFieldOf("powered", true).forGetter(FlightFeel::powered),
            Codec.doubleRange(0, MAX_VERTICAL).optionalFieldOf("climb", DEFAULT.climb).forGetter(FlightFeel::climb),
            Codec.doubleRange(0, MAX_VERTICAL).optionalFieldOf("sink", DEFAULT.sink).forGetter(FlightFeel::sink),
            Codec.doubleRange(0, MAX_STRAFE).optionalFieldOf("strafe", DEFAULT.strafe).forGetter(FlightFeel::strafe),
            Codec.doubleRange(MIN_RESPONSE, MAX_RESPONSE).optionalFieldOf("accel", DEFAULT.accel).forGetter(FlightFeel::accel),
            Codec.doubleRange(MIN_RESPONSE, MAX_RESPONSE).optionalFieldOf("brake", DEFAULT.brake).forGetter(FlightFeel::brake),
            Codec.doubleRange(MIN_COAST, MAX_RESPONSE).optionalFieldOf("coast", DEFAULT.coast).forGetter(FlightFeel::coast),
            Codec.doubleRange(MIN_TURN, MAX_TURN).optionalFieldOf("turn", DEFAULT.turn).forGetter(FlightFeel::turn),
            Codec.floatRange(0, MAX_BANK).optionalFieldOf("bank_max", DEFAULT.bankMax).forGetter(FlightFeel::bankMax),
            Codec.floatRange(0, MAX_BANK_GAIN).optionalFieldOf("bank_gain", DEFAULT.bankGain).forGetter(FlightFeel::bankGain),
            Codec.BOOL.optionalFieldOf("flaps", false).forGetter(FlightFeel::flaps),
            Codec.floatRange(0, 1).optionalFieldOf("weight", DEFAULT.weight).forGetter(FlightFeel::weight),
            Codec.floatRange(0, MAX_LEAN).optionalFieldOf("lean_max", DEFAULT.leanMax).forGetter(FlightFeel::leanMax)
    ).apply(i, FlightFeel::new));

    /** Wire form; every value is clamped on decode so a hostile server cannot break client prediction. */
    public static final StreamCodec<ByteBuf, FlightFeel> STREAM_CODEC = new StreamCodec<>() {
        @Override
        public FlightFeel decode(ByteBuf b) {
            boolean powered = b.readBoolean();
            double climb = clamp(b.readDouble(), 0, MAX_VERTICAL);
            double sink = clamp(b.readDouble(), 0, MAX_VERTICAL);
            double strafe = clamp(b.readDouble(), 0, MAX_STRAFE);
            double accel = clamp(b.readDouble(), MIN_RESPONSE, MAX_RESPONSE);
            double brake = clamp(b.readDouble(), MIN_RESPONSE, MAX_RESPONSE);
            double coast = clamp(b.readDouble(), MIN_COAST, MAX_RESPONSE);
            double turn = clamp(b.readDouble(), MIN_TURN, MAX_TURN);
            float bankMax = (float) clamp(b.readFloat(), 0, MAX_BANK);
            float bankGain = (float) clamp(b.readFloat(), 0, MAX_BANK_GAIN);
            boolean flaps = b.readBoolean();
            float weight = (float) clamp(b.readFloat(), 0, 1);
            float leanMax = (float) clamp(b.readFloat(), 0, MAX_LEAN);
            return new FlightFeel(powered, climb, sink, strafe, accel, brake, coast, turn, bankMax, bankGain, flaps, weight, leanMax);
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
