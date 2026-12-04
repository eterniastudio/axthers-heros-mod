package com.axther.heros.core.power;

/**
 * The size of every big hit, shared by the server (what it breaks and whom it throws) and the client (how big the
 * fireball, the mushroom and the shock wave look), so the ring of destruction and the ring on screen run together.
 *
 * <ul>
 *   <li>{@code scale}: the fireball and mushroom cloud's size in blocks (0: no fireball).</li>
 *   <li>{@code crater}: the bowl blasted out of the ground.</li>
 *   <li>{@code wave}: how far the shock wave runs, hurting and throwing what it passes.</li>
 *   <li>{@code flatten}: within it the wave tears down trees and buildings (fully at half the distance).</li>
 *   <li>{@code scorch}: within it the ground is burnt and set alight.</li>
 * </ul>
 */
public enum Blast {
    //            scale crater wave  flatten scorch fire   thrown launch damage fling  molten style            tint
    EMBER(        6f,   5.5f,  32f,  14f,    11f,   0.30f, 30,    1.3f,  7f,    1.4f,  false, Style.FIREBALL, 0xFF7A2E),
    THROWN(       0f,   3f,    14f,  5f,     0f,    0f,    10,    0.9f,  3f,    0.9f,  false, Style.NONE,     0xB57BFF),
    CRIMSON_RIFT( 0f,   14f,   60f,  30f,    0f,    0f,    160,   1.9f,  10f,   2.0f,  false, Style.NONE,     0xFF1E3C),
    BLACK_SUN(    11f,  14f,   72f,  36f,    20f,   0.10f, 150,   2.0f,  14f,   2.4f,  false, Style.FIREBALL, 0xFF2A6A),
    DETONATION(   16f,  20f,   96f,  48f,    34f,   0.14f, 260,   2.4f,  22f,   3.0f,  false, Style.MUSHROOM, 0xFFB347),
    SINGULARITY(  8f,   10f,   48f,  22f,    0f,    0f,    120,   2.0f,  10f,   2.4f,  false, Style.FIREBALL, 0xA24BFF),
    STARFALL(     24f,  28f,   128f, 66f,    50f,   0.12f, 320,   2.8f,  30f,   3.4f,  true,  Style.MUSHROOM, 0xFF8A3D),
    ZENITH(       40f,  42f,   176f, 100f,   78f,   0.10f, 420,   3.3f,  40f,   4.2f,  true,  Style.MUSHROOM, 0xFFC233);

    /** How fast the shock wave runs, in blocks per tick (60 blocks a second). */
    public static final double WAVE_SPEED = 3.0;

    public enum Style { NONE, FIREBALL, MUSHROOM }

    public final float scale, crater, wave, flatten, scorch, fire, launch, damage, fling;
    public final int thrown, tint;
    public final boolean molten;
    public final Style style;

    Blast(float scale, float crater, float wave, float flatten, float scorch, float fire, int thrown, float launch, float damage,
          float fling, boolean molten, Style style, int tint) {
        this.scale = scale;
        this.crater = crater;
        this.wave = wave;
        this.flatten = flatten;
        this.scorch = scorch;
        this.fire = fire;
        this.thrown = thrown;
        this.launch = launch;
        this.damage = damage;
        this.fling = fling;
        this.molten = molten;
        this.style = style;
        this.tint = tint;
    }

    /** Ticks for the shock wave to reach {@code distance} blocks. */
    public static double arrival(double distance) {
        return distance / WAVE_SPEED;
    }

    /** How long the fireball and its cloud stay on screen, in seconds. */
    public float lifeSeconds() {
        return switch (style) {
            case NONE -> 0f;
            case FIREBALL -> 3.5f + scale * 0.15f;
            case MUSHROOM -> 10f + scale * 0.35f;
        };
    }
}
