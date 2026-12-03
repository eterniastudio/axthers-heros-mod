package com.axther.heros.core.client.flight;

import com.axther.heros.core.client.fx.ClientFx;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;

/** Short pairs of diverging wave crests. Each sample is clipped to exposed water at its own height. */
final class WaterWake {
    private static final int LIFE = 24, SAMPLES = 12;
    private static final ArrayDeque<Crest> crests = new ArrayDeque<>();
    private static final java.util.Map<Long, Double> heights = new java.util.HashMap<>();
    private static final java.util.Map<Integer, Integer> skimTicks = new java.util.HashMap<>();
    private static ClientLevel world;
    private record Crest(Vec3 at, Vec3 forward, float pressure, int born, int rgb) {}
    private WaterWake() {}

    static void tick(ClientLevel level, int tick) {
        if (world != level) clear();
        world = level;
        heights.clear();
        skimTicks.values().removeIf(last -> tick - last > 3);
        while (!crests.isEmpty() && tick - crests.peekFirst().born >= LIFE) crests.removeFirst();
    }

    static void skim(ClientLevel level, Player pilot, int tick) {
        if (pilot.isInWater()) return;
        double dx = pilot.getX() - pilot.xo, dz = pilot.getZ() - pilot.zo;
        double speed = Math.hypot(dx, dz);
        if (speed < 0.18 || speed > 8.01 || (speed < 2 && (tick + pilot.getId()) % 3 != 0)) return;
        double y = surface(level, pilot.getX(), pilot.getY() + 0.1, pilot.getZ(), 4);
        double height = pilot.getY() - y;
        if (!Double.isFinite(y) || height < -0.04 || height >= 3.5) return;
        skimTicks.put(pilot.getId(), tick);
        if (ClientFx.particleDensity() <= 0) return;
        float pressure = (float)((1 - Math.max(0, height) / 3.5) * Math.min(1, speed / 1.35));
        if (pressure < 0.035) return;
        var pos = BlockPos.containing(pilot.getX(), y, pilot.getZ());
        float lit = 0.25f + 0.75f * level.getMaxLocalRawBrightness(pos) / 15f;
        int rgb = (int)(178 * lit) << 16 | (int)(211 * lit) << 8 | (int)(215 * lit);
        if (pressure > 0.18f && level.random.nextFloat() < pressure * ClientFx.particleDensity()) {
            for (int side : new int[]{-1, 1}) {
                double sx = dx / speed, sz = dz / speed;
                level.addParticle(net.minecraft.core.particles.ParticleTypes.FISHING,
                        pilot.getX() + side * sz * 0.22, y + 0.025, pilot.getZ() - side * sx * 0.22,
                        side * sz * 0.065 - sx * 0.035, 0, -side * sx * 0.065 - sz * 0.035);
            }
        }
        if (crests.size() >= 48) crests.removeFirst();
        crests.addLast(new Crest(new Vec3(pilot.getX(), y, pilot.getZ()), new Vec3(dx / speed, 0, dz / speed),
                pressure, tick, rgb));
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
            if (fluid.is(FluidTags.WATER) && level.getFluidState(pos.above()).isEmpty()
                    && level.getBlockState(pos.above()).getCollisionShape(level, pos.above()).isEmpty())
                return y + fluid.getHeight(level, pos);
            break;
        }
        return Double.NaN;
    }

    static boolean visible() { return !crests.isEmpty(); }
    static boolean skimming(Player pilot) { return skimTicks.containsKey(pilot.getId()); }
    static void render(VertexConsumer out, PoseStack.Pose pose, Vec3 camera, int tick, float partial, float density) {
        for (Crest c : crests) {
            if (camera.distanceToSqr(c.at) > 64 * 64) continue;
            float t = Mth.clamp((tick - c.born + partial) / LIFE, 0, 1);
            double radius = 0.32 + (1.35 + 3.5 * c.pressure) * t;
            float alpha = Math.min(1, density) * Mth.sqrt(c.pressure) * (1 - t) * Math.min(1, 0.25f + t * 10);
            for (int side : new int[]{-1, 1}) {
                Vec3 lastIn = null, lastOut = null;
                int lastColor = 0;
                for (int i = 0; i <= SAMPLES; i++) {
                    double u = i / (double)SAMPLES;
                    double spread = side * radius * (0.16 + u);
                    double back = radius * (0.08 + 0.93 * u * u);
                    double x = c.at.x - c.forward.x * back + c.forward.z * spread;
                    double z = c.at.z - c.forward.z * back - c.forward.x * spread;
                    double top = c.at.y + 0.65;
                    long cell = BlockPos.asLong(Mth.floor(x), Mth.floor(top), Mth.floor(z));
                    double y = heights.computeIfAbsent(cell, ignored -> surface(world, x, top, z, 1));
                    if (!Double.isFinite(y) || Math.abs(y - c.at.y) > 0.6) { lastIn = null; continue; }
                    Vec3 inner = new Vec3(x, y + 0.03 + 0.035 * alpha, z).subtract(camera);
                    Vec3 outer = inner.subtract(c.forward.scale(0.10 + 0.23 * c.pressure * Math.sin(Math.PI * u)));
                    int color = c.rgb | Math.round((float)(238 * alpha * Math.sin(Math.PI * u))) << 24;
                    if (lastIn != null) FlightTrails.quad(out, pose, lastIn, lastOut, outer, inner,
                            lastColor, c.rgb, c.rgb, color);
                    lastIn = inner; lastOut = outer; lastColor = color;
                }
            }
        }
    }
    static void clear() { crests.clear(); heights.clear(); skimTicks.clear(); world = null; }
}
