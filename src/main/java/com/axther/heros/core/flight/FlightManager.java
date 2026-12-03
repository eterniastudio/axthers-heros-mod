package com.axther.heros.core.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.common.security.RateLimiter;
import com.axther.heros.core.CoreNet;
import com.axther.heros.core.flight.FlightPayloads.EventKind;
import com.axther.heros.core.flight.FlightPayloads.Keys;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.NeoForgeMod;
import net.neoforged.neoforge.event.entity.EntityTeleportEvent;
import net.neoforged.neoforge.event.entity.living.LivingKnockBackEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.LongSupplier;

import static com.axther.heros.core.flight.FlightData.NONE;

/**
 * The server half of flight ({@link FlightService}): grants and the creative-flight modifier they give, the synced
 * flight state, hunger costs, fall and crash damage, the beats broadcast to onlookers, and the movement check.
 * <p>
 * Movement stays client-authoritative like all player movement in Minecraft: the flier's client predicts with
 * {@link FlightPhysics} and reports its position, so flight never rubber-bands under latency. The server bounds it
 * instead of re-running it. Each tick earns an allowance of the profile's top speed ({@link FlightPhysics#maxSpeed})
 * times the configured slack, scaled by the real time since the last tick (a lagging server still allows what the client
 * flew meanwhile) and banked for a few ticks so lag-bunched moves pass. A move beyond the bank is put back where the
 * flier last flew fairly, and a flier who keeps at it is grounded for a moment. An unpowered glide is also held to its
 * energy: it may trade height for speed and back, never more.
 */
public final class FlightManager implements FlightService {
    public static final FlightManager INSTANCE = new FlightManager();

    /** Wall clock for the allowance; the GameTests replace it to simulate a lagging server. */
    public static LongSupplier clock = System::nanoTime;

    private static final ResourceLocation MODIFIER = AxthersHeros.id("flight");
    /** Persistent-data flag on a player who logged out while flight held them up: they are owed a safe fall. */
    static final String OWED_SAFE_FALL = "axthers_heros_flight_owed_safe_fall";

    // Movement check.
    /** Ticks of allowance a flier may bank, for lag-bunched moves. */
    static final int BURST_TICKS = 10;
    /** Falling is gravity's business: a drop up to this fast per tick costs no allowance (terminal velocity is ~3.9). */
    static final double FREE_FALL = 4.0;
    /** The least a glide's energy ceiling sinks each tick (a real glide always loses more). */
    static final double GLIDE_MIN_SINK = 0.002;
    /** Real time of one tick, and the most ticks of allowance one server tick may earn after a stall. */
    static final long TICK_NANOS = 50_000_000L;
    static final double MAX_CATCH_UP = 5.0;
    /** Flat per-tick allowance on top of the speed, for rounding and collision nudges. */
    private static final double MOVE_EPSILON = 0.08;
    /** The takeoff's faster launch is allowed for this long after it starts. */
    private static final int TAKEOFF_GRACE_TICKS = FlightPhysics.TAKEOFF_TICKS + 10;
    private static final int GROUNDED_TICKS = 60;

    // Surge.
    /** At or below this food level the surge is locked. */
    private static final int SURGE_FOOD_LEVEL = 6;
    /** After the surge locks, its speed is still allowed this long while the flier slows down. */
    private static final int SURGE_LOCK_GRACE_TICKS = 40;

    // Gliding: when an unpowered glide opens (the client applies the same rule).
    private static final double GLIDE_FALL_SPEED = 0.5, GLIDE_FALL_CLEARANCE = 6.0;
    private static final double GLIDE_JUMP_SPEED = 0.1, GLIDE_JUMP_CLEARANCE = 2.0;
    private static final int GLIDE_OPEN_TICKS = 2;
    /** A glide shorter than this (a hop off a ledge) earns no landing beat. */
    private static final int GLIDE_LANDING_TICKS = 20;

    // Safe fall.
    private static final int FADE_TOP_UP_BELOW = 10, FADE_TOP_UP_TICKS = 30;
    /** A relog only owes a safe fall over a drop at least this deep. */
    private static final double RELOG_DROP = 4.0;

    // Beats.
    private static final double BEAT_RADIUS = 64, BOOM_RADIUS = 80, ACTION_RADIUS = 96;
    /** A takeoff counts as one (beat and launch allowance) when it leaves from this close to the ground. */
    private static final double TAKEOFF_HEIGHT = 2.5;
    /** The back key only flares a brake above this share of cruise. */
    private static final double BRAKE_SHARE = 0.7;
    private static final double HARD_LANDING_DAMAGE_PER_SPEED = 8;

    // Requests and warnings.
    private static final int TOGGLE_COOLDOWN = 4, STYLE_COOLDOWN = 4;
    /** A warning moved later by at most this many ticks keeps its earlier end. */
    private static final int WARN_JITTER = 20;
    /** The longest the water rule waits for a high-latency client to start flying after a breach (two seconds). */
    static final int BREACH_GRACE_MAX = 40;
    /** Blocks a flier's hitbox may sit under the water surface before the server calls it in the water. */
    static final double WATER_TOLERANCE = 0.35;

    /** A grant: until when, and whether it was given a time (a timed grant warns before it ends). */
    record Grant(long until, boolean timed) {}

    /** Per-player server state: created on the first grant, dropped once the player has none and is on the ground. */
    public static final class Track {
        final Map<ResourceLocation, Grant> grants = new HashMap<>();
        /** The source flying the player as of the last refresh. */
        ResourceLocation source = NONE;
        /** {@link Keys} bits of the movement keys the client last reported. */
        int keys;
        /** The flier was already in creative flight when they toggled hero flight on. */
        boolean alreadyFlying;
        /** A source warned the flight ends at this game time; 0 = no warning. */
        long warnUntil;
        /** Flight ended in mid-air: Slow Falling is kept up until the player lands. */
        boolean fading;

