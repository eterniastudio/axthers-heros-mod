package com.axther.heros.core.power;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.FluidTags;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One cast, run tick by tick on the server: the gameplay of every power's timeline. The beats here line up with the
 * client's look ({@code SpellFx}), which reads the same ages. Damage numbers are before the config's damage scale.
 *
 * <p>Each power hits its own shape ({@link ImpactShapes}), and only the powers authored to blast a bowl or send a
 * round shock wave do so: a planar cut, a cone, a level wafer, a ring and an inward pull each stay their own shape, in
 * what they strike and in what they carve.
 */
public final class ServerSpell {
    /** Ticks into each timeline at which the big moments land (the client times its look to the same ticks). */
    public static final int RIFT_SLASH = 40, SUN_COLLAPSE = 110, SUN_RING = SUN_COLLAPSE + 6, DETONATE = 34, SINGULARITY_IMPLODE = 100,
            TEMPEST_RISE = 25, TEMPEST_END = 160, REWIND_FROM = 20, REWIND_TO = 52, STASIS_FROM = 10, STASIS_TO = 130,
            CLEAVE_FROM = 16, CLEAVE_TO = 40, STARFALL_FALL = 100, STARFALL_IMPACT = 125, ZENITH_DESCEND = 110, ZENITH_IMPACT = 170;
    /** The longest Rewind keeps watching its work before it lets go (a city-sized undo finishes well inside this). */
    public static final int REWIND_LONGEST = 20 * 30;
    /** Reaches past the biggest overcharged blast's flattened ring ({@link Blast#MAX_FLATTEN}). */
    public static final double REWIND_RADIUS = 1024;
    /** How far round the caster Rewind also puts out fire no power lit (a power's own fire is logged, so put back). */
    public static final double REWIND_DOUSE = 128;
    public static final double STASIS_RADIUS = 20, CLEAVE_SPEED = 3.0, BLACK_SUN_HEIGHT = 14, STARFALL_HEIGHT = 36;
    public static final float EMBER_SPEED = 1.6f;
    /** How far a spent Ember bolt flies before it bursts in the air. */
    public static final int EMBER_LIFE = 40;

    private final PowerManager manager;
    final int id;
    final Power power;
    final ServerPlayer caster;
    final ServerLevel level;
    final Vec3 origin, target, aim;
    final long start;
    final int seed;
    /** How many times an overcharge blew this cast up (1: a plain cast). */
    final float scale;
    private final RandomSource random;
    private int age;
    private boolean finished;
    private final Set<Entity> struck = new HashSet<>();
    private final Map<Entity, Frozen> frozen = new IdentityHashMap<>();
    private Vec3 ember, base;
    private int restored;
    private PowerTerrain.Restore restoring;
    private boolean rewindDone;

    private static final class Frozen {
        final Vec3 pos;
        Vec3 stored;

        Frozen(Entity e) {
            pos = e.position();
            stored = e.getDeltaMovement();
        }
    }

    /**
     * Everything any Stasis holds, across casts: the entity's own flags from before the first hold, and how many casts
     * hold it. Overlapping casts therefore never record a frozen state as the original, and only the last to let go
     * restores the flags (exactly once), with every cast's stored blows added together.
     */
    private static final class Hold {
        final boolean noAi, noGravity;
        int holders;
        Vec3 stored = Vec3.ZERO;

        Hold(boolean noAi, boolean noGravity) {
            this.noAi = noAi;
            this.noGravity = noGravity;
        }
    }

    private static final Map<Entity, Hold> HOLDS = new IdentityHashMap<>();

    /** The last contact each power's bolt or thrown body made (tests read how it met the world). */
    static final Map<Power, PowerPayloads.Strike> LAST_STRIKE = new java.util.EnumMap<>(Power.class);

    ServerSpell(PowerManager manager, int id, Power power, ServerPlayer caster, Vec3 origin, Vec3 target, Vec3 aim, long start, int seed, float scale) {
        this.manager = manager;
        this.scale = scale;
        this.id = id;
        this.power = power;
        this.caster = caster;
        this.level = caster.serverLevel();
        this.origin = origin;
        this.target = target;
        this.aim = aim;
        this.start = start;
        this.seed = seed;
        this.random = RandomSource.create(seed);
        this.ember = origin.add(aim.scale(0.6));
        this.base = target;
    }

