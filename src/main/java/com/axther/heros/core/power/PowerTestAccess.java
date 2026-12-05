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
        return PowerTerrain.restore(level, center, radius, Integer.MAX_VALUE, null);
    }

    /** Breaks the block at {@code pos} as a blast at {@code by} would (logged). */
    public static void breakBlock(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos, Vec3 by) {
        PowerTerrain.set(level, pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), by);
    }

    /** Lights fire at {@code pos} as a power does (logged). */
    public static void fire(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        PowerTerrain.set(level, pos, net.minecraft.world.level.block.Blocks.FIRE.defaultBlockState());
    }

    /** Stops a spell before its big moment, so it cannot land on the next test. */
    public static void cancel(ServerSpell spell) {
        PowerManager.INSTANCE.cancel(spell);
    }

    public static void resetCooldowns(net.minecraft.server.level.ServerPlayer p) {
        PowerManager.INSTANCE.resetCooldowns(p);
    }

    /** The Rift's cut for a cast (the same one the client draws). */
    public static ImpactShapes.Seam seam(ServerSpell spell) {
        return spell.seam();
    }

    /** Every logged spot within {@code radius} of {@code center}, packed. */
    public static long[] loggedKeys(net.minecraft.server.level.ServerLevel level, Vec3 center, double radius) {
        return PowerTerrain.loggedKeys(level, center, radius);
    }

    /** How the last bolt or thrown body met the world (null: none yet). */
    public static @Nullable PowerPayloads.Strike lastStrike(Power power) {
        return ServerSpell.LAST_STRIKE.get(power);
    }

    public static void clearStrike(Power power) {
        ServerSpell.LAST_STRIKE.remove(power);
    }

    /** Black Sun's ground ring for a cast. */
    public static ImpactShapes.Annulus annulus(ServerSpell spell) {
        return spell.annulus();
    }

    /** Where a Tempest's funnel stands now. */
    public static Vec3 tempestBase(ServerSpell spell) {
        return spell.tempestBase();
    }

    /** Forces the full-charge multiplier (null: back to the config; 1 turns overcharging off). */
    public static void overcharge(@Nullable Float most) {
        PowerConfig.overchargeOverride = most;
    }

    /** Breaks a block as a power would (logged), blamed on {@code by}; returns what was there. */
    public static void breakLogged(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        PowerTerrain.set(level, pos, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), Vec3.atCenterOf(pos));
    }

    /** Starts Rewind's real job from {@code center} (as the spell does) and returns its total and done so far. */
    public static int[] rewindJob(net.minecraft.server.level.ServerLevel level, Vec3 center, double radius) {
        PowerTerrain.Restore job = PowerTerrain.rewind(level, center, radius, null);
        return new int[]{job.total(), job.done()};
    }

    /** Forces destruction on or off (null: back to the config). */
    public static void destructive(@Nullable Boolean on) {
        PowerConfig.destructiveOverride = on;
    }
}
