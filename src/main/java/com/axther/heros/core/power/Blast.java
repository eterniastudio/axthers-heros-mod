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
 *
 * An overcharged cast blows each one up by {@link #scaled}: the fireball and the wave grow with the charge, the crater
 * and the flattened ring a little slower (they cost the server the most), every size capped. Its kind (fireball or
 * mushroom, molten or not) is the power's own and never changes with the charge.
 */
public final class Blast {
    // name, scale, crater, wave, flatten, scorch, fire, thrown, launch, damage, fling, molten, style, tint
    // Each power's own kind, authored: only Detonation raises a mushroom; only Zenith melts its floor; Ember, Rift and
    // Singularity send no round shock wave at all (see ServerSpell). Ember and Singularity keep entries for the client's
    // sizes; their gameplay no longer goes through a wave.
    public static final Blast EMBER = new Blast("ember", 6f,   5.5f,  32f,  14f,    11f,   0.30f, 30,    1.3f,  7f,    1.4f,  false, Style.NONE,     0xFF7A2E);
    public static final Blast THROWN = new Blast("thrown", 0f,   3f,    14f,  5f,     0f,    0f,    10,    0.9f,  3f,    0.9f,  false, Style.NONE,     0xB57BFF);
    public static final Blast CRIMSON_RIFT = new Blast("crimson_rift", 0f,   14f,   60f,  30f,    0f,    0f,    160,   1.9f,  10f,   2.0f,  false, Style.NONE,     0xFF1E3C);
    public static final Blast BLACK_SUN = new Blast("black_sun", 11f,  14f,   72f,  36f,    0f,    0f,    150,   2.0f,  14f,   2.4f,  false, Style.NONE,     0xFF2A6A);
    public static final Blast DETONATION = new Blast("detonation", 16f,  20f,   96f,  48f,    34f,   0.14f, 260,   2.4f,  22f,   3.0f,  false, Style.MUSHROOM, 0xFFB347);
    public static final Blast SINGULARITY = new Blast("singularity", 8f,   10f,   48f,  22f,    0f,    0f,    120,   2.0f,  10f,   2.4f,  false, Style.NONE,     0xA24BFF);
    public static final Blast STARFALL = new Blast("starfall", 24f,  28f,   128f, 66f,    0f,    0f,    320,   2.8f,  30f,   3.4f,  false, Style.NONE,     0xFF8A3D);
    public static final Blast ZENITH = new Blast("zenith", 40f,  42f,   176f, 100f,   78f,   0.10f, 420,   3.3f,  40f,   4.2f,  true,  Style.NONE,     0xFFC233);

    /** How fast the shock wave runs, in blocks per tick (60 blocks a second). */
    public static final double WAVE_SPEED = 3.0;

    /** Caps on an overcharged blast, so the biggest still fits the server's log and Rewind's reach. */
    public static final float MAX_CRATER = 72f, MAX_WAVE = 400f, MAX_FLATTEN = 200f, MAX_SCORCH = 160f;

    public enum Style { NONE, FIREBALL, MUSHROOM }

    /** The blast this one was scaled from (itself when unscaled), and by how much. */
    public final Blast base;
    public final float charge;
    public final String name;
    public final float scale, crater, wave, flatten, scorch, fire, launch, damage, fling;
    public final int thrown, tint;
    public final boolean molten;
    public final Style style;

    private Blast(String name, float scale, float crater, float wave, float flatten, float scorch, float fire, int thrown, float launch, float damage,
          float fling, boolean molten, Style style, int tint) {
        this.name = name;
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
        this.base = this;
        this.charge = 1f;
    }

    private Blast(Blast b, float k) {
        this.name = b.name;
        this.base = b;
        this.charge = k;
        this.scale = b.scale * k;
        this.crater = Math.min(MAX_CRATER, b.crater * (float) Math.pow(k, 0.6));
        this.wave = Math.min(MAX_WAVE, b.wave * k);
        this.flatten = Math.min(MAX_FLATTEN, b.flatten * (float) Math.pow(k, 0.85));
        this.scorch = Math.min(MAX_SCORCH, b.scorch * (float) Math.pow(k, 0.85));
        this.fire = b.fire;
        this.thrown = Math.round(b.thrown * (float) Math.pow(k, 0.7));
        this.launch = b.launch * (float) Math.pow(k, 0.4);
        this.damage = b.damage * k;
        this.fling = b.fling * (float) Math.sqrt(k);
        // an overcharge makes a blast bigger, never a different kind: only the powers authored to melt the ground or
        // raise a mushroom do so (0.13 promoted every big fireball to a mushroom and melted every crater past x1.9)
        this.molten = b.molten;
        this.style = b.style;
        this.tint = b.tint;
    }

    /** This blast blown up {@code k} times (an overcharged cast); 1 or less gives the blast itself. */
    public Blast scaled(float k) {
        return k <= 1.001f ? base : new Blast(base, k);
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
