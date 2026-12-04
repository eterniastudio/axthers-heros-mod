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

    public static boolean gripping() {
        return SpellFx.gripping();
    }
}
