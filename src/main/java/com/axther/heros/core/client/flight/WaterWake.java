package com.axther.heros.core.client.flight;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.SourceLook;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/** A skimming flier's wake: pairs of diverging crests, each sample clipped to exposed water at its own height. */
final class WaterWake {
    private static final int LIFE = 24, SAMPLES = 12, MAX_CRESTS = 48;
    private static final double MAX_HEIGHT = 3.5;

    private record Crest(Vec3 at, Vec3 forward, float pressure, int born, int rgb) {}

    private static final ArrayDeque<Crest> CRESTS = new ArrayDeque<>();
    /** Water surface height per block column, rebuilt every tick (the sea does not move between frames). */
    private static final Map<Long, Double> HEIGHTS = new HashMap<>();
    private static final Map<Integer, Integer> SKIMMING = new HashMap<>();
    /** Each skimmer's height over the water this tick (blocks, from the hitbox's bottom). */
    private static final Map<Integer, Double> HEIGHT = new HashMap<>();
    /** Whether each skimmer was low over the water last tick (1) or not (0), for the pull-up crescent. */
    private static final Map<Integer, Integer> WAS_LOW = new HashMap<>();
    private static ClientLevel world;

    private WaterWake() {}

    static void tick(ClientLevel level, int tick) {
        if (world != level) clear();
        world = level;
        HEIGHTS.clear();
        SKIMMING.values().removeIf(last -> tick - last > 3);
        WAS_LOW.keySet().removeIf(id -> !SKIMMING.containsKey(id));
        HEIGHT.keySet().removeIf(id -> !SKIMMING.containsKey(id));
        while (!CRESTS.isEmpty() && tick - CRESTS.peekFirst().born >= LIFE) CRESTS.removeFirst();
    }

    static void skim(ClientLevel level, Player pilot, int tick) {
        if (pilot.isInWater()) return;
        double dx = pilot.getX() - pilot.xo, dz = pilot.getZ() - pilot.zo;
        double speed = Math.hypot(dx, dz);
        if (speed < 0.18 || speed > 8.01 || (speed < 2 && (tick + pilot.getId()) % 3 != 0)) return;
        double y = surface(level, pilot.getX(), pilot.getY() + 0.1, pilot.getZ(), 4);
        double height = pilot.getY() - y;
        if (!Double.isFinite(y) || height < -0.04 || height >= MAX_HEIGHT) return;
        SKIMMING.put(pilot.getId(), tick);
        HEIGHT.put(pilot.getId(), height);
        float density = ClientFx.particleDensity();
        if (density <= 0) return;
        float pressure = (float) ((1 - Math.max(0, height) / MAX_HEIGHT) * Math.min(1, speed / 1.35));
        if (pressure < 0.035f) return;
        float lit = 0.25f + 0.75f * level.getMaxLocalRawBrightness(BlockPos.containing(pilot.getX(), y, pilot.getZ())) / 15f;
        int rgb = SourceLook.scale(0xB2D3D7, lit);
        double fx = dx / speed, fz = dz / speed;
        if (pressure > 0.18f && level.random.nextFloat() < pressure * density) {
            for (int side = -1; side <= 1; side += 2) {
                level.addParticle(ParticleTypes.FISHING, pilot.getX() + side * fz * 0.22, y + 0.025, pilot.getZ() - side * fx * 0.22,
                        side * fz * 0.065 - fx * 0.035, 0, -side * fx * 0.065 - fz * 0.035);
            }
        }
        // a fast, low pass throws a sheet of spray off both sides
        if (speed > 1.2 && height < 1.6 && level.random.nextFloat() < pressure * density) {
            for (int i = 0; i < 3; i++) {
                int side = level.random.nextBoolean() ? 1 : -1;
                level.addParticle(ParticleTypes.SPLASH, pilot.getX() - fx * 0.8 + side * fz * 0.5, y + 0.1, pilot.getZ() - fz * 0.8 - side * fx * 0.5,
                        side * fz * 0.25, 0.12 + level.random.nextDouble() * 0.15, -side * fx * 0.25);
            }
        }
        // the low hand: a thin line of spray drawn off the water on the pilot's right, under the trailing arm
        if (height < 0.7 && speed > 0.6 && level.random.nextFloat() < density) {
            double hx = pilot.getX() - fz * 0.45 - fx * 0.2, hz = pilot.getZ() + fx * 0.45 - fz * 0.2;
            level.addParticle(ParticleTypes.SPLASH, hx, y + 0.04, hz, -fx * 0.05, 0.08 + 0.1 * pressure, -fz * 0.05);
        }
        // pulling up hard off the water leaves a crescent of spray where the skim broke away
        Integer was = WAS_LOW.get(pilot.getId());
        boolean low = height < 0.9;
        if (was != null && was == 1 && !low && pilot.getY() - pilot.yo > 0.25 && speed > 0.8) {
            for (int i = 0, n = Math.round(22 * density); i < n; i++) {
                double a = Math.PI * (i / (double) Math.max(1, n - 1) - 0.5);
                double cx = Math.cos(a) * -fx - Math.sin(a) * fz, cz = Math.cos(a) * -fz + Math.sin(a) * fx;
                level.addParticle(ParticleTypes.SPLASH, pilot.getX() + cx * 1.1, y + 0.05, pilot.getZ() + cz * 1.1,
                        cx * 0.18, 0.3 + level.random.nextDouble() * 0.25, cz * 0.18);
            }
        }
        WAS_LOW.put(pilot.getId(), low ? 1 : 0);
        if (CRESTS.size() >= MAX_CRESTS) CRESTS.removeFirst();
        CRESTS.addLast(new Crest(new Vec3(pilot.getX(), y, pilot.getZ()), new Vec3(fx, 0, fz), pressure, tick, rgb));
    }

