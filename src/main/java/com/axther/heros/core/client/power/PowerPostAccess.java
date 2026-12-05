package com.axther.heros.core.client.power;

/** What the automated course may read from the power client. */
public final class PowerPostAccess {
    private PowerPostAccess() {}

    public static boolean broken() {
        return PowerPost.broken();
    }

    public static int gathering() {
        return Charges.gathering();
    }

    public static float lastScale() {
        return SpellFx.lastScale();
    }

    /** Blocks Rewind is flying home now, and the most at once. */
    public static int returning() {
        return Returns.count();
    }

    public static int mostReturning() {
        return Returns.most();
    }

    /** World-space shapes the last frame drew (seams, rings, ribbons: the post-free part of every signature). */
    public static int marks() {
        return WorldMarks.lastQuads();
    }

    public static boolean gripping() {
        return SpellFx.gripping();
    }
}
