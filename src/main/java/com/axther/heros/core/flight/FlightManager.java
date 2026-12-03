package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.common.security.RateLimiter;
import com.axther.heros.core.CoreNet;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

/**
 * The server half of hero flight ({@link FlightService}). Owns the grants, the creative-flight modifier they give,
 * the synced flight state, the costs, fall and crash damage, the beats broadcast to onlookers, and the movement
 * check.
 * <p>
 * Movement stays client-authoritative like all player movement in Minecraft: the flier's client predicts with
 * {@link FlightPhysics} and reports its position, so flight never rubber-bands under latency. The server does not
 * re-run the model; it bounds it. Each tick earns an allowance of the profile's top speed ({@link FlightPhysics#maxSpeed},
 * the fastest the model can ever move) times the configured slack, scaled by the real time since the last tick (a
 * lagging server still allows what the client flew in that time) and banked for a few ticks so lag-bunched moves pass.
 * A move beyond the bank is put back where the flier last flew fairly, and a flier who keeps at it is grounded for a
 * moment. An unpowered glide is also held to its energy: it may trade height for speed and back, never more.
 */
public final class FlightManager implements FlightService {
    public static final FlightManager INSTANCE = new FlightManager();

    private static final ResourceLocation MODIFIER = AxthersHeros.id("flight");
    /** Ticks of allowance a flier may bank (lag-bunched moves). */
    static final int BURST_TICKS = 10;
    /** Falling is gravity's business: a drop this fast per tick costs no allowance (terminal velocity is ~3.9). */
    static final double FREE_FALL = 4.0;
    /** The least height a glide's energy ceiling sinks each tick (a real glide always loses more). */
    static final double GLIDE_MIN_SINK = 0.002;
    /** Real time of one tick, and the most ticks of allowance one server tick may earn after a stall. */
    static final long TICK_NANOS = 50_000_000L;
    static final double MAX_CATCH_UP = 5.0;
    /** Wall clock for the allowance (the GameTests replace it to simulate a lagging server). */
    public static LongSupplier clock = System::nanoTime;

    /** A grant: until when, and whether it was given a time (a timed grant warns before it ends). */
    public record Grant(long until, boolean timed) {}

    /** Per-player server state; created on the first grant, dropped when the player has none and is on the ground. */
    public static final class Track {
        public final Map<ResourceLocation, Grant> grants = new HashMap<>();
        byte keys;
        public @Nullable Vec3 lastPos;
        public @Nullable Vec3 fairPos;
        public Vec3 lastStep = Vec3.ZERO;
        public double budget;
        public int violations;
        public long groundedUntil;
        boolean alreadyFlying;
        long surgeGraceUntil;
        long takeoffAt = Long.MIN_VALUE;
        /** One-off allowance from knockback and impulses the server applied (bounded, spent like the budget). */
        public double impulse;
        /** The connection's teleport counter last tick: a change means the server moved the player. */
        int teleportId = Integer.MIN_VALUE;
        /** Where the last server teleport we saw coming was sent (a pearl, a command, our own put-back). */
        @Nullable Vec3 teleportDest;
        /** Inside a vanilla post-impulse grace window last tick (its allowance is granted once per window). */
        boolean inGrace;
        /** In a riptide spin last tick (its launch is allowed once per spin). */
        boolean inSpin;
        /** Ticks since the server last saw something solid under the player. */
        int offGround;
        boolean wasAirborne;
        final SonicPower.Meter sonic = new SonicPower.Meter();
        boolean manualBoost;
        long boostBrakeUntil;
        int lastMoveCount = -1;
        int airTicks;
        int glideTicks;
        public double glideCeiling = Double.NaN;
        /** The step before {@link #lastStep} (a landing reads the harder of the two: the touchdown move is clipped). */
        Vec3 prevStep = Vec3.ZERO;
        ResourceLocation lastSource = FlightData.NONE;
        /** Flight ended in mid-air: Slow Falling is kept up until the player lands. */
        public boolean fading;
        /** The back key was held last tick (the brake beat fires as it goes down), and how many brake beats were sent. */
        boolean backHeld;
        public int brakeBeats;
        /** A source warned the flight will end at this game time (draining upkeep); 0 = no warning. */
        long warnUntil;
        long lastNanos;
    }

    private final Map<UUID, Track> tracks = new HashMap<>();

    private FlightManager() {}

