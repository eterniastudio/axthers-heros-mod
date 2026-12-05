package com.axther.heros.core.power;

import com.axther.heros.common.security.RateLimiter;
import com.axther.heros.core.CoreNet;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.OwnableEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The server half of powers: who may cast what and when, where each cast lands (the server aims every cast from the
 * player's own look), the telekinetic grips, and every running spell. Spells run their gameplay here tick by tick;
 * their look runs on each client from the same start time ({@link PowerPayloads.Spell}).
 */
public final class PowerManager {
    public static final PowerManager INSTANCE = new PowerManager();

    /** How far around a spell its look is sent. */
    private static final double VIEW = 192;
    /** Telekinesis: reach, how long a grip may last, and how hard a throw flings. */
    static final double GRIP_REACH = 48, THROW_SPEED = 2.6;
    static final int GRIP_TICKS = 400, THROWN_TICKS = 40;

    private final Map<UUID, long[]> readyAt = new HashMap<>();
    private final List<ServerSpell> spells = new ArrayList<>();
    private final Map<UUID, Grip> grips = new HashMap<>();
    private final Map<Entity, Thrown> thrown = new IdentityHashMap<>();
    /** Players overcharging a blast: what, and since when (game time). */
    private final Map<UUID, Charging> charging = new HashMap<>();
    private int nextId = 1;

    private static final class Grip {
        final ServerPlayer caster;
        final Entity target;
        double hold;
        int ticks;

        Grip(ServerPlayer caster, Entity target, double hold) {
            this.caster = caster;
            this.target = target;
            this.hold = hold;
        }
    }

    /** A body thrown by telekinesis: who threw it, until when it counts as thrown, and its last velocity in flight. */
    private static final class Thrown {
        final ServerPlayer caster;
        final long until;
        final double speed;
        Vec3 last;

        Thrown(ServerPlayer caster, long until, double speed, Vec3 last) {
            this.caster = caster;
            this.until = until;
            this.speed = speed;
            this.last = last;
        }
    }

    private record Charging(ServerPlayer caster, Power power, long start) {}

    /** A front still running past the range spells are drawn at, and who has been told of it. */
    private record Front(ServerLevel level, PowerPayloads.Front msg, long until, java.util.Set<UUID> told) {}

    private final List<Front> fronts = new ArrayList<>();

    private PowerManager() {}

    public static void init() {
        NeoForge.EVENT_BUS.addListener((ServerTickEvent.Post e) -> INSTANCE.tick(e.getServer().getTickCount()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.forget(p);
        });
        // spells end before the world is saved on the way down, so nothing is saved frozen
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppingEvent e) -> INSTANCE.clear());
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> INSTANCE.clear());
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) CoreNet.send(p, rules());
        });
        // a world change abandons a held cast: the charge is dropped and the grip lets go, nothing is thrown or cast
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.cancel(p);
        });
        // a blow on something Stasis holds leaves a restrained notch where it landed (its stored motion lands later)
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.living.LivingDamageEvent.Post e) -> {
            if (!(e.getEntity().level() instanceof ServerLevel level) || !ServerSpell.held(e.getEntity())) return;
            INSTANCE.notch(level, e.getEntity(), e.getSource(), e.getNewDamage());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.entity.EntityJoinLevelEvent e) -> {
            if (!e.getLevel().isClientSide()) ServerSpell.thawStale(e.getEntity());
        });
    }

    /** The rules the wheel shows. */
    public static PowerPayloads.Rules rules() {
        return new PowerPayloads.Rules(PowerConfig.get(PowerConfig.ENABLED), PowerConfig.get(PowerConfig.ULTIMATES),
                PowerConfig.destructive(), PowerConfig.overcharge());
    }

    /** Tells every player the rules again (the server config changed). */
    public static void sendRules() {
        var server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        PowerPayloads.Rules rules = rules();
        for (ServerPlayer p : server.getPlayerList().getPlayers()) CoreNet.send(p, rules);
    }

    // ------------------------------------------------------------------ casting

    /** A cast key went down or up, or the press was abandoned ({@link PowerPayloads.Cast#CANCEL}). */
    public void cast(ServerPlayer p, Power power, byte action) {
        if (action == PowerPayloads.Cast.CANCEL) {
            // never rate-limited: a dropped cancel would leave the charge to go off by itself. A cancel with nothing held
            // does nothing, and a cancelled charge costs cooldown (see cancel), so spamming it gains nothing
            cancel(p);
            return;
        }
        cast(p, power, action == PowerPayloads.Cast.PRESS);
    }

    /** A cast key went down or up. */
    public void cast(ServerPlayer p, Power power, boolean pressed) {
        if (power == Power.TELEKINESIS) {
            if (pressed) grip(p);
            else release(p, true);
            return;
        }
        if (power.chargeable() && PowerConfig.overcharge() > 1.001f) {
            if (pressed) beginCharge(p, power);
            else releaseCharge(p);
            return;
        }
        if (!pressed) return;
        start(p, power);
    }

    // ------------------------------------------------------------------ overcharge

    /** The cast key went down on a blast power: it gathers power until the key comes up. */
    private void beginCharge(ServerPlayer p, Power power) {
        if (charging.containsKey(p.getUUID()) || !allowed(p, power)) return;
        if (!RateLimiter.tryAcquire(p, "power_charge", 2)) return;
        long now = p.serverLevel().getGameTime();
        long[] ready = readyAt.computeIfAbsent(p.getUUID(), k -> new long[Power.values().length]);
        if (now < ready[power.ordinal()]) {
            CoreNet.send(p, new PowerPayloads.Cooldown(power, (int) (ready[power.ordinal()] - now)));
            return;
        }
        charging.put(p.getUUID(), new Charging(p, power, now));
        broadcast(p.serverLevel(), p.position(), new PowerPayloads.Charge(p.getId(), power, now, PowerConfig.overcharge(), true, false));
    }

    /**
     * The press was abandoned (focus lost, a screen opened, the world changed, the hero died): a charge is dropped
     * without casting and a grip lets go without a throw. Only the player's own press is ever cancelled.
     */
    public void cancel(ServerPlayer p) {
        release(p, false);
        Charging c = charging.remove(p.getUUID());
        if (c != null) {
            // the gathering already did work (tearing ground, shoving, at full charge hurting): a dropped charge costs the
            // power's cooldown in proportion to how far it got, never less than a quarter, so charge-and-cancel cannot
            // be repeated for free
            ServerLevel level = p.serverLevel();
            long now = level.getGameTime();
            float k = Math.max(0.25f, Overcharge.level(now - c.start()));
            int cooldown = (int) Math.round(c.power().cooldown * PowerConfig.get(PowerConfig.COOLDOWN_SCALE) * k);
            long[] ready = readyAt.computeIfAbsent(p.getUUID(), id -> new long[Power.values().length]);
            ready[c.power().ordinal()] = Math.max(ready[c.power().ordinal()], now + cooldown);
            CoreNet.send(p, new PowerPayloads.Cooldown(c.power(), cooldown));
            broadcast(level, p.position(), new PowerPayloads.Charge(p.getId(), c.power(), c.start(), PowerConfig.overcharge(), false, true));
        }
    }

    /** The key came up: the blast goes off, as big as the hold earned. */
    private void releaseCharge(ServerPlayer p) {
        Charging c = charging.remove(p.getUUID());
        if (c == null) return;
        long now = p.serverLevel().getGameTime();
        broadcast(p.serverLevel(), p.position(), new PowerPayloads.Charge(p.getId(), c.power(), c.start(), PowerConfig.overcharge(), false, false));
        float level = Overcharge.level(now - c.start());
        start(p, c.power(), Overcharge.multiplier(level, PowerConfig.overcharge()), false);
    }

    /** How far {@code p}'s overcharge has come (0..1), or -1 when not charging (tests). */
    public float charge(ServerPlayer p) {
        Charging c = charging.get(p.getUUID());
        return c == null ? -1 : Overcharge.level(p.serverLevel().getGameTime() - c.start());
    }

    /**
     * The gathering: the ground round the hero tears loose and is drawn up into them, and the pressure shoves
     * everything near away. Held too long, it goes off by itself.
     */
    private void tickCharges() {
        if (charging.isEmpty()) return;
        for (Charging c : new ArrayList<>(charging.values())) {
            ServerPlayer p = c.caster();
            if (p.isRemoved() || !p.isAlive()) {
                charging.remove(p.getUUID());
                broadcast(p.serverLevel(), p.position(), new PowerPayloads.Charge(p.getId(), c.power(), c.start(), PowerConfig.overcharge(), false, true));
                continue;
            }
            ServerLevel level = p.serverLevel();
            long held = level.getGameTime() - c.start();
            if (held >= Overcharge.LIMIT) {
                releaseCharge(p);
                continue;
            }
            float k = Overcharge.level(held);
            p.resetFallDistance();
            // Ember gathers in the hand: no torn ground and no pressure wave (it stays a bolt)
            if (c.power() == Power.EMBER) continue;
            if (k > 0.2f && held % 3 == 0 && PowerConfig.destructive()) {
                Vec3 into = p.position().add(0, 2.2 + 1.5 * k, 0);
                PowerTerrain.tearUp(level, p.position(), 3 + 10 * k, 1 + Math.round(3 * k), into, p, level.random);
            }
            if (k > 0.45f && held % 8 == 0) {
                double reach = 3 + 7 * k;
                for (Entity e : around(level, p, p.position(), reach, true)) {
                    Vec3 to = e.position().subtract(p.position());
                    Vec3 out = new Vec3(to.x, 0, to.z);
                    out = out.lengthSqr() < 1e-4 ? new Vec3(1, 0, 0) : out.normalize();
                    double f = 1 - Math.min(1, to.length() / reach);
                    push(e, e.getDeltaMovement().add(out.scale(0.5 + 0.9 * k * f)).add(0, 0.2 + 0.3 * k * f, 0));
                    if (k >= 1f) hurt(p, e, 2, false);
                }
            }
        }
    }

    /** Starts {@code power} for {@code p} now if allowed; returns the spell or null. */
    public @Nullable ServerSpell start(ServerPlayer p, Power power) {
        return start(p, power, 1f, true);
    }

    /** Starts {@code power} overcharged {@code scale} times (tests). */
    public @Nullable ServerSpell startCharged(ServerPlayer p, Power power, float scale) {
        return start(p, power, scale, true);
    }

    private @Nullable ServerSpell start(ServerPlayer p, Power power, float scale, boolean limit) {
        if (!allowed(p, power)) return null;
        if (limit && !RateLimiter.tryAcquire(p, "power_cast", 2)) return null;
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        long[] ready = readyAt.computeIfAbsent(p.getUUID(), k -> new long[Power.values().length]);
        if (now < ready[power.ordinal()]) {
            CoreNet.send(p, new PowerPayloads.Cooldown(power, (int) (ready[power.ordinal()] - now)));
            return null;
        }
        int cooldown = (int) Math.round(power.cooldown * PowerConfig.get(PowerConfig.COOLDOWN_SCALE));
        ready[power.ordinal()] = now + cooldown;
        CoreNet.send(p, new PowerPayloads.Cooldown(power, cooldown));

        Vec3 eye = p.getEyePosition();
        Vec3 aim = p.getLookAngle();
        Vec3 origin = eye;
        Vec3 target = switch (power) {
            case EMBER -> eye.add(aim.scale(power.range));
            case FROST -> eye.add(aim.scale(power.range));
            case SINGULARITY -> {
                Vec3 hit = aimPoint(p, power.range);
                yield hit.subtract(aim.scale(1.5)).add(0, 1.5, 0);
            }
            case REWIND, STASIS -> p.position();
            case HORIZON_CLEAVE -> p.position().add(0, p.getBbHeight() * 0.55, 0);
            case ZENITH -> {
                origin = p.position().add(0, 30, 0);
                yield groundAim(p, power.range);
            }
            default -> groundAim(p, power.range);
        };
        ServerSpell spell = new ServerSpell(this, nextId++, power, p, origin, target, aim, now, level.random.nextInt(), scale);
        spells.add(spell);
        broadcast(level, target, new PowerPayloads.Spell(spell.id, power, p.getId(), origin, target, aim, now, spell.seed, PowerConfig.destructive(), scale));
        return spell;
    }

    private boolean allowed(ServerPlayer p, Power power) {
        if (!p.isAlive() || p.isSpectator() || !PowerConfig.get(PowerConfig.ENABLED)) return false;
        if (power.ultimate && !PowerConfig.get(PowerConfig.ULTIMATES)) {
            p.displayClientMessage(Component.translatable("axthers_heros.power.ultimates_off"), true);
            return false;
        }
        return true;
    }

    /** Every cooldown of {@code p} cleared (tests). */
    public void resetCooldowns(ServerPlayer p) {
        readyAt.remove(p.getUUID());
    }

    /** Ready again at (game time), per power, for the tests. */
    public long readyAt(ServerPlayer p, Power power) {
        long[] ready = readyAt.get(p.getUUID());
        return ready == null ? 0 : ready[power.ordinal()];
    }

    // ------------------------------------------------------------------ aiming

    /** Where the player's look first meets a block or an entity, or the end of its reach. */
    static Vec3 aimPoint(ServerPlayer p, double range) {
        Vec3 eye = p.getEyePosition();
        Vec3 end = eye.add(p.getLookAngle().scale(range));
        BlockHitResult block = p.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.ANY, p));
        Vec3 reach = block.getType() == HitResult.Type.MISS ? end : block.getLocation();
        EntityHitResult entity = ProjectileUtil.getEntityHitResult(p.level(), p, eye, reach,
                new AABB(eye, reach).inflate(1.0), e -> affectable(p, e) && !(e instanceof ItemEntity), 0.3f);
        return entity != null ? entity.getLocation() : reach;
    }

    /** The aim brought down to the ground beneath it (top surface), for spells that strike the ground. */
    static Vec3 groundAim(ServerPlayer p, double range) {
        Vec3 at = aimPoint(p, range);
        BlockPos top = PowerTerrain.surface(p.serverLevel(), BlockPos.containing(at.x, at.y + 0.5, at.z), 64);
        return top == null ? at : new Vec3(at.x, top.getY() + 1, at.z);
    }

    // ------------------------------------------------------------------ who powers touch

    /** Whether a power of {@code caster} may move or hurt {@code e}. */
    public static boolean affectable(@Nullable Entity caster, Entity e) {
        if (e == caster || !e.isAlive() || e.isSpectator() || e instanceof Display) return false;
        if (e instanceof Player target) {
            if (target.isCreative() || !PowerConfig.get(PowerConfig.AFFECT_PLAYERS)) return false;
            if (caster instanceof Player c && !c.canHarmPlayer(target)) return false;
        }
        if (caster != null && e instanceof OwnableEntity pet && caster.getUUID().equals(pet.getOwnerUUID())) return false;
        return !(caster != null && e instanceof Projectile shot && shot.getOwner() == caster);
    }

    /** Living things, loose items, orbs and projectiles within {@code radius} of {@code center} a power may move. */
    static List<Entity> around(ServerLevel level, Entity caster, Vec3 center, double radius, boolean loose) {
        double r2 = radius * radius;
        return level.getEntities((Entity) null, new AABB(center, center).inflate(radius), e -> {
            if (!affectable(caster, e)) return false;
            boolean kind = e instanceof LivingEntity || (loose && (e instanceof ItemEntity || e instanceof ExperienceOrb || e instanceof Projectile));
            return kind && e.position().add(0, e.getBbHeight() * 0.5, 0).distanceToSqr(center) <= r2;
        });
    }

    static void hurt(Entity caster, Entity e, float amount, boolean blast) {
        if (!(e instanceof LivingEntity) || amount <= 0) return;
        ServerLevel level = (ServerLevel) e.level();
        DamageSource source = blast ? level.damageSources().explosion(caster, caster) : level.damageSources().indirectMagic(caster, caster);
        e.hurt(source, amount * (float) PowerConfig.get(PowerConfig.DAMAGE_SCALE));
    }

    static void push(Entity e, Vec3 velocity) {
        e.setDeltaMovement(velocity);
        e.hurtMarked = true;
        e.hasImpulse = true;
    }

    // ------------------------------------------------------------------ telekinesis

    private void grip(ServerPlayer p) {
        if (!allowed(p, Power.TELEKINESIS) || grips.containsKey(p.getUUID())) return;
        if (!RateLimiter.tryAcquire(p, "power_grip", 4)) return;
        long now = p.serverLevel().getGameTime();
        long[] ready = readyAt.computeIfAbsent(p.getUUID(), k -> new long[Power.values().length]);
        if (now < ready[Power.TELEKINESIS.ordinal()]) return;
        Entity target = gripTarget(p);
        if (target == null) {
            forcePush(p);
            return;
        }
        double dist = target.position().distanceTo(p.getEyePosition());
        grips.put(p.getUUID(), new Grip(p, target, Mth.clamp(dist, 3.5, 8.0)));
        thrown.remove(target);
        if (target instanceof Mob mob) mob.getNavigation().stop();
        broadcast(p.serverLevel(), p.position(), new PowerPayloads.Grip(p.getId(), target.getId(), false));
    }

    /** The entity the player looks at, or failing that the one closest to the aim within a narrow cone. */
    private static @Nullable Entity gripTarget(ServerPlayer p) {
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        Vec3 end = eye.add(look.scale(GRIP_REACH));
        BlockHitResult block = p.level().clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, p));
        Vec3 reach = block.getType() == HitResult.Type.MISS ? end : block.getLocation();
        EntityHitResult hit = ProjectileUtil.getEntityHitResult(p.level(), p, eye, reach, new AABB(eye, reach).inflate(1.5),
                e -> affectable(p, e), 0.6f);
        if (hit != null) return hit.getEntity();
        Entity best = null;
        double bestAngle = Math.toRadians(12);
        for (Entity e : around(p.serverLevel(), p, eye, GRIP_REACH, true)) {
            Vec3 to = e.position().add(0, e.getBbHeight() * 0.5, 0).subtract(eye);
            double angle = Math.acos(Mth.clamp(to.normalize().dot(look), -1, 1));
            if (angle < bestAngle && p.hasLineOfSight(e)) {
                bestAngle = angle;
                best = e;
            }
        }
        return best;
    }

    /** Nothing to grab: a shove of force down the aim. */
    private void forcePush(ServerPlayer p) {
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        readyAt.computeIfAbsent(p.getUUID(), k -> new long[Power.values().length])[Power.TELEKINESIS.ordinal()] = now + Power.TELEKINESIS.cooldown;
        Vec3 eye = p.getEyePosition(), look = p.getLookAngle();
        for (Entity e : around(level, p, eye, 11, true)) {
            Vec3 to = e.position().add(0, e.getBbHeight() * 0.5, 0).subtract(eye);
            if (to.normalize().dot(look) < 0.7) continue;
            double k = 1 - to.length() / 11;
            push(e, look.scale(0.8 + 1.4 * k).add(0, 0.35, 0));
            hurt(p, e, 3, false);
        }
        int id = nextId++;
        broadcast(level, eye, new PowerPayloads.Spell(id, Power.TELEKINESIS, p.getId(), eye, eye.add(look.scale(11)), look, now, level.random.nextInt(), false, 1f));
    }

    /** Lets go of whatever {@code p} holds; {@code fling} throws it down the aim. */
    public void release(ServerPlayer p, boolean fling) {
        Grip g = grips.remove(p.getUUID());
        if (g == null) return;
        readyAt.computeIfAbsent(p.getUUID(), k -> new long[Power.values().length])[Power.TELEKINESIS.ordinal()] =
                p.serverLevel().getGameTime() + Power.TELEKINESIS.cooldown;
        Entity t = g.target;
        boolean flung = fling && t.isAlive();
        if (flung) {
            Vec3 v = p.getLookAngle().scale(THROW_SPEED);
            push(t, v);
            thrown.put(t, new Thrown(p, p.serverLevel().getGameTime() + THROWN_TICKS, v.length(), v));
        }
        broadcast(p.serverLevel(), p.position(), new PowerPayloads.Grip(p.getId(), -1, flung));
    }

    /** The entity {@code p} holds, or null. */
    public @Nullable Entity held(ServerPlayer p) {
        Grip g = grips.get(p.getUUID());
        return g == null ? null : g.target;
    }

    private void tickGrips() {
        grips.entrySet().removeIf(entry -> {
            Grip g = entry.getValue();
            ServerPlayer p = g.caster.isRemoved() && !g.caster.isAlive() ? null : g.caster;
            Entity t = g.target;
            if (p == null || !p.isAlive() || !t.isAlive() || t.level() != p.level() || t.distanceTo(p) > 64 || ++g.ticks > GRIP_TICKS) {
                if (p != null) broadcast(p.serverLevel(), p.position(), new PowerPayloads.Grip(p.getId(), -1, false));
                return true;
            }
            g.hold = Mth.lerp(0.08, g.hold, 4.5 + t.getBbWidth() * 1.5);
            Vec3 want = p.getEyePosition().add(p.getLookAngle().scale(g.hold)).add(0, -0.3, 0);
            Vec3 at = t.position().add(0, t.getBbHeight() * 0.5, 0);
            Vec3 v = want.subtract(at).scale(0.32);
            if (v.length() > 1.3) v = v.normalize().scale(1.3);
            push(t, v);
            t.resetFallDistance();
            if (t instanceof Mob mob) mob.getNavigation().stop();
            return false;
        });
    }

    /**
     * A thrown body meets something: it and whatever it struck are hurt (as before). The contact is described from the
     * velocity it had just before the collision stopped it: which face it met (wall, floor, ceiling, water or a body) and
     * from which way, so every client lays the dust fan against the real face. No crater and no shock wave: a throw is
     * a throw, not a blast.
     */
    private void tickThrown(long now) {
        thrown.entrySet().removeIf(entry -> {
            Entity t = entry.getKey();
            Thrown th = entry.getValue();
            if (!t.isAlive() || now > th.until) return true;
            Vec3 v = t.getDeltaMovement();
            boolean hitWall = t.horizontalCollision || (t.verticalCollision && v.y <= 0 && now > th.until - THROWN_TICKS + 3);
            List<Entity> struck = t.level().getEntities(t, t.getBoundingBox().inflate(0.4), e -> affectable(th.caster, e) && e instanceof LivingEntity);
            boolean wet = t.isInWater() && now > th.until - THROWN_TICKS + 2;
            if (!hitWall && struck.isEmpty() && !wet) {
                // kept while it flies: a collision zeroes the velocity before this sees it
                if (v.lengthSqr() > 0.01) th.last = v;
                return false;
            }
            float impact = (float) (3 + th.speed * 3);
            hurt(th.caster, t, impact, false);
            for (Entity e : struck) {
                hurt(th.caster, e, impact, false);
                push(e, th.last.scale(0.8).add(0, 0.4, 0));
            }
            if (t.level() instanceof ServerLevel level) {
                Vec3 in = th.last.lengthSqr() < 1e-6 ? new Vec3(0, -1, 0) : th.last.normalize();
                Vec3 normal;
                byte kind;
                int material = -1;
                Vec3 at = t.position().add(0, t.getBbHeight() * 0.5, 0);
                if (!struck.isEmpty()) {
                    normal = in.scale(-1);
                    kind = PowerPayloads.Strike.BODY;
                } else if (wet) {
                    normal = new Vec3(0, 1, 0);
                    kind = PowerPayloads.Strike.WATER;
                } else if (t.horizontalCollision) {
                    // the axis whose motion the wall stopped
                    boolean xStopped = Math.abs(th.last.x) > 0.05 && Math.abs(v.x) < Math.abs(th.last.x) * 0.3;
                    boolean zStopped = Math.abs(th.last.z) > 0.05 && Math.abs(v.z) < Math.abs(th.last.z) * 0.3;
                    if (xStopped && (!zStopped || Math.abs(th.last.x) >= Math.abs(th.last.z))) normal = new Vec3(-Math.signum(th.last.x), 0, 0);
                    else normal = new Vec3(0, 0, -Math.signum(th.last.z == 0 ? 1 : th.last.z));
                    kind = PowerPayloads.Strike.WALL;
                    at = at.add(normal.scale(-t.getBbWidth() * 0.5));
                } else {
                    boolean up = th.last.y > 0;
                    normal = new Vec3(0, up ? -1 : 1, 0);
                    kind = up ? PowerPayloads.Strike.CEILING : PowerPayloads.Strike.FLOOR;
                    at = up ? t.position().add(0, t.getBbHeight(), 0) : t.position();
                }
                if (kind == PowerPayloads.Strike.WALL || kind == PowerPayloads.Strike.FLOOR || kind == PowerPayloads.Strike.CEILING) {
                    BlockPos hitBlock = BlockPos.containing(at.subtract(normal.scale(0.3)));
                    material = net.minecraft.world.level.block.Block.getId(level.getBlockState(hitBlock));
                }
                PowerPayloads.Strike strike = new PowerPayloads.Strike(0, Power.TELEKINESIS, at, normal, in, kind, material, (float) th.speed);
                ServerSpell.LAST_STRIKE.put(Power.TELEKINESIS, strike);
                broadcast(level, at, strike);
            }
            return true;
        });
    }

    // ------------------------------------------------------------------ ticking

    private void tick(int serverTick) {
        if (spells.isEmpty() && grips.isEmpty() && thrown.isEmpty() && charging.isEmpty() && fronts.isEmpty()) {
            PowerTerrain.tick();
            return;
        }
        net.minecraft.server.MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if (server == null) return;
        tickGrips();
        tickCharges();
        tickThrown(server.overworld().getGameTime());
        tickFronts(serverTick);
        spells.removeIf(s -> {
            boolean done = s.tick();
            if (done) s.end();
            return done;
        });
        PowerTerrain.tick();
        if (serverTick % 1200 == 0) server.getAllLevels().forEach(PowerTerrain::prune);
    }

    /** A held entity was struck: where on it the blow landed (toward whatever dealt it), told to the watchers. */
    private void notch(ServerLevel level, Entity held, DamageSource source, float amount) {
        for (ServerSpell s : spells) {
            if (s.power != Power.STASIS || !s.holds(held)) continue;
            Vec3 mid = held.position().add(0, held.getBbHeight() * 0.5, 0);
            Vec3 from = source.getSourcePosition();
            Vec3 at = mid;
            if (from != null && from.distanceToSqr(mid) > 1e-4) {
                Vec3 dir = from.subtract(mid).normalize();
                at = mid.add(dir.multiply(held.getBbWidth() * 0.5, held.getBbHeight() * 0.5, held.getBbWidth() * 0.5));
            }
            broadcast(level, at, new PowerPayloads.Beat(s.id, PowerPayloads.Beat.NOTCH, at, amount));
            return;
        }
    }

    /** Stops a spell where it is, leaving nothing behind (tests: a spell must not outlive its test). */
    void cancel(ServerSpell spell) {
        if (spells.remove(spell)) spell.end();
    }

    /** Runs every live spell to its end now (tests). */
    public List<ServerSpell> running() {
        return spells;
    }

    /**
     * A blast's front: players past {@link #VIEW} but inside its reach (and anyone who comes into reach while it runs)
     * are told once, in the same dimension only, so they see it on the horizon and hear it arrive on time.
     */
    void front(ServerLevel level, int id, Power power, Vec3 at, Blast spec) {
        if (spec.wave <= VIEW) return;
        long now = level.getGameTime();
        PowerPayloads.Front msg = new PowerPayloads.Front(id, power, at, now, spec.wave, spec.scale);
        Front f = new Front(level, msg, now + (long) Blast.arrival(spec.wave) + 20, new java.util.HashSet<>());
        if (fronts.size() < 32) fronts.add(f);
        tellFront(f);
    }

    private void tellFront(Front f) {
        double reach = f.msg().reach() + 32;
        for (ServerPlayer p : f.level().players()) {
            double d = p.position().distanceTo(f.msg().at());
            if (d <= VIEW || d > reach || f.told().contains(p.getUUID())) continue;
            f.told().add(p.getUUID());
            CoreNet.send(p, f.msg());
        }
    }

    private void tickFronts(long now) {
        if (fronts.isEmpty()) return;
        fronts.removeIf(f -> f.level().getGameTime() > f.until());
        if (now % 10 == 0) for (Front f : fronts) tellFront(f);
    }

    void broadcast(ServerLevel level, Vec3 center, CustomPacketPayload payload) {
        CoreNet.forPlayersNear(level, center, VIEW, p -> CoreNet.send(p, payload));
    }

    private void forget(ServerPlayer p) {
        release(p, false);
        charging.remove(p.getUUID());
        readyAt.remove(p.getUUID());
        spells.removeIf(s -> {
            if (s.caster != p) return false;
            s.end();
            return true;
        });
    }

    private void clear() {
        for (ServerSpell s : spells) s.end();
        spells.clear();
        ServerSpell.forgetHolds();
        grips.clear();
        thrown.clear();
        charging.clear();
        fronts.clear();
        readyAt.clear();
        PowerTerrain.clear();
    }
}
