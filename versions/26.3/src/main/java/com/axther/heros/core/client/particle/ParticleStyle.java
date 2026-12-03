package com.axther.heros.core.client.particle;

/**
 * Motion, shape and rendering of one particle type. One generic particle class reads these, so the whole
 * library behaves consistently and new types are a line here plus a sprite sheet.
 *
 * @param frames     sprite frames in the sheet
 * @param animation  how frames advance
 * @param minLife    lifetime range in ticks
 * @param size       base quad half-size in blocks
 * @param sizeCurve  how size evolves over the lifetime
 * @param gravity    vanilla gravity units (negative rises)
 * @param friction   velocity multiplier per tick
 * @param physics    collides with blocks
 * @param spin       max roll speed in radians per tick (randomised, either direction)
 * @param sway       horizontal flutter amplitude (leaves, embers)
 * @param additive   additive glow layer, otherwise alpha-blended
 * @param glow       fullbright; otherwise lit by the world
 * @param fadeIn     fraction of life spent fading in
 * @param fadeOut    fraction of life at which fade-out starts
 * @param flicker    alpha flicker strength 0..1
 */
public record ParticleStyle(int frames, Animation animation, int minLife, int maxLife, float size, SizeCurve sizeCurve,
                            float gravity, float friction, boolean physics, float spin, float sway,
                            boolean additive, boolean glow, float fadeIn, float fadeOut, float flicker) {

    public enum Animation {
        /** Plays once across the lifetime. */
        AGE,
        /** Loops at {@link #LOOP_TICKS} ticks per frame from a random start. */
        LOOP,
        /** Picks one random frame and keeps it (variety, e.g. debris chunks, glyphs). */
        RANDOM
    }

    public enum SizeCurve { CONSTANT, SHRINK, GROW, POP, PULSE, EXPAND }

    public static final int LOOP_TICKS = 2;

    public static Builder builder(int frames) {
        return new Builder(frames);
    }

    public static final class Builder {
        private final int frames;
        private Animation animation = Animation.AGE;
        private int minLife = 20, maxLife = 30;
        private float size = 0.1f;
        private SizeCurve sizeCurve = SizeCurve.SHRINK;
        private float gravity, friction = 0.96f, spin, sway;
        private boolean physics, additive = true, glow = true;
        private float fadeIn = 0.08f, fadeOut = 0.6f, flicker;

        Builder(int frames) { this.frames = frames; }

        public Builder anim(Animation a) { animation = a; return this; }
        public Builder life(int min, int max) { minLife = min; maxLife = max; return this; }
        public Builder size(float s, SizeCurve c) { size = s; sizeCurve = c; return this; }
        public Builder gravity(float g) { gravity = g; return this; }
        public Builder friction(float f) { friction = f; return this; }
        public Builder physics() { physics = true; return this; }
        public Builder spin(float s) { spin = s; return this; }
        public Builder sway(float s) { sway = s; return this; }
        public Builder blended() { additive = false; return this; }
        public Builder lit() { glow = false; return this; }
        public Builder fade(float in, float outStart) { fadeIn = in; fadeOut = outStart; return this; }
        public Builder flicker(float f) { flicker = f; return this; }

        public ParticleStyle build() {
            return new ParticleStyle(frames, animation, minLife, Math.max(minLife, maxLife), size, sizeCurve, gravity, friction,
                    physics, spin, sway, additive, glow, fadeIn, fadeOut, flicker);
        }
    }
}
