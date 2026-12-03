package com.axther.heros.core.flight;

/** Speed bands relative to a source's configured surge speed. */
public enum SonicPower {
    CRUISE(0, 0, 0, null),
    FIRST(0.93, 4.2f, 1, "sonic_break"),
    SECOND(1.10, 8.5f, 2, "sonic_double_break"),
    THIRD(1.25, 13.0f, 3, "sonic_crown_break");

    public final double threshold;
    public final float radius;
    public final int rings;
    public final String gesture;

    SonicPower(double threshold, float radius, int rings, String gesture) {
        this.threshold = threshold;
        this.radius = radius;
        this.rings = rings;
        this.gesture = gesture;
    }

    public static SonicPower at(double ratio) {
        if (ratio >= THIRD.threshold) return THIRD;
        if (ratio >= SECOND.threshold) return SECOND;
        if (ratio >= FIRST.threshold) return FIRST;
        return CRUISE;
    }

    /** Average four movement samples so batched packets do not turn a cruise into a boom. */
    public static final class Meter {
        private final double[] distances = new double[4];
        private final double[] durations = new double[4];
        private int cursor, samples, belowBand;
        private SonicPower previous = CRUISE;

        /** Returns a beat only on an upward crossing. Slowing below the band rearms it. */
        public SonicPower update(double blocks, double movementTicks, double surge, boolean thrust, boolean hero) {
            distances[cursor] = blocks;
            durations[cursor] = movementTicks;
            cursor = (cursor + 1) % distances.length;
            samples = Math.min(distances.length, samples + 1);
            if (samples < distances.length || surge <= 0) return CRUISE;
            double distance = 0, ticks = 0;
            for (int i = 0; i < samples; i++) {
                distance += distances[i];
                ticks += durations[i];
            }
            double ratio = distance / (ticks * surge);
            SonicPower next = at(ratio);
            if (!hero && next.ordinal() > FIRST.ordinal()) next = FIRST;
            if (next.ordinal() < previous.ordinal() && ratio < previous.threshold - 0.06) {
                if (++belowBand >= 4) {
                    previous = next;
                    belowBand = 0;
                }
            } else belowBand = 0;
            if (next.ordinal() > previous.ordinal() && thrust) {
                previous = next;
                return next;
            }
            return CRUISE;
        }

        public void reset() {
            samples = cursor = belowBand = 0;
            previous = CRUISE;
        }
    }
}
