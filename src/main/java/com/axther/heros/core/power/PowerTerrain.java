package com.axther.heros.core.power;

import com.mojang.math.Transformation;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.Tags;
import net.neoforged.neoforge.event.level.BlockEvent;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What powers do to terrain when the server allows it ({@link PowerConfig#DESTRUCTIVE}). Every block a power changes
 * is logged with its original state first, so {@link Power#REWIND} can put the world back exactly. Craters, shock waves,
 * fissures and Rewind's restoring all run as jobs that share a time budget each tick, so a blast the size of a town
 * opens over a second or two instead of stalling the server. Thrown chunks are block displays the server moves itself;
 * some come down as real blocks, linked to the spot they were torn from. Block entities (chests, furnaces),
 * unbreakable blocks and liquids are never touched, and every change asks the break (or place) event first, so claims
 * and spawn protection hold.
 */
public final class PowerTerrain {
    private PowerTerrain() {}

    /** Changes the update flags keep quiet: clients see it, nothing drops, neighbours are not re-shaped. */
    private static final int FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE | Block.UPDATE_SUPPRESS_DROPS;
    private static final int LOG_LIMIT = 1_200_000, DEBRIS_LIMIT = 600;
    /** Server time all terrain jobs together may take per tick. */
    private static final long BUDGET_NS = 16_000_000L;
    /** Work every job does each tick whatever the clock says, so nothing stalls. */
    private static final int MIN_STEPS = 48;
    /** Share of thrown chunks that come down as real blocks where they land (the rest burst). */
    private static final float LAND_SHARE = 0.55f;
    private static final long LOG_LIFE = 20L * 60 * 30;

    /** The block before a power touched the spot, and what the power left there. */
    private record Entry(BlockState state, BlockState left, long at) {}

    /** Per dimension, oldest first, keyed by {@link BlockPos#asLong}. */
    private static final Map<ResourceKey<Level>, Long2ObjectLinkedOpenHashMap<Entry>> LOG = new HashMap<>();

    /** A chunk that came down as a block: where it landed and what it is. */
    private record Landing(long at, BlockState state) {}

    /**
     * Per dimension, the spot a landed chunk was torn from, to where it landed. Rewind puts a torn spot back only while
     * its chunk still lies where it fell (and removes it then), so mining the chunk first never duplicates the block.
     */
    private static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<Landing>> LANDED = new HashMap<>();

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

    // ------------------------------------------------------------------ jobs

    /** Work spread over ticks: a crater opening, a shock wave running out, fissures, Rewind putting things back. */
    private abstract static class Job {
        final ServerLevel level;
        final Vec3 center;
        /** Whether Rewind's recall stops this job (restoring and putting out fire it never stops). */
        final boolean destroys;

        Job(ServerLevel level, Vec3 center, boolean destroys) {
            this.level = level;
            this.center = center;
            this.destroys = destroys;
        }

        /** Works until {@code deadline} (after at least {@link #MIN_STEPS} steps); true when finished. */
        abstract boolean step(long deadline);
    }

    private static final List<Job> JOBS = new ArrayList<>();

    private static boolean over(long deadline, int steps) {
        return steps >= MIN_STEPS && (steps & 7) == 0 && System.nanoTime() > deadline;
    }

    /** Offsets of the columns within {@code radius}, nearest first, packed as (dx, dz) shorts. */
    private static int[] columns(float radius) {
        int r = Mth.ceil(radius) + 1;
        double r2 = (radius + 1.0) * (radius + 1.0);
        LongArrayList found = new LongArrayList();
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                long d2 = (long) dx * dx + (long) dz * dz;
                if (d2 <= r2) found.add(d2 << 32 | (pack(dx, dz) & 0xFFFFFFFFL));
            }
        }
        long[] sorted = found.toLongArray();
        java.util.Arrays.sort(sorted);
        int[] out = new int[sorted.length];
        for (int i = 0; i < sorted.length; i++) out[i] = (int) sorted[i];
        return out;
    }

    private static int pack(int dx, int dz) {
        return (dx & 0xFFFF) << 16 | (dz & 0xFFFF);
    }

    private static int dxOf(int packed) {
        return (short) (packed >>> 16);
    }

    private static int dzOf(int packed) {
        return (short) packed;
    }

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

    private static Long2ObjectLinkedOpenHashMap<Entry> log(ServerLevel level) {
        return LOG.computeIfAbsent(level.dimension(), k -> new Long2ObjectLinkedOpenHashMap<>());
    }

    /** Sets a block, logging the original state the first time a power touches this position. */
    static void set(ServerLevel level, BlockPos pos, BlockState to) {
        note(level, pos, to);
        level.setBlock(pos, to, FLAGS);
    }

    /** Logs that {@code pos} is about to become {@code to} (its original state only the first time). */
    private static void note(ServerLevel level, BlockPos pos, BlockState to) {
        Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
        long key = pos.asLong();
        Entry e = log.get(key);
        if (e == null) {
            if (log.size() >= LOG_LIMIT) log.removeFirst();
            log.put(key, new Entry(level.getBlockState(pos), to, level.getGameTime()));
        } else {
            log.put(key, new Entry(e.state(), to, e.at()));
        }
    }

    // ------------------------------------------------------------------ fire the powers started

    /** Whether the fire block now ticking stands on a logged spot, so what it burns and spreads to is logged too. */
    private static boolean powerFire;

    /**
     * A fire block is about to tick (called from {@code PowerFireMixin}). Fire a power set is logged, and so is every
     * spot fire spreading from it reaches, so fire lit by a power carries the log with it however far it spreads.
     */
    public static void fireTick(ServerLevel level, BlockPos pos) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        powerFire = log != null && log.containsKey(pos.asLong());
    }

    public static void fireTickDone() {
        powerFire = false;
    }

    /**
     * The ticking fire is about to change {@code pos} (burn a block away, catch it alight, spread into the air beside
     * it, or burn out). Under a power's fire the spot is logged first, so Rewind restores what the fire took. TNT is
     * left out: fire primes it as it takes it, so restoring it would make a second one.
     */
    public static void fireChanges(Level level, BlockPos pos, BlockState to) {
        if (!powerFire || !(level instanceof ServerLevel server)) return;
        if (level.getBlockState(pos).is(Blocks.TNT)) return;
        note(server, pos, to);
    }

    /** The ground itself (rock, soil, sand, ore, water): what a shock wave scours but does not tear away. */
    static boolean terrain(BlockState s) {
        return !s.getFluidState().isEmpty() || s.is(BlockTags.DIRT) || s.is(BlockTags.BASE_STONE_OVERWORLD)
                || s.is(BlockTags.BASE_STONE_NETHER) || s.is(BlockTags.SAND) || s.is(Tags.Blocks.GRAVELS)
                || s.is(BlockTags.TERRACOTTA) || s.is(Tags.Blocks.ORES) || s.is(Tags.Blocks.SANDSTONE_BLOCKS)
                || s.is(Blocks.CLAY) || s.is(Blocks.SNOW_BLOCK) || s.is(Blocks.PACKED_ICE) || s.is(Blocks.BLUE_ICE)
                || s.is(Blocks.BEDROCK) || s.is(Blocks.MAGMA_BLOCK) || s.is(Blocks.OBSIDIAN) || s.is(Blocks.CALCITE)
                || s.is(Blocks.END_STONE) || s.is(Blocks.SOUL_SAND) || s.is(Blocks.SOUL_SOIL) || s.is(BlockTags.NYLIUM)
                || s.is(Blocks.BASALT) || s.is(Blocks.BLACKSTONE) || s.is(Blocks.DRIPSTONE_BLOCK) || s.is(Blocks.SMOOTH_BASALT);
    }

    // ------------------------------------------------------------------ craters

    /** A blast still carving its crater, column by column from the middle out. */
    private static final class Carve extends Job {
        final float radius, launch;
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        final @Nullable BlockState rim;
        final int[] columns;
        final float throwChance;
        int next, thrownLeft;

        Carve(ServerLevel level, Vec3 center, float radius, float launch, int thrown, @Nullable ServerPlayer caster,
              RandomSource random, @Nullable BlockState rim) {
            super(level, center, true);
            this.radius = radius;
            this.launch = launch;
            this.thrownLeft = thrown;
            this.caster = caster;
            this.random = random;
            this.rim = rim;
            this.columns = columns(radius + 1.5f);
            // a rough count of the solid ground in the bowl, so the thrown chunks spread over all of it
            this.throwChance = Math.min(0.9f, thrown * 2.2f / Math.max(1f, 1.2f * radius * radius * radius));
        }

        @Override
        boolean step(long deadline) {
            int steps = 0;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            int cx = Mth.floor(center.x), cz = Mth.floor(center.z);
            while (next < columns.length) {
                if (over(deadline, steps)) return false;
                int packed = columns[next++];
                column(cx + dxOf(packed), cz + dzOf(packed), m);
                steps++;
            }
            return true;
        }

        private void column(int x, int z, BlockPos.MutableBlockPos m) {
            if (!level.hasChunk(x >> 4, z >> 4)) return;
            double hx = x + 0.5 - center.x, hz = z + 0.5 - center.z;
            double h2 = hx * hx + hz * hz;
            double ang = Math.atan2(hz, hx);
            double room = Math.max(0, radius * radius - h2);
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            int low = Mth.floor(center.y - Math.sqrt(room / 2.0)) - 1;
            int high = Math.min(top, Mth.ceil(center.y + Math.sqrt(room * 2.0)) + 1);
            int floor = Integer.MAX_VALUE;
            boolean carved = false;
            for (int y = high; y >= low; y--) {
                double dy = y + 0.5 - center.y;
                // a squashed bowl: shallower than wide, with a ragged edge
                double d = Math.sqrt(h2 + (dy < 0 ? dy * dy * 2.0 : dy * dy * 0.5));
                double edge = radius * (0.8 + 0.2 * Mth.sin((float) (ang * 5 + y * 0.7)));
                if (d > edge) continue;
                m.set(x, y, z);
                BlockState state = level.getBlockState(m);
                if (state.isAir()) {
                    floor = y;
                    continue;
                }
                if (!breakable(level, m, state, caster)) continue;
                if (thrownLeft > 0 && random.nextFloat() < throwChance && state.getRenderShape() == RenderShape.MODEL) {
                    Vec3 at = Vec3.atCenterOf(m);
                    Vec3 out = at.subtract(center).multiply(1, 0, 1);
                    out = out.lengthSqr() < 1e-3 ? new Vec3(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5) : out.normalize();
                    double k = 0.55 + random.nextDouble() * 0.9;
                    Vec3 v = out.scale(launch * k).add(0, launch * (0.7 + random.nextDouble() * 0.9), 0);
                    throwChunk(level, at, v, state, null, random, caster, m.immutable());
                    thrownLeft--;
                }
                set(level, m, Blocks.AIR.defaultBlockState());
                floor = y;
                carved = true;
            }
            if (rim == null) return;
            if (carved && floor != Integer.MAX_VALUE) {
                // the bowl's floor runs molten: magma, blackstone and basalt
                m.set(x, floor - 1, z);
                BlockState under = level.getBlockState(m);
                float roll = random.nextFloat();
                BlockState to = roll < 0.3f ? rim : roll < 0.5f ? Blocks.BLACKSTONE.defaultBlockState() : roll < 0.62f ? Blocks.BASALT.defaultBlockState() : null;
                if (to != null && under.isSolidRender(level, m) && breakable(level, m, under, caster)) set(level, m, to);
            } else if (h2 < (radius + 1.5) * (radius + 1.5) && h2 > radius * radius * 0.5 && random.nextFloat() < 0.45f) {
                // the lip: scorched to magma where it still stands
                m.set(x, top, z);
                BlockState lip = level.getBlockState(m);
                if (lip.isSolidRender(level, m) && level.getBlockState(m.above()).isAir() && breakable(level, m, lip, caster)) set(level, m, rim);
            }
        }
    }

    /**
     * A bowl blasted out around {@code center}: blocks within the ragged radius (flattened above the centre) are
     * removed over the next ticks, from the middle out, and up to {@code thrown} of them are flung out as debris that
     * comes down as real blocks. With a {@code rim}, its lip is scorched and its floor runs molten.
     */
    static void crater(ServerLevel level, Vec3 center, float radius, int thrown, float launch, @Nullable ServerPlayer caster,
                       RandomSource random, @Nullable BlockState rim) {
        Carve job = new Carve(level, center, radius, launch, thrown, caster, random, rim);
        // the heart of it goes at once
        if (!job.step(System.nanoTime() + BUDGET_NS / 4)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ the shock wave

    /** A shock wave running out from a blast: it throws and hurts what it passes, flattens, scorches and sets alight. */
    private static final class Wave extends Job {
        final Blast spec;
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        final boolean blocks;
        final int[] columns;
        final Set<Entity> struck = new HashSet<>();
        int next, age, thrownLeft;

        Wave(ServerLevel level, Vec3 center, Blast spec, @Nullable ServerPlayer caster, RandomSource random, boolean blocks) {
            super(level, center, true);
            this.spec = spec;
            this.caster = caster;
            this.random = random;
            this.blocks = blocks;
            this.columns = blocks ? columns(Math.max(spec.flatten, spec.scorch)) : new int[0];
            this.thrownLeft = spec.thrown / 2;
        }

        @Override
        boolean step(long deadline) {
            age++;
            double front = Math.min(spec.wave, age * Blast.WAVE_SPEED);
            strike(front);
            int steps = 0;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            int cx = Mth.floor(center.x), cz = Mth.floor(center.z);
            double front2 = front * front;
            while (next < columns.length) {
                int packed = columns[next];
                int dx = dxOf(packed), dz = dzOf(packed);
                if ((double) dx * dx + (double) dz * dz > front2) break;
                if (over(deadline, steps)) return false;
                next++;
                column(cx + dx, cz + dz, Math.sqrt((double) dx * dx + (double) dz * dz), m);
                steps++;
            }
            return front >= spec.wave && next >= columns.length;
        }

        /** Everything the front has just reached is thrown outward and hurt, harder near the middle. */
        private void strike(double front) {
            for (Entity e : PowerManager.around(level, caster, center, front + 1.5, true)) {
                Vec3 mid = e.position().add(0, e.getBbHeight() * 0.5, 0);
                Vec3 to = mid.subtract(center);
                double dist = to.length();
                if (dist < front - Blast.WAVE_SPEED * 2.5 || !struck.add(e)) continue;
                double k = 1 - Math.min(1, dist / spec.wave);
                PowerManager.hurt(caster, e, (float) (spec.damage * k * k + 1), true);
                Vec3 out = new Vec3(to.x, 0, to.z);
                out = out.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : out.normalize();
                PowerManager.push(e, e.getDeltaMovement().scale(0.3).add(out.scale(spec.fling * k + 0.45)).add(0, 0.35 + 0.8 * k, 0));
                if (dist < spec.scorch) e.igniteForSeconds(3 + (float) (7 * k));
            }
        }

        private void column(int x, int z, double h, BlockPos.MutableBlockPos m) {
            if (!level.hasChunk(x >> 4, z >> 4)) return;
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1;
            int bottom = Mth.floor(center.y) - 24;
            float tear = spec.flatten <= 0 ? 0 : Mth.clamp((float) (1 - h / spec.flatten) * 2f, 0f, 1f);
            Vec3 out = new Vec3(x + 0.5 - center.x, 0, z + 0.5 - center.z);
            out = out.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : out.normalize();
            int y = top;
            BlockState state = Blocks.AIR.defaultBlockState();
            // tear down whatever stands on the ground: trees, walls, roofs
            for (; y > bottom; y--) {
                m.set(x, y, z);
                state = level.getBlockState(m);
                if (state.isAir()) continue;
                if (terrain(state)) break;
                if (tear <= 0 || random.nextFloat() > tear || !breakable(level, m, state, caster)) continue;
                if (thrownLeft > 0 && state.getRenderShape() == RenderShape.MODEL && random.nextFloat() < (state.is(BlockTags.LEAVES) ? 0.02f : 0.14f)) {
                    double k = 1 - h / Math.max(spec.wave, 1);
                    Vec3 v = out.scale(spec.launch * (0.5 + 0.7 * k) * (0.7 + random.nextDouble() * 0.6))
                            .add(0, spec.launch * (0.25 + 0.45 * random.nextDouble()) * (0.4 + 0.6 * k), 0);
                    throwChunk(level, Vec3.atCenterOf(m), v, state, null, random, caster, m.immutable());
                    thrownLeft--;
                }
                set(level, m, Blocks.AIR.defaultBlockState());
            }
            if (y <= bottom || h >= spec.scorch || !terrain(state)) return;
            float k = (float) (1 - h / spec.scorch);
            // the ground itself is burnt black, and sand near the middle fuses to glass
            m.set(x, y, z);
            if (random.nextFloat() < Math.min(1f, k * 1.7f)) {
                BlockState to = null;
                if (state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.PODZOL) || state.is(Blocks.MYCELIUM) || state.is(Blocks.DIRT_PATH)
                        || state.is(Blocks.MOSS_BLOCK) || state.is(Blocks.ROOTED_DIRT)) {
                    to = Blocks.COARSE_DIRT.defaultBlockState();
                } else if (spec.molten && k > 0.55f && state.is(BlockTags.SAND) && random.nextFloat() < 0.35f) {
                    to = Blocks.GLASS.defaultBlockState();
                }
                if (to != null && breakable(level, m, state, caster)) set(level, m, to);
            }
            if (spec.fire > 0 && random.nextFloat() < spec.fire * k) {
                BlockPos above = m.above();
                if (level.getBlockState(above).isAir() && level.getBlockState(m).isFaceSturdy(level, m, Direction.UP)
                        && (caster == null || mayPlace(level, above, caster))) {
                    set(level, above, Blocks.FIRE.defaultBlockState());
                }
            }
        }
    }

    /**
     * Sends a shock wave out from {@code center}: it runs at {@link Blast#WAVE_SPEED}, hurting and throwing what it
     * passes, and (with {@code blocks}) tears down trees and buildings, burns the ground and sets it alight.
     */
    static void shockwave(ServerLevel level, Vec3 center, Blast spec, @Nullable ServerPlayer caster, RandomSource random, boolean blocks) {
        // it starts with this tick's terrain work, so the front stays in step with the client's ring
        JOBS.add(new Wave(level, center, spec, caster, random, blocks));
    }

    // ------------------------------------------------------------------ fissures

    private static final class Fissures extends Job {
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        /** Steps along every crack: x, z and depth. */
        final double[] steps;
        final int surfaceY;
        int next;

        Fissures(ServerLevel level, Vec3 center, double[] steps, @Nullable ServerPlayer caster, RandomSource random) {
            super(level, center, true);
            this.steps = steps;
            this.caster = caster;
            this.random = random;
            this.surfaceY = Mth.floor(center.y) + 4;
        }

        @Override
        boolean step(long deadline) {
            int done = 0;
            while (next < steps.length) {
                if (over(deadline, done)) return false;
                double x = steps[next], z = steps[next + 1];
                int deep = (int) steps[next + 2];
                next += 3;
                done++;
                BlockPos column = BlockPos.containing(x, surfaceY, z);
                if (!level.hasChunk(column.getX() >> 4, column.getZ() >> 4)) continue;
                BlockPos top = surface(level, column, 12);
                if (top == null) continue;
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
            return true;
        }
    }

    /**
     * Cracks torn outward through the ground from {@code center}: {@code count} trenches out to {@code length},
     * {@code depth} deep at the start and closing to nothing, with chunks kicked up out of them.
     */
    static void fissures(ServerLevel level, Vec3 center, int count, float from, float length, int depth,
                         @Nullable ServerPlayer caster, RandomSource random) {
        double phase = random.nextDouble() * Math.PI * 2;
        List<double[]> steps = new ArrayList<>();
        for (int k = 0; k < count; k++) {
            double a = phase + k * Math.PI * 2 / count + (random.nextDouble() - 0.5) * 0.5;
            // each crack forks once partway out
            double fork = from + (length - from) * (0.3 + 0.3 * random.nextDouble());
            double forkTurn = (random.nextBoolean() ? 1 : -1) * (0.35 + 0.3 * random.nextDouble());
            for (float d = from; d < length; d += 0.8f) {
                double wobble = Math.sin(d * 0.35 + k) * 0.25;
                double x = center.x + Math.cos(a + wobble) * d, z = center.z + Math.sin(a + wobble) * d;
                int deep = Math.max(1, Math.round(depth * (1 - (d - from) / (length - from))));
                steps.add(new double[]{x, z, deep});
                if (d > fork) {
                    double fx = center.x + Math.cos(a + forkTurn) * d, fz = center.z + Math.sin(a + forkTurn) * d;
                    steps.add(new double[]{fx, fz, Math.max(1, deep - 1)});
                }
            }
        }
        // nearest first, so the ground splits outward from the blast
        steps.sort(java.util.Comparator.comparingDouble(s -> (s[0] - center.x) * (s[0] - center.x) + (s[1] - center.z) * (s[1] - center.z)));
        double[] flat = new double[steps.size() * 3];
        for (int i = 0; i < steps.size(); i++) System.arraycopy(steps.get(i), 0, flat, i * 3, 3);
        Fissures job = new Fissures(level, center, flat, caster, random);
        if (!job.step(System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ small marks

    /** Frost's mark: water in the cone freezes and open ground is laid with snow (all logged). */
    static void freeze(ServerLevel level, Vec3 origin, Vec3 aim, float range, @Nullable ServerPlayer caster) {
        BlockPos c = BlockPos.containing(origin);
        int r = Mth.ceil(range);
        for (BlockPos pos : BlockPos.betweenClosed(c.offset(-r, -r, -r), c.offset(r, r, r))) {
            Vec3 to = Vec3.atCenterOf(pos).subtract(origin);
            double len = to.length();
            if (len > range || len < 1 || to.scale(1 / len).dot(aim) < 0.74) continue;
            BlockState state = level.getBlockState(pos);
            if (state.is(Blocks.WATER) && state.getFluidState().isSource()) {
                if (caster == null || mayPlace(level, pos, caster)) set(level, pos, Blocks.ICE.defaultBlockState());
            } else if (state.isAir() && level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP)) {
                if (caster == null || mayPlace(level, pos, caster)) {
                    int layers = Mth.clamp(5 - (int) (len / 5), 1, 5);
                    set(level, pos, Blocks.SNOW.defaultBlockState().setValue(net.minecraft.world.level.block.SnowLayerBlock.LAYERS, layers));
                }
            }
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
            if (!level.hasChunk(column.getX() >> 4, column.getZ() >> 4)) continue;
            BlockPos top = surface(level, column, 14);
            if (top == null) continue;
            BlockState state = level.getBlockState(top);
            if (state.getDestroySpeed(level, top) > 3.5f || state.getRenderShape() != RenderShape.MODEL) continue;
            if (!breakable(level, top, state, caster)) continue;
            Vec3 at = Vec3.atCenterOf(top);
            set(level, top, Blocks.AIR.defaultBlockState());
            throwChunk(level, at, new Vec3(0, 0.35 + random.nextDouble() * 0.3, 0), state, into, random, caster, (BlockPos) null);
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

    // ------------------------------------------------------------------ putting it back

    /**
     * Puts one logged spot back, if it still holds what the power left there (nothing built over it since), is no block
     * entity, and {@code caster} may build there. True when the block was restored.
     */
    private static boolean restoreOne(ServerLevel level, Long2ObjectLinkedOpenHashMap<Entry> log, long key, @Nullable ServerPlayer caster) {
        // whatever happens to this spot now, the log no longer speaks for it
        Entry entry = log.remove(key);
        if (entry == null) return false;
        BlockPos pos = BlockPos.of(key);
        BlockState now = level.getBlockState(pos);
        BlockState left = entry.left();
        boolean leftOpen = left.isAir() || left.is(BlockTags.FIRE);
        // where the power left a block (ice, snow, magma, a landed chunk) it is only undone while still there, so
        // taking it first never yields a second copy; where it left a hole, only while nothing was built in it
        boolean open = leftOpen ? now == left || now.isAir() || now.is(BlockTags.FIRE) : now == left;
        if (!open || level.getBlockEntity(pos) != null) return false;
        if (caster != null && !mayPlace(level, pos, caster)) return false;
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        Landing landing = landed == null ? null : landed.remove(key);
        if (landing != null) {
            // the chunk torn from here came down elsewhere: take it back, or if it is gone (mined), leave the hole
            BlockPos at = BlockPos.of(landing.at());
            if (level.getBlockState(at) != landing.state()) return false;
            Entry there = log.get(landing.at());
            level.setBlock(at, there == null ? Blocks.AIR.defaultBlockState() : there.state(), FLAGS);
        }
        level.setBlock(pos, entry.state(), FLAGS);
        return true;
    }

    /**
     * Rewind's first pass over a torn spot: if a chunk torn from it came down as a block somewhere, that chunk is taken
     * back (its landing spot gets what was there before it fell) and the torn spot can then be restored. If the chunk
     * is gone (mined), the torn spot is dropped from the log and stays empty, so it can never be doubled. Done for every
     * spot before any is restored, so a chunk that fell into another torn spot never blocks that spot's own restore.
     */
    private static void undoLanding(ServerLevel level, Long2ObjectLinkedOpenHashMap<Entry> log, @Nullable Long2ObjectOpenHashMap<Landing> landed,
                                    long source, @Nullable ServerPlayer caster) {
        if (landed == null) return;
        Landing landing = landed.get(source);
        if (landing == null) return;
        BlockPos at = BlockPos.of(landing.at());
        if (level.getBlockState(at) != landing.state()) {
            landed.remove(source);
            log.remove(source);
            return;
        }
        if (level.getBlockEntity(at) != null || (caster != null && !mayPlace(level, at, caster))) return;
        landed.remove(source);
        Entry there = log.remove(landing.at());
        level.setBlock(at, there == null ? Blocks.AIR.defaultBlockState() : there.state(), FLAGS);
    }

    private static long[] loggedNear(Long2ObjectLinkedOpenHashMap<Entry> log, Vec3 center, double radius) {
        double r2 = radius * radius;
        LongArrayList keys = new LongArrayList();
        for (var it = log.keySet().iterator(); it.hasNext(); ) {
            long key = it.nextLong();
            if (BlockPos.of(key).distToCenterSqr(center) <= r2) keys.add(key);
        }
        return keys.toLongArray();
    }

    /**
     * Rewind's work: every logged spot near its caster, put back a share each tick. Fire still burning while it works
     * may take more, so when a pass is done the log is read again and anything new is put back too.
     */
    static final class Restore extends Job {
        private static final int PASSES = 8;
        final @Nullable ServerPlayer caster;
        final double radius;
        long[] keys;
        int next, done, landingsNext, passes;

        Restore(ServerLevel level, Vec3 center, double radius, long[] keys, @Nullable ServerPlayer caster) {
            super(level, center, false);
            this.radius = radius;
            this.keys = keys;
            this.caster = caster;
        }

        @Override
        boolean step(long deadline) {
            Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
            if (log == null) return true;
            Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
            int steps = 0;
            // every landed chunk goes home first, then the spots are restored
            while (landingsNext < keys.length) {
                if (over(deadline, steps)) return false;
                undoLanding(level, log, landed, keys[landingsNext++], caster);
                steps++;
            }
            while (next < keys.length) {
                if (over(deadline, steps)) return false;
                if (restoreOne(level, log, keys[next++], caster)) done++;
                steps++;
            }
            // every spot it read has left the log, so whatever is logged in reach now is new
            if (passes++ < PASSES) {
                long[] more = loggedNear(log, center, radius);
                if (more.length > 0) {
                    keys = more;
                    next = landingsNext = 0;
                    return false;
                }
            }
            return true;
        }

        /** Blocks put back so far. */
        int done() {
            return done;
        }

        boolean finished() {
            return next >= keys.length;
        }
    }

    /**
     * Starts putting back every logged block within {@code radius}; the work runs on over the next ticks (all of it,
     * however much the powers broke). Returns the job, to read its progress.
     */
    static Restore rewind(ServerLevel level, Vec3 center, double radius, @Nullable ServerPlayer caster) {
        Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
        Restore job = new Restore(level, center, radius, loggedNear(log, center, radius), caster);
        if (!job.step(System.nanoTime() + BUDGET_NS / 4)) JOBS.add(job);
        return job;
    }

    /** Puts back at most {@code budget} logged blocks within {@code radius} now; returns how many (tests). */
    static int restore(ServerLevel level, Vec3 center, double radius, int budget, @Nullable ServerPlayer caster) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null || log.isEmpty()) return 0;
        int done = 0;
        long[] keys = loggedNear(log, center, radius);
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        for (long key : keys) undoLanding(level, log, landed, key, caster);
        for (long key : keys) {
            if (done >= budget) break;
            if (restoreOne(level, log, key, caster)) done++;
        }
        return done;
    }

    /** Putting out fire column by column, where the caster may build (fire from a power is logged and stays so). */
    private static final class Extinguish extends Job {
        final @Nullable ServerPlayer caster;
        final int[] columns;
        int next;

        Extinguish(ServerLevel level, Vec3 center, float radius, @Nullable ServerPlayer caster) {
            super(level, center, false);
            this.caster = caster;
            this.columns = columns(radius);
        }

        @Override
        boolean step(long deadline) {
            int steps = 0;
            int cx = Mth.floor(center.x), cz = Mth.floor(center.z);
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
            while (next < columns.length) {
                if (over(deadline, steps)) return false;
                int packed = columns[next++];
                steps++;
                int x = cx + dxOf(packed), z = cz + dzOf(packed);
                if (!level.hasChunk(x >> 4, z >> 4)) continue;
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = top; y > top - 10; y--) {
                    m.set(x, y, z);
                    BlockState state = level.getBlockState(m);
                    if (!state.is(BlockTags.FIRE)) continue;
                    if (caster != null && (!level.mayInteract(caster, m)
                            || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, m, state, caster)).isCanceled())) continue;
                    // fire from a power (and all it spread to) is logged, so Rewind restores what was there; other fire is put out
                    if (log.containsKey(m.asLong())) set(level, m, Blocks.AIR.defaultBlockState());
                    else level.setBlock(m, Blocks.AIR.defaultBlockState(), FLAGS);
                }
            }
            return true;
        }
    }

    /** Puts out fire within {@code radius} over the next ticks, where the caster may build. */
    static void extinguish(ServerLevel level, Vec3 center, double radius, @Nullable ServerPlayer caster) {
        Extinguish job = new Extinguish(level, center, (float) radius, caster);
        if (!job.step(System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    /** Rewind's first move: chunks still in the air, craters still opening and waves still running near {@code center} stop. */
    static void recall(ServerLevel level, Vec3 center, double radius) {
        double r2 = radius * radius;
        JOBS.removeIf(job -> job.destroys && job.level == level && job.center.distanceToSqr(center) <= r2);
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
        LANDED.computeIfAbsent(level.dimension(), k -> new Long2ObjectOpenHashMap<>()).put(from.asLong(), new Landing(to.asLong(), state));
    }

    /** Logged changes still waiting near {@code center} (for tests and the HUD). */
    public static int logged(ServerLevel level, Vec3 center, double radius) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null) return 0;
        return loggedNear(log, center, radius).length;
    }

    /** Terrain jobs still running (tests). */
    public static int jobs() {
        return JOBS.size();
    }

    // ------------------------------------------------------------------ debris

    static void throwChunk(ServerLevel level, Vec3 at, Vec3 velocity, BlockState state, @Nullable Vec3 toward, RandomSource random) {
        throwChunk(level, at, velocity, state, toward, random, null, (BlockPos) null);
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
        float size = 0.6f + random.nextFloat() * 0.55f;
        display.setTransformation(transform(size, new Quaternionf()));
        level.addFreshEntity(display);
        Vector3f axis = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).normalize();
        Debris d = new Debris(display, at, velocity, toward, axis, (random.nextFloat() - 0.5f) * 0.9f, size, toward == null ? 160 : 200);
        d.caster = caster;
        d.lands = lands && toward == null;
        d.source = d.lands ? source.immutable() : null;
        DEBRIS.add(d);
    }

    private static Transformation transform(float size, Quaternionf rotation) {
        Vector3f offset = rotation.transform(new Vector3f(-size / 2, -size / 2, -size / 2));
        return new Transformation(offset, rotation, new Vector3f(size), null);
    }

    /** Runs the terrain jobs within the tick's budget, moves every chunk a tick, and lands or bursts the ones that hit. */
    static void tick() {
        if (!JOBS.isEmpty()) {
            long start = System.nanoTime();
            long share = Math.max(BUDGET_NS / 8, BUDGET_NS / JOBS.size());
            List<Job> now = new ArrayList<>(JOBS);
            for (Job job : now) {
                long left = start + BUDGET_NS - System.nanoTime();
                if (job.step(System.nanoTime() + Math.min(share, Math.max(left, 0)))) JOBS.remove(job);
            }
        }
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
            if (!level.hasChunk(at.getX() >> 4, at.getZ() >> 4)) {
                display.discard();
                return true;
            }
            boolean hit = d.toward == null && d.age > 2 && !level.getBlockState(at).getCollisionShape(level, at).isEmpty();
            if (hit || d.age > d.life) {
                BlockPos spot = BlockPos.containing(d.pos);
                BlockState block = display.getBlockState();
                boolean placed = false;
                if (hit && d.lands && level.random.nextFloat() < LAND_SHARE && level.getBlockState(spot).canBeReplaced()
                        && level.getBlockState(spot).getFluidState().isEmpty() && (d.caster == null || mayPlace(level, spot, d.caster))) {
                    set(level, spot, block);
                    LANDED.computeIfAbsent(level.dimension(), k -> new Long2ObjectOpenHashMap<>()).put(d.source.asLong(), new Landing(spot.asLong(), block));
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
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null) return;
        long now = level.getGameTime();
        for (ObjectIterator<Long2ObjectMap.Entry<Entry>> it = log.long2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
            if (now - it.next().getValue().at() > LOG_LIFE) it.remove();
        }
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        if (landed != null) {
            for (var it = landed.keySet().iterator(); it.hasNext(); ) {
                if (!log.containsKey(it.nextLong())) it.remove();
            }
        }
    }

    static void clear() {
        JOBS.clear();
        LANDED.clear();
        for (Debris d : DEBRIS) d.display.discard();
        DEBRIS.clear();
        LOG.clear();
    }
}
