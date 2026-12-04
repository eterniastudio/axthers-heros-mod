package com.axther.heros.core.power;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** What the GameTests may reach inside powers. */
public final class PowerTestAccess {
    private PowerTestAccess() {}

    public static Vec3 target(ServerSpell spell) {
        return spell.target;
    }

    /** Forces destruction on or off (null: back to the config). */
    public static void destructive(@Nullable Boolean on) {
        PowerConfig.destructiveOverride = on;
    }
}
