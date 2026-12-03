package com.axther.heros.core.client.flight;

import com.axther.heros.core.client.fx.ClientFx;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightInput;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.FlightPhysics;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightStyle;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Abilities;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.MovementInputUpdateEvent;
import net.neoforged.neoforge.client.network.ClientPacketDistributor;
import org.jspecify.annotations.Nullable;

/**
 * Client prediction of the local player's flight. Runs {@link FlightPhysics} on the player's own keys and look in
 * {@link MovementInputUpdateEvent} (after the keys are read, before vanilla moves the player) and hands vanilla the
 * velocity to move by; vanilla's own flight push is switched off for the duration by zeroing the client copy of the
 * flying speed. After the move, collisions are fed back into the body so walls stop it and the ground lands it, and
 * anything that pushed the player between ticks (a blow, a blast, a launch) is folded into the body, which staggers.
 * Movement stays client-authoritative, so flight answers the keys on the same frame at any ping; the server holds
 * every report to the fastest the model can move (see {@code FlightManager}).
 */
public final class FlightController {
    private FlightController() {}

    public static final FlightBody BODY = new FlightBody();
    private static boolean engaged;
    private static boolean powered;
    private static Identifier source = FlightData.NONE;
    private static @Nullable FlightProfile profile;
    private static float savedFlyingSpeed = -1;
    private static @Nullable Vec3 lastPos;
    private static Vec3 lastVelocity = Vec3.ZERO;
    /** The player's velocity at the end of the last tick: anything that changed it before this tick pushed us. */
    private static @Nullable Vec3 postMove;
    private static FlightInput lastInput = FlightInput.IDLE;
    /** Style chosen on this client and not yet confirmed by the server (null: none pending). */
    private static @Nullable FlightStyle pendingStyle;
    private static int engagedTicks;
    /** The back key was held last tick (a hard stop flares as it goes down). */
    private static boolean backHeld;

    public static boolean engaged() {
        return engaged;
    }

    public static boolean powered() {
        return engaged && powered;
    }

    public static @Nullable FlightProfile profile() {
        return engaged ? profile : null;
    }

