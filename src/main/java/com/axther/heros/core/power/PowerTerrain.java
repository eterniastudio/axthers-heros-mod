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
    private static final int LOG_LIMIT = 250_000, DEBRIS_LIMIT = 420;
    /** Blocks a blast carves per tick: a big crater opens outward over a few ticks instead of in one hitch. */
    private static final int CARVE_PER_TICK = 2600;
    /** Share of thrown chunks that come down as real blocks where they land (the rest burst). */
    private static final float LAND_SHARE = 0.55f;
    private static final long LOG_LIFE = 20L * 60 * 30;

    /** The block before a power touched the spot, and what the power left there. */
    private record Entry(BlockState state, BlockState left, long at) {}

    private static final Map<ResourceKey<Level>, LinkedHashMap<BlockPos, Entry>> LOG = new HashMap<>();

    /** A chunk that came down as a block: where it landed and what it is. */
    private record Landing(BlockPos at, BlockState state) {}

    /**
     * Per dimension, the spot a landed chunk was torn from, to where it landed. Rewind puts a torn spot back only while
     * its chunk still lies where it fell (and removes it then), so mining the chunk first never duplicates the block.
     */
    private static final Map<ResourceKey<Level>, Map<BlockPos, Landing>> LANDED = new HashMap<>();

    /** A thrown chunk: flies under gravity ({@code toward} null) or homes on a point and is swallowed there. */
    private static final class Debris {
        final Display.BlockDisplay display;
        Vec3 pos, vel;
        @Nullable Vec3 toward;
        float spin, angle, size;
        final Vector3f axis;
        int age;
        final int life;
        @Nullable ServerPlayer caster;
        boolean lands;
        /** Where the chunk was torn from (null: it never came from the logged terrain, so it may not land). */
        @Nullable BlockPos source;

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

    /** A blast still carving its crater, nearest blocks first, so it opens outward. */
    private static final class Carve {
        final ServerLevel level;
        final List<BlockPos> order;
        final Vec3 center;
        final float radius, launch;
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        final @Nullable BlockState rim;
        final List<BlockPos> rimSpots = new ArrayList<>();
        int next, thrownLeft;

        Carve(ServerLevel level, List<BlockPos> order, Vec3 center, float radius, float launch, int thrown,
              @Nullable ServerPlayer caster, RandomSource random, @Nullable BlockState rim) {
            this.level = level;
            this.order = order;
            this.center = center;
            this.radius = radius;
            this.launch = launch;
            this.thrownLeft = thrown;
            this.caster = caster;
            this.random = random;
            this.rim = rim;
        }
    }

    private static final List<Carve> CARVES = new ArrayList<>();

    /**
     * A bowl blasted out around {@code center}: blocks within the ragged radius (flattened above the centre) are
     * removed over the next ticks, nearest first, and up to {@code thrown} of them are flung out as debris that comes
     * down as real blocks. Returns how many blocks the crater will take.
     */
    static int crater(ServerLevel level, Vec3 center, float radius, int thrown, float launch, @Nullable ServerPlayer caster,
                      RandomSource random, @Nullable BlockState rim) {
        BlockPos c = BlockPos.containing(center);
        int r = Mth.ceil(radius) + 1;
        List<BlockPos> inside = new ArrayList<>();
        Carve job = new Carve(level, inside, center, radius, launch, thrown, caster, random, rim);
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -r, -r), c.offset(r, r, r))) {
            double dx = pos.getX() + 0.5 - center.x, dy = pos.getY() + 0.5 - center.y, dz = pos.getZ() + 0.5 - center.z;
            // a squashed bowl: shallower than wide, with a ragged edge
            double d = Math.sqrt(dx * dx + dz * dz + (dy < 0 ? dy * dy * 2.0 : dy * dy * 0.5));
            double edge = radius * (0.8 + 0.2 * Mth.sin((float) (Math.atan2(dz, dx) * 5 + pos.getY() * 0.7)));
            if (d > edge) {
                if (rim != null && d < edge + 1.5 && random.nextFloat() < 0.45f) job.rimSpots.add(pos.immutable());
                continue;
            }
            if (!level.getBlockState(pos).isAir()) inside.add(pos.immutable());
        }
        inside.sort(java.util.Comparator.comparingDouble(pos -> pos.distToCenterSqr(center)));
        CARVES.add(job);
        carve(job, CARVE_PER_TICK);
        return inside.size();
    }

    /** Carves up to {@code budget} more blocks of a crater; true when it is done. */
    private static boolean carve(Carve job, int budget) {
        ServerLevel level = job.level;
        int end = Math.min(job.order.size(), job.next + budget);
        float throwChance = job.order.isEmpty() ? 0 : Math.min(0.9f, job.thrownLeft * 2.2f / job.order.size());
        for (; job.next < end; job.next++) {
            BlockPos pos = job.order.get(job.next);
            BlockState state = level.getBlockState(pos);
            if (!breakable(level, pos, state, job.caster)) continue;
            if (job.thrownLeft > 0 && job.random.nextFloat() < throwChance && state.getRenderShape() == RenderShape.MODEL) {
                Vec3 at = Vec3.atCenterOf(pos);
                Vec3 out = at.subtract(job.center).multiply(1, 0, 1);
                out = out.lengthSqr() < 1e-3 ? new Vec3(job.random.nextDouble() - 0.5, 0, job.random.nextDouble() - 0.5) : out.normalize();
                double k = 0.55 + job.random.nextDouble() * 0.9;
                Vec3 v = out.scale(job.launch * k).add(0, job.launch * (0.7 + job.random.nextDouble() * 0.9), 0);
                throwChunk(level, at, v, state, null, job.random, job.caster, pos);
                job.thrownLeft--;
            }
            set(level, pos, Blocks.AIR.defaultBlockState());
        }
        if (job.next < job.order.size()) return false;
        if (job.rim != null) {
            for (BlockPos spot : job.rimSpots) {
                BlockState below = level.getBlockState(spot);
                if (level.getBlockState(spot.above()).isAir() && below.isSolidRender(level, spot) && breakable(level, spot, below, job.caster)) {
                    set(level, spot, job.rim);
                }
            }
        }
        return true;
    }

    /**
     * Cracks torn outward through the ground from {@code center}: {@code count} trenches out to {@code length},
     * {@code depth} deep at the start and closing to nothing, with chunks kicked up out of them.
     */
    static void fissures(ServerLevel level, Vec3 center, int count, float from, float length, int depth,
                         @Nullable ServerPlayer caster, RandomSource random) {
        double phase = random.nextDouble() * Math.PI * 2;
        for (int k = 0; k < count; k++) {
            double a = phase + k * Math.PI * 2 / count + (random.nextDouble() - 0.5) * 0.5;
            for (float d = from; d < length; d += 0.8f) {
                double wobble = Math.sin(d * 0.35 + k) * 0.25;
                double x = center.x + Math.cos(a + wobble) * d, z = center.z + Math.sin(a + wobble) * d;
                BlockPos top = surface(level, BlockPos.containing(x, center.y + 4, z), 12);
                if (top == null) continue;
                int deep = Math.max(1, Math.round(depth * (1 - (d - from) / (length - from))));
                for (int y = 0; y < deep; y++) {
                    BlockPos pos = top.below(y);
                    BlockState state = level.getBlockState(pos);
                    if (!breakable(level, pos, state, caster)) break;
                    if (y == 0 && random.nextFloat() < 0.18f && state.getRenderShape() == RenderShape.MODEL) {
                        throwChunk(level, Vec3.atCenterOf(pos), new Vec3((random.nextDouble() - 0.5) * 0.4, 0.6 + random.nextDouble() * 0.5,
                                (random.nextDouble() - 0.5) * 0.4), state, null, random, caster, pos);
                    }
                    set(level, pos, Blocks.AIR.defaultBlockState());
                }
            }
        }
    }

    /** Frost's mark: water in the cone freezes and open ground is laid with snow (all logged). */
    static void freeze(ServerLevel level, Vec3 origin, Vec3 aim, float range, @Nullable ServerPlayer caster) {
        BlockPos c = BlockPos.containing(origin);
        int r = Mth.ceil(range);
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -r, -r), c.offset(r, r, r))) {
            Vec3 to = Vec3.atCenterOf(pos).subtract(origin);
            double len = to.length();
            if (len > range || len < 1 || to.scale(1 / len).dot(aim) < 0.78) continue;
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.WATER) && state.getFluidState().isSource()) {
                if (caster == null || mayPlace(level, pos, caster)) set(level, pos, Blocks.ICE.defaultBlockState());
            } else if (state.isAir() && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), net.minecraft.core.Direction.UP)) {
                if (caster == null || mayPlace(level, pos, caster)) {
                    int layers = Mth.clamp(4 - (int) (len / 4), 1, 4);
                    set(level, pos, Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers));
                }
            }
        }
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
            throwChunk(level, at, new Vec3(0, 0.35 + random.nextDouble() * 0.3, 0), state, into, random, caster, false);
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
            BlockState now = level.getBlockState(pos);
            BlockState left = e.getValue().left();
            boolean leftOpen = left.isAir() || left.is(net.minecraft.tags.BlockTags.FIRE);
            // where the power left a block (ice, snow, magma, a landed chunk) it is only undone while still there, so
            // taking it first never yields a second copy; where it left a hole, only while nothing was built in it
            boolean open = leftOpen ? now == left || now.isAir() || now.is(net.minecraft.tags.BlockTags.FIRE) : now == left;
            if (!open || level.getBlockEntity(pos) != null) continue;
            if (caster != null && !mayPlace(level, pos, caster)) continue;
            Map<BlockPos, Landing> landed = LANDED.get(level.dimension());
            Landing landing = landed == null ? null : landed.remove(pos);
            if (landing != null) {
                // the chunk torn from here came down elsewhere: take it back, or if it is gone (mined), leave the hole
                if (level.getBlockState(landing.at()) != landing.state()) continue;
                Entry there = log.get(landing.at());
                level.setBlock(landing.at(), there == null ? Blocks.AIR.defaultBlockState() : there.state(), FLAGS);
            }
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
            if (caster != null && (!level.mayInteract(caster, pos)
                    || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, caster)).isCanceled())) continue;
            set(level, pos, Blocks.AIR.defaultBlockState());
        }
    }

    /** Rewind's first move: chunks still in the air and craters still opening near {@code center} stop where they are. */
    static void recall(ServerLevel level, Vec3 center, double radius) {
        double r2 = radius * radius;
        CARVES.removeIf(job -> job.level == level && job.center.distanceToSqr(center) <= r2);
        DEBRIS.removeIf(d -> {
            if (d.display.level() != level || d.pos.distanceToSqr(center) > r2) return false;
            d.display.discard();
            return true;
        });
    }

    /** Tests: a chunk torn from {@code from} that came down at {@code to}, exactly as a landing records it. */
    static void tearAndLand(ServerLevel level, BlockPos from, BlockPos to) {
        BlockState state = level.getBlockState(from);
        set(level, from, Blocks.AIR.defaultBlockState());
        set(level, to, state);
        LANDED.computeIfAbsent(level.dimension(), k -> new HashMap<>()).put(from.immutable(), new Landing(to.immutable(), state));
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
        throwChunk(level, at, velocity, state, toward, random, null, false);
    }

    static void throwChunk(ServerLevel level, Vec3 at, Vec3 velocity, BlockState state, @Nullable Vec3 toward, RandomSource random,
                           @Nullable ServerPlayer caster, boolean lands) {
        throwChunk(level, at, velocity, state, toward, random, caster, lands ? BlockPos.containing(at) : null);
    }

    /**
     * A chunk of ground flung (or homing on {@code toward}). With a {@code source} (the logged spot it was torn from) it
     * may come down as a real block, linked to that spot for Rewind.
     */
    static void throwChunk(ServerLevel level, Vec3 at, Vec3 velocity, BlockState state, @Nullable Vec3 toward, RandomSource random,
                           @Nullable ServerPlayer caster, @Nullable BlockPos source) {
        boolean lands = source != null;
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
        Debris d = new Debris(display, at, velocity, toward, axis, (random.nextFloat() - 0.5f) * 0.9f, size, toward == null ? 140 : 200);
        d.caster = caster;
        d.lands = lands && toward == null;
        d.source = d.lands ? source.immutable() : null;
        DEBRIS.add(d);
    }

    private static Transformation transform(float size, Quaternionf rotation) {
        Vector3f offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    /** Carves running craters, moves every chunk a tick, and lands or bursts the ones that hit something. */
    static void tick() {
        CARVES.removeIf(job -> carve(job, CARVE_PER_TICK));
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
                BlockPos spot = BlockPos.containing(d.pos);
                BlockState block = display.getBlockState();
                boolean placed = false;
                if (hit && d.lands && level.random.nextFloat() < LAND_SHARE && level.getBlockState(spot).canBeReplaced()
                        && level.getBlockState(spot).getFluidState().isEmpty() && (d.caster == null || mayPlace(level, spot, d.caster))) {
                    set(level, spot, block);
                    LANDED.computeIfAbsent(level.dimension(), k -> new HashMap<>()).put(d.source, new Landing(spot.immutable(), block));
                    placed = true;
                }
                level.levelEvent(2001, placed ? spot : at.above(), Block.getId(block));
                display.discard();
                return true;
            }
            // fast chunks trail smoke
            if (d.toward == null && d.age % 3 == 0 && d.vel.lengthSqr() > 0.25) {
                level.sendParticles(net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE, d.pos.x, d.pos.y, d.pos.z, 1, 0.1, 0.1, 0.1, 0.0);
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
        Map<BlockPos, Landing> landed = LANDED.get(level.dimension());
        if (landed != null) landed.keySet().removeIf(source -> !log.containsKey(source));
    }

    static void clear() {
        CARVES.clear();
        LANDED.clear();
        for (Debris d : DEBRIS) d.display.discard();
        DEBRIS.clear();
        LOG.clear();
    }
}
