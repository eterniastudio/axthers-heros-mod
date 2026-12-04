package com.axther.heros.core.power;

import com.mojang.math.Transformation;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What powers do to terrain when the server allows it ({@link PowerConfig#DESTRUCTIVE}). Every block a power changes
 * is logged with its original state first, so {@link Power#REWIND} can put the world back exactly. Thrown chunks are
 * block displays the server moves itself: they never land as blocks, never drop items, and burst when they hit
 * something. Block entities (chests, furnaces), unbreakable blocks and liquids are never touched, and every change asks
 * the break event first, so claims and spawn protection hold.
 */
public final class PowerTerrain {
    private PowerTerrain() {}

    /** Changes the update flags keep quiet: clients see it, nothing drops, neighbours are not re-shaped. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int LOG_LIMIT = 60_000, DEBRIS_LIMIT = 220;
    private static final long LOG_LIFE = 20L * 60 * 30;

    /** The block before a power touched the spot, and what the power left there. */
    private record Entry(BlockState state, BlockState left, long at) {}

    private static final Map<ResourceKey<Level>, LinkedHashMap<BlockPos, Entry>> LOG = new HashMap<>();

    /** A thrown chunk: flies under gravity ({@code toward} null) or homes on a point and is swallowed there. */
    private static final class Debris {
        final Display.BlockDisplay display;
        Vec3 pos, vel;
        @Nullable Vec3 toward;
        float spin, angle, size;
        final Vector3f axis;
        int age;
        final int life;

        Debris(Display.BlockDisplay display, Vec3 pos, Vec3 vel, @Nullable Vec3 toward, Vector3f axis, float spin, float size, int life) {
            this.display = display;
            this.pos = pos;
            this.vel = vel;
            this.toward = toward;
            this.axis = axis;
            this.spin = spin;
            this.size = size;
            this.life = life;
        }
    }

    private static final List<Debris> DEBRIS = new ArrayList<>();

    // ------------------------------------------------------------------ changing blocks

    /** Whether a power may change this block for {@code caster}. */
    static boolean breakable(ServerLevel level, BlockPos pos, BlockState state, @Nullable ServerPlayer caster) {
        if (state.isAir() || !state.getFluidState().isEmpty() || level.getBlockEntity(pos) != null) return false;
        if (state.getDestroySpeed(level, pos) < 0 || !level.isInWorldBounds(pos)) return false;
        if (caster == null) return true;
        if (!level.mayInteract(caster, pos)) return false;
        return !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, caster)).isCanceled();
    }

    /** Whether {@code caster} may place a block at {@code pos} (spawn protection and the placement event, as a player). */
    static boolean mayPlace(ServerLevel level, BlockPos pos, ServerPlayer caster) {
        if (!level.mayInteract(caster, pos)) return false;
        var snapshot = net.neoforged.neoforge.common.util.BlockSnapshot.create(level.dimension(), level, pos);
        return !NeoForge.EVENT_BUS.post(new BlockEvent.EntityPlaceEvent(snapshot, level.getBlockState(pos.below()), caster)).isCanceled();
    }

    /** Sets a block, logging the original state the first time a power touches this position. */
    static void set(ServerLevel level, BlockPos pos, BlockState to) {
        LinkedHashMap<BlockPos, Entry> log = LOG.computeIfAbsent(level.dimension(), k -> new LinkedHashMap<>());
        BlockPos key = pos.immutable();
        if (!log.containsKey(key)) {
            if (log.size() >= LOG_LIMIT) {
                Iterator<BlockPos> oldest = log.keySet().iterator();
                oldest.next();
                oldest.remove();
            }
            log.put(key, new Entry(level.getBlockState(pos), to, level.getGameTime()));
        } else {
            Entry e = log.get(key);
            log.put(key, new Entry(e.state(), to, e.at()));
        }
        level.setBlock(pos, to, FLAGS);
    }

    /**
     * A bowl blasted out around {@code center}: blocks within the ragged radius (flattened above the centre) are
     * removed, and up to {@code thrown} of them are flung out as debris. Returns the number removed.
     */
    static int crater(ServerLevel level, Vec3 center, float radius, int thrown, float launch, @Nullable ServerPlayer caster,
                      RandomSource random, @Nullable BlockState rim) {
        BlockPos c = BlockPos.containing(center);
        int r = Mth.ceil(radius);
        int removed = 0;
        List<BlockPos> rimSpots = new ArrayList<>();
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -r, -r), c.offset(r, r, r))) {
            double dx = pos.getX() + 0.5 - center.x, dy = pos.getY() + 0.5 - center.y, dz = pos.getZ() + 0.5 - center.z;
            // a squashed bowl: shallower than wide
            double d = Math.sqrt(dx * dx + dz * dz + (dy < 0 ? dy * dy * 2.2 : dy * dy * 0.6));
            double edge = radius * (0.82 + 0.18 * Mth.sin((float) (Math.atan2(dz, dx) * 5 + pos.getY())));
            if (d > edge) {
                if (rim != null && d < edge + 1.2 && random.nextFloat() < 0.35f) rimSpots.add(pos.immutable());
                continue;
            }
            BlockState state = level.getBlockState(pos);
            if (!breakable(level, pos, state, caster)) continue;
            if (removed < thrown && random.nextFloat() < 0.45f && state.getRenderShape() == RenderShape.MODEL) {
                Vec3 out = new Vec3(dx, Math.abs(dy) + radius * 0.6, dz).normalize();
                Vec3 v = out.scale(launch * (0.6 + random.nextFloat() * 0.8)).add(0, launch * 0.5, 0);
                throwChunk(level, Vec3.atCenterOf(pos), v, state, null, random);
            }
            set(level, pos, Blocks.AIR.defaultBlockState());
            removed++;
        }
        if (rim != null) {
            for (BlockPos spot : rimSpots) {
                BlockState below = level.getBlockState(spot);
                if (level.getBlockState(spot.above()).isAir() && below.isSolidRender(level, spot) && breakable(level, spot, below, caster)) {
                    set(level, spot, rim);
                }
            }
        }
        return removed;
    }

    /** Sets fire on open ground around {@code center} (logged, so Rewind puts it out). */
    static void scorch(ServerLevel level, Vec3 center, float radius, float chance, RandomSource random, @Nullable ServerPlayer caster) {
        BlockPos c = BlockPos.containing(center);
        int r = Mth.ceil(radius);
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -4, -r), c.offset(r, 4, r))) {
            if (random.nextFloat() > chance || pos.distSqr(c) > radius * radius) continue;
            if (!level.getBlockState(pos).isAir() || !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), net.minecraft.core.Direction.UP)) continue;
            if (caster != null && !mayPlace(level, pos, caster)) continue;
            set(level, pos, Blocks.FIRE.defaultBlockState());
        }
    }

    /**
     * Tears loose surface blocks within {@code radius} of {@code center} and sends them flying to {@code into}, where
     * they are swallowed. Returns how many were torn up.
     */
    static int tearUp(ServerLevel level, Vec3 center, float radius, int count, Vec3 into, @Nullable ServerPlayer caster, RandomSource random) {
        int torn = 0;
        for (int tries = 0; tries < count * 6 && torn < count; tries++) {
            double a = random.nextDouble() * Math.PI * 2, d = Math.sqrt(random.nextDouble()) * radius;
            BlockPos column = BlockPos.containing(center.x + Math.cos(a) * d, center.y + 6, center.z + Math.sin(a) * d);
            BlockPos top = surface(level, column, 14);
            if (top == null) continue;
            BlockState state = level.getBlockState(top);
            if (state.getDestroySpeed(level, top) > 3.5f || state.getRenderShape() != RenderShape.MODEL) continue;
            if (!breakable(level, top, state, caster)) continue;
            Vec3 at = Vec3.atCenterOf(top);
            set(level, top, Blocks.AIR.defaultBlockState());
            throwChunk(level, at, new Vec3(0, 0.35 + random.nextDouble() * 0.3, 0), state, into, random);
            torn++;
        }
        return torn;
    }

    /** The topmost solid block at or below {@code from}, within {@code depth}. */
    static @Nullable BlockPos surface(ServerLevel level, BlockPos from, int depth) {
        BlockPos.MutableBlockPos m = from.mutable();
        for (int i = 0; i < depth; i++) {
            BlockState s = level.getBlockState(m);
            if (!s.isAir() && s.getFluidState().isEmpty()) return m.immutable();
            m.move(0, -1, 0);
        }
        return null;
    }

    /**
     * Puts back every logged block within {@code radius}, at most {@code budget} now; returns how many. A spot is only
     * restored while it still holds what the power left there (nothing built over it since), never over a block entity,
     * and only where {@code caster} may build.
     */
    static int restore(ServerLevel level, Vec3 center, double radius, int budget, @Nullable ServerPlayer caster) {
        LinkedHashMap<BlockPos, Entry> log = LOG.get(level.dimension());
        if (log == null || log.isEmpty()) return 0;
        int done = 0;
        double r2 = radius * radius;
        Iterator<Map.Entry<BlockPos, Entry>> it = log.entrySet().iterator();
        while (it.hasNext() && done < budget) {
            Map.Entry<BlockPos, Entry> e = it.next();
            BlockPos pos = e.getKey();
            if (pos.distToCenterSqr(center) > r2) continue;
            // whatever happens to this spot now, the log no longer speaks for it
            it.remove();
            // restore only where nothing has been built since: still what the power left, or open (air, fire)
            BlockState now = level.getBlockState(pos);
            boolean open = now == e.getValue().left() || now.isAir() || now.is(net.minecraft.tags.BlockTags.FIRE);
            if (!open || level.getBlockEntity(pos) != null) continue;
            if (caster != null && !level.mayInteract(caster, pos)) continue;
            level.setBlock(pos, e.getValue().state(), FLAGS);
            done++;
        }
        return done;
    }

    /** Puts out fire within {@code radius}, where the caster may build (fires a power set are also logged). */
    static void extinguish(ServerLevel level, Vec3 center, double radius, @Nullable ServerPlayer caster) {
        BlockPos c = BlockPos.containing(center);
        int r = Mth.ceil(radius);
        double r2 = radius * radius;
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -8, -r), c.offset(r, 8, r))) {
            if (pos.distSqr(c) > r2) continue;
            BlockState state = level.getBlockState(pos);
            if (!state.is(Blocks.FIRE) && !state.is(Blocks.SOUL_FIRE)) continue;
            if (caster != null && !level.mayInteract(caster, pos)) continue;
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        }
    }

    /** Logged changes still waiting near {@code center} (for tests and the HUD). */
    public static int logged(ServerLevel level, Vec3 center, double radius) {
        LinkedHashMap<BlockPos, Entry> log = LOG.get(level.dimension());
        if (log == null) return 0;
        double r2 = radius * radius;
        int n = 0;
        for (BlockPos pos : log.keySet()) if (pos.distToCenterSqr(center) <= r2) n++;
        return n;
    }

    // ------------------------------------------------------------------ debris

    static void throwChunk(ServerLevel level, Vec3 at, Vec3 velocity, BlockState state, @Nullable Vec3 toward, RandomSource random) {
        if (DEBRIS.size() >= DEBRIS_LIMIT) return;
        Display.BlockDisplay display = new Display.BlockDisplay(EntityType.BLOCK_DISPLAY, level);
        display.setBlockState(state);
        display.setPos(at);
        display.setPosRotInterpolationDuration(2);
        display.setTransformationInterpolationDuration(2);
        float size = 0.6f + random.nextFloat() * 0.45f;
        display.setTransformation(transform(size, new Quaternionf()));
        level.addFreshEntity(display);
        Vector3f axis = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).normalize();
        DEBRIS.add(new Debris(display, at, velocity, toward, axis, (random.nextFloat() - 0.5f) * 0.9f, size, toward == null ? 120 : 200));
    }

    private static Transformation transform(float size, Quaternionf rotation) {
        Vector3f offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    /** Moves every chunk a tick; bursts the ones that hit something or reached their sink. */
    static void tick() {
        DEBRIS.removeIf(d -> {
            Display.BlockDisplay display = d.display;
            if (display.isRemoved() || !(display.level() instanceof ServerLevel level)) return true;
            d.age++;
            if (d.toward != null) {
                Vec3 to = d.toward.subtract(d.pos);
                double dist = to.length();
                if (dist < 1.2 || d.age > d.life) {
                    display.discard();
                    return true;
                }
                d.vel = d.vel.scale(0.9).add(to.scale(Math.min(0.12, 0.5 / dist)));
                if (d.vel.length() > 1.6) d.vel = d.vel.normalize().scale(1.6);
            } else {
                d.vel = d.vel.add(0, -0.06, 0).scale(0.985);
            }
            Vec3 next = d.pos.add(d.vel);
            BlockPos at = BlockPos.containing(next);
            boolean hit = d.toward == null && d.age > 2 && !level.getBlockState(at).getCollisionShape(level, at).isEmpty();
            if (hit || d.age > d.life) {
                level.levelEvent(2001, at.above(), Block.getId(display.getBlockState()));
                display.discard();
                return true;
            }
            d.pos = next;
            d.angle += d.spin;
            display.setPos(next);
            display.setTransformation(transform(d.size, new Quaternionf().fromAxisAngleRad(d.axis.x, d.axis.y, d.axis.z, d.angle)));
            return false;
        });
    }

    /** Forgets old entries so the log never grows without bound. */
    static void prune(ServerLevel level) {
        LinkedHashMap<BlockPos, Entry> log = LOG.get(level.dimension());
        if (log == null) return;
        long now = level.getGameTime();
        log.values().removeIf(e -> now - e.at() > LOG_LIFE);
    }

    static void clear() {
        for (Debris d : DEBRIS) d.display.discard();
        DEBRIS.clear();
        LOG.clear();
    }
}
