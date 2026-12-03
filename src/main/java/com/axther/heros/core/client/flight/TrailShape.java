package com.axther.heros.core.client.flight;

/**
 * The shape math of the flight trails, kept free of rendering classes so the GameTests can check it: how wide the air
 * breathes along a trail, which segments a broken (bat) trail leaves out, and how its alpha tears.
 */
public final class TrailShape {
    private TrailShape() {}

    /** The width of air breathes along the trail (keyed by the point's tick, so it travels with it and never swims). */
    public static float wobble(int tick) {
        return 1f + 0.12f * sin(tick * 1.9f) + 0.06f * sin(tick * 4.3f + 1f);
    }

    /** A torn (bat) trail's width: wider swings than air, so up close it reads as smoke, not an even contrail. */
    public static float tornWidth(int tick) {
        return 1f + 0.42f * sin(tick * 2.7f) + 0.2f * sin(tick * 6.1f + 2f);
    }

    /** A torn trail's alpha per point: 0.35 to 1, keyed by the tick (the smoke thickens and thins along it). */
    public static float tornAlpha(int tick) {
        return 0.35f + 0.65f * ((hash(tick + 0x51) & 255) / 255f);
    }

    /** Whether a broken trail leaves out the segment that starts at the point laid on {@code tick} (about one in four). */
    public static boolean gap(int tick) {
        return (hash(tick) & 3) == 0;
    }

    static int hash(int tick) {
        int h = tick * 0x9E3779B1;
        return h ^ (h >>> 15);
    }

    private static float sin(float x) {
        return (float) Math.sin(x);
    }
}