        // Movement check.
        @Nullable Vec3 lastPos;
        /** Where the flier last flew fairly; a put-back returns here. */
        @Nullable Vec3 fairPos;
        double budget;
        /** One-off allowance from blows and pushes the server applied (bounded, spent after the budget). */
        double impulse;
        int violations;
        long groundedUntil;
        long lastNanos;
        long takeoffAt = Long.MIN_VALUE;
        /** Last tick the server saw the player in the water: flight starting soon after is a breach, however late it is seen. */
        long lastWetAt = Long.MIN_VALUE / 2;
        long surgeGraceUntil;
        /** Energy ceiling of a glide (height its speed could reach), or NaN when unknown. */
        double glideCeiling = Double.NaN;
        /** The connection's teleport counter last tick: a change means the server moved the player. */
        int teleportId = Integer.MIN_VALUE;
        /** Destination of the last server teleport seen coming (a pearl, a command, our own put-back). */
        @Nullable Vec3 teleportDest;
        int lastMoveCount = -1;
        /** Inside a vanilla post-impulse grace window last tick (its allowance is granted once per window). */
        boolean inGrace;
        /** In a riptide spin last tick (its launch is allowed once per spin). */
        boolean inSpin;
        /** Ticks since the server last saw something solid under the player. */
        int offGround;

        // Flight beats.
        boolean wasAirborne;
        int airTicks;
        int glideTicks;
        Vec3 lastStep = Vec3.ZERO;
        /** The step before {@link #lastStep}: a landing reads the harder of the two, as the touchdown move is clipped. */
        Vec3 prevStep = Vec3.ZERO;
        boolean backHeld;
        int brakeBeats;
        final SonicPower.Meter sonic = new SonicPower.Meter();
        boolean manualBoost;
        long boostBrakeUntil;

        // Water.
        final WaterSkim.Gate dive = new WaterSkim.Gate();
        /** A trick spins the look through straight down: no dive may open until it ends. */
        long trickUntil;
        /** Last tick the flier was clear of the water (or over none): only a move in from dry air is checked. */
        boolean wasDry = true;
        @Nullable Vec3 lastDry;
        /** Water checks made so far, and the one that recorded {@link #lastDry}: only the previous check's dry spot counts. */
        long waterChecks, lastDryAt = Long.MIN_VALUE;
        int waterPutBacks;
        /**
         * Ticks the water rule still waits after flight starts in or over the water (a breach): the client's skim only
         * takes over once the server's answer reaches it, so until then it may still bob in and out of the surface.
         */
        int waterGrace;

        /** Moves into the water refused for lack of a dive. */
        public int waterPutBacks() {
            return waterPutBacks;
        }

        public int violations() {
            return violations;
        }

        /** Brake beats broadcast so far. */
        public int brakeBeats() {
            return brakeBeats;
        }

        public boolean fading() {
            return fading;
        }

        boolean holds(int key) {
            return (keys & key) != 0;
        }

        /** Forgets the allowance and trusts the current position (a teleport, a dimension change, an unchecked tick). */
        void trust(@Nullable Vec3 pos) {
            fairPos = pos;
            budget = 0;
            forgetWater();
        }

        /** The water check starts over: no dry position from before a teleport, landing or gap may be returned to. */
        void forgetWater() {
            wasDry = true;
            lastDry = null;
            lastDryAt = Long.MIN_VALUE;
        }
    }

    /** What the server observed of the player's motion this tick. */
    private record Observed(Vec3 step, boolean teleported, boolean serverMoved, int moveSamples) {}

    private final Map<UUID, Track> tracks = new HashMap<>();

    private FlightManager() {}

