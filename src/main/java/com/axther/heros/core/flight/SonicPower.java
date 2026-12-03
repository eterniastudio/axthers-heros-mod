package com.axther.heros.core.flight;

/** Speed bands relative to a source's configured surge speed; crossing one upward sets off a sonic boom. */
public enum SonicPower {
    CRUISE(0, 0, 0, null),
    FIRST(0.93, 4.2f, 1, "sonic_break"),
    SECOND(1.10, 8.5f, 2, "sonic_double_break"),
    THIRD(1.25, 13.0f, 3, "sonic_crown_break");

    /** Share of the surge speed at which the band starts. */
    public final double threshold;
    /** Shock wave radius, blocks. */
    public final float radius;
    public final int rings;
    /** The avatar gesture played on the crossing, or null. */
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

    /**
     * Watches a flier's speed over the last few movement samples and reports upward band crossings. Averaging keeps a
     * lag-bunched burst of movement packets from reading as a boom, and a band only rearms after the flier has clearly
     * dropped below it for a while, so holding speed at a threshold does not repeat the boom.
     */
    public static final class Meter {
        private static final int WINDOW = 4;
        /** How far below a band's threshold the speed must fall, and for how many samples, to rearm it. */
        private static final double REARM_MARGIN = 0.06;
        private static final int REARM_SAMPLES = 4;

        private final double[] distances = new double[WINDOW];
        private final double[] durations = new double[WINDOW];
        private int cursor, samples, belowBand;
        private SonicPower reached = CRUISE;

        /**
         * Feeds one sample ({@code blocks} moved over {@code movementTicks}) and returns the band just crossed, or
         * {@link #CRUISE}. Only {@code thrust} (the flier pushing on) can cross; non-hero sources stop at {@link #FIRST}.
         */
        public SonicPower update(double blocks, double movementTicks, double surge, boolean thrust, boolean hero) {
            distances[cursor] = blocks;
            durations[cursor] = movementTicks;
            cursor = (cursor + 1) % WINDOW;
            samples = Math.min(WINDOW, samples + 1);
            if (samples < WINDOW || surge <= 0) return CRUISE;

            double distance = 0, ticks = 0;
            for (int i = 0; i < WINDOW; i++) {
                distance += distances[i];
                ticks += durations[i];
            }
            double ratio = distance / (ticks * surge);
            SonicPower band = at(ratio);
            if (!hero && band.ordinal() > FIRST.ordinal()) band = FIRST;

            if (band.ordinal() < reached.ordinal() && ratio < reached.threshold - REARM_MARGIN) {
                if (++belowBand >= REARM_SAMPLES) {
                    reached = band;
                    belowBand = 0;
                }
            } else {
                belowBand = 0;
            }
            if (band.ordinal() > reached.ordinal() && thrust) {
                reached = band;
                return band;
            }
            return CRUISE;
        }

        public void reset() {
            samples = cursor = belowBand = 0;
            reached = CRUISE;
        }
    }
}