    private static double surface(ClientLevel level, double x, double top, double z, int depth) {
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int start = Mth.floor(top);
        for (int y = start; y >= start - depth; y--) {
            pos.set(Mth.floor(x), y, Mth.floor(z));
            if (!level.hasChunkAt(pos)) break;
            var state = level.getBlockState(pos);
            if (!state.getCollisionShape(level, pos).isEmpty()) break;
            FluidState fluid = state.getFluidState();
            if (fluid.isEmpty()) continue;
            BlockPos above = pos.above();
            if (fluid.is(FluidTags.WATER) && level.getFluidState(above).isEmpty()
                    && level.getBlockState(above).getCollisionShape(level, above).isEmpty())
                return y + fluid.getHeight(level, pos);
            break;
        }
        return Double.NaN;
    }

    static boolean visible() {
        return !CRESTS.isEmpty();
    }

    static boolean skimming(Player pilot) {
        return SKIMMING.containsKey(pilot.getId());
    }

    /** How high the skimmer is over the water, or a large number when not skimming. */
    static double height(Player pilot) {
        return HEIGHT.getOrDefault(pilot.getId(), 99.0);
    }

    static void render(VertexConsumer out, PoseStack.Pose pose, Vec3 camera, int tick, float partial, float density) {
        if (world == null) return;
        for (Crest c : CRESTS) {
            if (camera.distanceToSqr(c.at) > 64 * 64) continue;
            float t = Mth.clamp((tick - c.born + partial) / LIFE, 0, 1);
            double radius = 0.32 + (1.35 + 3.5 * c.pressure) * t;
            float alpha = density * Mth.sqrt(c.pressure) * (1 - t) * Math.min(1, 0.25f + t * 10);
            for (int side = -1; side <= 1; side += 2) {
                Vec3 lastIn = null, lastOut = null;
                float lastU = 0, lastA = 0;
                for (int i = 0; i <= SAMPLES; i++) {
                    double u = i / (double) SAMPLES;
                    double spread = side * radius * (0.16 + u);
                    double back = radius * (0.08 + 0.93 * u * u);
                    double x = c.at.x - c.forward.x * back + c.forward.z * spread;
                    double z = c.at.z - c.forward.z * back - c.forward.x * spread;
                    double top = c.at.y + 0.65;
                    double y = HEIGHTS.computeIfAbsent(BlockPos.asLong(Mth.floor(x), Mth.floor(top), Mth.floor(z)),
                            ignored -> surface(world, x, top, z, 1));
                    if (!Double.isFinite(y) || Math.abs(y - c.at.y) > 0.6) {
                        lastIn = null;
                        continue;
                    }
                    Vec3 inner = new Vec3(x, y + 0.03 + 0.035 * alpha, z).subtract(camera);
                    Vec3 outer = inner.subtract(c.forward.scale(0.10 + 0.23 * c.pressure * Math.sin(Math.PI * u)));
                    float a = (float) (0.93 * alpha * Math.sin(Math.PI * u));
                    float along = (float) (u * radius * 2);
                    if (lastIn != null) {
                        FlightTrails.quad(out, pose, lastIn, lastOut, outer, inner, lastU, along, 0.5f, 1f,
                                SourceLook.argb(c.rgb, lastA), SourceLook.argb(c.rgb, 0), SourceLook.argb(c.rgb, 0), SourceLook.argb(c.rgb, a));
                    }
                    lastIn = inner;
                    lastOut = outer;
                    lastU = along;
                    lastA = a;
                }
            }
        }
    }

    static void clear() {
        CRESTS.clear();
        HEIGHTS.clear();
        SKIMMING.clear();
        WAS_LOW.clear();
        HEIGHT.clear();
        world = null;
    }
}