    public Power power() {
        return power;
    }

    public float scale() {
        return scale;
    }

    public int age() {
        return age;
    }

    /** One tick; true when the spell is over. */
    boolean tick() {
        age++;
        if (!caster.isAlive() && power != Power.ZENITH && power != Power.STARFALL) return true;
        switch (power) {
            case EMBER -> ember();
            case FROST -> frost();
            case CRIMSON_RIFT -> rift();
            case BLACK_SUN -> blackSun();
            case DETONATION -> detonation();
            case SINGULARITY -> singularity();
            case TEMPEST -> tempest();
            case REWIND -> {
                rewind();
                return rewindDone || age >= REWIND_LONGEST;
            }
            case STASIS -> stasis();
            case HORIZON_CLEAVE -> cleave();
            case STARFALL -> starfall();
            case ZENITH -> zenith();
            default -> finished = true;
        }
        return finished || age >= power.duration;
    }

    /** Leaves nothing behind: frozen things are released. */
    void end() {
        for (Map.Entry<Entity, Frozen> e : frozen.entrySet()) thaw(e.getKey(), e.getValue());
        frozen.clear();
    }

    private boolean real() {
        return PowerConfig.destructive();
    }

    private List<Entity> around(Vec3 center, double radius, boolean loose) {
        return PowerManager.around(level, caster, center, radius, loose);
    }

    private static Vec3 mid(Entity e) {
        return e.position().add(0, e.getBbHeight() * 0.5, 0);
    }

    /** A blast: damage and a fling away from {@code center} falling off to the edge. */
    private void blast(Vec3 center, double radius, float damage, float floor, double fling, int fireSeconds) {
        damage *= scale;
        fling *= Math.sqrt(scale);
        for (Entity e : around(center, radius, true)) {
            Vec3 to = mid(e).subtract(center);
            double k = 1 - Math.min(1, to.length() / radius);
            PowerManager.hurt(caster, e, (float) (damage * k + floor), true);
            Vec3 dir = to.lengthSqr() < 1e-4 ? new Vec3(0, 1, 0) : to.normalize();
            PowerManager.push(e, dir.scale(fling * k + 0.3).add(0, 0.45 + 0.6 * k, 0));
            if (fireSeconds > 0) e.igniteForSeconds(fireSeconds);
        }
    }

    // ------------------------------------------------------------------ Ember: a bolt that blossoms on what it meets

