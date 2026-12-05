package com.axther.heros.core.power;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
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
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One cast, run tick by tick on the server: the gameplay of every power's timeline. The beats here line up with the
 * client's look ({@code SpellFx}), which reads the same ages. Damage numbers are before the config's damage scale.
 */
public final class ServerSpell {
    /** Ticks into each timeline at which the big moments land (the client times its look to the same ticks). */
    public static final int RIFT_SLASH = 40, SUN_COLLAPSE = 110, DETONATE = 34, SINGULARITY_IMPLODE = 100,
            TEMPEST_RISE = 25, TEMPEST_END = 160, REWIND_FROM = 20, REWIND_TO = 52, STASIS_FROM = 10, STASIS_TO = 130,
            CLEAVE_FROM = 16, CLEAVE_TO = 40, STARFALL_FALL = 100, STARFALL_IMPACT = 125, ZENITH_DESCEND = 110, ZENITH_IMPACT = 170;
    /** Reaches past the biggest overcharged blast's flattened ring ({@link Blast#MAX_FLATTEN}). */
    public static final double REWIND_RADIUS = 1024;
    /** How far round the caster Rewind also puts out fire no power lit (a power's own fire is logged, so put back). */
    public static final double REWIND_DOUSE = 128;
    public static final double STASIS_RADIUS = 20, CLEAVE_SPEED = 3.0, BLACK_SUN_HEIGHT = 14, STARFALL_HEIGHT = 36;
    public static final float EMBER_SPEED = 1.6f;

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
    private int cutBlocks, restored;
    private PowerTerrain.Restore restoring;

    private static final class Frozen {
        final Vec3 pos;
        Vec3 stored;
        final boolean noAi, noGravity;

        Frozen(Entity e) {
            pos = e.position();
            stored = e.getDeltaMovement();
            noAi = e instanceof Mob m && m.isNoAi();
            noGravity = e.isNoGravity();
        }
    }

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
            case REWIND -> rewind();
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

    /**
     * A big hit at {@code at}: the crater (with a molten floor and lip for the hottest), its fissures, and the shock
     * wave that runs out from it, which throws and hurts everything it passes and (with destruction on) flattens trees
     * and buildings and burns the ground.
     */
    private void detonate(Vec3 at, Blast base, int cracks, float crackLength, int crackDepth) {
        Blast spec = base.scaled(scale);
        float longer = (float) Math.pow(scale, 0.7);
        cracks = Math.round(cracks * (float) Math.sqrt(scale));
        crackLength *= longer;
        crackDepth = Math.round(crackDepth * longer);
        if (real()) {
            PowerTerrain.crater(level, at, spec.crater, spec.thrown, spec.launch, caster, random,
                    spec.molten ? Blocks.MAGMA_BLOCK.defaultBlockState() : null);
            if (cracks > 0) PowerTerrain.fissures(level, at, cracks, spec.crater * 0.6f, crackLength, crackDepth, caster, random);
        }
        PowerTerrain.shockwave(level, at, spec, caster, random, real());
    }

