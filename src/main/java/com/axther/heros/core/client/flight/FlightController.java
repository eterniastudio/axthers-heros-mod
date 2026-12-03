package com.axther.heros.core.client.flight;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.flight.FlightAim;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightHitbox;
import com.axther.heros.core.flight.FlightInput;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightStyle;
import com.axther.heros.core.flight.WaterSkim;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

/**
 * Client prediction of the local player's flight. {@link FlightPhysics} runs on the player's own keys and look in
 * {@link MovementInputUpdateEvent} (after the keys are read, before vanilla moves the player) and vanilla is handed the
 * velocity to move by; vanilla's own flight push is muted meanwhile. After the move, collisions feed back into the body
 * (walls stop it, floors land it), and anything that pushed the player between ticks is folded in as a blow.
 * Movement stays client-authoritative, so flight answers the keys on the same frame at any ping; the server bounds
 * every report by what the model can do.
 */
public final class FlightController {
    private FlightController() {}

    public static final FlightBody BODY = new FlightBody();

    /** A move longer than this (blocks) between ticks was a teleport or a correction, not flight. */
    private static final double TELEPORT_DISTANCE = 16;
    /** A push between ticks stronger than this (blocks/tick) jolts the camera. */
    private static final double FELT_PUSH = 0.12;
    /** Gliding: clear air (blocks) below a real fall, and below a jump held to open the glide on purpose. */
    private static final double GLIDE_FALL_CLEARANCE = 6, GLIDE_JUMP_CLEARANCE = 2;
    /** Unpowered flights shorter than this (ticks) end without a landing beat: a hop off a ledge. */
    private static final int MIN_GLIDE_FOR_LANDING = 20;

    private static boolean engaged, powered;
    private static ResourceLocation source = FlightData.NONE;
    private static @Nullable FlightProfile profile;
    private static int engagedTicks;
    private static FlightInput lastInput = FlightInput.IDLE;
    /** Style chosen here and not yet confirmed by the server (null: none pending). */
    private static @Nullable FlightStyle pendingStyle;

    /** The local dive gate; the server keeps its own copy of the same rule. */
    private static final WaterSkim.Gate DIVE = new WaterSkim.Gate();
    /** This tick's skim: the surface under the flier (NaN: none) and whether the skim shaped the move. */
    private static double skimSurface = Double.NaN;
    private static boolean skimming;
    /** Flight was handed over to swimming by a dive; breaking the surface with jump held takes off again. */
    private static boolean divedIn;
    private static int dryTicks;
    /** Flight was just resumed from the water: the next engage bursts clear of it. */
    private static boolean breaching;
    /** Ticks out of the water after which surfacing no longer resumes flight. */
    private static final int BREACH_GRACE = 12;

    private static float savedFlyingSpeed = -1;
    private static byte sentKeys = -1;
    private static boolean backHeld;

    private static @Nullable Vec3 lastPos;
    private static Vec3 lastVelocity = Vec3.ZERO;
    /** The player's velocity at the end of the last tick: anything that changed it before this tick pushed us. */
    private static @Nullable Vec3 postMove;

    // ------------------------------------------------------------------ state

    public static boolean engaged() {
        return engaged;
    }

    public static boolean powered() {
        return engaged && powered;
    }

    public static @Nullable FlightProfile profile() {
        return engaged ? profile : null;
    }

    public static ResourceLocation source() {
        return engaged ? source : FlightData.NONE;
    }

    public static FlightInput lastInput() {
        return lastInput;
    }

    public static int engagedTicks() {
        return engaged ? engagedTicks : 0;
    }

    /** The style flying right now: the one just chosen here, else the server's. */
    public static FlightStyle style(FlightData d) {
        if (pendingStyle != null && pendingStyle == d.style) pendingStyle = null;
        return pendingStyle != null ? pendingStyle : d.style;
    }

