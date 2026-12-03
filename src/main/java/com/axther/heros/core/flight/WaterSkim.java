package com.axther.heros.core.flight;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Powered flight over water. A flier skims the surface instead of falling in by accident, and enters only by looking
 * nearly straight down (measured from world down, so a roll or loop cannot fake it) and flying downward.
 * <p>
 * This is part of the movement model, not a platform: the client folds it into its predicted velocity every tick, and
 * the server checks the same rule against the moves it receives ({@link FlightManager}). The into-water part of the
 * velocity is turned into speed along the surface, so a skim never costs momentum or a boost.
 */
public final class WaterSkim {
    private WaterSkim() {}

    /** Below this (blocks under the surface) the flier is already in the water: the skim lets go. */
    public static final double SUBMERGED = 0.6;
    /** Share of the gap to the skim height a descent may close each tick: an exponential flare, never a bounce. */
    private static final double FLARE = 0.45;
    /** Most the skim lifts a flier that sank a little under its clearance, blocks a tick. */
    private static final double MAX_LIFT = 0.12;
    /** Footprint samples are spaced at most this far apart along the move. */
    private static final double SAMPLE_STEP = 0.75;
    private static final int MAX_STEPS = 16;

    /** The skim's reading of one tick: the constrained velocity and where the surface was (NaN: no water). */
    public record Result(Vec3 velocity, double surface, boolean skimming) {}

    /**
     * Top of the highest exposed, horizontal water surface under the box's footprint along {@code move}, or NaN. Columns
     * stop at the first solid block (terrain is collision's job), and falling water (a waterfall) is not a surface.
     */
    public static double surfaceAlong(BlockGetter level, AABB box, Vec3 move) {
        double length = move.horizontalDistance();
        int steps = Math.min(MAX_STEPS, Math.max(1, (int) Math.ceil(length / SAMPLE_STEP)));
        double top = box.minY + Math.max(0, move.y) + 0.5;
        double bottom = box.minY + Math.min(0, move.y) - 1.5;
        double best = Double.NaN;
        double[] xs = {box.minX + 0.05, (box.minX + box.maxX) / 2, box.maxX - 0.05};
        double[] zs = {box.minZ + 0.05, (box.minZ + box.maxZ) / 2, box.maxZ - 0.05};
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        long lastColumn = Long.MIN_VALUE;
        for (int s = 0; s <= steps; s++) {
            double t = s / (double) steps;
            double ox = move.x * t, oz = move.z * t;
            for (double x : xs) {
                for (double z : zs) {
                    int bx = Mth.floor(x + ox), bz = Mth.floor(z + oz);
                    long column = BlockPos.asLong(bx, 0, bz);
                    if (column == lastColumn) continue;
                    lastColumn = column;
                    double h = columnSurface(level, pos, bx, bz, top, bottom);
                    if (!Double.isNaN(h) && (Double.isNaN(best) || h > best)) best = h;
                }
            }
        }
        return best;
    }

    private static double columnSurface(BlockGetter level, BlockPos.MutableBlockPos pos, int x, int z, double top, double bottom) {
        for (int y = Mth.floor(top); y >= Mth.floor(bottom); y--) {
            pos.set(x, y, z);
            BlockState state = level.getBlockState(pos);
            FluidState fluid = state.getFluidState();
            if (!state.getCollisionShape(level, pos).isEmpty()) return Double.NaN;
            if (fluid.isEmpty()) continue;
            if (!fluid.is(FluidTags.WATER)) return Double.NaN;
            if (fluid.hasProperty(FlowingFluid.FALLING) && fluid.getValue(FlowingFluid.FALLING)) return Double.NaN;
            // only the top of the water counts: anything above it must be open air
            BlockPos above = pos.above();
            if (!level.getFluidState(above).isEmpty()) return Double.NaN;
            return y + fluid.getHeight(level, pos);
        }
        return Double.NaN;
    }

    /**
     * The velocity a powered flier in {@code box} may fly this tick. Never pulls a flier toward the water, never lifts
     * one already comfortably above it, and lets go entirely once {@code diveOpen} or already submerged.
     */
    public static Result constrain(BlockGetter level, AABB box, Vec3 velocity, boolean diveOpen, double clearance) {
        double surface = surfaceAlong(level, box, velocity);
        if (Double.isNaN(surface)) return new Result(velocity, surface, false);
        double height = box.minY - surface;
        if (diveOpen || height < -SUBMERGED) return new Result(velocity, surface, false);

        double floor = surface + clearance;
        double gap = box.minY - floor;
        double vy = velocity.y;
        double allowed;
        if (gap < -0.02) {
            // dipped under the skim height (a wave of flowing water, a shoreline step): ease back up, no snap
            allowed = Math.max(vy, Math.min(MAX_LIFT, -gap * 0.5));
        } else if (vy < 0) {
            // descending toward the water: the closer, the less of the gap a tick may close
            allowed = Math.max(vy, -gap * FLARE);
        } else {
            return new Result(velocity, surface, height < 3.5);
        }
        if (allowed == vy) return new Result(velocity, surface, height < 3.5);

        // The into-water part becomes speed along the surface: the same speed, flatter.
        double hx = velocity.x, hz = velocity.z;
        double horizontal = Math.sqrt(hx * hx + hz * hz);
        if (horizontal > 0.05 && allowed < 0.05) {
            double speed = velocity.length();
            double along = Math.sqrt(Math.max(0, speed * speed - allowed * allowed));
            double scale = along / horizontal;
            hx *= scale;
            hz *= scale;
        }
        return new Result(new Vec3(hx, allowed, hz), surface, true);
    }

    /**
     * Whether the look (unfolded flight aim, degrees) points at least {@code angle} degrees below the horizon, measured
     * from world down: the look vector's downward component, which no roll or wrapped Euler angle can fake.
     */
    public static boolean looksDown(float yaw, float pitch, double angle) {
        double lookY = -Math.sin(Math.toRadians(pitch));
        // past a pole (a loop) the unfolded pitch is above 90: its look still has a real vertical component
        return lookY <= -Math.sin(Math.toRadians(angle));
    }

    /**
     * The dive gate, per flier, on both sides: opens after the look has been held {@code intentTicks} ticks past the dive
     * angle while not reversing or mid-trick, and closes once the look rises past the exit angle (hysteresis).
     */
    public static final class Gate {
        private int held;
        private boolean open;

        public boolean update(float yaw, float pitch, boolean reversing, boolean trick) {
            double enter = FlightConfig.get(FlightConfig.DIVE_ANGLE);
            double exit = Math.min(enter, FlightConfig.get(FlightConfig.DIVE_EXIT_ANGLE));
            if (reversing || trick) {
                held = 0;
                open = false;
                return false;
            }
            if (open) {
                open = looksDown(yaw, pitch, exit);
                if (!open) held = 0;
            } else if (looksDown(yaw, pitch, enter)) {
                open = ++held > FlightConfig.get(FlightConfig.DIVE_INTENT_TICKS) - 1;
            } else {
                held = 0;
            }
            return open;
        }

        public boolean open() {
            return open;
        }

        public void reset() {
            held = 0;
            open = false;
        }
    }

    /** Whether the skim applies at all (config). */
    public static boolean enabled() {
        return FlightConfig.get(FlightConfig.WATER_SKIM);
    }

    public static double clearance() {
        return FlightConfig.get(FlightConfig.SKIM_CLEARANCE);
    }
}
