package com.axther.heros.core.client.power;

import com.mojang.math.Transformation;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display.BlockDisplay;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/**
 * Client-side chunks of terrain for powers that leave the world untouched: copies of the ground's own blocks, as block
 * displays only this client sees, flung, pulled into a point, whirled round an axis, or flown back into the ground.
 */
final class ShardField {
    private ShardField() {}

    private static final int LIMIT = 520;
    private static int nextId = -0x520000;

    enum Mode { BURST, PULL, ORBIT, RETURN, HOVER }

    private static final class Shard {
        final BlockDisplay display;
        final Mode mode;
        Vec3 pos, vel;
        final Vec3 home;
        final Vector3f axis;
        final float spin, size;
        float angle;
        int age;
        final int life;
        double orbitAngle, orbitRadius, orbitHeight, hoverTo;

        Shard(BlockDisplay display, Mode mode, Vec3 pos, Vec3 vel, Vec3 home, Vector3f axis, float spin, float size, int life) {
            this.display = display;
            this.mode = mode;
            this.pos = pos;
            this.vel = vel;
            this.home = home;
            this.axis = axis;
            this.spin = spin;
            this.size = size;
            this.life = life;
        }
    }

    private static final List<Shard> SHARDS = new ArrayList<>();
    private static ClientLevel owner;

    /** The top block of the ground under a point, or null over a void or liquid. */
    static @Nullable BlockHit ground(ClientLevel level, Vec3 at) {
        BlockHitResult hit = level.clip(new ClipContext(at.add(0, 3, 0), at.add(0, -10, 0), ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, net.minecraft.client.Minecraft.getInstance().player));
        if (hit.getType() != HitResult.Type.BLOCK || hit.getDirection() != Direction.UP) return null;
        BlockState state = level.getBlockState(hit.getBlockPos());
        if (state.getRenderShape() != RenderShape.MODEL || !state.getFluidState().isEmpty()) return null;
        return new BlockHit(hit.getBlockPos(), state, hit.getLocation());
    }

    record BlockHit(BlockPos pos, BlockState state, Vec3 top) {}

    /**
     * {@code count} chunks from the ground within {@code radius} of {@code center}. BURST flings them out at
     * {@code speed}; PULL flies them into {@code into}; ORBIT whirls them up round {@code into} (the axis base);
     * RETURN starts them flung out and flies them back home.
     */
    static void spawn(ClientLevel level, Mode mode, Vec3 center, float radius, int count, float speed, Vec3 into, int life, RandomSource random) {
        spawn(level, mode, center, radius, count, speed, into, life, random, 1f);
    }

