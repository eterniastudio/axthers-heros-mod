package com.axther.heros.core.client.fx;

/** 1D gradient (Perlin) noise in -1..1, one independent channel per {@code salt}. */
final class SmoothNoise {
    private SmoothNoise() {}

    static float sample(float x, int salt) {
        int i = (int) Math.floor(x);
        float f = x - i;
        float g0 = grad(i, salt), g1 = grad(i + 1, salt);
        float u = f * f * f * (f * (f * 6 - 15) + 10);
        float v0 = g0 * f, v1 = g1 * (f - 1);
        return (v0 + (v1 - v0) * u) * 2f; // gradient noise peaks near +-0.5; rescale to about +-1
    }

    private static float grad(int i, int salt) {
        int h = i * 0x27D4EB2D ^ salt * 0x165667B1;
        h ^= h >>> 15;
        h *= 0x2C1B3C6D;
        h ^= h >>> 12;
        return ((h & 0xFFFF) / 32767.5f) - 1f;
    }
}