    public static void init() {
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Pre e) -> {
            Player player = e.getEntity();
            if (!player.isLocalPlayer()) FlightHitbox.refresh(player);
        });
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.tick(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.onLogout(p);
            INSTANCE.tracks.remove(e.getEntity().getUUID());
            RateLimiter.forget(e.getEntity().getUUID());
        });
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.event.server.ServerStoppedEvent e) -> {
            INSTANCE.tracks.clear();
            RateLimiter.clear();
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.onLogin(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent e) -> {
            INSTANCE.tracks.remove(e.getEntity().getUUID());
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.publish(p, FlightData.NONE, false, data(p).style, false, 0, false);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> {
            Track t = INSTANCE.tracks.get(e.getEntity().getUUID());
            if (t != null) {
                t.lastPos = t.fairPos = null;
                t.budget = 0;
            }
        });
        NeoForge.EVENT_BUS.addListener((EntityTeleportEvent e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            Track t = INSTANCE.tracks.get(p.getUUID());
            if (t != null) t.teleportDest = new Vec3(e.getTargetX(), e.getTargetY(), e.getTargetZ());
        });
        NeoForge.EVENT_BUS.addListener((LivingKnockBackEvent e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            Track t = INSTANCE.tracks.get(p.getUUID());
            if (t != null) {
                t.impulse = Math.min(FlightConfig.get(FlightConfig.IMPULSE_ALLOWANCE), t.impulse + e.getStrength() * 2.5 + 0.5);
                t.glideCeiling = Double.NaN; // a blow can lift a glider: its energy starts over from where it lands
            }
        });
    }

    public void keys(ServerPlayer player, byte mask) {
        Track track = tracks.get(player.getUUID());
        if (track == null) return;
        track.keys = (byte)(mask & 15);
        if ((mask & 2) != 0) endBoost(player, track);
        FlightData d = data(player);
        boolean inverted = (mask & 16) != 0 && HERO.equals(d.source) && d.airborne;
        if (inverted != d.inverted) {
            d.inverted = inverted;
            CoreNet.sync(player, FlightRegistry.FLIGHT);
        }
    }

    public static FlightData data(Player p) {
        return p.getData(FlightRegistry.FLIGHT);
    }

    // ------------------------------------------------------------------ FlightService

    /** The key toggles a session grant. Respawn and disconnect clear it along with the other flight grants. */
    public void toggleHero(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isSleeping() || player.isPassenger()) return;
        if (!RateLimiter.tryAcquire(player, "hero_toggle", 4)) return;
        Track track = tracks.computeIfAbsent(player.getUUID(), id -> new Track());
        long now = player.level().getGameTime();
        if (track.grants.containsKey(HERO)) {
            setDown(player, HERO);
            if (!track.alreadyFlying && player.getAbilities().flying && source(player).isEmpty()) {
                player.getAbilities().flying = false;
                player.onUpdateAbilities();
            }
            return;
        }
        if (now < track.groundedUntil) return;
        track.alreadyFlying = player.getAbilities().flying;
        track.grants.put(HERO, new Grant(Long.MAX_VALUE, false));
        track.fading = false;
        refresh(player, track, now);
        takeOff(player);
    }

    @Override
    public void grant(ServerPlayer player, ResourceLocation source, int ticks) {
        Track t = tracks.computeIfAbsent(player.getUUID(), k -> new Track());
        long now = player.level().getGameTime();
        Grant g = new Grant(now + (ticks > 0 ? ticks : HELD_TICKS), ticks > 0);
        t.grants.merge(source, g, (a, b) -> a.until() >= b.until() ? a : b);
        t.fading = false;
        refresh(player, t, now);
    }

    @Override
    public void revoke(ServerPlayer player, ResourceLocation source) {
        Track t = tracks.get(player.getUUID());
        if (t == null || t.grants.remove(source) == null) return;
        refresh(player, t, player.level().getGameTime());
    }

    @Override
    public boolean granted(Player player, ResourceLocation source) {
        Track t = tracks.get(player.getUUID());
        if (t == null) return false;
        Grant g = t.grants.get(source);
        return g != null && g.until() > player.level().getGameTime();
    }

    @Override
    public Optional<ResourceLocation> source(Player player) {
        return data(player).activeSource();
    }

    @Override
    public boolean flying(Player player) {
        return data(player).airborne;
    }

    @Override
    public void takeOff(ServerPlayer player) {
        Track t = tracks.get(player.getUUID());
        if (t == null) return;
        long now = player.level().getGameTime();
        ResourceLocation src = best(t, now);
        if (FlightData.NONE.equals(src) || !FlightProfile.of(src).powered()) return;
        applyModifier(player, true);
        if (!player.getAbilities().flying) {
            player.getAbilities().flying = true;
            FlightHitbox.refresh(player);
            player.onUpdateAbilities();
        }
        t.takeoffAt = now;
    }

    @Override
    public void warn(ServerPlayer player, int ticksLeft) {
        Track t = tracks.get(player.getUUID());
        if (t == null) return;
        long now = player.level().getGameTime();
        if (ticksLeft <= 0) {
            t.warnUntil = 0;
            return;
        }
        long until = now + ticksLeft;
        // a warning only moves later by more than a second (a trickle of Aether or Vitae does not jitter it)
        if (t.warnUntil > now && until > t.warnUntil && until - t.warnUntil <= 20) return;
        t.warnUntil = until;
    }

    @Override
    public void impulse(ServerPlayer player, Vec3 push) {
        player.push(push.x, push.y, push.z);
        player.hurtMarked = true;
        Track t = tracks.get(player.getUUID());
        if (t != null) {
            t.impulse = Math.min(FlightConfig.get(FlightConfig.IMPULSE_ALLOWANCE) * 2, t.impulse + push.length() * BURST_TICKS);
            t.glideCeiling = Double.NaN;
        }
    }

    /** Saved on a player who logged out while flying (or held a grant, or was already falling safely): owed a safe fall. */
    static final String OWED_SAFE_FALL = "axthers_heros_flight_owed_safe_fall";

    /**
     * Grants are never saved. A player who logs out while hero flight holds them up (a live grant, airborne, or the
     * safe fall after a flight) is marked, so the next login can catch them; an ordinary fall earns nothing.
     */
    public void onLogout(ServerPlayer p) {
        Track t = tracks.get(p.getUUID());
        boolean owed = t != null && !p.onGround() && (t.fading || data(p).airborne || !t.grants.isEmpty());
        if (owed) p.getPersistentData().putBoolean(OWED_SAFE_FALL, true);
        else p.getPersistentData().remove(OWED_SAFE_FALL);
    }

    /**
     * A player who logged out while hero flight held them up comes back with no flight (grants are never saved). If
     * they were marked at logout and nothing solid is under them now, they get the same safe fall as a flight that ends
     * under the player: Slow Falling until they land. Anyone else's fall is their own.
     */
    public void onLogin(ServerPlayer p) {
        // Vanilla saves the flying flag. The session grant that enabled it has already expired.
        if (!p.mayFly() && p.getAbilities().flying) {
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
        }
        boolean owed = p.getPersistentData().getBoolean(OWED_SAFE_FALL);
        p.getPersistentData().remove(OWED_SAFE_FALL);
        if (!owed) return;
        if (p.isCreative() || p.isSpectator() || p.isPassenger()) return;
        // the ground under a player logging in may not be loaded yet (an unloaded chunk collides with nothing): start the
        // safe fall anyway, and tick ends it on touchdown; over loaded ground, only over a real drop
        boolean loaded = p.level().hasChunkAt(p.blockPosition());
        if (loaded && (p.isInWater() || solidBelow(p) || !clearBelow(p, 4.0))) return;
        int ticks = FlightConfig.get(FlightConfig.FADE_SLOW_FALL_TICKS);
        if (ticks <= 0) return;
        Track t = tracks.computeIfAbsent(p.getUUID(), k -> new Track());
        t.fading = true;
        p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, ticks, 0, false, false, true));
        p.resetFallDistance();
    }

    @Override
    public void setDown(ServerPlayer player, ResourceLocation source) {
        // the release beat first (everyone near, the flier too: it did not predict this one), then the flight ends
        if (granted(player, source) && flying(player)) broadcast(player, FlightPayloads.EventKind.RELEASE, 1f, true);
        revoke(player, source);
    }

    // ------------------------------------------------------------------ tick

    /** The source with the highest priority among the live grants, or {@link FlightData#NONE}. */
    static ResourceLocation best(Track t, long now) {
        ResourceLocation best = FlightData.NONE;
        int bestP = Integer.MIN_VALUE;
        for (Map.Entry<ResourceLocation, Grant> e : t.grants.entrySet()) {
            if (e.getValue().until() <= now) continue;
            int p = FlightService.priority(e.getKey());
            if (p > bestP) {
                bestP = p;
                best = e.getKey();
            }
        }
        return best;
    }

    private void refresh(ServerPlayer p, Track t, long now) {
        t.grants.values().removeIf(g -> g.until() <= now);
        ResourceLocation src = now < t.groundedUntil ? FlightData.NONE : best(t, now);
        boolean powered = !FlightData.NONE.equals(src) && FlightProfile.of(src).powered();
        applyModifier(p, powered);
        if (!FlightData.NONE.equals(t.lastSource) && !powered && p.getAbilities().flying && !p.mayFly()) {
            // flight ended under the player: down they come, gently, all the way
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
            int ticks = FlightConfig.get(FlightConfig.FADE_SLOW_FALL_TICKS);
            if (!p.onGround() && ticks > 0) {
                t.fading = true;
                p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, ticks, 0, false, false, true));
                broadcast(p, FlightPayloads.EventKind.FADE, 1f, true);
            }
        }
        if (!t.lastSource.equals(src)) {
            t.sonic.reset();
            t.manualBoost = false;
            t.boostBrakeUntil = 0;
        }
        t.lastSource = src;
        FlightData d = data(p);
        publish(p, src, d.airborne && !FlightData.NONE.equals(src), d.style, d.surgeLocked, endsAt(t, src, now));
    }

    /** When the flight in hand will end, for the warning (0: not soon, or not known). */
    private static long endsAt(Track t, ResourceLocation src, long now) {
        int warn = FlightConfig.get(FlightConfig.WARN_TICKS);
        if (warn <= 0 || FlightData.NONE.equals(src)) return 0;
        long end = 0;
        Grant g = t.grants.get(src);
        if (g != null && g.timed() && g.until() - now <= warn) end = g.until();
        if (t.warnUntil > now && t.warnUntil - now <= warn && (end == 0 || t.warnUntil < end)) end = t.warnUntil;
        return end;
    }

    private static void applyModifier(ServerPlayer p, boolean on) {
        AttributeInstance attr = p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        if (attr == null) return;
        if (on && !attr.hasModifier(MODIFIER)) {
            attr.addTransientModifier(new AttributeModifier(MODIFIER, 1.0, AttributeModifier.Operation.ADD_VALUE));
        } else if (!on && attr.hasModifier(MODIFIER)) {
            attr.removeModifier(MODIFIER);
        }
    }

    /** Write the synced state, sending it only when something changed. */
    void publish(ServerPlayer p, ResourceLocation src, boolean airborne, FlightStyle style, boolean locked, long endsAt) {
        Track t = tracks.get(p.getUUID());
        publish(p, src, airborne, style, locked, endsAt, t != null && t.fading);
    }

    void publish(ServerPlayer p, ResourceLocation src, boolean airborne, FlightStyle style, boolean locked, long endsAt, boolean fading) {
        FlightData d = data(p);
        if (d.sameAs(src, airborne, style, locked, endsAt, fading)) return;
        if (!airborne || !HERO.equals(src)) d.inverted = false;
        d.source = src;
        d.airborne = airborne;
        d.style = style;
        d.surgeLocked = locked;
        d.endsAt = endsAt;
        d.fading = fading;
        FlightHitbox.refresh(p);
        CoreNet.sync(p, FlightRegistry.FLIGHT);
    }

    /** One server tick of a player's flight (public for the GameTests, which drive mock players by hand). */
    public void tick(ServerPlayer p) {
        Track t = tracks.get(p.getUUID());
        if (t == null) return;
        ServerLevel level = p.serverLevel();
        long now = level.getGameTime();
        refresh(p, t, now);
        if (t.fading) holdFade(p, t);
        ResourceLocation src = t.lastSource;
        Vec3 pos = p.position();
        Vec3 step = t.lastPos == null ? Vec3.ZERO : pos.subtract(t.lastPos);
        // A server teleport (a command, a pearl, a ritual, our own put-back) is the server's move, never the client's.
        // The connection counts every teleport it sends and holds the destination until the client accepts it, so only
        // that destination is trusted: moves the client makes after arriving are checked from there like any other.
        int moveCount = p.connection == null ? 0 : p.connection.receivedMovePacketCount;
        int moveSamples = t.lastMoveCount < 0 ? 0 : moveCount - t.lastMoveCount;
        t.lastMoveCount = moveCount;
        int teleportId = p.connection == null ? 0 : p.connection.awaitingTeleport;
        Vec3 pending = p.connection == null ? null : p.connection.awaitingPositionFromClient;
        boolean counterMoved = t.teleportId != Integer.MIN_VALUE && teleportId != t.teleportId;
        t.teleportId = teleportId;
        boolean teleported = false;
        if (pending != null) {
            step = Vec3.ZERO;
            t.fairPos = pending;
            t.budget = 0;
            teleported = true;
        } else if (counterMoved) {
            if (t.teleportDest != null) {
                step = pos.subtract(t.teleportDest);
                t.fairPos = t.teleportDest;
            } else {
                // a teleport whose target we did not see (another mod's): trusted once, from a clean allowance
                step = Vec3.ZERO;
                t.fairPos = pos;
                t.budget = 0;
                teleported = true;
            }
        }
        if (pending == null) t.teleportDest = null;
        t.lastPos = pos;
        boolean solid = solidBelow(p);
        t.offGround = solid ? 0 : t.offGround + 1;
        // real time since the last tick, in ticks: a lagging server earns the allowance for what the client flew meanwhile
        long nanos = clock.getAsLong();
        double elapsed = t.lastNanos == 0 ? 1.0 : Math.clamp((nanos - t.lastNanos) / (double) TICK_NANOS, 1.0, MAX_CATCH_UP);
        t.lastNanos = nanos;

        if (FlightData.NONE.equals(src)) {
            publish(p, src, false, data(p).style, false, 0, t.fading);
            t.wasAirborne = false;
            t.fairPos = pos;
            if (t.grants.isEmpty() && !t.fading && p.onGround()) tracks.remove(p.getUUID());
            return;
        }
        FlightProfile prof = FlightProfile.of(src);
        FlightData d = data(p);
        boolean powered = prof.powered();
        boolean busy = p.isPassenger() || p.isSleeping() || p.isSpectator() || !p.isAlive();
        boolean airborne;
        if (powered) {
            airborne = p.getAbilities().flying && !busy;
        } else {
            // a glide opens on intent (jump held over 2 blocks of air) or a real fall (falling fast with 6 blocks of
            // clear air below); never inside an ordinary jump or off a small ledge (the client's rule, FlightController)
            boolean falling = !p.onGround() && !p.isInWater() && !p.isFallFlying() && !p.getAbilities().flying && !busy && !p.isShiftKeyDown();
            boolean opens = (step.y < -0.5 && clearBelow(p, 6.0)) || ((t.keys & 4) != 0 && step.y < -0.1 && clearBelow(p, 2.0));
            t.glideTicks = falling && (t.glideTicks > 0 || opens) ? t.glideTicks + 1 : 0;
            airborne = t.glideTicks > 2;
        }
        int wasAir = t.airTicks;
        t.airTicks = airborne ? t.airTicks + 1 : 0;

        // the check runs on server facts, not on the client's flying flag: whenever a grant is live and nothing solid is
        // under the player (a client claiming to stand on air is still checked); an elytra flight is vanilla's to check
        boolean spin = p.isAutoSpinAttack();
        if (spin && !t.inSpin) {
            double spinAllow = FlightConfig.get(FlightConfig.SPIN_ALLOWANCE);
            t.impulse = Math.min(spinAllow, t.impulse + spinAllow);
            t.glideCeiling = Double.NaN;
        }
        t.inSpin = spin;
        boolean checked = !busy && !p.isFallFlying() && (airborne || p.getAbilities().flying || !solid);
        if (!airborne || p.onGround() || p.horizontalCollision || p.verticalCollision
                || p.isInWater() || teleported || counterMoved) endBoost(p, t);
        boolean aloft = airborne || (powered && checked && !solid);
        boolean locked = prof.canSurge() && !p.isCreative() && p.getFoodData().getFoodLevel() <= 6;
        if (locked && !d.surgeLocked) {
            t.surgeGraceUntil = now + 40;
            if (airborne) p.displayClientMessage(Component.translatable("axthers_heros.flight.msg.surge_spent"), true);
        }
        double horizontal = step.horizontalDistance();
        boolean surging = aloft && !locked && prof.canSurge()
                && (t.manualBoost || (p.isSprinting() && (t.keys & 1) != 0 && horizontal > prof.cruise() * 0.9)
                || horizontal > FlightPhysics.nonSurgeHorizontal(prof) * 1.05);
        if (checked && !teleported && !p.isCreative() && FlightConfig.get(FlightConfig.VALIDATE_MOVEMENT)) {
            if (!check(p, t, prof, step, now, locked, elapsed)) step = Vec3.ZERO;
        } else if (!checked || teleported) {
            t.fairPos = pos;
            t.budget = 0;
            t.glideCeiling = Double.NaN;
        }
        if (aloft && now % 20 == 0 && !p.isCreative()) payHunger(p, prof, surging);
        // a hard stop: the back key going down at speed (others see the flare from this beat; the flier predicted its own)
        boolean back = (t.keys & 2) != 0;
        if (powered && airborne && back && !t.backHeld && step.horizontalDistance() > prof.cruise() * 0.7) {
            broadcast(p, FlightPayloads.EventKind.BRAKE, 1f, false);
            t.brakeBeats++;
        }
        t.backHeld = back;
        if (airborne) {
            p.resetFallDistance();
            crash(p, t, step);
            if (teleported || counterMoved || !prof.canSurge()) t.sonic.reset();
            else if (moveSamples > 0) {
                boolean thrust = !locked && (t.keys & 1) != 0 && (p.isSprinting() || (t.keys & 8) != 0);
                SonicPower crossing = t.sonic.update(step.length(), moveSamples, prof.surge(), thrust, HERO.equals(src));
                if (crossing != SonicPower.CRUISE && !t.manualBoost && now >= t.boostBrakeUntil) sonicBoom(p, crossing, p.getLookAngle(), false);
            }
            if (!t.wasAirborne && powered && nearGround(p, 2.5)) {
                broadcast(p, FlightPayloads.EventKind.TAKEOFF, 1f, false);
                t.takeoffAt = now;
            }
        } else if (t.wasAirborne && p.onGround()) {
            land(p, t, powered, wasAir);
        }
        if (!airborne) t.sonic.reset();
        t.wasAirborne = airborne;
        t.prevStep = t.lastStep;
        t.lastStep = step;
        publish(p, src, airborne, d.style, locked, endsAt(t, src, now));
    }

    // ------------------------------------------------------------------ rules

    /** Keeps a flier whose flight ended in mid-air falling slowly until the ground (or water) catches them. */
    private void holdFade(ServerPlayer p, Track t) {
        if (p.onGround() || p.isInWater() || p.getAbilities().flying || !p.isAlive()) {
            t.fading = false;
            // the safe fall touches down: a soft landing beat for the others (the faller predicted its own at touchdown)
            if (p.onGround() && p.isAlive()) broadcast(p, FlightPayloads.EventKind.LAND, 0.3f, false);
            return;
        }
        MobEffectInstance slow = p.getEffect(MobEffects.SLOW_FALLING);
        if (slow == null || slow.getDuration() < 10) p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 30, 0, false, false, true));
        p.resetFallDistance();
    }

    /** Hunger for one second of powered flight (more for a surging second). */
    private static void payHunger(ServerPlayer p, FlightProfile prof, boolean surging) {
        if (!prof.powered()) return;
        double ex = FlightConfig.get(surging ? FlightConfig.SURGE_EXHAUSTION_PER_SECOND : FlightConfig.EXHAUSTION_PER_SECOND);
        if (ex > 0) p.causeFoodExhaustion((float) ex);
    }

    /** The movement check. Returns false when the move was put back. */
    private boolean check(ServerPlayer p, Track t, FlightProfile prof, Vec3 step, long now, boolean locked, double elapsed) {
        if (t.fairPos == null) {
            t.fairPos = p.position();
            t.budget = 0;
            return true;
        }
        // an impulse the server applied (explosion, wind charge) adds a bounded allowance once per grace window,
        // like knockback; holding the window open earns nothing more
        boolean grace = p.currentImpulseImpactPos != null;
        double impulseAllow = FlightConfig.get(FlightConfig.IMPULSE_ALLOWANCE);
        if (grace && !t.inGrace) {
            t.impulse = Math.min(impulseAllow, t.impulse + impulseAllow);
            t.glideCeiling = Double.NaN;
        }
        t.inGrace = grace;
        double slack = FlightConfig.get(FlightConfig.MOVEMENT_SLACK);
        // Allow a short deceleration window after hunger locks the surge.
        boolean surgeOk = !locked || now < t.surgeGraceUntil;
        double perTick = FlightPhysics.maxSpeed(prof, surgeOk) * slack + 0.08;
        if (now - t.takeoffAt < FlightPhysics.TAKEOFF_TICKS + 10) {
            perTick = Math.max(perTick, FlightPhysics.takeoffCap(prof, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH)) * slack + 0.08);
        }
        double accrued = (t.manualBoost || now < t.boostBrakeUntil) && p.getAbilities().flying
                ? Math.max(perTick, ManualBoost.limit(prof) * slack + 0.08) : perTick;
        t.budget = Math.min(t.budget + accrued * elapsed, Math.max(perTick * BURST_TICKS, accrued * elapsed));
        double moved;
        if (prof.powered() && p.getAbilities().flying) {
            // flying: every axis is the flight's own move, descent included
            moved = step.length();
        } else {
            // falling: gravity's drop up to terminal velocity is free
            double drop = Math.max(0, -step.y - FREE_FALL);
            moved = Math.sqrt(step.x * step.x + step.z * step.z + Math.max(0, step.y) * Math.max(0, step.y)) + drop;
        }
        t.impulse = Math.min(t.impulse, Math.max(FlightConfig.get(FlightConfig.SPIN_ALLOWANCE), impulseAllow * 2));
        boolean fair = moved <= t.budget + t.impulse;
        // a glide grant is held to its energy whenever the server sees the player off the ground, whatever the client
        // says about sneaking or gliding (water, a ladder and the Levitation effect lift legitimately, so they reset it)
        if (!prof.powered()) {
            if (p.isInWater() || p.onClimbable() || p.hasEffect(MobEffects.LEVITATION)) t.glideCeiling = Double.NaN;
            else if (fair) fair = glideFair(p, t, step);
        }
        if (fair) {
            double fromBudget = Math.min(moved, t.budget);
            t.budget -= fromBudget;
            t.impulse = Math.max(0, t.impulse - (moved - fromBudget));
            t.fairPos = p.position();
            if (t.violations > 0) t.violations--;
            return true;
        }
        Vec3 back = t.fairPos;
        p.connection.teleport(back.x, back.y, back.z, p.getYRot(), p.getXRot());
        t.teleportId = p.connection.awaitingTeleport;
        t.teleportDest = back;
        t.lastPos = back;
        t.budget = 0;
        t.impulse = 0;
        if (++t.violations > FlightConfig.get(FlightConfig.VIOLATIONS_BEFORE_GROUNDING)) {
            t.violations = 0;
            t.groundedUntil = now + 60;
            p.displayClientMessage(Component.translatable("axthers_heros.flight.msg.grounded"), true);
            AxthersHeros.LOGGER.warn("{} flew faster than their flight allows; grounded for 3 seconds", p.getGameProfile().getName());
        }
        return false;
    }

    /**
     * A glide may trade speed for height and back, never more: a ceiling at the height its energy reaches, which only
     * sinks, and sinks faster the faster the glide goes (70% of what the glide's own air drag takes at that speed, plus
     * a small floor), so a client cannot hold a fast glide without paying height for it.
     */
    private static boolean glideFair(ServerPlayer p, Track t, Vec3 step) {
        double speed = step.length();
        double kineticHeight = speed * speed / (2 * FlightPhysics.GRAVITY);
        double reach = p.getY() + kineticHeight * 1.05 + 1.0;
        if (Double.isNaN(t.glideCeiling) || t.offGround < 3) {
            t.glideCeiling = Math.max(Double.isNaN(t.glideCeiling) ? reach : t.glideCeiling, reach);
        } else {
            double drag = FlightPhysics.glideDrag(FlightConfig.get(FlightConfig.GLIDE_LIFT), speed);
            // kinetic energy falls by about twice the speed's share each tick
            double loss = GLIDE_MIN_SINK + kineticHeight * 2 * drag * 0.7;
            t.glideCeiling = Math.min(t.glideCeiling - loss, reach);
        }
        return p.getY() <= t.glideCeiling + 0.5;
    }

    /** Something solid within a hand of the player's feet, by the server's own blocks (not the client's ground flag). */
    private static boolean solidBelow(ServerPlayer p) {
        return !p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -0.2, 0));
    }

    private static boolean clearBelow(ServerPlayer p, double depth) {
        return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -depth, 0));
    }

    private static boolean nearGround(ServerPlayer p, double within) {
        return !p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -within, 0));
    }

    /** Flying into a wall at speed: elytra-style damage for the speed lost above the threshold. */
    private void crash(ServerPlayer p, Track t, Vec3 step) {
        if (!p.horizontalCollision) return;
        double before = t.lastStep.horizontalDistance();
        double lost = before - step.horizontalDistance();
        double threshold = FlightConfig.get(FlightConfig.CRASH_SPEED);
        if (lost <= threshold) return;
        // onlookers get the beat (their client plays the crunch); the flier predicted its own
        broadcast(p, FlightPayloads.EventKind.CRASH, (float) Math.min(2, lost), false);
        if (FlightConfig.get(FlightConfig.CRASH_DAMAGE)) {
            float dmg = (float) ((lost - threshold) * FlightConfig.get(FlightConfig.CRASH_DAMAGE_PER_SPEED));
            if (dmg > 0) p.hurt(p.damageSources().flyIntoWall(), dmg);
        }
    }

    private static void sonicBoom(ServerPlayer p, SonicPower crossing, Vec3 direction, boolean manual) {
        Vec3 center = p.position().add(0, p.getBbHeight() * 0.30, 0);
        var msg = new FlightPayloads.SonicBoom(p.getId(), crossing, center, direction, manual);
        CoreNet.forPlayersNear(p.serverLevel(), center, 80, observer -> CoreNet.send(observer, msg));
    }

    /** Touchdown: the beat for onlookers (soft or hard, read by each source's own look), and damage if enabled. */
    private void land(ServerPlayer p, Track t, boolean powered, int airTicks) {
        // a short glide (a hop off a ledge) is not a landing worth a beat
        if (!powered && airTicks < 20) return;
        double impact = Math.max(impact(t.lastStep), impact(t.prevStep));
        double hardAt = FlightConfig.get(FlightConfig.HARD_LANDING_SPEED);
        boolean hard = impact >= hardAt;
        broadcast(p, hard ? FlightPayloads.EventKind.LAND_HARD : FlightPayloads.EventKind.LAND, (float) Math.min(2, impact), false);
        if (hard && FlightConfig.get(FlightConfig.HARD_LANDING_DAMAGE) && !p.isCreative()) {
            p.hurt(p.damageSources().fall(), (float) ((impact - hardAt) * 8));
        }
    }

    private static double impact(Vec3 s) {
        return Math.max(-s.y, 0) + s.horizontalDistance() * 0.5;
    }

    /** Send a beat to everyone within 64 blocks (the flier too only when {@code self}: it predicted the rest). */
    private void broadcast(ServerPlayer p, FlightPayloads.EventKind kind, float strength, boolean self) {
        CustomPacketPayload payload = new FlightPayloads.Event(p.getId(), kind, strength, p.getX(), p.getY(), p.getZ());
        CoreNet.forPlayersNear(p.serverLevel(), p.position(), 64, o -> {
            if (self || o != p) CoreNet.send(o, payload);
        });
    }

    // ------------------------------------------------------------------ payloads

    private static void endBoost(ServerPlayer p, Track t) {
        if (!t.manualBoost) return;
        t.manualBoost = false;
        t.boostBrakeUntil = p.level().getGameTime() + ManualBoost.BRAKE_TICKS + 10;
    }

    public void command(ServerPlayer p, FlightPayloads.Command command) {
        AirAction action = command.action();
        if (!p.isAlive() || p.isSpectator()) return;
        FlightData d = data(p);
        Track t = track(p);
        if (t != null && action == AirAction.END_BOOST) {
            endBoost(p, t);
            return;
        }
        if (t == null || !HERO.equals(d.source) || !d.airborne || !p.getAbilities().flying || p.onGround()
                || p.isPassenger() || p.isSleeping() || p.isFallFlying() || p.isInWater()) return;
        var msg = new FlightPayloads.ActionStarted(p.getId(), action);
        if (action == AirAction.BOOM) {
            FlightProfile prof = FlightProfile.of(HERO);
            if (!prof.canSurge() || d.surgeLocked || (t.keys & 2) != 0 || (!p.isCreative() && p.getFoodData().getFoodLevel() <= 6)
                    || !RateLimiter.tryAcquire(p, "manual_boom", AirAction.BURST_COOLDOWN)) return;
            t.manualBoost = true;
            sonicBoom(p, SonicPower.THIRD, command.aim(p.getLookAngle()), true);
            CoreNet.send(p, msg);
        } else if (RateLimiter.tryAcquire(p, "acrobatics", AirAction.SPIN_TICKS + 2)) {
            CoreNet.forPlayersNear(p.serverLevel(), p.position(), 96, o -> CoreNet.send(o, msg));
        }
    }

    public static void onStyleRequest(FlightPayloads.StyleRequest msg, IPayloadContext ctx) {
        if (!(ctx.player() instanceof ServerPlayer p) || !p.isAlive()) return;
        if (!RateLimiter.tryAcquire(p, "core/flight_style", 4)) return;
        FlightData d = data(p);
        if (d.style == msg.style()) return;
        INSTANCE.publish(p, d.source, d.airborne, msg.style(), d.surgeLocked, d.endsAt, d.fading);
    }

    /** Test hook: the live server track of a player, if any. */
    public @Nullable Track track(Player p) {
        return tracks.get(p.getUUID());
    }
}
