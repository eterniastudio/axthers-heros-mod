package com.axther.heros.core.power;

import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/** What the GameTests may reach inside powers. */
public final class PowerTestAccess {
    private PowerTestAccess() {}

    public static Vec3 target(ServerSpell spell) {
        return spell.target;
    }

    public static void tearAndLand(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos from, net.minecraft.core.BlockPos to) {
        PowerTerrain.tearAndLand(level, from, to);
    }

    public static int restore(net.minecraft.server.level.ServerLevel level, Vec3 center, double radius) {
        return PowerTerrain.restore(level, center, radius, 10_000, null);
    }

    /** Forces destruction on or off (null: back to the config). */
    public static void destructive(@Nullable Boolean on) {
        PowerConfig.destructiveOverride = on;
    }
}