    public static Identifier source() {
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

    /** The flight style key: flip between steady and sway, predicted here, confirmed by the server. */
    public static void toggleStyle(LocalPlayer p) {
        FlightData d = FlightManager.data(p);
        if (!d.active()) return;
        FlightStyle next = style(d).next();
        pendingStyle = next;
        ClientPacketDistributor.sendToServer(new FlightPayloads.StyleRequest(next));
        FlightAudio.style(p, next);
        FlightHud.styleChanged(next);
        FlightHud.coachUsed(FlightHud.Control.STYLE);
    }

    // ------------------------------------------------------------------ the step

    public static void onMovementInput(MovementInputUpdateEvent e) {
        if (!(e.getEntity() instanceof LocalPlayer p)) return;
        FlightData d = FlightManager.data(p);
        Identifier src = FlightConfig.get(FlightConfig.ENABLED) ? d.source : FlightData.NONE;
        if (FlightData.NONE.equals(src)) {
            if (engaged) disengage(p);
            return;
        }
        FlightProfile prof = FlightProfile.of(src);
        Input keys = e.getInput().keyPresses;
        boolean busy = p.isPassenger() || p.isSpectator() || p.isSleeping() || !p.isAlive() || p.isFallFlying();
        boolean want;
        if (prof.powered()) {
            want = p.getAbilities().flying && !busy;
        } else {
            // a glide opens on intent (jump held over 2 blocks of air) or a real fall (falling fast with 6 blocks of
            // clear air below); never inside an ordinary jump or off a small ledge (the server mirrors this rule)
            boolean falling = !busy && !p.onGround() && !p.getAbilities().flying && !p.isInWater() && !keys.shift();
            double vy = p.getDeltaMovement().y;
            boolean opens = (vy < -0.5 && clearBelow(p, 6.0)) || (keys.jump() && vy < -0.1 && clearBelow(p, 2.0));
            want = falling && (engaged || opens);
        }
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
        boolean sprint = (p.isSprinting() || keys.sprint()) && !d.surgeLocked;
        FlightInput in = FlightInput.of(keys, sprint, p.getYRot(), p.getXRot(), style(d));
        if (d.surgeLocked && in.surge()) in = new FlightInput(in.forward(), in.strafe(), in.vertical(), false, in.yaw(), in.pitch(), in.style());
        lastInput = in;
        coach(in, p);
        // a hard stop: the back key going down at speed flares the body (others see it from the server's beat)
        boolean back = in.forward() < 0;
        if (back && !backHeld && powered && BODY.horizontalSpeed() > prof.cruise() * 0.7) FlightPoses.brake(p.getId());
        backHeld = back;
        float surgeBefore = BODY.surge;
        int takeoffBefore = BODY.takeoff;
        FlightPhysics.step(prof, BODY, in, FlightConfig.get(FlightConfig.TAKEOFF_STRENGTH));
        // the launch: the FOV punch is timed so its peak lands on the top of the rise
        if (takeoffBefore == FlightPhysics.TAKEOFF_WINDUP) FlightCamera.takeoffPunch();
        if (surgeBefore <= 0f && BODY.surge > 0f) FlightAudio.surgeStart(p);
        if (!BODY.burst && prof.canSurge() && BODY.surge >= FlightPhysics.BURST_AT && BODY.speed() >= prof.surge() * 0.93) {
            BODY.burst = true;
            FlightFx.burst(p, BODY.velocity());
            FlightAudio.burst(p);
            FlightCamera.burstPunch();
        }
        p.setDeltaMovement(BODY.velocity());
        engagedTicks++;
    }

    /**
     * A blow, a blast or a launch reaches the client as a change to the player's velocity between ticks: fold it into
     * the body (which staggers and rolls with it) instead of overwriting it, so a hit knocks a flier off its line.
     */
    private static void foldPushes(LocalPlayer p) {
        Vec3 before = postMove;
        postMove = null;
        if (before == null || engagedTicks == 0) return;
        // a position packet between the ticks (a put-back, a teleport) moved the player: a correction, not a blow
        boolean moved = lastPos != null && p.position().distanceToSqr(lastPos) > 1e-6;
        Vec3 push = FlightPhysics.pushFrom(before, p.getDeltaMovement(), moved);
        if (push.lengthSqr() == 0) return;
        FlightPhysics.knock(BODY, push);
        if (push.length() > 0.12) {
            FlightCamera.hitJolt((float) push.length());
            // the view kicks toward the side the blow came from
            double side = BODY.horizontalSpeed() > 1e-3 ? (push.x * -BODY.vz + push.z * BODY.vx) / BODY.horizontalSpeed() : 0;
            FlightCamera.hitRoll((float) side);
        }
    }

    /** After vanilla moved the player: walls and floors take their share of the body's velocity. */
    public static void afterTick(LocalPlayer p) {
        postMove = engaged ? p.getDeltaMovement() : null;
        Vec3 pos = p.position();
        if (engaged && lastPos != null) {
            Vec3 actual = pos.subtract(lastPos);
            lastVelocity = BODY.velocity();
            if (actual.lengthSqr() > 16 * 16) {
                // the server put us somewhere else (a teleport, a correction): start from rest there
                BODY.reset(Vec3.ZERO);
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

    private static void engage(LocalPlayer p, FlightProfile prof, Identifier src) {
        engaged = true;
        engagedTicks = 0;
        powered = prof.powered();
        profile = prof;
        source = src;
        BODY.reset(p.getDeltaMovement());
        lastPos = p.position();
        if (powered && nearGround(p, 1.3)) {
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
        restoreVanillaFlight(p.getAbilities());
        // a short glide (a hop off a ledge) is not a landing worth a beat
        if (p.onGround() && (powered || engagedTicks >= 20)) {
            Vec3 v = lastVelocity;
            double impact = Math.max(-v.y, 0) + v.horizontalDistance() * 0.5;
            boolean hard = impact >= FlightConfig.get(FlightConfig.HARD_LANDING_SPEED);
            float strength = (float) Math.min(2, impact);
            FlightFx.land(p, source, hard, strength);
            FlightAudio.land(p, source, hard, strength);
            FlightPoses.event(p.getId(), hard ? FlightPayloads.EventKind.LAND_HARD : FlightPayloads.EventKind.LAND, strength);
            if (hard) {
                FlightCamera.landingDip(strength);
                // one shared hitch: the world holds for a beat as the body hits
                if (FlightClientConfig.get(FlightClientConfig.LANDING_HITCH)) ClientFx.hitStop(2);
            }
        }
        postMove = null;
        BODY.reset(Vec3.ZERO);
        lastVelocity = Vec3.ZERO;
        lastInput = FlightInput.IDLE;
        FlightHud.flightEnded();
    }

    /** Vanilla's own flight push (the WASD acceleration and the jump and sneak lift) would stack on ours: mute it. */
    private static void muteVanillaFlight(Abilities a) {
        if (a.getFlyingSpeed() != 0f) {
            savedFlyingSpeed = a.getFlyingSpeed();
            a.setFlyingSpeed(0f);
        }
    }

    private static void restoreVanillaFlight(Abilities a) {
        if (savedFlyingSpeed >= 0 && a.getFlyingSpeed() == 0f) a.setFlyingSpeed(savedFlyingSpeed);
        savedFlyingSpeed = -1;
    }

    private static boolean clearBelow(LocalPlayer p, double depth) {
        return p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -depth, 0));
    }

    private static boolean nearGround(LocalPlayer p, double within) {
        return p.onGround() || !p.level().noCollision(p, p.getBoundingBox().expandTowards(0, -within, 0));
    }

    private static void coach(FlightInput in, LocalPlayer p) {
        if (in.forward() > 0) FlightHud.coachUsed(FlightHud.Control.FORWARD);
        if (in.surge()) FlightHud.coachUsed(FlightHud.Control.SURGE);
        if (Math.abs(p.getYRot() - p.yRotO) > 4 || Math.abs(p.getXRot() - p.xRotO) > 4) FlightHud.coachUsed(FlightHud.Control.LOOK);
        if (in.vertical() != 0) FlightHud.coachUsed(FlightHud.Control.RISE);
    }

    public static void reset() {
        engaged = false;
        savedFlyingSpeed = -1;
        pendingStyle = null;
        lastPos = null;
        postMove = null;
        BODY.reset(Vec3.ZERO);
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) restoreVanillaFlight(mc.player.getAbilities());
    }
}