    /** As above, with chunks {@code scale} times the usual size. */
    static void spawn(ClientLevel level, Mode mode, Vec3 center, float radius, int count, float speed, Vec3 into, int life, RandomSource random,
                      float scale) {
        if (owner != level) clear();
        owner = level;
        for (int i = 0; i < count && SHARDS.size() < LIMIT; i++) {
            double a = random.nextDouble() * Math.PI * 2, d = Math.sqrt(random.nextDouble()) * radius;
            Vec3 at = center.add(Math.cos(a) * d, 0, Math.sin(a) * d);
            BlockHit g = ground(level, at);
            if (g == null) continue;
            BlockDisplay display = new BlockDisplay(EntityType.BLOCK_DISPLAY, level);
            while (level.getEntity(nextId) != null) nextId--;
            display.setId(nextId--);
            display.setBlockState(g.state());
            display.setNoGravity(true);
            Vec3 start = g.top().add(0, 0.2, 0);
            Vec3 out = new Vec3(Math.cos(a), 0, Math.sin(a));
            Vec3 vel = switch (mode) {
                case BURST -> out.scale(speed * (0.3 + random.nextFloat() * 0.7)).add(0, speed * (0.6 + random.nextFloat() * 0.8), 0);
                case PULL -> new Vec3(0, 0.25 + random.nextFloat() * 0.3, 0);
                case ORBIT, HOVER -> Vec3.ZERO;
                case RETURN -> Vec3.ZERO;
            };
            if (mode == Mode.RETURN) start = start.add(out.scale(3 + random.nextFloat() * 5)).add(0, 2 + random.nextFloat() * 6, 0);
            display.setPos(start);
            display.setOldPosAndRot();
            display.setTransformationInterpolationDuration(1);
            float size = (0.35f + random.nextFloat() * 0.45f) * scale;
            display.setTransformation(transform(0.01f, new Quaternionf()));
            level.addEntity(display);
            Vector3f axis = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).normalize();
            Shard s = new Shard(display, mode, start, vel, mode == Mode.RETURN ? g.top() : into, axis, (random.nextFloat() - 0.5f) * 0.8f, size,
                    life + random.nextInt(Math.max(1, life / 4)));
            s.orbitAngle = a;
            s.orbitRadius = 1.5 + random.nextDouble() * 3.5;
            s.orbitHeight = random.nextDouble() * 2;
            if (mode == Mode.HOVER) {
                s.orbitRadius = Math.max(1.8, d);
                s.orbitHeight = 0;
                s.hoverTo = 0.6 + random.nextDouble() * (1.5 + radius * 0.35);
            }
            SHARDS.add(s);
        }
    }

    private static Transformation transform(float size, Quaternionf rotation) {
        Vector3f offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    static void tick(ClientLevel level) {
        if (owner != level) {
            clear();
            return;
        }
        SHARDS.removeIf(s -> {
            BlockDisplay d = s.display;
            s.age++;
            if (d.isRemoved() || s.age > s.life) {
                d.discard();
                return true;
            }
            float t = s.age / (float) s.life;
            switch (s.mode) {
                case BURST -> {
                    s.vel = s.vel.add(0, -0.07, 0).scale(0.98);
                    Vec3 next = s.pos.add(s.vel);
                    BlockPos at = BlockPos.containing(next);
                    if (s.age > 3 && !level.getBlockState(at).getCollisionShape(level, at).isEmpty()) {
                        s.vel = new Vec3(s.vel.x * 0.4, -s.vel.y * 0.25, s.vel.z * 0.4);
                    } else {
                        s.pos = next;
                    }
                    // big fast chunks trail smoke
                    if (s.size > 0.6f && s.age % 3 == 0 && s.vel.lengthSqr() > 0.3) {
                        level.addParticle(net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE, s.pos.x, s.pos.y, s.pos.z, 0, 0.02, 0);
                    }
                }
                case PULL -> {
                    Vec3 to = s.home.subtract(s.pos);
                    double dist = to.length();
                    if (dist < 0.8) {
                        d.discard();
                        return true;
                    }
                    s.vel = s.vel.scale(0.9).add(to.scale(Math.min(0.1, 0.45 / dist)));
                    if (s.vel.length() > 1.4) s.vel = s.vel.normalize().scale(1.4);
                    s.pos = s.pos.add(s.vel);
                }
                case ORBIT -> {
                    s.orbitAngle += 0.32 / (0.5 + s.orbitRadius * 0.25);
                    s.orbitHeight = Math.min(s.orbitHeight + 0.18, 20);
                    s.orbitRadius = Math.min(s.orbitRadius + 0.04, 7);
                    s.pos = s.home.add(Math.cos(s.orbitAngle) * s.orbitRadius, s.orbitHeight, Math.sin(s.orbitAngle) * s.orbitRadius);
                }
                case HOVER -> {
                    // lifted slowly off the ground, then hanging and turning round the hero
                    s.orbitAngle += 0.012 + 0.03 / s.orbitRadius;
                    s.orbitHeight += (s.hoverTo - s.orbitHeight) * 0.05;
                    double bob = Math.sin(s.age * 0.12 + s.orbitAngle * 3) * 0.12;
                    s.pos = s.home.add(Math.cos(s.orbitAngle) * s.orbitRadius, s.orbitHeight + bob, Math.sin(s.orbitAngle) * s.orbitRadius);
                }
                case RETURN -> {
                    Vec3 to = s.home.subtract(s.pos);
                    double k = Mth.clamp(t * 1.6, 0, 1);
                    s.pos = s.pos.add(to.scale(0.08 + 0.3 * k * k));
                    if (to.length() < 0.15) {
                        d.discard();
                        return true;
                    }
                }
            }
            float grow = Math.min(1f, s.age / 4f);
            float shrink = s.mode == Mode.BURST ? Mth.clamp((1 - t) * 3, 0, 1) : 1f;
            s.angle += s.spin;
            d.setPos(s.pos);
            d.setTransformationInterpolationDelay(0);
            d.setTransformation(transform(s.size * grow * shrink, new Quaternionf().fromAxisAngleRad(s.axis.x, s.axis.y, s.axis.z, s.angle)));
            return false;
        });
    }

    /** Every hanging rock round {@code center} is thrown outward (a gathering hero let go). */
    static void fling(Vec3 center, float speed) {
        for (int i = 0; i < SHARDS.size(); i++) {
            Shard s = SHARDS.get(i);
            if (s.mode != Mode.HOVER || s.home.distanceToSqr(center) > 64) continue;
            Vec3 out = s.pos.subtract(center).multiply(1, 0, 1);
            out = out.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : out.normalize();
            Shard b = new Shard(s.display, Mode.BURST, s.pos, out.scale(speed * (0.7 + Math.random() * 0.6)).add(0, speed * (0.3 + Math.random() * 0.5), 0),
                    s.home, s.axis, s.spin * 3, s.size, s.age + 60);
            b.age = s.age;
            SHARDS.set(i, b);
        }
    }

    /** Shards alive now (for the test harness). */
    static int count() {
        return SHARDS.size();
    }

    static void clear() {
        for (Shard s : SHARDS) s.display.discard();
        SHARDS.clear();
        owner = null;
    }
}