    /** The style key: flip between Steady and Fluent, predicted here and confirmed by the server. */
    public static void toggleStyle(LocalPlayer p) {
        FlightData d = FlightManager.data(p);
        if (!d.active()) return;
        FlightStyle next = style(d).next();
        pendingStyle = next;
        PacketDistributor.sendToServer(new FlightPayloads.StyleRequest(next));
        FlightAudio.style(p, next);
        FlightHud.styleChanged(next);
        FlightHud.coachUsed(FlightHud.Control.STYLE);
    }

    /** A gentle scrape along the floor continues as a skim; a deliberate descent still lands. */
    public static boolean skimmingFloor(LocalPlayer p) {
        return engaged && FlightHitbox.compact(p) && lastInput.vertical() >= 0 && BODY.vy >= -0.075;
    }

    // ------------------------------------------------------------------ the step

    public static void onMovementInput(MovementInputUpdateEvent e) {
        if (!(e.getEntity() instanceof LocalPlayer p)) return;
        FlightHitbox.refresh(p);
        FlightData d = FlightManager.data(p);
        ResourceLocation src = FlightConfig.get(FlightConfig.ENABLED) ? d.source : FlightData.NONE;
        if (FlightData.NONE.equals(src)) {
            sentKeys = -1;
            if (engaged) disengage(p);
            return;
        }
        FlightProfile prof = FlightProfile.of(src);
        Input keys = e.getInput();
        boolean sprintHeld = p.isSprinting() || Minecraft.getInstance().options.keySprint.isDown();
        Aerobatics.beforeMove(p);
        sendKeys(keys, sprintHeld, Aerobatics.inverted(p));

        waterHandoff(p, d, prof, keys);
        boolean want = wantsFlight(p, prof, keys);
        if (want && !engaged) engage(p, prof, src);
        else if (!want && engaged) {
            disengage(p);
            return;
        }
        if (!engaged) return;

        source = src;
        profile = prof;
        powered = prof.powered();
        if (powered) muteVanillaFlight(p.getAbilities());
        foldPushes(p);
        BODY.grounded = p.onGround();

        FlightInput in = readInput(p, d, keys, sprintHeld && !d.surgeLocked);
        lastInput = in;
        coach(in, p);
        flareOnHardStop(p, prof, in);

        float surgeBefore = BODY.surge;
        int takeoffBefore = BODY.takeoff;
        double speedBefore = BODY.speed();
        FlightPhysics.move(prof, BODY, in, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH));
        // the launch punch is timed so its peak lands on the top of the rise
        if (takeoffBefore == FlightPhysics.TAKEOFF_WINDUP) FlightCamera.takeoffPunch();
        if (surgeBefore <= 0f && BODY.surge > 0f) FlightAudio.surgeStart(p);
        Aerobatics.afterPhysics(p, BODY, speedBefore);
        skim(p, in);
        FlightPhysics.bank(prof, BODY, in);
        p.setDeltaMovement(BODY.velocity());
        engagedTicks++;
    }

    /**
     * A dive hands powered flight to vanilla swimming once the head is under (no high-speed flight under water, and
     * breath runs out as usual); surfacing with jump held after such a dive takes off again. Both are ordinary ability
     * changes the server accepts from a player who may fly.
     */
    private static void waterHandoff(LocalPlayer p, FlightData d, FlightProfile prof, Input keys) {
        Abilities a = p.getAbilities();
        if (!prof.powered()) {
            divedIn = false;
            return;
        }
        if (engaged && a.flying && p.isUnderWater()) {
            a.flying = false;
            p.onUpdateAbilities();
            divedIn = true;
            dryTicks = 0;
            return;
        }
        if (!divedIn) return;
        // a swimmer kicking up at the surface leaps clear for a moment: that still counts as surfacing
        dryTicks = p.isInWater() ? 0 : dryTicks + 1;
        if (!a.flying && !p.isUnderWater() && dryTicks < BREACH_GRACE && keys.jumping && p.mayFly() && d.active()) {
            a.flying = true;
            p.onUpdateAbilities();
            divedIn = false;
            breaching = true;
        } else if (dryTicks >= BREACH_GRACE || (p.onGround() && !p.isInWater())) {
            // out of the water some other way (climbed onto a bank): the breach no longer applies
            divedIn = false;
        }
    }

    /** Folds the water skim into this tick's velocity (see {@link WaterSkim}). */
    private static void skim(LocalPlayer p, FlightInput in) {
        boolean dive = DIVE.update(in.yaw(), in.pitch(), in.forward() < 0, Aerobatics.trick(p) != null);
        if (!powered || !WaterSkim.enabled()) {
            skimSurface = Double.NaN;
            skimming = false;
            return;
        }
        double before = heightAboveWater(p);
        WaterSkim.Result r = WaterSkim.constrain(p.level(), p.getBoundingBox(), BODY.velocity(), dive, WaterSkim.clearance());
        BODY.setVelocity(r.velocity());
        skimSurface = r.surface();
        skimming = r.skimming();
        // the dive breaks the surface this tick: the splash belongs to the moment of contact, not the head going under
        double after = Double.isNaN(skimSurface) ? Double.NaN : p.getBoundingBox().minY + BODY.vy - skimSurface;
        if (dive && before > 0 && after <= 0) {
            float speed = (float) BODY.speed();
            FlightFx.waterEntry(p, speed);
            FlightPoses.event(p.getId(), FlightPayloads.EventKind.WATER_ENTRY, Math.min(2f, speed));
        }
    }

    /** The local flier is held up by the water this tick. */
    public static boolean skimmingWater() {
        return engaged && skimming;
    }

    /** Height of the local flier's hitbox above the water under it, or NaN over no water. */
    public static double heightAboveWater(LocalPlayer p) {
        return engaged && !Double.isNaN(skimSurface) ? p.getBoundingBox().minY - skimSurface : Double.NaN;
    }

    /** The dive gate is open: the next descent goes into the water. */
    public static boolean diveOpen() {
        return engaged && DIVE.open();
    }

    private static void sendKeys(Input keys, boolean sprint, boolean inverted) {
        byte mask = FlightPayloads.Keys.mask(keys.up, keys.down, keys.jumping, sprint, inverted);
        if (mask == sentKeys) return;
        PacketDistributor.sendToServer(new FlightPayloads.Keys(mask));
        sentKeys = mask;
    }

    /**
     * Powered flight follows the flying flag. A glide opens on intent (jump held over 2 blocks of air) or a real fall
     * (falling fast over 6 blocks of air), never inside an ordinary jump or off a small ledge; the server mirrors this.
     */
    private static boolean wantsFlight(LocalPlayer p, FlightProfile prof, Input keys) {
        boolean busy = p.isPassenger() || p.isSpectator() || p.isSleeping() || !p.isAlive() || p.isFallFlying();
        if (prof.powered()) return p.getAbilities().flying && !busy;
        boolean falling = !busy && !p.onGround() && !p.getAbilities().flying && !p.isInWater() && !keys.shiftKeyDown;
        double vy = p.getDeltaMovement().y;
        boolean opens = (vy < -0.5 && clearBelow(p, GLIDE_FALL_CLEARANCE))
                || (keys.jumping && vy < -0.1 && clearBelow(p, GLIDE_JUMP_CLEARANCE));
        return falling && (engaged || opens);
    }

    private static FlightInput readInput(LocalPlayer p, FlightData d, Input keys, boolean surge) {
        FlightAim aim = FlightAim.unfold(p.getYRot(), p.getXRot(), Aerobatics.inverted(p));
        return new FlightInput(axis(keys.up, keys.down), axis(keys.right, keys.left), axis(keys.jumping, keys.shiftKeyDown),
                surge, aim.yaw(), aim.pitch(), style(d));
    }

    private static float axis(boolean positive, boolean negative) {
        return (positive ? 1 : 0) - (negative ? 1 : 0);
    }

    /** The back key going down at speed flares the body (observers see it from the server's beat). */
    private static void flareOnHardStop(LocalPlayer p, FlightProfile prof, FlightInput in) {
        boolean back = in.forward() < 0;
        if (back && !backHeld && powered && BODY.horizontalSpeed() > prof.cruise() * 0.7) FlightPoses.brake(p.getId());
        backHeld = back;
    }

    /**
     * A blow, a blast or a launch reaches the client as a change to the player's velocity between ticks: fold it into
     * the body (which staggers and rolls with it) instead of overwriting it, so a hit knocks a flier off its line.
     */
    private static void foldPushes(LocalPlayer p) {
        Vec3 before = postMove;
        postMove = null;
        if (before == null || engagedTicks == 0) return;
        // a position packet between the ticks (a put-back, a teleport) is a correction, not a blow
        boolean moved = lastPos != null && p.position().distanceToSqr(lastPos) > 1e-6;
        Vec3 push = FlightPhysics.pushFrom(before, p.getDeltaMovement(), moved);
        if (push.lengthSqr() == 0) return;
        FlightPhysics.knock(BODY, push);
        double strength = push.length();
        if (strength <= FELT_PUSH) return;
        FlightCamera.hitJolt((float) strength);
        // the view kicks toward the side the blow came from
        double hs = BODY.horizontalSpeed();
        double side = hs > 1e-3 ? (push.x * -BODY.vz + push.z * BODY.vx) / hs : 0;
        FlightCamera.hitRoll((float) side);
    }

    /** After vanilla moved the player: walls and floors take their share of the body's velocity. */
    public static void afterTick(LocalPlayer p) {
        FlightHitbox.refresh(p);
        postMove = engaged ? p.getDeltaMovement() : null;
        Vec3 pos = p.position();
        if (engaged && lastPos != null) {
            Vec3 actual = pos.subtract(lastPos);
            lastVelocity = BODY.velocity();
            if (actual.lengthSqr() > TELEPORT_DISTANCE * TELEPORT_DISTANCE) {
                // the server put us somewhere else: start from rest there
                BODY.reset(Vec3.ZERO);
                Aerobatics.clearLocal();
            } else {
                if (p.horizontalCollision) {
                    double lost = BODY.horizontalSpeed() - actual.horizontalDistance();
                    if (lost > FlightConfig.get(FlightConfig.CRASH_SPEED)) FlightFx.crash(p, (float) lost);
                    BODY.vx = actual.x;
                    BODY.vz = actual.z;
                }
                if (p.verticalCollision) BODY.vy = actual.y;
            }
        }
        lastPos = pos;
    }

    // ------------------------------------------------------------------ engage / disengage

    private static void engage(LocalPlayer p, FlightProfile prof, ResourceLocation src) {
        engaged = true;
        engagedTicks = 0;
        powered = prof.powered();
        profile = prof;
        source = src;
        BODY.reset(p.getDeltaMovement());
        DIVE.reset();
        boolean fromWater = powered && (p.isInWater() || breaching);
        if (fromWater) {
            breaching = false;
            // flight resumed as the head broke the surface: burst clear of the water
            BODY.vy = Math.max(BODY.vy, 0.55);
            FlightFx.waterExit(p);
            FlightPoses.event(p.getId(), FlightPayloads.EventKind.WATER_EXIT, 1f);
        }
        lastPos = p.position();
        boolean roomAbove = p.level().noCollision(p, p.getBoundingBox().expandTowards(0, 0.5, 0));
        // a double-tap of jump engages near the top of the jump, so the takeoff counts up to a jump's height and a bit;
        // bursting out of the water is its own beat, even over a shallow bed
        if (!fromWater && powered && nearGround(p, TAKEOFF_HEIGHT) && roomAbove) {
            BODY.takeoff = 0;
            BODY.grounded = p.onGround();
            FlightFx.takeoff(p, src, 1f);
            FlightAudio.takeoff(p, src);
            FlightPoses.event(p.getId(), FlightPayloads.EventKind.TAKEOFF, 1f);
        }
        FlightHud.flightStarted(prof);
    }

    private static void disengage(LocalPlayer p) {
        engaged = false;
        Aerobatics.clearLocal();
        restoreVanillaFlight(p.getAbilities());
        if (p.onGround() && (powered || engagedTicks >= MIN_GLIDE_FOR_LANDING)) land(p);
        if (powered && p.isInWater()) {
            // a dive handed over to swimming: keep a fast, bounded share of the dive's way into the water
            Vec3 v = BODY.velocity();
            double speed = v.length();
            p.setDeltaMovement(speed > 1.2 ? v.scale(1.2 / speed) : v);
        }
        postMove = null;
        BODY.reset(Vec3.ZERO);
        lastVelocity = Vec3.ZERO;
        lastInput = FlightInput.IDLE;
        FlightHud.flightEnded();
    }

    /** Touchdown, predicted: the beat plays now instead of a round trip later. */
    private static void land(LocalPlayer p) {
        Vec3 v = lastVelocity;
        double impact = FlightPhysics.landingImpact(v);
        boolean hard = impact >= FlightConfig.get(FlightConfig.HARD_LANDING_SPEED);
        float strength = (float) Math.min(2, impact);
        FlightFx.land(p, source, hard, strength);
        FlightAudio.land(p, source, hard, strength);
        FlightPoses.event(p.getId(), hard ? FlightPayloads.EventKind.LAND_HARD : FlightPayloads.EventKind.LAND, strength);
        if (!hard) return;
        FlightCamera.landingDip(strength);
        // the world holds for a beat as the body hits
        if (FlightClientConfig.get(FlightClientConfig.LANDING_HITCH)) ClientFx.hitStop(2);
    }

    /** Vanilla's own flight push (WASD acceleration, jump and sneak lift) would stack on ours: mute it. */
    private static void muteVanillaFlight(Abilities a) {
        if (a.getFlyingSpeed() == 0f) return;
        savedFlyingSpeed = a.getFlyingSpeed();
        a.setFlyingSpeed(0f);
    }

    private static void restoreVanillaFlight(Abilities a) {
        if (savedFlyingSpeed >= 0 && a.getFlyingSpeed() == 0f) a.setFlyingSpeed(savedFlyingSpeed);
        savedFlyingSpeed = -1;
    }

    private static boolean clearBelow(LocalPlayer p, double depth) {
        return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -depth, 0));
    }

    /** Ground within this many blocks below makes engaging flight a takeoff, the same height the server uses for the beat it sends others. */
    private static final double TAKEOFF_HEIGHT = 2.5;

    private static boolean nearGround(LocalPlayer p, double within) {
        return p.onGround() || !clearBelow(p, within);
    }

    private static void coach(FlightInput in, LocalPlayer p) {
        if (in.forward() > 0) FlightHud.coachUsed(FlightHud.Control.FORWARD);
        if (in.surge()) FlightHud.coachUsed(FlightHud.Control.SURGE);
        if (Math.abs(p.getYRot() - p.yRotO) > 4 || Math.abs(p.getXRot() - p.xRotO) > 4) FlightHud.coachUsed(FlightHud.Control.LOOK);
        if (in.vertical() != 0) FlightHud.coachUsed(FlightHud.Control.RISE);
    }

    public static void reset() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) restoreVanillaFlight(mc.player.getAbilities());
        engaged = powered = false;
        savedFlyingSpeed = -1;
        sentKeys = -1;
        backHeld = false;
        engagedTicks = 0;
        source = FlightData.NONE;
        profile = null;
        lastVelocity = Vec3.ZERO;
        lastInput = FlightInput.IDLE;
        pendingStyle = null;
        DIVE.reset();
        skimSurface = Double.NaN;
        skimming = false;
        divedIn = false;
        breaching = false;
        lastPos = null;
        postMove = null;
        BODY.reset(Vec3.ZERO);
    }
}