    // ------------------------------------------------------------------ the powers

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
        if (hit == null && block.getType() == HitResult.Type.MISS && age < 40) return;
        double burst = 4.5 * Math.sqrt(scale);
        for (Entity e : around(end, burst, false)) {
            double k = 1 - Math.min(1, mid(e).distanceTo(end) / burst);
            PowerManager.hurt(caster, e, (float) (5 + 7 * k), false);
            e.igniteForSeconds(6);
            PowerManager.push(e, mid(e).subtract(end).normalize().scale(0.8 * k).add(0, 0.35, 0));
        }
        detonate(end, Blast.EMBER, 0, 0, 0);
        manager.broadcast(level, end, new com.axther.heros.core.power.PowerPayloads.Beat(id, PowerPayloads.Beat.IMPACT, end, 1));
        finished = true;
    }

    private void frost() {
        if (age != 1) return;
        if (real()) PowerTerrain.freeze(level, origin, aim, power.range, caster);
        for (Entity e : around(origin, power.range, true)) {
            Vec3 to = mid(e).subtract(origin);
            if (to.normalize().dot(aim) < Math.cos(Math.toRadians(38))) continue;
            PowerManager.hurt(caster, e, 5, false);
            e.clearFire();
            e.setTicksFrozen(Math.max(e.getTicksFrozen(), 320));
            if (e instanceof LivingEntity l) l.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 120, 3), caster);
            PowerManager.push(e, e.getDeltaMovement().scale(0.2).add(aim.scale(0.3)));
        }
    }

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
            detonate(target, Blast.BLACK_SUN, 8, 38, 4);
        }
    }

    private void detonation() {
        if (age == DETONATE) {
            // the bowl and the outward pressure; cracks belong to the meteor, not the bomb
            blast(target.add(0, 1, 0), Blast.DETONATION.scaled(scale).crater, 26, 4, 2.4, 6);
            detonate(target, Blast.DETONATION, 0, 0, 0);
        } else if (age > DETONATE && age < 60) {
            for (Entity e : around(target, 5, false)) e.igniteForSeconds(4);
        }
    }

    private void singularity() {
        if (age >= 15 && age < SINGULARITY_IMPLODE) {
            for (Entity e : around(target, 18, true)) {
                Vec3 to = target.subtract(mid(e));
                double d = to.length();
                if (d > 0.3) {
                    Vec3 v = e.getDeltaMovement().scale(0.8).add(to.normalize().scale(0.22 * (1 - d / 18) + 0.05));
                    if (v.length() > 1.4) v = v.normalize().scale(1.4);
                    PowerManager.push(e, v);
                }
                e.resetFallDistance();
                if (d < 2.5 && age % 5 == 0) PowerManager.hurt(caster, e, 2.5f, false);
            }
            if (real() && age % 2 == 0) PowerTerrain.tearUp(level, target, 18, 3, target, caster, random);
        } else if (age == SINGULARITY_IMPLODE) {
            for (Entity e : around(target, 18, true)) {
                Vec3 to = mid(e).subtract(target);
                if (to.length() < 6) PowerManager.hurt(caster, e, 14, false);
                PowerManager.push(e, (to.lengthSqr() < 1e-3 ? new Vec3(0, 1, 0) : to.normalize()).scale(1.8).add(0, 0.4, 0));
            }
            BlockPos ground = PowerTerrain.surface(level, BlockPos.containing(target), 10);
            detonate(ground == null ? target : Vec3.atCenterOf(ground), Blast.SINGULARITY, 6, 28, 3);
        }
    }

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
            for (Entity e : level.getEntities(caster, new AABB(base, base).inflate(9, 0, 9).expandTowards(0, 24, 0),
                    e -> PowerManager.affectable(caster, e))) {
                Vec3 out = new Vec3(e.getX() - base.x, 0, e.getZ() - base.z);
                PowerManager.push(e, (out.lengthSqr() < 1e-3 ? new Vec3(1, 0, 0) : out.normalize()).scale(1.3).add(0, 0.6, 0));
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

    private void rewind() {
        if (age == REWIND_FROM) {
            caster.heal(8);
            caster.clearFire();
            for (Entity e : level.getEntities(caster, caster.getBoundingBox().inflate(16), e -> e instanceof LivingEntity)) e.clearFire();
        }
        // nothing still flying may land after the world is put back; then fires (spread ones too) go out and every
        // logged block in reach is put back, a share each tick until all of it is done
        if (age == REWIND_FROM) {
            PowerTerrain.recall(level, caster.position(), REWIND_RADIUS + 16);
            PowerTerrain.extinguish(level, caster.position(), REWIND_DOUSE, caster);
            restoring = PowerTerrain.rewind(level, caster.position(), REWIND_RADIUS, caster);
        }
        if (restoring != null) restored = restoring.done();
        if (age == REWIND_TO) manager.broadcast(level, caster.position(), new PowerPayloads.Beat(id, PowerPayloads.Beat.RESTORED, caster.position(), restored));
    }

    /** Blocks put back by this Rewind so far (tests). */
    public int restored() {
        return restored;
    }

    private void stasis() {
        if (age >= STASIS_FROM && age < STASIS_TO) {
            for (Entity e : level.getEntities(caster, new AABB(target, target).inflate(STASIS_RADIUS), e -> PowerManager.affectable(caster, e)
                    && mid(e).distanceTo(target) <= STASIS_RADIUS)) {
                frozen.computeIfAbsent(e, k -> {
                    Frozen f = new Frozen(k);
                    // the flags we change are saved with the entity: remember the originals with it, so a chunk that
                    // unloads mid-spell thaws its entities when it loads again
                    k.getPersistentData().putBoolean(STASIS_NO_AI, f.noAi);
                    k.getPersistentData().putBoolean(STASIS_NO_GRAVITY, f.noGravity);
                    if (k instanceof Mob m) m.setNoAi(true);
                    k.setNoGravity(true);
                    return f;
                });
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

    private static void thaw(Entity e, Frozen f) {
        if (e instanceof Mob m) m.setNoAi(f.noAi);
        e.setNoGravity(f.noGravity);
        e.getPersistentData().remove(STASIS_NO_AI);
        e.getPersistentData().remove(STASIS_NO_GRAVITY);
        Vec3 v = f.stored;
        if (v.length() > 3) v = v.normalize().scale(3);
        PowerManager.push(e, v);
    }

    /** An entity loaded still marked by a Stasis that never ended for it (its chunk unloaded mid-spell): thaw it. */
    static void thawStale(Entity e) {
        var data = e.getPersistentData();
        if (!data.contains(STASIS_NO_AI) && !data.contains(STASIS_NO_GRAVITY)) return;
        if (e instanceof Mob m) m.setNoAi(data.getBoolean(STASIS_NO_AI));
        e.setNoGravity(data.getBoolean(STASIS_NO_GRAVITY));
        data.remove(STASIS_NO_AI);
        data.remove(STASIS_NO_GRAVITY);
    }

    /** Things this Stasis holds right now (tests). */
    public int frozenCount() {
        return frozen.size();
    }

    private void cleave() {
        if (age < CLEAVE_FROM || age > CLEAVE_TO) return;
        double r0 = (age - 1 - CLEAVE_FROM) * CLEAVE_SPEED, r1 = (age - CLEAVE_FROM) * CLEAVE_SPEED;
        double plane = target.y;
        for (Entity e : level.getEntities(caster, new AABB(target, target).inflate(r1 + 1, 3, r1 + 1), e -> PowerManager.affectable(caster, e))) {
            double h = Math.hypot(e.getX() - target.x, e.getZ() - target.z);
            AABB box = e.getBoundingBox();
            if (h < r0 - 1 || h > r1 + 1 || box.minY - 1 > plane || box.maxY + 1 < plane || !struck.add(e)) continue;
            PowerManager.hurt(caster, e, 22, false);
            Vec3 out = new Vec3(e.getX() - target.x, 0, e.getZ() - target.z);
            PowerManager.push(e, (out.lengthSqr() < 1e-3 ? aim : out.normalize()).scale(0.9).add(0, 0.3, 0));
        }
        if (!real() || cutBlocks > 9000) return;
        int y = Mth.floor(plane);
        int ri = Mth.ceil(r1);
        for (int x = -ri; x <= ri; x++) {
            for (int z = -ri; z <= ri; z++) {
                double h = Math.hypot(x + 0.5 + Math.floor(target.x) - target.x, z + 0.5 + Math.floor(target.z) - target.z);
                if (h < Math.max(r0, 2.2) || h > r1) continue;
                BlockPos cut = BlockPos.containing(target.x + x, y, target.z + z);
                var state = level.getBlockState(cut);
                if (!PowerTerrain.breakable(level, cut, state, caster)) continue;
                PowerTerrain.set(level, cut, Blocks.AIR.defaultBlockState());
                cutBlocks++;
                // what stood on the cut slides off it, outward
                Vec3 out = new Vec3(x, 0, z).normalize();
                for (int up = 1; up <= 12; up++) {
                    BlockPos above = cut.above(up);
                    var s = level.getBlockState(above);
                    if (!PowerTerrain.breakable(level, above, s, caster)) break;
                    PowerTerrain.set(level, above, Blocks.AIR.defaultBlockState());
                    cutBlocks++;
                    if (random.nextFloat() < 0.25f) PowerTerrain.throwChunk(level, Vec3.atCenterOf(above),
                            out.scale(0.35 + random.nextDouble() * 0.3).add(0, 0.15, 0), s, null, random, caster, above);
                }
            }
        }
    }

    private void starfall() {
        Vec3 sky = target.add(0, STARFALL_HEIGHT, 0);
        if (real() && age >= 20 && age < 70 && age % 2 == 0) PowerTerrain.tearUp(level, target, 20, 3, sky, caster, random);
        if (age == STARFALL_IMPACT) {
            blast(target.add(0, 1, 0), Blast.STARFALL.scaled(scale).crater, 34, 6, 2.8, 8);
            detonate(target, Blast.STARFALL, 12, 84, 6);
        }
    }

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

    private void zenith() {
        Vec3 sun = zenithSun(origin, target, age);
        float radius = zenithRadius(age);
        if (age >= 40 && age < ZENITH_IMPACT) {
            for (Entity e : around(sun, radius + 6, false)) {
                e.igniteForSeconds(4);
                if (age % 10 == 0) PowerManager.hurt(caster, e, 1, false);
            }
        } else if (age == ZENITH_IMPACT) {
            blast(target.add(0, 1, 0), Blast.ZENITH.scaled(scale).crater, 44, 6, 3.4, 10);
            detonate(target, Blast.ZENITH, 16, 124, 8);
        }
    }
}
