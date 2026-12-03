package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.client.fx.ClientFx;
import com.mojang.math.Transformation;
import foundry.veil.api.client.render.VeilRenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import java.util.ArrayList;
import java.util.List;

/** The server announces contact. Each observer animates local vanilla block displays on their own terrain and budget. */
public final class LandingNova {
    private static final int LIMIT = 72;
    private static final ResourceLocation SHADER = AxthersHeros.id("landing_nova");
    private static final List<Shard> shards = new ArrayList<>();
    private static ClientLevel owner;
    private static Vec3 center = Vec3.ZERO;
    private static long pulseStart;
    private static float power;
    private static boolean pulse;
    private static int nextId = -0x480000;

    private record Shard(BlockDisplay display, Vec3 origin, Vec3 direction, long start, int duration,
                         float size, float lift, float travel, float spin) {}

    static void start(Player player, float impact) {
        ClientLevel level = (ClientLevel)player.level();
        if (owner != level) clear();
        owner = level;
        float strength = Mth.clamp(impact / 2f, 0, 1);
        float density = ClientFx.particleDensity();
        var random = level.random;
        int rings = strength < 0.28f ? 1 : strength < 0.67f ? 2 : 3;
        Vec3 at = player.position();
        for (int ring = 0; ring < rings; ring++) {
            int count = Math.max(3, Math.round((5 + ring * 3 + strength * 5) * density));
            float radius = (0.65f + (ring + 0.4f) * (0.55f + strength * 0.7f));
            double phase = random.nextDouble() * Math.PI * 2;
            for (int i = 0; i < count && shards.size() < LIMIT; i++) {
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
                float size = (0.19f + strength * 0.35f) * (0.7f + random.nextFloat() * 0.6f);
                display.setPos(origin);
                display.setOldPosAndRot();
                display.setTransformationInterpolationDuration(1);
                display.setTransformation(transform(0.001f, 0, 0));
                level.addEntity(display);
                shards.add(new Shard(display, origin, radial, level.getGameTime() + ring * 2,
                        12 + Math.round(strength * 8) + random.nextInt(4), size,
                        0.18f + strength * (0.75f + random.nextFloat()), 0.3f + 1.65f * strength,
                        (random.nextFloat() - 0.5f) * 3.6f));
            }
        }
        if (player.distanceToSqr(Minecraft.getInstance().gameRenderer.getMainCamera().getPosition()) < 32 * 32 &&
                FlightClientConfig.get(FlightClientConfig.FOV_EFFECT) > 0) {
            center = at;
            power = strength;
            pulseStart = level.getGameTime();
            pulse = true;
            VeilRenderSystem.renderer().getPostProcessingManager().add(SHADER);
        }
    }

    private static Transformation transform(float size, float tilt, float twist) {
        var rotation = new Quaternionf().rotateY(twist).rotateX(tilt);
        var offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    static void tick(ClientLevel level) {
        if (owner != level) { clear(); return; }
        long now = level.getGameTime();
        for (var it = shards.iterator(); it.hasNext();) {
            Shard s = it.next();
            var display = s.display();
            long age = now - s.start();
            if (age >= s.duration() || display.isRemoved()) {
                display.discard();
                it.remove();
                continue;
            }
            if (age < 0) continue;
            float t = age / (float)s.duration();
            float arc = 4 * t * (1 - t);
            float size = s.size() * Mth.clamp((1 - t) * 4, 0, 1) * Math.min(1, (age + 1) / 3f);
            display.setPos(s.origin().add(s.direction().scale(s.travel() * t))
                    .add(0, s.lift() * arc + size * 0.4 - 0.08, 0));
            display.setTransformationInterpolationDelay(0);
            display.setTransformation(transform(size, s.spin() * t, t * 1.8f));
        }
        if (pulse && now - pulseStart >= 18) stopPulse();
    }

    static void renderPulse(RenderLevelStageEvent e) {
        if (!pulse || e.getStage() != RenderLevelStageEvent.Stage.AFTER_PARTICLES || owner != Minecraft.getInstance().level) return;
        var pipeline = VeilRenderSystem.renderer().getPostProcessingManager().getPipeline(SHADER);
        if (pipeline == null) return;
        float age = (owner.getGameTime() - pulseStart + e.getPartialTick().getGameTimeDeltaPartialTick(false)) / 18f;
        var local = center.subtract(e.getCamera().getPosition());
        pipeline.getUniformSafe("ImpactOrigin").setVector((float)local.x, (float)local.y, (float)local.z);
        pipeline.getUniformSafe("ImpactPhase").setFloat(Mth.clamp(age, 0, 1));
        pipeline.getUniformSafe("ImpactPower").setFloat(power);
    }

    private static void stopPulse() {
        VeilRenderSystem.renderer().getPostProcessingManager().remove(SHADER);
        pulse = false;
    }

    static void clear() {
        for (Shard s : shards) s.display().discard();
        shards.clear();
        owner = null;
        if (pulse) stopPulse();
    }
}
