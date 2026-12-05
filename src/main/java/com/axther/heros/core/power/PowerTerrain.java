package com.axther.heros.core.power;

import com.mojang.math.Transformation;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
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
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.ChunkPos;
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
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Comparator;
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

    /**
     * The block before a power touched the spot, what the power left there, when, and what did it (the packed position
     * of the blast or pull that took it, or {@link PowerPayloads.Returns#NOWHERE}: fire). Rewind flies it home from there.
     */
    private record Entry(BlockState state, BlockState left, long at, long cause) {}

    /** What the changes being made now are blamed on (see {@link Entry#cause}). */
    private static long cause = PowerPayloads.Returns.NOWHERE;

    /** Per dimension, oldest first, keyed by {@link BlockPos#asLong}. */
    private static final Map<ResourceKey<Level>, Long2ObjectLinkedOpenHashMap<Entry>> LOG = new HashMap<>();

    /** A chunk that came down as a block: where it landed and what it is. */
    private record Landing(long at, BlockState state) {}

    /**
     * Per dimension, the spot a landed chunk was torn from, to where it landed. Rewind puts a torn spot back only while
     * its chunk still lies where it fell (and removes it then), so mining the chunk first never duplicates the block.
     */
    private static final Map<ResourceKey<Level>, Long2ObjectOpenHashMap<Landing>> LANDED = new HashMap<>();

    /** Per dimension, the reverse of {@link #LANDED}: where a chunk lies, to the spot it was torn from. */
    private static final Map<ResourceKey<Level>, Long2LongOpenHashMap> LANDED_AT = new HashMap<>();

    /** Per dimension, spots with a restored block still flying home to them (the ground beside them holds still). */
    private static final Map<ResourceKey<Level>, it.unimi.dsi.fastutil.longs.LongOpenHashSet> INBOUND = new HashMap<>();

    private static void link(ServerLevel level, long source, long at, BlockState state) {
        LANDED.computeIfAbsent(level.dimension(), k -> new Long2ObjectOpenHashMap<>()).put(source, new Landing(at, state));
        LANDED_AT.computeIfAbsent(level.dimension(), k -> new Long2LongOpenHashMap()).put(at, source);
    }

    private static void unlinkAt(ServerLevel level, long at) {
        Long2LongOpenHashMap rev = LANDED_AT.get(level.dimension());
        if (rev == null || !rev.containsKey(at)) return;
        long source = rev.remove(at);
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        if (landed != null) {
            Landing l = landed.get(source);
            if (l != null && l.at() == at) landed.remove(source);
        }
    }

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

    /** Steps a job, with what it changes blamed on its centre. */
    private static boolean run(Job job, long deadline) {
        cause = BlockPos.containing(job.center).asLong();
        try {
            return job.step(deadline);
        } finally {
            cause = PowerPayloads.Returns.NOWHERE;
        }
    }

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

    /** As {@link #set(ServerLevel, BlockPos, BlockState)}, blamed on {@code by} (Rewind flies the block home from there). */
    static void set(ServerLevel level, BlockPos pos, BlockState to, Vec3 by) {
        long was = cause;
        cause = BlockPos.containing(by).asLong();
        try {
            set(level, pos, to);
        } finally {
            cause = was;
        }
    }

    /** Logs that {@code pos} is about to become {@code to} (its original state only the first time). */
    private static void note(ServerLevel level, BlockPos pos, BlockState to) {
        Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
        long key = pos.asLong();
        // a power (or the fire it lit) is changing a spot where a thrown chunk lies: the chunk is gone without a drop, so
        // its source is no longer tied to it and Rewind puts the source back as it was (only a player taking the chunk
        // must leave the source empty, so the block is never doubled)
        unlinkAt(level, key);
        Entry e = log.get(key);
        if (e == null) {
            if (log.size() >= LOG_LIMIT) log.removeFirst();
            log.put(key, new Entry(level.getBlockState(pos), to, level.getGameTime(), cause));
        } else {
            log.put(key, new Entry(e.state(), to, e.at(), e.cause()));
        }
    }

    // ------------------------------------------------------------------ fire the powers started

    /** Whether the fire block now ticking stands on a logged spot, so what it burns and spreads to is logged too. */
    private static boolean powerFire;

    /**
     * A fire block is about to tick (called from {@code PowerFireMixin}). Fire a power set is logged, and so is every
     * spot fire spreading from it reaches, so fire lit by a power carries the log with it however far it spreads.
     * True when the tick is to be skipped: the fire is a power's and a Rewind in reach is undoing it.
     */
    public static boolean fireTick(ServerLevel level, BlockPos pos) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        powerFire = log != null && log.containsKey(pos.asLong());
        if (!powerFire) return false;
        // while Rewind is putting this fire's work back, the fire stands still: it can take nothing more
        for (Job job : JOBS) {
            if (job instanceof Restore r && r.level == level && pos.distToCenterSqr(r.center) <= r.radius * r.radius) {
                powerFire = false;
                return true;
            }
        }
        return false;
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

    /**
     * Grass is about to spread onto {@code pos} or die there (called from {@code PowerGroundMixin}). On or beside a
     * logged spot this is a consequence of power damage (dirt a crater laid bare, grass under a fallen chunk), so it is
     * logged too and Rewind restores the ground exactly. Ground nowhere near a power's work is left alone.
     */
    public static boolean groundChanges(ServerLevel level, BlockPos pos, BlockState to) {
        // beside a block Rewind is flying home, the ground holds still until it lands
        it.unimi.dsi.fastutil.longs.LongOpenHashSet inbound = INBOUND.get(level.dimension());
        if (inbound != null && !inbound.isEmpty()) {
            if (inbound.contains(pos.asLong())) return false;
            for (Direction d : Direction.values()) if (inbound.contains(pos.relative(d).asLong())) return false;
        }
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null || log.isEmpty()) return true;
        boolean near = log.containsKey(pos.asLong());
        for (Direction d : Direction.values()) {
            if (near) break;
            near = log.containsKey(pos.relative(d).asLong());
        }
        if (near) note(level, pos, to);
        return true;
    }

    /** After a block is put back over grass or dirt, that ground's snowy look follows what now lies on it. */
    private static void settleBelow(ServerLevel level, BlockPos pos, BlockState placed) {
        BlockPos below = pos.below();
        BlockState under = level.getBlockState(below);
        if (!under.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY)) return;
        boolean snowy = placed.is(BlockTags.SNOW);
        if (under.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY) != snowy) {
            level.setBlock(below, under.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.SNOWY, snowy), FLAGS);
        }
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
        /** Non-zero: the ejecta rise as Starfall's broken crown, from this seed. */
        final int crown;
        /** The bowl steps down in rings (Zenith's heat terraces). */
        final boolean terraced;
        int next, thrownLeft;

        Carve(ServerLevel level, Vec3 center, float radius, float launch, int thrown, @Nullable ServerPlayer caster,
              RandomSource random, @Nullable BlockState rim, int crown, boolean terraced) {
            super(level, center, true);
            this.crown = crown;
            this.terraced = terraced;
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
            if (terraced) {
                // concentric steps three blocks wide, each a level floor
                double hs = Math.ceil(Math.sqrt(h2) / 3.0) * 3.0;
                h2 = hs * hs;
            }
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
                double lobe = crown != 0 ? ImpactShapes.crown(crown, ang) : 1.0;
                if (thrownLeft > 0 && random.nextFloat() < throwChance * lobe && state.getRenderShape() == RenderShape.MODEL) {
                    Vec3 at = Vec3.atCenterOf(m);
                    Vec3 out = at.subtract(center).multiply(1, 0, 1);
                    out = out.lengthSqr() < 1e-3 ? new Vec3(random.nextDouble() - 0.5, 0, random.nextDouble() - 0.5) : out.normalize();
                    double k = 0.55 + random.nextDouble() * 0.9;
                    // a crown: steep and uneven, so heavy chunks peak and fall at different times
                    Vec3 v = crown != 0
                            ? out.scale(launch * k * 0.55 * lobe).add(0, launch * lobe * (0.9 + random.nextDouble() * 1.1), 0)
                            : out.scale(launch * k).add(0, launch * (0.7 + random.nextDouble() * 0.9), 0);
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
        crater(level, center, radius, thrown, launch, caster, random, rim, 0, false);
    }

    /** As above; a non-zero {@code crown} throws the ejecta as a seeded broken crown, and {@code terraced} steps the bowl. */
    static void crater(ServerLevel level, Vec3 center, float radius, int thrown, float launch, @Nullable ServerPlayer caster,
                       RandomSource random, @Nullable BlockState rim, int crown, boolean terraced) {
        Carve job = new Carve(level, center, radius, launch, thrown, caster, random, rim, crown, terraced);
        // the heart of it goes at once
        if (!run(job, System.nanoTime() + BUDGET_NS / 4)) JOBS.add(job);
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

        /** Share of the top blocks kicked up as chunks. */
        final float kick;

        Fissures(ServerLevel level, Vec3 center, double[] steps, @Nullable ServerPlayer caster, RandomSource random) {
            this(level, center, steps, caster, random, 0.18f);
        }

        Fissures(ServerLevel level, Vec3 center, double[] steps, @Nullable ServerPlayer caster, RandomSource random, float kick) {
            super(level, center, true);
            this.kick = kick;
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
                    if (y == 0 && random.nextFloat() < kick && state.getRenderShape() == RenderShape.MODEL) {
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
        if (!run(job, System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ Crimson Rift's seam

    /**
     * The Rift's fault: every block the plane passes through, from the middle of the cut outward (it opens like a zip).
     * A few splinters are thrown off either face. Each block is blamed on a point just across the plane from it, so
     * Rewind flies it back in from the far face and the seam closes.
     */
    private static final class Slab extends Job {
        final ImpactShapes.Seam seam;
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        final long[] cells;
        int next;

        Slab(ServerLevel level, ImpactShapes.Seam seam, long[] cells, @Nullable ServerPlayer caster, RandomSource random) {
            super(level, seam.center(), true);
            this.seam = seam;
            this.cells = cells;
            this.caster = caster;
            this.random = random;
        }

        @Override
        boolean step(long deadline) {
            int steps = 0;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            while (next < cells.length) {
                if (over(deadline, steps)) return false;
                m.set(cells[next++]);
                steps++;
                if (!level.hasChunk(m.getX() >> 4, m.getZ() >> 4)) continue;
                BlockState state = level.getBlockState(m);
                if (!breakable(level, m, state, caster)) continue;
                Vec3 at = Vec3.atCenterOf(m);
                double face = seam.side(at) >= 0 ? 1 : -1;
                if (state.getRenderShape() == RenderShape.MODEL && random.nextFloat() < 0.06f) {
                    Vec3 v = seam.normal().scale(face * (0.25 + random.nextDouble() * 0.2)).add(0, 0.2 + random.nextDouble() * 0.25, 0);
                    throwChunk(level, at, v, state, null, random, caster, m.immutable());
                }
                set(level, m, Blocks.AIR.defaultBlockState(), at.subtract(seam.normal().scale(face * 1.5)));
            }
            return true;
        }
    }

    /** Cuts the Rift's plane through the world over the next ticks (the heart of it at once). */
    static void seam(ServerLevel level, ImpactShapes.Seam s, @Nullable ServerPlayer caster, RandomSource random) {
        it.unimi.dsi.fastutil.longs.LongOpenHashSet found = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        for (double a = -s.halfLength(); a <= s.halfLength(); a += 0.5) {
            for (double u = -s.below(); u <= s.above(); u += 0.5) {
                Vec3 p = s.at(a, u);
                for (double w = -s.halfThick(); w <= s.halfThick() + 1e-6; w += 0.35) {
                    BlockPos b = BlockPos.containing(p.add(s.normal().scale(w)));
                    if (level.isInWorldBounds(b) && Math.abs(s.side(Vec3.atCenterOf(b))) <= s.halfThick() + 0.2) found.add(b.asLong());
                }
            }
        }
        // from the middle of the cut outward
        long[] cells = found.toLongArray();
        double[] key = new double[cells.length];
        Integer[] order = new Integer[cells.length];
        for (int i = 0; i < cells.length; i++) {
            key[i] = Math.abs(s.alongOf(Vec3.atCenterOf(BlockPos.of(cells[i]))));
            order[i] = i;
        }
        java.util.Arrays.sort(order, Comparator.comparingDouble(i -> key[i]));
        long[] sorted = new long[cells.length];
        for (int i = 0; i < cells.length; i++) sorted[i] = cells[order[i]];
        Slab job = new Slab(level, s, sorted, caster, random);
        if (!run(job, System.nanoTime() + BUDGET_NS / 4)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ small marks

    /**
     * Frost's mark, over the next ticks: still water inside the real cone freezes (where the caster may build) and fire
     * in it goes out. Nothing new is laid down: the frost drawn on stone and ground is the client's, and leaves no block.
     * Fire a power lit is logged, so Rewind restores what it burnt; other fire is simply put out.
     */
    private static final class Freeze extends Job {
        final ImpactShapes.Cone cone;
        final @Nullable ServerPlayer caster;
        final int r;
        final BlockPos c;
        int next;

        Freeze(ServerLevel level, ImpactShapes.Cone cone, @Nullable ServerPlayer caster) {
            super(level, cone.origin(), true);
            this.cone = cone;
            this.caster = caster;
            this.r = Mth.ceil(cone.range());
            this.c = BlockPos.containing(cone.origin());
        }

        @Override
        boolean step(long deadline) {
            int side = 2 * r + 1, total = side * side * side, steps = 0;
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
            while (next < total) {
                if (over(deadline, steps)) return false;
                int i = next++;
                steps++;
                m.set(c.getX() - r + i % side, c.getY() - r + (i / side) % side, c.getZ() - r + i / (side * side));
                Vec3 at = Vec3.atCenterOf(m);
                if (at.distanceToSqr(cone.origin()) < 1 || !cone.inside(at)) continue;
                if (!level.hasChunk(m.getX() >> 4, m.getZ() >> 4)) continue;
                BlockState state = level.getBlockState(m);
                if (state.is(Blocks.WATER) && state.getFluidState().isSource()) {
                    if (caster == null || mayPlace(level, m, caster)) set(level, m, Blocks.ICE.defaultBlockState());
                } else if (state.is(BlockTags.FIRE)) {
                    // the same gate as Rewind's douse: spawn protection and the break event, so claims hold
                    if (caster != null && (!level.mayInteract(caster, m)
                            || NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, m, state, caster)).isCanceled())) continue;
                    if (log.containsKey(m.asLong())) set(level, m, Blocks.AIR.defaultBlockState());
                    else level.setBlock(m, Blocks.AIR.defaultBlockState(), FLAGS);
                }
            }
            return true;
        }
    }

    static void freeze(ServerLevel level, ImpactShapes.Cone cone, @Nullable ServerPlayer caster) {
        Freeze job = new Freeze(level, cone, caster);
        if (!run(job, System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ Ember's mark

    /**
     * Where an Ember bolt met the world: on a floor, a short fan of scorch ahead of the bolt (grass burnt to coarse dirt,
     * a few flames); on a wall, flames climbing its face where fire can hold. Small, and only where fire can live.
     */
    static void emberScorch(ServerLevel level, Vec3 at, Vec3 normal, Vec3 aim, boolean wall, float scale, @Nullable ServerPlayer caster,
                            RandomSource random) {
        long was = cause;
        cause = BlockPos.containing(at).asLong();
        try {
            float k = (float) Math.sqrt(Math.max(1f, scale));
            if (!wall) {
                Vec3 fwd = ImpactShapes.heading(aim, random.nextInt());
                double reach = 2.2 + 1.3 * k;
                for (double d = 0.5; d <= reach; d += 0.7) {
                    for (double a = -0.7; a <= 0.7; a += 0.35) {
                        Vec3 dir = new Vec3(fwd.x * Math.cos(a) - fwd.z * Math.sin(a), 0, fwd.x * Math.sin(a) + fwd.z * Math.cos(a));
                        BlockPos top = surface(level, BlockPos.containing(at.add(dir.scale(d)).add(0, 1.5, 0)), 4);
                        if (top == null) continue;
                        BlockState s = level.getBlockState(top);
                        if ((s.is(Blocks.GRASS_BLOCK) || s.is(Blocks.PODZOL) || s.is(Blocks.MYCELIUM)) && d < reach * 0.75 && breakable(level, top, s, caster)) {
                            set(level, top, Blocks.COARSE_DIRT.defaultBlockState());
                        }
                        BlockPos above = top.above();
                        if (random.nextFloat() < 0.3f && level.getBlockState(above).isAir() && level.getBlockState(top).isFaceSturdy(level, top, Direction.UP)
                                && (caster == null || mayPlace(level, above, caster))) {
                            set(level, above, Blocks.FIRE.defaultBlockState());
                        }
                    }
                }
            } else {
                // up the face: the air just in front of the wall, as far up as fire can cling
                Vec3 face = normal.normalize();
                Vec3 side = face.cross(new Vec3(0, 1, 0)).normalize();
                for (int up = 0; up <= 1 + Math.round(k); up++) {
                    for (int s = -1; s <= 1; s++) {
                        BlockPos p = BlockPos.containing(at.add(face.scale(0.5)).add(side.scale(s)).add(0, up, 0));
                        if (!level.getBlockState(p).isAir() || random.nextFloat() > 0.6f) continue;
                        BlockState fire = net.minecraft.world.level.block.BaseFireBlock.getState(level, p);
                        if (!fire.canSurvive(level, p) || (caster != null && !mayPlace(level, p, caster))) continue;
                        set(level, p, fire);
                    }
                }
            }
        } finally {
            cause = was;
        }
    }

    // ------------------------------------------------------------------ Black Sun's ring

    /** The corona's rim, landed: a shallow trench round the ring (one block, two near its middle line). The centre is left alone. */
    static void ringScar(ServerLevel level, ImpactShapes.Annulus ring, @Nullable ServerPlayer caster, RandomSource random) {
        List<double[]> cells = new ArrayList<>();
        int r = Mth.ceil(ring.outer());
        double mid = (ring.inner() + ring.outer()) / 2, halfWidth = (ring.outer() - ring.inner()) / 2;
        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                double h = Math.hypot(dx + 0.5, dz + 0.5);
                if (h < ring.inner() || h > ring.outer()) continue;
                int deep = Math.abs(h - mid) < halfWidth * 0.45 ? 2 : 1;
                cells.add(new double[]{ring.center().x + dx + 0.5, ring.center().z + dz + 0.5, deep});
            }
        }
        double[] flat = new double[cells.size() * 3];
        for (int i = 0; i < cells.size(); i++) System.arraycopy(cells.get(i), 0, flat, i * 3, 3);
        Fissures job = new Fissures(level, ring.center(), flat, caster, random, 0f);
        if (!run(job, System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ Singularity's flutes

    /**
     * Grooves running in toward a pinched middle: a few seeded flutes, deepening as they near the centre, and a small
     * deep pit at the heart. Nothing is thrown out (the eye swallowed it).
     */
    static void flutes(ServerLevel level, Vec3 ground, float radius, int seed, @Nullable ServerPlayer caster, RandomSource random) {
        RandomSource r = RandomSource.create(seed * 31L + 7);
        int n = 6 + Math.floorMod(seed, 3);
        double phase = r.nextDouble() * Math.PI * 2;
        List<double[]> cells = new ArrayList<>();
        for (int k = 0; k < n; k++) {
            double a = phase + k * Math.PI * 2 / n;
            for (double d = radius; d >= 1.2; d -= 0.6) {
                // each flute curls a little as it falls in, the way the dust orbited
                double ang = a + (radius - d) * 0.06;
                int deep = 1 + (int) Math.round(2 * (1 - d / radius));
                cells.add(new double[]{ground.x + Math.cos(ang) * d, ground.z + Math.sin(ang) * d, deep});
            }
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) cells.add(new double[]{ground.x + dx, ground.z + dz, dx == 0 && dz == 0 ? 4 : 3});
        // outermost first: the ground is drawn in toward the point
        double[] flat = new double[cells.size() * 3];
        for (int i = 0; i < cells.size(); i++) System.arraycopy(cells.get(i), 0, flat, i * 3, 3);
        Fissures job = new Fissures(level, ground, flat, caster, random, 0f);
        if (!run(job, System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
    }

    // ------------------------------------------------------------------ Horizon Cleave's cut

    /**
     * The level cut, column by column as the front reaches it (nearest first, at the wafer's own speed): the block at the
     * plane is cut, and what stood on it slides off outward a few ticks later and comes down where it falls.
     */
    private static final class Cleave extends Job {
        final ImpactShapes.Wafer wafer;
        final @Nullable ServerPlayer caster;
        final RandomSource random;
        final int[] columns;
        final long born;
        final int y;
        int next, cut;
        /** Cut columns whose tops slide off later: x, z, when. */
        final List<long[]> slides = new ArrayList<>();

        Cleave(ServerLevel level, ImpactShapes.Wafer wafer, double reach, @Nullable ServerPlayer caster, RandomSource random) {
            super(level, wafer.center(), true);
            this.wafer = wafer;
            this.caster = caster;
            this.random = random;
            this.columns = columns((float) reach);
            this.born = level.getGameTime();
            this.y = Mth.floor(wafer.height());
        }

        @Override
        boolean step(long deadline) {
            long now = level.getGameTime();
            double front = (now - born + 1) * ServerSpell.CLEAVE_SPEED;
            double front2 = front * front;
            int steps = 0;
            int cx = Mth.floor(wafer.center().x), cz = Mth.floor(wafer.center().z);
            BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
            while (next < columns.length && cut < 9000) {
                int packed = columns[next];
                int dx = dxOf(packed), dz = dzOf(packed);
                double d2 = (double) dx * dx + (double) dz * dz;
                if (d2 > front2) break;
                if (over(deadline, steps)) return false;
                next++;
                steps++;
                if (d2 < 2.2 * 2.2) continue;
                m.set(cx + dx, y, cz + dz);
                if (!level.hasChunk(m.getX() >> 4, m.getZ() >> 4)) continue;
                BlockState state = level.getBlockState(m);
                if (!breakable(level, m, state, caster)) continue;
                set(level, m, Blocks.AIR.defaultBlockState(), wafer.center());
                cut++;
                slides.add(new long[]{m.getX(), m.getZ(), now + 3 + random.nextInt(4)});
            }
            for (var it = slides.iterator(); it.hasNext(); ) {
                long[] s = it.next();
                if (s[2] > now) continue;
                if (over(deadline, steps)) return false;
                it.remove();
                Vec3 out = new Vec3(s[0] + 0.5 - wafer.center().x, 0, s[1] + 0.5 - wafer.center().z);
                out = out.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : out.normalize();
                for (int up = 1; up <= 12; up++) {
                    m.set(s[0], y + up, s[1]);
                    BlockState above = level.getBlockState(m);
                    if (!breakable(level, m, above, caster)) break;
                    steps++;
                    // the top slides away whole: each block shoved out and a little down, landing where it falls
                    if (above.getRenderShape() == RenderShape.MODEL) {
                        throwChunk(level, Vec3.atCenterOf(m), out.scale(0.32 + up * 0.02 + random.nextDouble() * 0.08).add(0, 0.05, 0), above,
                                null, random, caster, m.immutable());
                    }
                    set(level, m, Blocks.AIR.defaultBlockState(), wafer.center());
                    cut++;
                }
            }
            return next >= columns.length && slides.isEmpty() || cut >= 9000 && slides.isEmpty();
        }
    }

    static void cleave(ServerLevel level, ImpactShapes.Wafer wafer, double reach, @Nullable ServerPlayer caster, RandomSource random) {
        JOBS.add(new Cleave(level, wafer, reach, caster, random));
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
            set(level, top, Blocks.AIR.defaultBlockState(), into);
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

    /** Chunks Rewind keeps loaded (not ticking) while it puts their blocks back. */
    private static final TicketType<ChunkPos> REWIND_TICKET = TicketType.create("axthers_heros_rewind", Comparator.comparingLong(ChunkPos::toLong), 20 * 40);

    /** A restored block on its way home: the server sets it when it lands, at {@code arrive}. */
    private record Flight(ServerLevel level, BlockPos pos, BlockState state, long arrive) {}

    private static final List<Flight> FLYING = new ArrayList<>();

    /** This tick's flights, per level and chunk, for the players watching each chunk. */
    private static final Map<ServerLevel, Long2ObjectOpenHashMap<List<long[]>>> OUTBOX = new HashMap<>();

    /**
     * Puts one logged spot back, if it still holds what the power left there (nothing built over it since), is no block
     * entity, and {@code caster} may build there. True when the block was restored. With a {@code job}, a block that
     * was torn out (not merely changed) flies home and is set when it lands.
     */
    private static boolean restoreOne(ServerLevel level, Long2ObjectLinkedOpenHashMap<Entry> log, long key, @Nullable ServerPlayer caster,
                                      @Nullable Restore job) {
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
        long from = entry.cause();
        boolean fromLanding = false;
        if (job != null && job.landedFrom.containsKey(key)) {
            from = job.landedFrom.remove(key);
            fromLanding = true;
        }
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        Landing landing = landed == null ? null : landed.remove(key);
        if (landing != null) forgetAt(level, landing.at());
        if (landing != null) {
            // the chunk torn from here came down elsewhere: take it back, or if it is gone (mined), leave the hole
            BlockPos at = BlockPos.of(landing.at());
            if (level.getBlockState(at) != landing.state()) return false;
            Entry there = log.get(landing.at());
            level.setBlock(at, there == null ? Blocks.AIR.defaultBlockState() : there.state(), FLAGS);
            from = landing.at();
            fromLanding = true;
        }
        BlockState state = entry.state();
        if (job == null || !leftOpen || state.isAir() || state.getRenderShape() != RenderShape.MODEL) {
            level.setBlock(pos, state, FLAGS);
            settleBelow(level, pos, state);
            return true;
        }
        // torn out or burnt away: the spot is cleared now, and the block flies home and is set where it lands
        if (!now.isAir()) level.setBlock(pos, Blocks.AIR.defaultBlockState(), FLAGS);
        double dist = from == PowerPayloads.Returns.NOWHERE ? 0 : Math.sqrt(BlockPos.of(from).distSqr(pos));
        int ticks = fromLanding ? 10 + Math.min(14, (int) (dist * 0.5)) + level.random.nextInt(4) : 12 + level.random.nextInt(11);
        long start = level.getGameTime();
        FLYING.add(new Flight(level, pos, state, start + ticks));
        INBOUND.computeIfAbsent(level.dimension(), k -> new it.unimi.dsi.fastutil.longs.LongOpenHashSet()).add(key);
        OUTBOX.computeIfAbsent(level, k -> new Long2ObjectOpenHashMap<>())
                .computeIfAbsent(ChunkPos.asLong(pos), k -> new ArrayList<>())
                .add(new long[]{key, Block.getId(state), from, ticks | (fromLanding ? PowerPayloads.Returns.LANDED : 0), start});
        return true;
    }

    /** Sets every flying block whose time has come, where its spot is still open. */
    private static void land(boolean all) {
        if (FLYING.isEmpty()) return;
        FLYING.removeIf(f -> {
            if (!all && f.level.getGameTime() < f.arrive) return false;
            var inbound = INBOUND.get(f.level.dimension());
            if (inbound != null) inbound.remove(f.pos.asLong());
            BlockState now = f.level.getBlockState(f.pos);
            // somebody built in the hole while it flew: theirs stays
            if ((now.isAir() || now.is(BlockTags.FIRE)) && f.level.getBlockEntity(f.pos) == null) {
                f.level.setBlock(f.pos, f.state, FLAGS);
                settleBelow(f.level, f.pos, f.state);
            }
            return true;
        });
    }

    /** Tells the players watching each chunk which blocks set off home there this tick. */
    private static void sendFlights() {
        if (OUTBOX.isEmpty()) return;
        for (var byLevel : OUTBOX.entrySet()) {
            ServerLevel level = byLevel.getKey();
            for (var chunk : byLevel.getValue().long2ObjectEntrySet()) {
                List<long[]> list = chunk.getValue();
                for (int from = 0; from < list.size(); from += PowerPayloads.Returns.MAX) {
                    int n = Math.min(PowerPayloads.Returns.MAX, list.size() - from);
                    long[] pos = new long[n], src = new long[n];
                    int[] state = new int[n];
                    byte[] ticks = new byte[n];
                    for (int i = 0; i < n; i++) {
                        long[] f = list.get(from + i);
                        pos[i] = f[0];
                        state[i] = (int) f[1];
                        src[i] = f[2];
                        ticks[i] = (byte) f[3];
                    }
                    PacketDistributor.sendToPlayersTrackingChunk(level, new ChunkPos(chunk.getLongKey()),
                            new PowerPayloads.Returns(list.get(from)[4], pos, state, src, ticks));
                }
            }
        }
        OUTBOX.clear();
    }

    /**
     * Rewind's first pass over a torn spot: if a chunk torn from it came down as a block somewhere, that chunk is taken
     * back (its landing spot gets what was there before it fell) and the torn spot can then be restored. If the chunk
     * is gone (mined), the torn spot is dropped from the log and stays empty, so it can never be doubled. Done for every
     * spot before any is restored, so a chunk that fell into another torn spot never blocks that spot's own restore.
     * Returns where the chunk lay (it flies home from there), or {@link PowerPayloads.Returns#NOWHERE}.
     */
    private static long undoLanding(ServerLevel level, Long2ObjectLinkedOpenHashMap<Entry> log, @Nullable Long2ObjectOpenHashMap<Landing> landed,
                                    long source, @Nullable ServerPlayer caster) {
        if (landed == null) return PowerPayloads.Returns.NOWHERE;
        Landing landing = landed.get(source);
        if (landing == null) return PowerPayloads.Returns.NOWHERE;
        BlockPos at = BlockPos.of(landing.at());
        if (level.getBlockState(at) != landing.state()) {
            landed.remove(source);
            forgetAt(level, landing.at());
            log.remove(source);
            return PowerPayloads.Returns.NOWHERE;
        }
        if (level.getBlockEntity(at) != null || (caster != null && !mayPlace(level, at, caster))) return PowerPayloads.Returns.NOWHERE;
        landed.remove(source);
        forgetAt(level, landing.at());
        Entry there = log.remove(landing.at());
        level.setBlock(at, there == null ? Blocks.AIR.defaultBlockState() : there.state(), FLAGS);
        return landing.at();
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
     * Rewind's work: every logged spot near its caster, the last broken first (so a blast runs backward, its far edge
     * home before its middle), at a rate that puts even a city-sized blast back in about three seconds. Spots in chunks
     * nobody has loaded wait while Rewind loads them. Fire still burning while it works may take more, so when a pass is
     * done the log is read again and anything new is put back too.
     */
    static final class Restore extends Job {
        private static final int PASSES = 8, WAIT = 20 * 30, SPAN = 60, LEAST = 240;
        /** The most chunks one Rewind has loading at once, so a reach of 1,024 blocks never floods the server with loads. */
        private static final int LOADING = 48;
        final @Nullable ServerPlayer caster;
        final double radius;
        long[] keys;
        int next, done, landingsNext, passes, waited, perTick, fires;
        /** Torn spots whose landed chunk was taken back, to where it lay. */
        final Long2LongOpenHashMap landedFrom = new Long2LongOpenHashMap();
        /** Spots waiting for their chunk to load, by chunk; and spots whose chunk has loaded. */
        final Long2ObjectOpenHashMap<LongArrayList> waiting = new Long2ObjectOpenHashMap<>();
        final LongArrayList ready = new LongArrayList();
        /** Spots in unloaded chunks waiting their turn to be loaded (beyond {@link #LOADING}). */
        final LongArrayList later = new LongArrayList();

        Restore(ServerLevel level, Vec3 center, double radius, long[] keys, @Nullable ServerPlayer caster) {
            super(level, center, false);
            this.radius = radius;
            this.caster = caster;
            order(keys);
        }

        /**
         * Fire first (it is put out at once), then the spots with a landed chunk (it vanishes as Rewind starts and flies
         * straight home), then the rest newest first.
         */
        private void order(long[] logged) {
            Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
            Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
            LongArrayList fire = new LongArrayList(), first = new LongArrayList(), rest = new LongArrayList();
            for (int i = logged.length - 1; i >= 0; i--) {
                long key = logged[i];
                Entry e = log == null ? null : log.get(key);
                if (e != null && e.left().is(BlockTags.FIRE)) fire.add(key);
                else (landed != null && landed.containsKey(key) ? first : rest).add(key);
            }
            fires = fire.size();
            fire.addAll(first);
            fire.addAll(rest);
            first = fire;
            keys = first.toLongArray();
            next = landingsNext = 0;
            perTick = Math.max(LEAST, keys.length / SPAN + 1);
        }

        /**
         * Whether the spot (and the spot its chunk landed on) is loaded. If not, Rewind loads its chunk and the spot
         * waits; with {@link #LOADING} chunks already loading, it waits its turn without a load.
         */
        private boolean loaded(long key, @Nullable Long2ObjectOpenHashMap<Landing> landed) {
            long own = ChunkPos.asLong(BlockPos.of(key));
            Landing landing = landed == null ? null : landed.get(key);
            long other = landing == null ? own : ChunkPos.asLong(BlockPos.of(landing.at()));
            boolean ownIn = isLoaded(own), otherIn = other == own ? ownIn : isLoaded(other);
            if (ownIn && otherIn) return true;
            if (!waiting.containsKey(own) && waiting.size() >= LOADING) {
                later.add(key);
                return false;
            }
            if (!ownIn) ticket(own);
            if (!otherIn) ticket(other);
            waiting.computeIfAbsent(own, k -> new LongArrayList()).add(key);
            return false;
        }

        private boolean isLoaded(long chunk) {
            return level.hasChunk(ChunkPos.getX(chunk), ChunkPos.getZ(chunk));
        }

        private void ticket(long chunk) {
            ChunkPos cp = new ChunkPos(chunk);
            level.getChunkSource().addRegionTicket(REWIND_TICKET, cp, 0, cp);
        }

        @Override
        boolean step(long deadline) {
            Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
            if (log == null) return true;
            Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
            int steps = 0;
            // the fire goes out at once, however much else there is to put back
            while (next < fires) {
                if (over(deadline, steps)) return false;
                long key = keys[next++];
                steps++;
                if (log.containsKey(key) && loaded(key, landed) && restoreOne(level, log, key, caster, this)) done++;
            }
            // every landed chunk is taken up next, then the rest are restored
            while (landingsNext < keys.length) {
                if (over(deadline, steps)) return false;
                long key = keys[landingsNext++];
                steps++;
                if (landed == null || !landed.containsKey(key)) continue;
                Landing landing = landed.get(key);
                if (!level.hasChunk(BlockPos.getX(key) >> 4, BlockPos.getZ(key) >> 4)
                        || !level.hasChunk(BlockPos.getX(landing.at()) >> 4, BlockPos.getZ(landing.at()) >> 4)) continue;
                long from = undoLanding(level, log, landed, key, caster);
                if (from != PowerPayloads.Returns.NOWHERE) landedFrom.put(key, from);
            }
            int sent = 0;
            while (sent < perTick && (!ready.isEmpty() || next < keys.length)) {
                if (over(deadline, steps)) return false;
                long key = !ready.isEmpty() ? ready.popLong() : keys[next++];
                steps++;
                if (!log.containsKey(key) || !loaded(key, landed)) continue;
                if (restoreOne(level, log, key, caster, this)) {
                    done++;
                    sent++;
                }
            }
            if (sent >= perTick) return false;
            if (!waiting.isEmpty() || !later.isEmpty()) {
                for (var it = waiting.long2ObjectEntrySet().fastIterator(); it.hasNext(); ) {
                    var e = it.next();
                    if (!isLoaded(e.getLongKey())) continue;
                    ready.addAll(e.getValue());
                    it.remove();
                }
                // the next chunks get their turn as the last ones finish
                if (waiting.size() < LOADING && !later.isEmpty()) {
                    ready.addAll(later);
                    later.clear();
                }
                if (!ready.isEmpty()) {
                    waited = 0;
                    return false;
                }
                // chunks that never load (the world is closing, or they are gone) keep their spots logged for later
                if (++waited < WAIT) return false;
                waiting.clear();
                later.clear();
            }
            // every spot it read has left the log, so whatever is logged in reach now is new
            if (passes++ < PASSES) {
                long[] more = loggedNear(log, center, radius);
                if (more.length > 0 && waited < WAIT) {
                    order(more);
                    return false;
                }
            }
            return true;
        }

        /** Blocks put back so far (those still flying home included). */
        int done() {
            return done;
        }

        /** Everything this Rewind has found to put back so far (done plus still waiting). */
        int total() {
            return done + Math.max(0, keys.length - next) + ready.size() + later.size()
                    + waiting.values().stream().mapToInt(LongArrayList::size).sum();
        }

        boolean finished() {
            return next >= keys.length && ready.isEmpty() && waiting.isEmpty() && later.isEmpty();
        }
    }

    /**
     * Starts putting back every logged block within {@code radius}; the work runs on over the next ticks (all of it,
     * however much the powers broke). Returns the job, to read its progress.
     */
    static Restore rewind(ServerLevel level, Vec3 center, double radius, @Nullable ServerPlayer caster) {
        Long2ObjectLinkedOpenHashMap<Entry> log = log(level);
        Restore job = new Restore(level, center, radius, loggedNear(log, center, radius), caster);
        if (!run(job, System.nanoTime() + BUDGET_NS / 4)) JOBS.add(job);
        return job;
    }

    /** Puts back at most {@code budget} logged blocks within {@code radius} now, without flight; returns how many (tests). */
    static int restore(ServerLevel level, Vec3 center, double radius, int budget, @Nullable ServerPlayer caster) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null || log.isEmpty()) return 0;
        int done = 0;
        long[] keys = loggedNear(log, center, radius);
        Long2ObjectOpenHashMap<Landing> landed = LANDED.get(level.dimension());
        for (long key : keys) undoLanding(level, log, landed, key, caster);
        for (long key : keys) {
            if (done >= budget) break;
            if (restoreOne(level, log, key, caster, null)) done++;
        }
        return done;
    }

    /** Blocks flying home now (tests). */
    public static int flying() {
        return FLYING.size();
    }

    /** Blocks flying home near {@code center} in {@code level}. */
    static int flyingIn(ServerLevel level, Vec3 center, double radius) {
        int n = 0;
        double r2 = radius * radius;
        for (Flight f : FLYING) if (f.level == level && f.pos.distToCenterSqr(center) <= r2) n++;
        return n;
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
        if (!run(job, System.nanoTime() + BUDGET_NS / 8)) JOBS.add(job);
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
        link(level, from.asLong(), to.asLong(), state);
    }

    private static void forgetAt(ServerLevel level, long at) {
        Long2LongOpenHashMap rev = LANDED_AT.get(level.dimension());
        if (rev != null) rev.remove(at);
    }

    /** Logged changes still waiting near {@code center} (for tests and the HUD). */
    public static int logged(ServerLevel level, Vec3 center, double radius) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        if (log == null) return 0;
        return loggedNear(log, center, radius).length;
    }

    /** Every logged spot near {@code center} (tests). */
    static long[] loggedKeys(ServerLevel level, Vec3 center, double radius) {
        Long2ObjectLinkedOpenHashMap<Entry> log = LOG.get(level.dimension());
        return log == null ? new long[0] : loggedNear(log, center, radius);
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
        tickJobs();
        land(false);
        sendFlights();
    }

    private static void tickJobs() {
        if (!JOBS.isEmpty()) {
            long start = System.nanoTime();
            long share = Math.max(BUDGET_NS / 8, BUDGET_NS / JOBS.size());
            List<Job> now = new ArrayList<>(JOBS);
            for (Job job : now) {
                long left = start + BUDGET_NS - System.nanoTime();
                if (run(job, System.nanoTime() + Math.min(share, Math.max(left, 0)))) JOBS.remove(job);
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
                    link(level, d.source.asLong(), spot.asLong(), block);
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
        // blocks still flying home are set now, so stopping the world never loses one
        land(true);
        OUTBOX.clear();
        JOBS.clear();
        LANDED.clear();
        LANDED_AT.clear();
        INBOUND.clear();
        for (Debris d : DEBRIS) d.display.discard();
        DEBRIS.clear();
        LOG.clear();
    }
}