    public static void init() {
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Pre e) -> {
            if (!e.getEntity().isLocalPlayer()) FlightHitbox.refresh(e.getEntity());
        });
        NeoForge.EVENT_BUS.addListener((PlayerTickEvent.Post e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.tick(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.onLogin(p);
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedOutEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p) INSTANCE.onLogout(p);
            INSTANCE.tracks.remove(e.getEntity().getUUID());
            RateLimiter.forget(e.getEntity().getUUID());
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent e) -> {
            INSTANCE.tracks.remove(e.getEntity().getUUID());
            if (e.getEntity() instanceof ServerPlayer p) {
                dropStaleFlying(p);
                INSTANCE.publish(p, NONE, false, data(p).style, false, 0, false);
            }
        });
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent e) -> {
            Track t = INSTANCE.tracks.get(e.getEntity().getUUID());
            if (t != null) {
                t.lastPos = null;
                t.trust(null);
            }
        });
        NeoForge.EVENT_BUS.addListener((ServerStoppedEvent e) -> {
            INSTANCE.tracks.clear();
            RateLimiter.clear();
        });
        NeoForge.EVENT_BUS.addListener((EntityTeleportEvent e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            Track t = INSTANCE.tracks.get(p.getUUID());
            if (t != null) t.teleportDest = new Vec3(e.getTargetX(), e.getTargetY(), e.getTargetZ());
        });
        NeoForge.EVENT_BUS.addListener((LivingKnockBackEvent e) -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            Track t = INSTANCE.tracks.get(p.getUUID());
            if (t == null) return;
            t.impulse = Math.min(FlightConfig.get(FlightConfig.IMPULSE_ALLOWANCE), t.impulse + e.getStrength() * 2.5 + 0.5);
            t.glideCeiling = Double.NaN; // a blow can lift a glider: its energy starts over from where it lands
        });
    }

    public static FlightData data(Player p) {
        return p.getData(FlightRegistry.FLIGHT);
    }

    /** Test hook: the live server track of a player, if any. */
    public @Nullable Track track(Player p) {
        return tracks.get(p.getUUID());
    }

    // ------------------------------------------------------------------ FlightService

    @Override
    public void grant(ServerPlayer player, ResourceLocation source, int ticks) {
        Track t = tracks.computeIfAbsent(player.getUUID(), id -> new Track());
        long now = player.level().getGameTime();
        Grant grant = new Grant(now + (ticks > 0 ? ticks : HELD_TICKS), ticks > 0);
        t.grants.merge(source, grant, (a, b) -> a.until() >= b.until() ? a : b);
        t.fading = false;
        refresh(player, t, now, true);
    }

    @Override
    public void revoke(ServerPlayer player, ResourceLocation source) {
        Track t = tracks.get(player.getUUID());
        if (t == null || t.grants.remove(source) == null) return;
        refresh(player, t, player.level().getGameTime(), true);
    }

    @Override
    public boolean granted(Player player, ResourceLocation source) {
        Track t = tracks.get(player.getUUID());
        Grant grant = t == null ? null : t.grants.get(source);
        return grant != null && grant.until() > player.level().getGameTime();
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
        ResourceLocation source = best(t, now);
        if (NONE.equals(source) || !FlightProfile.of(source).powered()) return;
        applyModifier(player, true);
        if (!player.getAbilities().flying) {
            player.getAbilities().flying = true;
            FlightHitbox.refresh(player);
            player.onUpdateAbilities();
        }
        t.takeoffAt = now;
    }

    /** Ticks for the server's view of a new flight to reach the client and its first skimmed moves to come back, with margin. */
    public static int breachGrace(ServerPlayer p) {
        int rtt = p.connection == null ? 0 : Math.max(0, p.connection.latency());
        return Math.min(BREACH_GRACE_MAX, (int) Math.ceil(rtt * 1.25 / 50.0) + 3);
    }

    /** In the water, or with an exposed surface within two blocks under the hitbox. */
    private static boolean inOrOverWater(ServerPlayer p) {
        // the downward reach widens the scan below the box; the scan still starts at the box, so a surface above the
        // feet (the swimmer still under it) is found too
        return p.isInWater() || !Double.isNaN(WaterSkim.surfaceAlong(p.level(), p.getBoundingBox(), new Vec3(0, -2, 0)));
    }

    @Override
    public void setDown(ServerPlayer player, ResourceLocation source) {
        // The flier gets this beat too: unlike the others, it was not predicted on their client.
        if (granted(player, source) && flying(player)) broadcast(player, EventKind.RELEASE, 1f, true);
        revoke(player, source);
    }

    @Override
    public void warn(ServerPlayer player, int ticksLeft) {
        Track t = tracks.get(player.getUUID());
        if (t == null) return;
        if (ticksLeft <= 0) {
            t.warnUntil = 0;
            return;
        }
        long now = player.level().getGameTime();
        long until = now + ticksLeft;
        boolean jitter = t.warnUntil > now && until > t.warnUntil && until - t.warnUntil <= WARN_JITTER;
        if (!jitter) t.warnUntil = until;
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

    // ------------------------------------------------------------------ requests

    /** The hero flight key: toggles a session grant that respawn and logout clear like any other. */
    public void toggleHero(ServerPlayer player) {
        if (!player.isAlive() || player.isSpectator() || player.isSleeping() || player.isPassenger()) return;
        if (!RateLimiter.tryAcquire(player, "hero_toggle", TOGGLE_COOLDOWN)) return;
        Track t = tracks.computeIfAbsent(player.getUUID(), id -> new Track());
        long now = player.level().getGameTime();
        if (t.grants.containsKey(HERO)) {
            setDown(player, HERO);
            // Creative fliers keep flying; anyone hero flight lifted comes down.
            if (!t.alreadyFlying && player.getAbilities().flying && source(player).isEmpty()) {
                player.getAbilities().flying = false;
                player.onUpdateAbilities();
            }
            return;
        }
        if (now < t.groundedUntil) return;
        t.alreadyFlying = player.getAbilities().flying;
        t.grants.put(HERO, new Grant(Long.MAX_VALUE, false));
        t.fading = false;
        refresh(player, t, now, true);
        takeOff(player);
    }

    /** The movement keys the client reported (sent only when they change). */
    public void keys(ServerPlayer player, byte mask) {
        Track t = tracks.get(player.getUUID());
        if (t == null) return;
        t.keys = mask & Keys.MOVEMENT;
        if (t.holds(Keys.BACK)) endBoost(player, t);
        FlightData d = data(player);
        boolean inverted = (mask & Keys.INVERTED) != 0 && HERO.equals(d.source) && d.airborne;
        if (inverted != d.inverted) {
            d.inverted = inverted;
            CoreNet.sync(player, FlightRegistry.FLIGHT);
        }
    }

    /** A mid-air move. Only hero flight in the open air may start one. */
    public void command(ServerPlayer p, FlightPayloads.Command command) {
        if (!p.isAlive() || p.isSpectator()) return;
        Track t = tracks.get(p.getUUID());
        if (t == null) return;
        AirAction action = command.action();
        if (action == AirAction.END_BOOST) {
            endBoost(p, t);
            return;
        }
        FlightData d = data(p);
        if (!HERO.equals(d.source) || !d.airborne || !p.getAbilities().flying || p.onGround() || p.isPassenger()
                || p.isSleeping() || p.isFallFlying() || p.isInWater()) return;
        FlightPayloads.ActionStarted started = new FlightPayloads.ActionStarted(p.getId(), action);
        if (action == AirAction.BOOM) {
            if (!FlightProfile.of(HERO).canSurge() || d.surgeLocked || t.holds(Keys.BACK) || hungry(p)
                    || !RateLimiter.tryAcquire(p, "manual_boom", AirAction.BURST_COOLDOWN)) return;
            t.manualBoost = true;
            sonicBoom(p, SonicPower.THIRD, command.aim(p.getLookAngle()), true);
            CoreNet.send(p, started);
        } else if (RateLimiter.tryAcquire(p, "acrobatics", AirAction.SPIN_TICKS + 2)) {
            t.trickUntil = p.level().getGameTime() + AirAction.SPIN_TICKS + 2;
            CoreNet.forPlayersNear(p.serverLevel(), p.position(), ACTION_RADIUS, o -> CoreNet.send(o, started));
        }
    }

    /** The player switched flight style. */
    public void requestStyle(ServerPlayer p, FlightStyle style) {
        if (!p.isAlive() || !RateLimiter.tryAcquire(p, "core/flight_style", STYLE_COOLDOWN)) return;
        FlightData d = data(p);
        if (d.style != style) publish(p, d.source, d.airborne, style, d.surgeLocked, d.endsAt, d.fading);
    }

    // ------------------------------------------------------------------ login and logout

    /**
     * Grants are never saved. A player who logs out while flight holds them up (a live grant, airborne, or in the safe
     * fall after a flight) is marked so the next login can catch them; an ordinary fall earns nothing.
     */
    public void onLogout(ServerPlayer p) {
        Track t = tracks.get(p.getUUID());
        boolean owed = t != null && !p.onGround() && (t.fading || data(p).airborne || !t.grants.isEmpty());
        if (owed) p.getPersistentData().putBoolean(OWED_SAFE_FALL, true);
        else p.getPersistentData().remove(OWED_SAFE_FALL);
    }

    /** A player marked at logout who comes back over a drop gets the same safe fall as a flight that ends mid-air. */
    public void onLogin(ServerPlayer p) {
        dropStaleFlying(p);
        boolean owed = p.getPersistentData().getBoolean(OWED_SAFE_FALL);
        p.getPersistentData().remove(OWED_SAFE_FALL);
        if (!owed || p.isCreative() || p.isSpectator() || p.isPassenger()) return;
        // The ground may not be loaded yet (an unloaded chunk collides with nothing): start the safe fall anyway and let
        // the tick end it on touchdown. Over loaded ground, only a real drop counts.
        boolean loaded = p.level().hasChunkAt(p.blockPosition());
        if (loaded && (p.isInWater() || solidBelow(p) || !clearBelow(p, RELOG_DROP))) return;
        if (startSafeFall(p)) tracks.computeIfAbsent(p.getUUID(), id -> new Track()).fading = true;
    }

    /** Vanilla saves the flying flag, but the grant that allowed it did not survive. */
    private static void dropStaleFlying(ServerPlayer p) {
        if (!p.mayFly() && p.getAbilities().flying) {
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
        }
    }

    // ------------------------------------------------------------------ grants and sync

    /** The source with the highest priority among the live grants, or {@link FlightData#NONE}. */
    static ResourceLocation best(Track t, long now) {
        ResourceLocation best = NONE;
        int bestPriority = Integer.MIN_VALUE;
        for (Map.Entry<ResourceLocation, Grant> e : t.grants.entrySet()) {
            if (e.getValue().until() <= now) continue;
            int priority = FlightService.priority(e.getKey());
            if (priority > bestPriority) {
                bestPriority = priority;
                best = e.getKey();
            }
        }
        return best;
    }

    /** Settles which source flies the player and the modifier it gives; ends the flight if none is left. */
    private void refresh(ServerPlayer p, Track t, long now, boolean sync) {
        t.grants.values().removeIf(g -> g.until() <= now);
        ResourceLocation source = now < t.groundedUntil ? NONE : best(t, now);
        boolean powered = !NONE.equals(source) && FlightProfile.of(source).powered();
        applyModifier(p, powered);
        if (!NONE.equals(t.source) && !powered && p.getAbilities().flying && !p.mayFly()) {
            // Flight ended under the player: down they come, gently, all the way.
            p.getAbilities().flying = false;
            p.onUpdateAbilities();
            if (!p.onGround() && startSafeFall(p)) {
                t.fading = true;
                broadcast(p, EventKind.FADE, 1f, true);
            }
        }
        if (!t.source.equals(source)) {
            t.sonic.reset();
            t.manualBoost = false;
            t.boostBrakeUntil = 0;
        }
        t.source = source;
        if (sync) {
            FlightData d = data(p);
            publish(p, source, d.airborne && !NONE.equals(source), d.style, d.surgeLocked, endsAt(t, source, now), t.fading);
        }
    }

    /** When the flight in hand ends, for the warning (0: not soon, or not known). */
    private static long endsAt(Track t, ResourceLocation source, long now) {
        int window = FlightConfig.get(FlightConfig.WARN_TICKS);
        if (window <= 0 || NONE.equals(source)) return 0;
        long end = 0;
        Grant grant = t.grants.get(source);
        if (grant != null && grant.timed() && grant.until() - now <= window) end = grant.until();
        if (t.warnUntil > now && t.warnUntil - now <= window && (end == 0 || t.warnUntil < end)) end = t.warnUntil;
        return end;
    }

    private static void applyModifier(ServerPlayer p, boolean on) {
        AttributeInstance attribute = p.getAttribute(NeoForgeMod.CREATIVE_FLIGHT);
        if (attribute == null || attribute.hasModifier(MODIFIER) == on) return;
        if (on) attribute.addTransientModifier(new AttributeModifier(MODIFIER, 1.0, AttributeModifier.Operation.ADD_VALUE));
        else attribute.removeModifier(MODIFIER);
    }

    /** Writes the synced state, sending it only when something changed. */
    private void publish(ServerPlayer p, ResourceLocation source, boolean airborne, FlightStyle style, boolean locked,
                         long endsAt, boolean fading) {
        FlightData d = data(p);
        if (d.sameAs(source, airborne, style, locked, endsAt, fading)) return;
        if (!airborne || !HERO.equals(source)) d.inverted = false;
        d.source = source;
        d.airborne = airborne;
        d.style = style;
        d.surgeLocked = locked;
        d.endsAt = endsAt;
        d.fading = fading;
        FlightHitbox.refresh(p);
        CoreNet.sync(p, FlightRegistry.FLIGHT);
    }

    // ------------------------------------------------------------------ tick

    /** One server tick of a player's flight (public for the GameTests, which drive mock players by hand). */
    public void tick(ServerPlayer p) {
        Track t = tracks.get(p.getUUID());
        if (t == null) return;
        long now = p.level().getGameTime();
        refresh(p, t, now, false);
        if (t.fading) holdSafeFall(p, t);
        Observed observed = observe(p, t);
        boolean solid = solidBelow(p);
        t.offGround = solid ? 0 : t.offGround + 1;
        double elapsed = elapsedTicks(t);

        if (NONE.equals(t.source)) {
            t.forgetWater();
            publish(p, NONE, false, data(p).style, false, 0, t.fading);
            t.wasAirborne = false;
            t.fairPos = p.position();
            if (t.grants.isEmpty() && !t.fading && p.onGround()) tracks.remove(p.getUUID());
            return;
        }
        fly(p, t, observed, solid, elapsed, now);
    }

    /**
     * The step since last tick, with server teleports taken out. The connection counts every teleport it sends and holds
     * the destination until the client accepts it, so only that destination is trusted: moves the client makes after
     * arriving are checked from there like any other.
     */
    private static Observed observe(ServerPlayer p, Track t) {
        Vec3 pos = p.position();
        Vec3 step = t.lastPos == null ? Vec3.ZERO : pos.subtract(t.lastPos);
        ServerGamePacketListenerImpl connection = p.connection;
        int moveCount = connection == null ? 0 : connection.receivedMovePacketCount;
        int moveSamples = t.lastMoveCount < 0 ? 0 : moveCount - t.lastMoveCount;
        t.lastMoveCount = moveCount;
        int teleportId = connection == null ? 0 : connection.awaitingTeleport;
        Vec3 pending = connection == null ? null : connection.awaitingPositionFromClient;
        boolean serverMoved = t.teleportId != Integer.MIN_VALUE && teleportId != t.teleportId;
        t.teleportId = teleportId;

        boolean teleported = false;
        if (pending != null) {
            step = Vec3.ZERO;
            t.trust(pending);
            teleported = true;
        } else if (serverMoved) {
            if (t.teleportDest != null) {
                step = pos.subtract(t.teleportDest);
                t.fairPos = t.teleportDest;
            } else {
                // A teleport whose target we did not see (another mod's): trusted once, from a clean allowance.
                step = Vec3.ZERO;
                t.trust(pos);
                teleported = true;
            }
        }
        if (pending == null) t.teleportDest = null;
        t.lastPos = pos;
        return new Observed(step, teleported, serverMoved, moveSamples);
    }

    /** Real time since the last tick, in ticks: a lagging server earns the allowance for what the client flew meanwhile. */
    private static double elapsedTicks(Track t) {
        long nanos = clock.getAsLong();
        double elapsed = t.lastNanos == 0 ? 1.0 : Math.clamp((nanos - t.lastNanos) / (double) TICK_NANOS, 1.0, MAX_CATCH_UP);
        t.lastNanos = nanos;
        return elapsed;
    }

    private void fly(ServerPlayer p, Track t, Observed observed, boolean solid, double elapsed, long now) {
        ResourceLocation source = t.source;
        FlightProfile prof = FlightProfile.of(source);
        FlightData d = data(p);
        boolean powered = prof.powered();
        boolean creative = p.isCreative();
        boolean busy = p.isPassenger() || p.isSleeping() || p.isSpectator() || !p.isAlive();
        boolean untrusted = observed.teleported() || observed.serverMoved();
        Vec3 step = observed.step();

        boolean airborne = powered ? p.getAbilities().flying && !busy : glideOpen(p, t, step, busy);
        // Flight starting in or over the water (a breach): the client's own skim only takes over once the server's
        // answer reaches it, a round trip later; until then it may still bob through the surface.
        if (p.isInWater()) t.lastWetAt = now;
        boolean breach = powered && airborne && !t.wasAirborne && (p.isInWater() || now - t.lastWetAt <= breachGrace(p));
        if (airborne && !t.wasAirborne && powered && (breach || inOrOverWater(p))) t.waterGrace = breachGrace(p);
        int airTicks = t.airTicks;
        t.airTicks = airborne ? t.airTicks + 1 : 0;
        allowSpinLaunch(p, t);

        // The check runs on server facts, not the client's flying flag: whenever a grant is live and nothing solid is
        // under the player. An elytra flight is vanilla's to check.
        boolean checked = !busy && !p.isFallFlying() && (airborne || p.getAbilities().flying || !solid);
        if (!airborne || p.onGround() || p.horizontalCollision || p.verticalCollision || p.isInWater() || untrusted) {
            endBoost(p, t);
        }
        boolean aloft = airborne || (powered && checked && !solid);
        boolean locked = prof.canSurge() && !creative && hungry(p);
        if (locked && !d.surgeLocked) {
            t.surgeGraceUntil = now + SURGE_LOCK_GRACE_TICKS;
            if (airborne) p.displayClientMessage(Component.translatable("axthers_heros.flight.msg.surge_spent"), true);
        }
        boolean surging = aloft && !locked && isSurging(p, t, prof, step);

        boolean fair = true;
        if (checked && !observed.teleported() && !creative && FlightConfig.get(FlightConfig.VALIDATE_MOVEMENT)) {
            fair = check(p, t, prof, step, now, locked, elapsed);
            if (!fair) step = Vec3.ZERO;
        } else if (!checked || observed.teleported()) {
            t.trust(p.position());
            t.glideCeiling = Double.NaN;
        }
        if (aloft && now % 20 == 0 && !creative) payHunger(p, prof, surging);
        brakeBeat(p, t, prof, airborne, step);

        if (t.waterGrace > 0) t.waterGrace--;
        if (!airborne || !powered || untrusted || t.waterGrace > 0) {
            t.forgetWater();
        } else if (fair && !waterFair(p, t, d, now)) {
            fair = false;
            step = Vec3.ZERO;
        }

        if (airborne) {
            p.resetFallDistance();
            // A put-back or teleport is not a collision, whatever the stale collision flags say.
            if (fair && !untrusted) crash(p, t, step);
            listenForBoom(p, t, prof, observed, locked, now);
            if (!t.wasAirborne && powered && nearGround(p, TAKEOFF_HEIGHT)) {
                // a breach over a shallow bed keeps the launch allowance but shows as the breach, not a takeoff
                if (!breach) broadcast(p, EventKind.TAKEOFF, 1f, false);
                t.takeoffAt = now;
            }
            // a laggy client may already be clear of the water when its flight reaches the server: still a breach
            if (breach) broadcast(p, EventKind.WATER_EXIT, 1f, false);
        } else {
            t.sonic.reset();
            if (t.wasAirborne && p.onGround()) land(p, t, powered, airTicks);
            if (t.wasAirborne && powered && p.isInWater()) {
                broadcast(p, EventKind.WATER_ENTRY, (float) Math.min(FlightPayloads.Event.MAX_STRENGTH, t.lastStep.length()), false);
            }
        }
        t.wasAirborne = airborne;
        t.prevStep = t.lastStep;
        t.lastStep = step;
        publish(p, source, airborne, d.style, locked, endsAt(t, source, now), t.fading);
    }

    /**
     * Whether an unpowered glide is open. It opens on intent (jump held over a little air) or a real fall (falling fast
     * with plenty of clear air below), never inside an ordinary jump or off a small ledge, and stays open while falling.
     */
    private static boolean glideOpen(ServerPlayer p, Track t, Vec3 step, boolean busy) {
        boolean falling = !p.onGround() && !p.isInWater() && !p.isFallFlying() && !p.getAbilities().flying && !busy
                && !p.isShiftKeyDown();
        boolean opens = (step.y < -GLIDE_FALL_SPEED && clearBelow(p, GLIDE_FALL_CLEARANCE))
                || (t.holds(Keys.JUMP) && step.y < -GLIDE_JUMP_SPEED && clearBelow(p, GLIDE_JUMP_CLEARANCE));
        t.glideTicks = falling && (t.glideTicks > 0 || opens) ? t.glideTicks + 1 : 0;
        return t.glideTicks > GLIDE_OPEN_TICKS;
    }

    /** A riptide launch is allowed once per spin. */
    private static void allowSpinLaunch(ServerPlayer p, Track t) {
        boolean spin = p.isAutoSpinAttack();
        if (spin && !t.inSpin) {
            double allowance = FlightConfig.get(FlightConfig.SPIN_ALLOWANCE);
            t.impulse = Math.min(allowance, t.impulse + allowance);
            t.glideCeiling = Double.NaN;
        }
        t.inSpin = spin;
    }

    private static boolean hungry(ServerPlayer p) {
        return !p.isCreative() && p.getFoodData().getFoodLevel() <= SURGE_FOOD_LEVEL;
    }

    /** Surging, for the hunger bill: a boost, sprinting forward near cruise, or simply moving faster than cruise allows. */
    private static boolean isSurging(ServerPlayer p, Track t, FlightProfile prof, Vec3 step) {
        if (!prof.canSurge()) return false;
        double horizontal = step.horizontalDistance();
        return t.manualBoost || (p.isSprinting() && t.holds(Keys.FORWARD) && horizontal > prof.cruise() * 0.9)
                || horizontal > FlightPhysics.nonSurgeHorizontal(prof) * 1.05;
    }

    /** The back key going down at speed: others see the flare from this beat; the flier predicted its own. */
    private void brakeBeat(ServerPlayer p, Track t, FlightProfile prof, boolean airborne, Vec3 step) {
        boolean back = t.holds(Keys.BACK);
        if (prof.powered() && airborne && back && !t.backHeld && step.horizontalDistance() > prof.cruise() * BRAKE_SHARE) {
            broadcast(p, EventKind.BRAKE, 1f, false);
            t.brakeBeats++;
        }
        t.backHeld = back;
    }

    /** Sonic booms on speed-band crossings, from the moves the client actually sent. */
    private static void listenForBoom(ServerPlayer p, Track t, FlightProfile prof, Observed observed, boolean locked, long now) {
        if (observed.teleported() || observed.serverMoved() || !prof.canSurge()) {
            t.sonic.reset();
            return;
        }
        if (observed.moveSamples() <= 0) return;
        boolean thrust = !locked && t.holds(Keys.FORWARD) && (p.isSprinting() || t.holds(Keys.SPRINT));
        SonicPower crossing = t.sonic.update(observed.step().length(), observed.moveSamples(), prof.surge(), thrust, HERO.equals(prof.id()));
        if (crossing != SonicPower.CRUISE && !t.manualBoost && now >= t.boostBrakeUntil) {
            sonicBoom(p, crossing, p.getLookAngle(), false);
        }
    }

    // ------------------------------------------------------------------ rules

    /** Slow Falling for a flight that ended in mid-air; false when the config turns the safe fall off. */
    private static boolean startSafeFall(ServerPlayer p) {
        int ticks = FlightConfig.get(FlightConfig.FADE_SLOW_FALL_TICKS);
        if (ticks <= 0) return false;
        p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, ticks, 0, false, false, true));
        p.resetFallDistance();
        return true;
    }

    /** Keeps a flier whose flight ended in mid-air falling slowly until the ground or water catches them. */
    private void holdSafeFall(ServerPlayer p, Track t) {
        if (p.onGround() || p.isInWater() || p.getAbilities().flying || !p.isAlive()) {
            t.fading = false;
            // Touchdown: a soft landing beat for the others (the faller predicted its own).
            if (p.onGround() && p.isAlive()) broadcast(p, EventKind.LAND, 0.3f, false);
            return;
        }
        MobEffectInstance slow = p.getEffect(MobEffects.SLOW_FALLING);
        if (slow == null || slow.getDuration() < FADE_TOP_UP_BELOW) {
            p.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, FADE_TOP_UP_TICKS, 0, false, false, true));
        }
        p.resetFallDistance();
    }

    /** Hunger for one second of powered flight (more for a surging second). */
    private static void payHunger(ServerPlayer p, FlightProfile prof, boolean surging) {
        if (!prof.powered()) return;
        double exhaustion = FlightConfig.get(surging ? FlightConfig.SURGE_EXHAUSTION_PER_SECOND : FlightConfig.EXHAUSTION_PER_SECOND);
        if (exhaustion > 0) p.causeFoodExhaustion((float) exhaustion);
    }

    /** The movement check. Returns false when the move was put back. */
    private boolean check(ServerPlayer p, Track t, FlightProfile prof, Vec3 step, long now, boolean locked, double elapsed) {
        if (t.fairPos == null) {
            t.trust(p.position());
            return true;
        }
        double impulseAllowance = FlightConfig.get(FlightConfig.IMPULSE_ALLOWANCE);
        // An impulse the server applied (explosion, wind charge) adds a bounded allowance once per grace window, like
        // knockback; holding the window open earns nothing more.
        boolean grace = p.currentImpulseImpactPos != null;
        if (grace && !t.inGrace) {
            t.impulse = Math.min(impulseAllowance, t.impulse + impulseAllowance);
            t.glideCeiling = Double.NaN;
        }
        t.inGrace = grace;

        double slack = FlightConfig.get(FlightConfig.MOVEMENT_SLACK);
        boolean surgeAllowed = !locked || now < t.surgeGraceUntil;
        double perTick = FlightPhysics.maxSpeed(prof, surgeAllowed) * slack + MOVE_EPSILON;
        if (now - t.takeoffAt < TAKEOFF_GRACE_TICKS) {
            double launch = FlightPhysics.takeoffCap(prof, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH));
            perTick = Math.max(perTick, launch * slack + MOVE_EPSILON);
        }
        boolean boosting = (t.manualBoost || now < t.boostBrakeUntil) && p.getAbilities().flying;
        double earned = boosting ? Math.max(perTick, ManualBoost.limit(prof) * slack + MOVE_EPSILON) : perTick;
        t.budget = Math.min(t.budget + earned * elapsed, Math.max(perTick * BURST_TICKS, earned * elapsed));

        double moved;
        if (prof.powered() && p.getAbilities().flying) {
            // Flying: every axis is the flight's own move, descent included.
            moved = step.length();
        } else {
            // Falling: gravity's drop up to terminal velocity is free.
            double rise = Math.max(0, step.y);
            moved = Math.sqrt(step.x * step.x + step.z * step.z + rise * rise) + Math.max(0, -step.y - FREE_FALL);
        }
        t.impulse = Math.min(t.impulse, Math.max(FlightConfig.get(FlightConfig.SPIN_ALLOWANCE), impulseAllowance * 2));
        boolean fair = moved <= t.budget + t.impulse;
        // A glide is held to its energy whenever the server sees the player off the ground, whatever the client says
        // about sneaking or gliding. Water, ladders and the Levitation effect lift legitimately, so they reset it.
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
        AxthersHeros.LOGGER.debug("Flight put-back for {}: moved {} > budget {} + impulse {} (per tick {}, earned {}, boosting {}, "
                        + "surge locked {}, flying {}, food {})", p.getGameProfile().getName(), fmt(moved), fmt(t.budget), fmt(t.impulse),
                fmt(perTick), fmt(earned), boosting, locked, p.getAbilities().flying, p.getFoodData().getFoodLevel());
        putBack(p, t, now);
        return false;
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }

    private static void putBack(ServerPlayer p, Track t, long now) {
        Vec3 back = t.fairPos;
        p.connection.teleport(back.x, back.y, back.z, p.getYRot(), p.getXRot());
        t.teleportId = p.connection.awaitingTeleport;
        t.teleportDest = back;
        t.lastPos = back;
        t.budget = 0;
        t.impulse = 0;
        if (++t.violations > FlightConfig.get(FlightConfig.VIOLATIONS_BEFORE_GROUNDING)) {
            t.violations = 0;
            t.groundedUntil = now + GROUNDED_TICKS;
            p.displayClientMessage(Component.translatable("axthers_heros.flight.msg.grounded"), true);
            AxthersHeros.LOGGER.warn("{} flew faster than their flight allows; grounded for {} ticks",
                    p.getGameProfile().getName(), GROUNDED_TICKS);
        }
    }

    /**
     * A glide may trade speed for height and back, never more: a ceiling at the height its energy reaches, which only
     * sinks, and sinks faster the faster the glide goes (70% of what the glide's own drag takes at that speed, plus a
     * small floor), so a client cannot hold a fast glide without paying height for it.
     */
    private static boolean glideFair(ServerPlayer p, Track t, Vec3 step) {
        double speed = step.length();
        double kineticHeight = speed * speed / (2 * FlightPhysics.GRAVITY);
        double reach = p.getY() + kineticHeight * 1.05 + 1.0;
        if (Double.isNaN(t.glideCeiling) || t.offGround < 3) {
            t.glideCeiling = Double.isNaN(t.glideCeiling) ? reach : Math.max(t.glideCeiling, reach);
        } else {
            double drag = FlightPhysics.glideDrag(FlightConfig.get(FlightConfig.GLIDE_LIFT), speed);
            // Kinetic energy falls by about twice the speed's share each tick.
            double loss = GLIDE_MIN_SINK + kineticHeight * 2 * drag * 0.7;
            t.glideCeiling = Math.min(t.glideCeiling - loss, reach);
        }
        return p.getY() <= t.glideCeiling + 0.5;
    }

    /**
     * The water rule: a powered flier may only go from dry air into exposed water through an open dive gate, which the
     * server keeps from its own view of the look. The client's prediction already skims, so a fair client never trips
     * this; a refused move is put back to the last dry position.
     */
    boolean waterFair(ServerPlayer p, Track t, FlightData d, long now) {
        FlightAim aim = FlightAim.unfold(p.getYRot(), p.getXRot(), d.inverted);
        boolean open = t.dive.update(aim.yaw(), aim.pitch(), t.holds(Keys.BACK), now < t.trickUntil);
        if (!WaterSkim.enabled()) return true;
        AABB box = p.getBoundingBox();
        double surface = WaterSkim.surfaceAlong(p.level(), box, Vec3.ZERO);
        double depth = Double.isNaN(surface) ? -1 : surface - box.minY;
        boolean dry = depth < WATER_TOLERANCE;
        // Only the dry position from the previous tick is ever returned to, so a put-back undoes exactly the one move
        // the speed check just accepted. Teleports, server moves, landings and unchecked ticks clear it (forgetWater).
        long check = ++t.waterChecks;
        boolean fresh = t.lastDry != null && t.lastDryAt == check - 1;
        boolean fair = dry || open || !t.wasDry || !fresh;
        if (fair) {
            t.wasDry = dry;
            t.lastDry = dry ? p.position() : null;
            t.lastDryAt = dry ? check : Long.MIN_VALUE;
            return true;
        }
        t.waterPutBacks++;
        t.fairPos = t.lastDry;
        putBack(p, t, now);
        t.forgetWater();
        return false;
    }

    /** Something solid within a hand of the player's feet, by the server's own blocks (not the client's ground flag). */
    private static boolean solidBelow(ServerPlayer p) {
        return nearGround(p, 0.2);
    }

    private static boolean nearGround(ServerPlayer p, double within) {
        return !clearBelow(p, within);
    }

    private static boolean clearBelow(ServerPlayer p, double depth) {
        return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -depth, 0));
    }

    /** Flying into a wall at speed: elytra-style damage for the speed lost above the threshold. */
    private void crash(ServerPlayer p, Track t, Vec3 step) {
        if (!p.horizontalCollision) return;
        double lost = t.lastStep.horizontalDistance() - step.horizontalDistance();
        double threshold = FlightConfig.get(FlightConfig.CRASH_SPEED);
        if (lost <= threshold) return;
        // Onlookers get the beat; the flier predicted its own.
        broadcast(p, EventKind.CRASH, (float) Math.min(FlightPayloads.Event.MAX_STRENGTH, lost), false);
        if (FlightConfig.get(FlightConfig.CRASH_DAMAGE)) {
            float damage = (float) ((lost - threshold) * FlightConfig.get(FlightConfig.CRASH_DAMAGE_PER_SPEED));
            if (damage > 0) p.hurt(p.damageSources().flyIntoWall(), damage);
        }
    }

    /** Touchdown: the beat for onlookers (soft or hard) and damage if enabled. */
    private void land(ServerPlayer p, Track t, boolean powered, int airTicks) {
        if (!powered && airTicks < GLIDE_LANDING_TICKS) return;
        double impact = Math.max(impact(t.lastStep), impact(t.prevStep));
        double hardAt = FlightConfig.get(FlightConfig.HARD_LANDING_SPEED);
        boolean hard = impact >= hardAt;
        broadcast(p, hard ? EventKind.LAND_HARD : EventKind.LAND, (float) Math.min(FlightPayloads.Event.MAX_STRENGTH, impact), false);
        if (hard && FlightConfig.get(FlightConfig.HARD_LANDING_DAMAGE) && !p.isCreative()) {
            p.hurt(p.damageSources().fall(), (float) ((impact - hardAt) * HARD_LANDING_DAMAGE_PER_SPEED));
        }
    }

    private static double impact(Vec3 step) {
        return FlightPhysics.landingImpact(step);
    }

    private static void endBoost(ServerPlayer p, Track t) {
        if (!t.manualBoost) return;
        t.manualBoost = false;
        // The boost's speed stays allowed while the client brakes out of it.
        t.boostBrakeUntil = p.level().getGameTime() + ManualBoost.BRAKE_TICKS + 10;
    }

    private static void sonicBoom(ServerPlayer p, SonicPower power, Vec3 direction, boolean manual) {
        Vec3 center = p.position().add(0, p.getBbHeight() * 0.30, 0);
        FlightPayloads.SonicBoom boom = new FlightPayloads.SonicBoom(p.getId(), power, center, direction, manual);
        CoreNet.forPlayersNear(p.serverLevel(), center, BOOM_RADIUS, observer -> CoreNet.send(observer, boom));
    }

    /** Sends a beat to everyone nearby; to the flier too only when {@code self} (it predicted the rest). */
    private void broadcast(ServerPlayer p, EventKind kind, float strength, boolean self) {
        CustomPacketPayload beat = new FlightPayloads.Event(p.getId(), kind, strength, p.getX(), p.getY(), p.getZ());
        CoreNet.forPlayersNear(p.serverLevel(), p.position(), BEAT_RADIUS, observer -> {
            if (self || observer != p) CoreNet.send(observer, beat);
        });
    }
}