    /**
     * The bolt flies at {@link #EMBER_SPEED} until it meets a block, water or a body, or runs out and bursts in the air.
     * The burst is the same bounded front as before (an overcharge widens it); the world it meets decides the rest: a
     * floor takes a short fan of scorch ahead of the bolt, a wall takes flames licking up its face, water only hisses.
     * The server sends where and how it met the world, so every client opens its blossom against the real surface.
     */
    private void ember() {
        Vec3 from = ember;
        Vec3 to = from.add(aim.scale(EMBER_SPEED));
        BlockHitResult block = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, caster));
        Vec3 end = block.getType() == HitResult.Type.MISS ? to : block.getLocation();
        Entity hit = null;
        double best = Double.MAX_VALUE;
        for (Entity e : level.getEntities(caster, new AABB(from, end).inflate(0.8), e -> PowerManager.affectable(caster, e) && e instanceof LivingEntity)) {
            var clip = e.getBoundingBox().inflate(0.5).clip(from, end);
            if (clip.isPresent() && clip.get().distanceToSqr(from) < best) {
                best = clip.get().distanceToSqr(from);
                hit = e;
                end = clip.get();
            }
        }
        ember = end;
        boolean blocked = hit == null && block.getType() != HitResult.Type.MISS;
        if (hit == null && !blocked && age < EMBER_LIFE) return;
        Vec3 normal = aim.scale(-1);
        byte kind = PowerPayloads.Strike.AIR;
        int material = -1;
        if (hit != null) {
            kind = PowerPayloads.Strike.BODY;
        } else if (blocked) {
            BlockPos at = block.getBlockPos();
            Direction face = block.getDirection();
            normal = Vec3.atLowerCornerOf(face.getNormal());
            material = Block.getId(level.getBlockState(at));
            if (level.getFluidState(at).is(FluidTags.WATER)) kind = PowerPayloads.Strike.WATER;
            else kind = face == Direction.UP ? PowerPayloads.Strike.FLOOR : face == Direction.DOWN ? PowerPayloads.Strike.CEILING : PowerPayloads.Strike.WALL;
        }
        double burst = 4.5 * Math.sqrt(scale);
        for (Entity e : around(end, burst, false)) {
            double k = 1 - Math.min(1, mid(e).distanceTo(end) / burst);
            PowerManager.hurt(caster, e, (float) (5 + 7 * k), false);
            if (kind != PowerPayloads.Strike.WATER) e.igniteForSeconds(6);
            PowerManager.push(e, mid(e).subtract(end).normalize().scale(0.8 * k).add(0, 0.35, 0));
        }
        if (real() && (kind == PowerPayloads.Strike.FLOOR || kind == PowerPayloads.Strike.WALL)) {
            PowerTerrain.emberScorch(level, end, normal, aim, kind == PowerPayloads.Strike.WALL, scale, caster, random);
        }
        PowerPayloads.Strike strike = new PowerPayloads.Strike(id, Power.EMBER, end, normal, aim, kind, material, scale);
        LAST_STRIKE.put(Power.EMBER, strike);
        manager.broadcast(level, end, strike);
        finished = true;
    }

    // ------------------------------------------------------------------ Frost: ice grows, it does not detonate

    /**
     * One breath: everything inside the real cone is chilled, slowed and put out; legal water in it freezes and fire in
     * it goes out (never snow or any new decorative block). Who was caught is sent, so only they show the frost.
     */
    private void frost() {
        if (age != 1) return;
        ImpactShapes.Cone cone = ImpactShapes.Cone.frost(origin, aim, power.range);
        if (real()) PowerTerrain.freeze(level, cone, caster);
        List<Integer> caught = new ArrayList<>();
        for (Entity e : around(origin, power.range, true)) {
            if (!cone.inside(mid(e))) continue;
            PowerManager.hurt(caster, e, 5, false);
            e.clearFire();
            e.setTicksFrozen(Math.max(e.getTicksFrozen(), 320));
            if (e instanceof LivingEntity l) l.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, 3), caster);
            PowerManager.push(e, e.getDeltaMovement().scale(0.2).add(aim.scale(0.3)));
            caught.add(e.getId());
        }
        if (!caught.isEmpty()) {
            manager.broadcast(level, origin, new PowerPayloads.Marked(id, PowerPayloads.Marked.FROSTED, caught.stream().mapToInt(Integer::intValue).toArray()));
        }
    }

    // ------------------------------------------------------------------ Crimson Rift: one oblique plane

    private ImpactShapes.Seam seamShape;

    /** The Rift's cut for this cast (the client works out the same one). */
    public ImpactShapes.Seam seam() {
        if (seamShape == null) seamShape = ImpactShapes.Seam.rift(target, aim, seed, scale);
        return seamShape;
    }

    /**
     * Crimson Rift: the binding slows what stands near the mark, then one oblique plane is cut through the world. Only
     * what the plane passes through is struck (thrown off the face it stood on) and only the plane is carved: a long
     * narrow fault, not a bowl. Eight ticks later the seam shuts, striking once more what is still in it.
     */
    private void rift() {
        ImpactShapes.Seam s = seam();
        if (age < RIFT_SLASH) {
            if (age % 10 == 0) {
                for (Entity e : around(target, 16, false)) {
                    if (e instanceof LivingEntity l) l.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 14, 2), caster);
                }
            }
        } else if (age == RIFT_SLASH) {
            float k0 = (float) Math.sqrt(scale);
            for (Entity e : around(target, s.reach() + 2, true)) {
                if (!s.hits(e.getBoundingBox(), 0.3)) continue;
                double k = 1 - Math.min(1, Math.abs(s.alongOf(mid(e))) / s.halfLength());
                PowerManager.hurt(caster, e, (float) ((9 + 9 * k) * k0), false);
                double face = s.side(mid(e)) >= 0 ? 1 : -1;
                PowerManager.push(e, s.normal().scale(face * (0.7 + 0.4 * k)).add(0, 0.45 + 0.3 * k, 0));
            }
            if (real()) PowerTerrain.seam(level, s, caster, random);
        } else if (age == RIFT_SLASH + 8) {
            for (Entity e : around(target, s.reach() + 2, false)) {
                if (s.hits(e.getBoundingBox(), 0)) PowerManager.hurt(caster, e, 6, false);
            }
        }
    }

    // ------------------------------------------------------------------ Black Sun: an eclipse with a vertical pull

    /** Black Sun's ground ring for this cast (the client works out the same one). */
    public ImpactShapes.Annulus annulus() {
        return ImpactShapes.Annulus.blackSun(target, scale);
    }

    /**
     * Black Sun: a high anchor draws everything up toward it, then collapses. At the collapse the heart of it strikes
     * near the orb and a narrow front sweeps outward along the ground (the shock wave, no bowl, no fire); six ticks later
     * the corona's rim lands as a dark ring, striking what stands in the ring and scarring it shallowly. The middle is
     * left comparatively quiet.
     */
    private void blackSun() {
        Vec3 orb = target.add(0, BLACK_SUN_HEIGHT, 0);
        if (age >= 30 && age < SUN_COLLAPSE) {
            for (Entity e : around(orb, 24, true)) {
                Vec3 to = orb.subtract(mid(e));
                double d = to.length();
                if (d < 0.5) continue;
                Vec3 v = e.getDeltaMovement().scale(0.75).add(to.normalize().scale(0.16 + 0.12 * (1 - d / 24)));
                if (v.length() > 1.2) v = v.normalize().scale(1.2);
                PowerManager.push(e, v);
                e.resetFallDistance();
                if (age % 10 == 0) PowerManager.hurt(caster, e, 1.5f, false);
            }
            if (real() && age % 2 == 0 && age < 104) PowerTerrain.tearUp(level, target, 22, 4, orb, caster, random);
        } else if (age == SUN_COLLAPSE) {
            for (Entity e : around(orb, 24, true)) {
                Vec3 to = mid(e).subtract(orb);
                double d = to.length();
                if (d < 10) PowerManager.hurt(caster, e, 22, false);
                PowerManager.push(e, (d < 1e-3 ? new Vec3(0, -1, 0) : to.normalize()).scale(1.6));
            }
            PowerTerrain.shockwave(level, target, Blast.BLACK_SUN.scaled(scale), caster, random, real());
            manager.front(level, id, power, target, Blast.BLACK_SUN.scaled(scale));
        } else if (age == SUN_RING) {
            ImpactShapes.Annulus ring = annulus();
            float k = (float) Math.sqrt(scale);
            for (Entity e : around(target, ring.outer() + 2, false)) {
                if (!ring.inside(e.position()) || Math.abs(e.getY() - target.y) > 4) continue;
                PowerManager.hurt(caster, e, 8 * k, false);
                PowerManager.push(e, e.getDeltaMovement().scale(0.3).add(0, -0.6, 0));
            }
            if (real()) PowerTerrain.ringScar(level, ring, caster, random);
        }
    }

    // ------------------------------------------------------------------ Detonation: the mushroom, earned

    private void detonation() {
        if (age == DETONATE) {
            // the bowl and the outward pressure; cracks belong to the meteor, not the bomb
            Blast spec = Blast.DETONATION.scaled(scale);
            blast(target.add(0, 1, 0), spec.crater, 26, 4, 2.4, 6);
            if (real()) PowerTerrain.crater(level, target, spec.crater, spec.thrown, spec.launch, caster, random, null);
            PowerTerrain.shockwave(level, target, spec, caster, random, real());
            manager.front(level, id, power, target, spec);
        } else if (age > DETONATE && age < 60) {
            for (Entity e : around(target, 5, false)) e.igniteForSeconds(4);
        }
    }

    // ------------------------------------------------------------------ Singularity: the disappearance

    /**
     * Singularity: a compact eye near the aim pulls everything loose (mobs, items, arrows) in along tightening orbits;
     * at its tightest it strikes what is at its heart and lets go in a short local snapback. The ground is fluted in
     * toward a pinched middle. No bowl, no outward wave, no fire.
     */
    private void singularity() {
        if (age >= 15 && age < SINGULARITY_IMPLODE) {
            for (Entity e : around(target, 18, true)) {
                Vec3 to = target.subtract(mid(e));
                double d = to.length();
                if (d > 0.3) {
                    // inward, and round: things slide sideways into orbit as they fall in
                    Vec3 in = to.normalize();
                    Vec3 round = in.cross(new Vec3(0, 1, 0));
                    round = round.lengthSqr() < 1e-4 ? Vec3.ZERO : round.normalize();
                    // motion carrying it back out is damped hard, so orbits tighten instead of swinging through
                    Vec3 old = e.getDeltaMovement();
                    double outward = -old.dot(in);
                    if (outward > 0) old = old.add(in.scale(outward * 0.6));
                    Vec3 v = old.scale(0.8).add(in.scale(0.22 * (1 - d / 18) + 0.05)).add(round.scale(0.06 * (1 - d / 18)));
                    if (v.length() > 1.4) v = v.normalize().scale(1.4);
                    PowerManager.push(e, v);
                }
                e.resetFallDistance();
                if (d < 2.5 && age % 5 == 0) PowerManager.hurt(caster, e, 2.5f, false);
            }
            if (real() && age % 2 == 0) PowerTerrain.tearUp(level, target, 18, 3, target, caster, random);
        } else if (age == SINGULARITY_IMPLODE) {
            float k = (float) Math.sqrt(scale);
            for (Entity e : around(target, 18, true)) {
                Vec3 to = mid(e).subtract(target);
                if (to.length() < 6) PowerManager.hurt(caster, e, 14 * k, false);
                // the snapback: local, a short shove out from the point
                double f = Math.max(0, 1 - to.length() / 18);
                PowerManager.push(e, (to.lengthSqr() < 1e-3 ? new Vec3(0, 1, 0) : to.normalize()).scale(0.6 + 1.2 * f).add(0, 0.3, 0));
            }
            BlockPos ground = PowerTerrain.surface(level, BlockPos.containing(target), 10);
            if (real()) PowerTerrain.flutes(level, ground == null ? target : Vec3.atCenterOf(ground).add(0, 0.5, 0), (float) Math.min(14, 9 * k), seed, caster, random);
        }
    }

    // ------------------------------------------------------------------ Tempest

    private void tempest() {
        if (age > TEMPEST_RISE && age < TEMPEST_END) {
            // the funnel wanders toward where the caster looks
            Vec3 want = PowerManager.groundAim(caster, 44);
            Vec3 step = new Vec3(want.x - base.x, 0, want.z - base.z);
            if (step.length() > 0.12) step = step.normalize().scale(0.12);
            Vec3 moved = base.add(step);
            BlockPos top = PowerTerrain.surface(level, BlockPos.containing(moved.x, moved.y + 3, moved.z), 8);
            base = top == null ? moved : new Vec3(moved.x, top.getY() + 1, moved.z);
            if (age % 5 == 0) manager.broadcast(level, base, new PowerPayloads.Beat(id, PowerPayloads.Beat.MOVE, base, 0));
            if (real() && age % 2 == 0) whirlUp(base, 9, 6);
            for (Entity e : level.getEntities(caster, new AABB(base, base).inflate(12, 0, 12).expandTowards(0, 30, 0).expandTowards(0, -1, 0),
                    e -> PowerManager.affectable(caster, e))) {
                Vec3 rel = e.position().subtract(base);
                double h = Math.sqrt(rel.x * rel.x + rel.z * rel.z);
                if (h > 11) continue;
                Vec3 tangent = new Vec3(-rel.z, 0, rel.x).normalize();
                Vec3 inward = h > 0.2 ? new Vec3(-rel.x, 0, -rel.z).normalize() : Vec3.ZERO;
                double lift = rel.y < 14 ? 0.32 : 0.04;
                PowerManager.push(e, tangent.scale(0.55).add(inward.scale(0.14)).add(0, lift, 0));
                if (age % 10 == 0) PowerManager.hurt(caster, e, 1, false);
            }
        } else if (age == TEMPEST_END) {
            // the funnel unthreads: what it held leaves on the way it was already going, a little outward
            for (Entity e : level.getEntities(caster, new AABB(base, base).inflate(9, 0, 9).expandTowards(0, 24, 0),
                    e -> PowerManager.affectable(caster, e))) {
                Vec3 out = new Vec3(e.getX() - base.x, 0, e.getZ() - base.z);
                out = out.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : out.normalize();
                PowerManager.push(e, e.getDeltaMovement().scale(0.8).add(out.scale(0.6)).add(0, 0.25, 0));
            }
        }
    }

    /** The funnel rips up surface blocks and slings them round and out; they come down where they fall. */
    private void whirlUp(Vec3 at, float radius, int count) {
        for (int i = 0; i < count; i++) {
            double a = random.nextDouble() * Math.PI * 2, d = Math.sqrt(random.nextDouble()) * radius;
            BlockPos top = PowerTerrain.surface(level, BlockPos.containing(at.x + Math.cos(a) * d, at.y + 3, at.z + Math.sin(a) * d), 8);
            if (top == null) continue;
            var state = level.getBlockState(top);
            if (state.getDestroySpeed(level, top) > 3.5f || !PowerTerrain.breakable(level, top, state, caster)) continue;
            PowerTerrain.set(level, top, Blocks.AIR.defaultBlockState(), at);
            Vec3 tangent = new Vec3(-Math.sin(a), 0, Math.cos(a));
            Vec3 v = tangent.scale(0.9 + random.nextDouble() * 0.6).add(Math.cos(a) * 0.3, 1.1 + random.nextDouble() * 0.8, Math.sin(a) * 0.3);
            PowerTerrain.throwChunk(level, Vec3.atCenterOf(top), v, state, null, random, caster, top);
        }
    }

    /** Where the funnel stands now (tests). */
    public Vec3 tempestBase() {
        return base;
    }

    // ------------------------------------------------------------------ Rewind: causality

    /**
     * Rewind heals and douses the caster first; then every logged spot in reach goes back, the last broken first, and
     * the clients are told the real progress as it happens (done, total, still flying) and the moment the last block
     * lands. With nothing to undo it says so (the heal and the douse still happen).
     */
    private void rewind() {
        if (age == REWIND_FROM) {
            caster.heal(8);
            caster.clearFire();
            for (Entity e : level.getEntities(caster, caster.getBoundingBox().inflate(16), e -> e instanceof LivingEntity)) e.clearFire();
            // nothing still flying may land after the world is put back; then fires (spread ones too) go out and every
            // logged block in reach is put back, a share each tick until all of it is done
            PowerTerrain.recall(level, caster.position(), REWIND_RADIUS + 16);
            PowerTerrain.extinguish(level, caster.position(), REWIND_DOUSE, caster);
            restoring = PowerTerrain.rewind(level, caster.position(), REWIND_RADIUS, caster);
            if (restoring.total() == 0) {
                caster.displayClientMessage(Component.translatable("axthers_heros.power.rewind.nothing"), true);
                manager.broadcast(level, caster.position(), new PowerPayloads.Beat(id, PowerPayloads.Beat.EMPTY, caster.position(), 0));
            }
        }
        if (restoring != null) {
            restored = restoring.done();
            boolean over = restoring.finished() && PowerTerrain.flyingIn(level, caster.position(), REWIND_RADIUS) == 0;
            if (age % 4 == 0 && !over) {
                manager.broadcast(level, caster.position(), new PowerPayloads.Beat(id, PowerPayloads.Beat.PROGRESS,
                        new Vec3(restored, restoring.total(), PowerTerrain.flyingIn(level, caster.position(), REWIND_RADIUS)), 0));
            }
            if (over && age >= REWIND_TO && !rewindDone) {
                rewindDone = true;
                manager.broadcast(level, caster.position(), new PowerPayloads.Beat(id, PowerPayloads.Beat.DONE, caster.position(), restored));
            }
        }
        if (age == REWIND_TO) manager.broadcast(level, caster.position(), new PowerPayloads.Beat(id, PowerPayloads.Beat.RESTORED, caster.position(), restored));
    }

    /** Blocks put back by this Rewind so far (tests). */
    public int restored() {
        return restored;
    }

    // ------------------------------------------------------------------ Stasis

    private void stasis() {
        if (age >= STASIS_FROM && age < STASIS_TO) {
            List<Integer> fresh = new ArrayList<>();
            for (Entity e : level.getEntities(caster, new AABB(target, target).inflate(STASIS_RADIUS), e -> PowerManager.affectable(caster, e)
                    && mid(e).distanceTo(target) <= STASIS_RADIUS)) {
                if (frozen.containsKey(e)) continue;
                frozen.put(e, new Frozen(e));
                hold(e);
                fresh.add(e.getId());
            }
            if (!fresh.isEmpty()) {
                manager.broadcast(level, target, new PowerPayloads.Marked(id, PowerPayloads.Marked.FROZEN, fresh.stream().mapToInt(Integer::intValue).toArray()));
            }
            frozen.entrySet().removeIf(entry -> {
                Entity e = entry.getKey();
                Frozen f = entry.getValue();
                if (!e.isAlive()) {
                    thaw(e, f);
                    return true;
                }
                // blows landed while frozen are stored, and all land at once when time resumes
                Vec3 v = e.getDeltaMovement();
                if (v.lengthSqr() > 0.0025 && !(e instanceof Projectile)) f.stored = f.stored.add(v);
                e.setDeltaMovement(Vec3.ZERO);
                if (e instanceof Player p) {
                    p.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 4, 9, false, false), caster);
                    p.hurtMarked = true;
                } else {
                    e.setPos(f.pos);
                }
                return false;
            });
        } else if (age == STASIS_TO) {
            end();
        }
    }

    static final String STASIS_NO_AI = "axthers_heros_stasis_no_ai", STASIS_NO_GRAVITY = "axthers_heros_stasis_no_gravity";

    /** A Stasis takes hold of {@code e}: the first hold records its own flags (saved with it) and freezes it. */
    private static void hold(Entity e) {
        Hold h = HOLDS.get(e);
        if (h == null) {
            var data = e.getPersistentData();
            // a tag left by a hold that never ended (a chunk unloaded mid-spell) still knows the true originals
            boolean noAi = data.contains(STASIS_NO_AI) ? data.getBoolean(STASIS_NO_AI) : e instanceof Mob m && m.isNoAi();
            boolean noGravity = data.contains(STASIS_NO_GRAVITY) ? data.getBoolean(STASIS_NO_GRAVITY) : e.isNoGravity();
            h = new Hold(noAi, noGravity);
            HOLDS.put(e, h);
            data.putBoolean(STASIS_NO_AI, noAi);
            data.putBoolean(STASIS_NO_GRAVITY, noGravity);
            if (e instanceof Mob m) m.setNoAi(true);
            e.setNoGravity(true);
        }
        h.holders++;
    }

    /** One cast lets go of {@code e}; the last to let go restores its flags and lands every stored blow at once. */
    private static void thaw(Entity e, Frozen f) {
        Hold h = HOLDS.get(e);
        if (h == null) return;
        h.stored = h.stored.add(f.stored);
        if (--h.holders > 0) return;
        HOLDS.remove(e);
        if (e instanceof Mob m) m.setNoAi(h.noAi);
        e.setNoGravity(h.noGravity);
        e.getPersistentData().remove(STASIS_NO_AI);
        e.getPersistentData().remove(STASIS_NO_GRAVITY);
        Vec3 v = h.stored;
        if (v.length() > 3) v = v.normalize().scale(3);
        PowerManager.push(e, v);
    }

    /** Whether some Stasis holds {@code e} now. */
    static boolean held(Entity e) {
        return HOLDS.containsKey(e);
    }

    /** Every hold is dropped (the server stops; entities are saved with their tags and thawed when loaded). */
    static void forgetHolds() {
        HOLDS.clear();
    }

    /** An entity loaded still marked by a Stasis that never ended for it (its chunk unloaded mid-spell): thaw it. */
    static void thawStale(Entity e) {
        var data = e.getPersistentData();
        if (!data.contains(STASIS_NO_AI) && !data.contains(STASIS_NO_GRAVITY)) return;
        if (HOLDS.containsKey(e)) return;
        if (e instanceof Mob m) m.setNoAi(data.getBoolean(STASIS_NO_AI));
        e.setNoGravity(data.getBoolean(STASIS_NO_GRAVITY));
        data.remove(STASIS_NO_AI);
        data.remove(STASIS_NO_GRAVITY);
    }

    /** Whether this Stasis holds {@code e}. */
    boolean holds(Entity e) {
        return frozen.containsKey(e);
    }

    /** Things this Stasis holds right now (tests). */
    public int frozenCount() {
        return frozen.size();
    }

    // ------------------------------------------------------------------ Horizon Cleave: one level line

    /**
     * Horizon Cleave: a level wafer at chest height runs out at {@link #CLEAVE_SPEED}. It strikes once whatever spans its
     * height as the front passes; what stands on the cut slides off a few ticks after the front reaches it. The terrain
     * work is a shared-budget job ({@link PowerTerrain#cleave}).
     */
    private void cleave() {
        if (age < CLEAVE_FROM || age > CLEAVE_TO) return;
        ImpactShapes.Wafer w = ImpactShapes.Wafer.cleave(target);
        double r0 = (age - 1 - CLEAVE_FROM) * CLEAVE_SPEED, r1 = (age - CLEAVE_FROM) * CLEAVE_SPEED;
        for (Entity e : level.getEntities(caster, new AABB(target, target).inflate(r1 + 1, 3, r1 + 1), e -> PowerManager.affectable(caster, e))) {
            double h = w.radiusOf(e.position());
            if (h < r0 - 1 || h > r1 + 1 || !w.spans(e.getBoundingBox()) || !struck.add(e)) continue;
            PowerManager.hurt(caster, e, 22, false);
            Vec3 out = new Vec3(e.getX() - target.x, 0, e.getZ() - target.z);
            PowerManager.push(e, (out.lengthSqr() < 1e-3 ? aim : out.normalize()).scale(0.9).add(0, 0.3, 0));
        }
        if (age == CLEAVE_FROM && real()) PowerTerrain.cleave(level, w, (CLEAVE_TO - CLEAVE_FROM) * CLEAVE_SPEED, caster, random);
    }

    // ------------------------------------------------------------------ Starfall: the mass matters

    /**
     * Starfall: the casting ground is gathered into a boulder overhead and dropped. It strikes as before; the ground
     * gives way in a compressed pit and throws up a jagged crown of ejecta (seeded lobes, heavy chunks peaking at
     * different times), and the ground buckles in short cracks. No mushroom, no molten floor, no fire.
     */
    private void starfall() {
        Vec3 sky = target.add(0, STARFALL_HEIGHT, 0);
        if (real() && age >= 20 && age < 70 && age % 2 == 0) PowerTerrain.tearUp(level, target, 20, 3, sky, caster, random);
        if (age == STARFALL_IMPACT) {
            Blast spec = Blast.STARFALL.scaled(scale);
            blast(target.add(0, 1, 0), spec.crater, 34, 6, 2.8, 0);
            if (real()) {
                PowerTerrain.crater(level, target, spec.crater, spec.thrown, spec.launch, caster, random, null, seed, false);
                float longer = (float) Math.pow(scale, 0.7);
                PowerTerrain.fissures(level, target, Math.round(7 * (float) Math.sqrt(scale)), spec.crater * 0.7f, spec.crater * 1.9f * longer,
                        Math.round(4 * longer), caster, random);
            }
            PowerTerrain.shockwave(level, target, spec, caster, random, real());
            manager.front(level, id, power, target, spec);
        }
    }

    // ------------------------------------------------------------------ Zenith: breadth

    /** Where Zenith's sun is at {@code age} (shared with the client's look). */
    public static Vec3 zenithSun(Vec3 origin, Vec3 target, float age) {
        if (age <= ZENITH_DESCEND) return origin;
        float t = Mth.clamp((age - ZENITH_DESCEND) / (ZENITH_IMPACT - ZENITH_DESCEND), 0f, 1f);
        float ease = t * t;
        return origin.lerp(target.add(0, zenithRadius(age) * 0.5, 0), ease);
    }

    public static float zenithRadius(float age) {
        return 1f + 11f * Mth.clamp(age / ZENITH_DESCEND, 0f, 1f);
    }

    /**
     * Zenith: a sun grows over the caster, falls, and spreads on contact. Its strike is as before; the ground takes
     * concentric heat terraces with a molten interior, and the widest wave of any power rolls out with fire behind it.
     * No cracks (the meteor owns those) and no column.
     */
    private void zenith() {
        Vec3 sun = zenithSun(origin, target, age);
        float radius = zenithRadius(age);
        if (age >= 40 && age < ZENITH_IMPACT) {
            for (Entity e : around(sun, radius + 6, false)) {
                e.igniteForSeconds(4);
                if (age % 10 == 0) PowerManager.hurt(caster, e, 1, false);
            }
        } else if (age == ZENITH_IMPACT) {
            Blast spec = Blast.ZENITH.scaled(scale);
            blast(target.add(0, 1, 0), spec.crater, 44, 6, 3.4, 10);
            if (real()) PowerTerrain.crater(level, target, spec.crater, spec.thrown, spec.launch, caster, random,
                    Blocks.MAGMA_BLOCK.defaultBlockState(), 0, true);
            PowerTerrain.shockwave(level, target, spec, caster, random, real());
            manager.front(level, id, power, target, spec);
        }
    }
}
