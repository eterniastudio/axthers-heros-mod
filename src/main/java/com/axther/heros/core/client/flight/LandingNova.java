package com.axther.heros.core.client.flight;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.client.fx.FlightLights;
import com.axther.heros.core.client.fx.FlightPost;
import com.mojang.math.Transformation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * A hero's touchdown: chunks of the ground it hit kicked up in rings (client-side block displays, terrain untouched),
 * a refracting shock ring racing over the terrain, and a warm flash that lights the crater.
 */
public final class LandingNova {
    /** Block displays alive at once across all landings this client sees. */
    private static final int LIMIT = 72;
    private static final List<Shard> SHARDS = new ArrayList<>();
    private static ClientLevel owner;
    private static int nextId = -0x480000;

    private record Shard(BlockDisplay display, Vec3 origin, Vec3 direction, long start, int duration,
                         float size, float lift, float travel, float spin) {}

    private LandingNova() {}

    static void start(Player player, float impact) {
        ClientLevel level = (ClientLevel) player.level();
        if (owner != level) clear();
        owner = level;
        float strength = Mth.clamp(impact / 2f, 0, 1);
        Vec3 at = player.position();
        kickShards(level, player, at, strength);

        FlightPost.shockwave(at.add(0, 0.1, 0), FlightPost.WaveKind.GROUND_WARM, 4f + 9f * strength,
                0.55f + 0.5f * strength, 0.45f + 0.5f * strength, 14 + Math.round(8 * strength));
        if (strength > 0.55f) {
            // a heavy landing sends a second, slower ring after the first
            FlightPost.shockwave(at.add(0, 0.1, 0), FlightPost.WaveKind.GROUND_WARM, 7f + 10f * strength,
                    0.35f * strength, 0.9f, 24);
        }
        FlightLights.flash(at.add(0, 0.6, 0), 0xFFC78A, 1.6f + 2.2f * strength, 3f, 7f + 9f * strength, 10 + Math.round(8 * strength));
        FlightPost.flash(at, 0.12f + 0.25f * strength, 24f, 6);
    }

    private static void kickShards(ClientLevel level, Player player, Vec3 at, float strength) {
        float density = ClientFx.particleDensity();
        RandomSource random = level.random;
        int rings = strength < 0.28f ? 1 : strength < 0.67f ? 2 : 3;
        for (int ring = 0; ring < rings; ring++) {
            int count = Math.max(3, Math.round((5 + ring * 3 + strength * 5) * density));
            float radius = 0.65f + (ring + 0.4f) * (0.55f + strength * 0.7f);
            double phase = random.nextDouble() * Math.PI * 2;
            for (int i = 0; i < count && SHARDS.size() < LIMIT; i++) {
                double angle = phase + (i + random.nextDouble() * 0.35) * Math.PI * 2 / count;
                Vec3 radial = new Vec3(Math.cos(angle), 0, Math.sin(angle));
                Vec3 sample = at.add(radial.scale(radius));
                var hit = level.clip(new ClipContext(sample.add(0, 1.0, 0), sample.add(0, -2.5, 0),
                        ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
                if (hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) continue;
                var block = level.getBlockState(hit.getBlockPos());
                if (block.getRenderShape() != RenderShape.MODEL || !block.getFluidState().isEmpty()) continue;

                BlockDisplay display = new BlockDisplay(EntityType.BLOCK_DISPLAY, level);
                while (level.getEntity(nextId) != null) nextId--;
                display.setId(nextId--);
                display.setBlockState(block);
                display.setNoGravity(true);
                Vec3 origin = hit.getLocation();
                display.setPos(origin);
                display.setOldPosAndRot();
                display.setTransformationInterpolationDuration(1);
                display.setTransformation(transform(0.001f, 0, 0));
                level.addEntity(display);
                float size = (0.19f + strength * 0.35f) * (0.7f + random.nextFloat() * 0.6f);
                SHARDS.add(new Shard(display, origin, radial, level.getGameTime() + ring * 2L,
                        12 + Math.round(strength * 8) + random.nextInt(4), size,
                        0.18f + strength * (0.75f + random.nextFloat()), 0.3f + 1.65f * strength,
                        (random.nextFloat() - 0.5f) * 3.6f));
            }
        }
    }

    private static Transformation transform(float size, float tilt, float twist) {
        var rotation = new Quaternionf().rotateY(twist).rotateX(tilt);
        var offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    static void tick(ClientLevel level) {
        if (owner != level) {
            clear();
            return;
        }
        long now = level.getGameTime();
        SHARDS.removeIf(s -> {
            var display = s.display();
            long age = now - s.start();
            if (age >= s.duration() || display.isRemoved()) {
                display.discard();
                return true;
            }
            if (age < 0) return false;
            float t = age / (float) s.duration();
            float arc = 4 * t * (1 - t);
            float size = s.size() * Mth.clamp((1 - t) * 4, 0, 1) * Math.min(1, (age + 1) / 3f);
            display.setPos(s.origin().add(s.direction().scale(s.travel() * t)).add(0, s.lift() * arc + size * 0.4 - 0.08, 0));
            display.setTransformationInterpolationDelay(0);
            display.setTransformation(transform(size, s.spin() * t, t * 1.8f));
            return false;
        });
    }

    static void clear() {
        for (Shard s : SHARDS) s.display().discard();
        SHARDS.clear();
        owner = null;
    }
}
