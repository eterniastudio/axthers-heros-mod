package com.axther.heros.core.power;

import net.minecraft.util.Mth;

/**
 * Limit break: holding the cast key on a blast power gathers power before it is let go. The server times the hold (a
 * client never says how long it held), so the charge is {@link #level} of the ticks between the key going down and up,
 * and the cast is blown up by {@link #multiplier}. The look of the gathering and the HUD read the same numbers.
 */
public final class Overcharge {
    private Overcharge() {}

    /** Held this long or less it is a plain cast; full charge at {@link #FULL}; let go by itself after {@link #LIMIT}. */
    public static final int TAP = 4, FULL = 70, LIMIT = 300;

    /** 0 (a tap) .. 1 (full) for a hold of {@code held} ticks. */
    public static float level(float held) {
        return Mth.clamp((held - TAP) / (FULL - TAP), 0f, 1f);
    }

    /** How many times bigger a cast at {@code level} is, with the server's most at full charge. */
    public static float multiplier(float level, float most) {
        float eased = level * level * (3 - 2 * level);
        return 1f + (Math.max(most, 1f) - 1f) * eased;
    }
}
