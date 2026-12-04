package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.FlightAim;
import com.axther.heros.core.flight.FlightBody;
import com.axther.heros.core.flight.FlightHitbox;
import com.axther.heros.core.flight.FlightInput;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightPayloads;
import com.axther.heros.core.flight.ManualBoost;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Hero aerobatics: flips and barrel rolls (R), the manual sonic boom (B) and its brake, and the unfolded aim that lets a
 * pilot pitch straight through the vertical into inverted flight. Every trick rotates about the pilot's current aim, so
 * mouse steering stays live throughout. First person turns 1:1 with the mouse; the chase camera's softer framing of the
 * same motion lives in {@link FlightCamera}.
 */
public final class Aerobatics {
    private Aerobatics() {}

    /** Vanilla's mouse-to-degrees factor (Entity#turn). */
    private static final float MOUSE_DEGREES = 0.15f;
    /** Chase camera: how much of a flip's pitch and a roll's roll it shows, at the trick's midpoint. */
    private static final float CHASE_FLIP_ACCENT = 24f, CHASE_ROLL_ACCENT = 31f;
    /** Sideways swing of a barrel roll's path at its midpoint (share of the speed). */
    private static final double ROLL_SWING = 0.34;

    private record Spin(AirAction kind, int start) {
        float age(Player p, float pt) {
            return p.tickCount - start - 1 + pt;
        }
    }

    private static final Map<Player, Spin> SPINS = new WeakHashMap<>();

    // The local pilot's unfolded aim.
    private static @Nullable LocalPlayer owner;
    private static boolean inverted;
    private static @Nullable FlightAim previousAim;
    /** Flip pitch already turned into the player's real rotation (this tick and last). */
    private static float applied, previousApplied;

    // The manual boom.
    private static boolean boostHeld;
    private static int brakeTicks, boostFlash;
    private static double boostSpeed, brakeEntry;
    private static Vec3 boostDirection = Vec3.ZERO;
    private static int clientTicks, boostFiredAt = Integer.MIN_VALUE / 2;
    private static final List<Runnable> BOOST_LISTENERS = new CopyOnWriteArrayList<>();

    // ------------------------------------------------------------------ queries

    public static boolean inverted(Player p) {
        return p instanceof LocalPlayer ? p == owner && inverted : FlightManager.data(p).inverted;
    }

    /** The trick a flier is running, or null (an expired one is dropped here). */
    public static @Nullable AirAction trick(Player p) {
        Spin s = SPINS.get(p);
        if (s == null) return null;
        if (s.age(p, 1f) > AirAction.SPIN_TICKS || !FlightManager.data(p).airborne || !p.isAlive()) {
            SPINS.remove(p);
            return null;
        }
        return s.kind;
    }

    static float trickAge(Player p, float pt) {
        Spin s = SPINS.get(p);
        return s == null ? 0f : s.age(p, pt);
    }

    /** A barrel roll's roll angle, degrees (0 for a flip or no trick). */
    static float trickRoll(Player p, float pt) {
        Spin s = SPINS.get(p);
        return s == null || s.kind.flip() ? 0f : s.kind.angle(s.age(p, pt));
    }

    /** 0..1: the HUD and camera share of a manual boom (held, plus the flash as it fires). */
    static float boostIntensity() {
        float flash = ManualBoost.strength(boostFlash);
        return boostHeld ? 0.74f + 0.26f * flash : flash * 0.5f;
    }

    /**
     * A manual boost is carrying this flier: the local pilot's own boost state, or for anyone else, travel clearly past
     * the ordinary speed cap, which only a boost lifts.
     */
    public static boolean boosting(Player p, double speed) {
        if (p instanceof LocalPlayer) return p == owner && boostHeld;
        return speed > com.axther.heros.core.flight.FlightConfig.get(com.axther.heros.core.flight.FlightConfig.SPEED_LIMIT) * 1.1;
    }

    /** True during the client tick in which the local pilot's manual boom started. */
    public static boolean boostFired() {
        return boostFiredAt == clientTicks;
    }

    /** Ticks (with partial) since the local pilot's last manual boom started, or {@link Float#MAX_VALUE} if none. */
    public static float ticksSinceBoost(float partialTick) {
        int age = clientTicks - boostFiredAt;
        return age < 0 || age > 1_000_000 ? Float.MAX_VALUE : age + partialTick;
    }

    /** Called once on the client thread whenever the local pilot's manual boom starts. */
    public static void onBoost(Runnable listener) {
        BOOST_LISTENERS.add(listener);
    }

    // ------------------------------------------------------------------ network

    public static void start(FlightPayloads.ActionStarted msg) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(msg.entity()) instanceof Player p)) return;
        if (p instanceof LocalPlayer local && !flying(local)) return;
        switch (msg.action()) {
            case BOOM -> {
                if (p == mc.player && !FlightManager.data(p).surgeLocked) startBoost(mc.player);
            }
            case END_BOOST -> {}
            default -> {
                SPINS.put(p, new Spin(msg.action(), p.tickCount));
                if (p == mc.player) {
                    owner = mc.player;
                    applied = previousApplied = 0;
                }
            }
        }
    }

    private static void startBoost(LocalPlayer p) {
        owner = p;
        FlightBody body = FlightController.BODY;
        // a boost never slows a flier already past its speed
        boostSpeed = Math.max(ManualBoost.limit(FlightController.profile()), body.speed());
        boostDirection = body.speed() < 0.05 ? p.getLookAngle() : body.velocity().normalize();
        boostHeld = true;
        brakeTicks = 0;
        boostFlash = ManualBoost.FLASH_TICKS;
        // packets land before the client tick: the boom belongs to the tick about to run
        boostFiredAt = clientTicks + 1;
        BOOST_LISTENERS.forEach(Runnable::run);
    }

    // ------------------------------------------------------------------ local aim

    private static boolean flying(LocalPlayer p) {
        return FlightController.powered() && FlightService.HERO.equals(FlightController.source())
                && p == Minecraft.getInstance().player && p.getAbilities().flying && !p.onGround()
                && !p.isInWater() && !p.isPassenger() && p.isAlive();
    }

    static FlightAim aim(Player p) {
        return FlightAim.unfold(p.getYRot(), p.getXRot(), inverted(p));
    }

    /**
     * The local pilot's view this frame: the aim interpolated through either pole, plus the part of a flip the tick
     * has not yet turned into the player's rotation (the chase camera shows only an accent of it). Null when the
     * vanilla camera should be left alone.
     */
    static @Nullable FlightAim cameraAim(LocalPlayer p, float pt, boolean chase) {
        if (owner != p || previousAim == null || !flying(p)) return null;
        FlightAim view = previousAim.interpolate(aim(p), pt);
        Spin spin = SPINS.get(p);
        if (spin == null || !spin.kind.flip()) return view;
        float age = spin.age(p, pt);
        float turn = chase ? accent(spin.kind, age, CHASE_FLIP_ACCENT) : spin.kind.angle(age);
        return view.turn(0, turn - Mth.lerp(pt, previousApplied, applied));
    }

    public static float cameraRoll(LocalPlayer p, float pt) {
        return cameraRoll(p, pt, false);
    }

    static float cameraRoll(LocalPlayer p, float pt, boolean chase) {
        Spin spin = SPINS.get(p);
        if (spin == null || spin.kind.flip()) return 0f;
        float age = spin.age(p, pt);
        return chase ? accent(spin.kind, age, CHASE_ROLL_ACCENT) : spin.kind.angle(age);
    }

    /** A bell-shaped share of a trick for the chase camera: it suggests the rotation without spinning the world. */
    private static float accent(AirAction kind, float age, float amount) {
        float bell = Mth.sin(Mth.PI * Mth.clamp(age / AirAction.SPIN_TICKS, 0f, 1f));
        float sign = kind == AirAction.BACK || kind == AirAction.LEFT_ROLL ? -1f : 1f;
        return sign * amount * bell * bell;
    }

    /** Body speed (blocks/tick) a pull needs, with W held, to carry the aim over a pole into a loop. */
    private static final double LOOP_SPEED = 0.3;
    /** Ticks upside down without a loop's speed before the view rolls back upright. */
    private static final int RIGHTING_TICKS = 4;
    private static int slowInverted;

    /**
     * Whether a pull may carry the aim over the vertical: only in a real loop (driving forward at speed, or a flip).
     * Otherwise looking up or down stops at the vertical, as on foot, so a hover never turns the world upside down.
     */
    private static boolean loopable(LocalPlayer p) {
        AirAction kind = trick(p);
        if (kind != null && kind.flip()) return true;
        return FlightController.lastInput().forward() > 0 && FlightController.BODY.speed() >= LOOP_SPEED;
    }

    private static void turn(LocalPlayer p, float yaw, float pitch, boolean mouse) {
        float wasX = p.getXRot(), wasY = p.getYRot();
        FlightAim from = aim(p);
        FlightAim next = from.turn(yaw, pitch);
        // a mouse pull that would tip over the vertical stops there unless the pilot is flying a loop
        if (mouse && !from.inverted() && next.inverted() && !loopable(p)) {
            next = new FlightAim(next.yaw(), Math.copySign(90f, from.pitch()));
        }
        float x = next.vanillaPitch();
        float y = wasY + Mth.wrapDegrees(next.vanillaYaw() - wasY);
        p.setXRot(x);
        p.setYRot(y);
        if (mouse) {
            // vanilla applies mouse motion at once: shift both render samples with it so the view never lags the mouse
            previousAim = previousAim == null ? next : previousAim.turn(yaw, pitch);
            p.xRotO = Mth.clamp(p.xRotO + (x - wasX), -90, 90);
            p.yRotO += y - wasY;
        } else if (inverted != next.inverted()) {
            // only the camera and the rig interpolate through the pole; other vanilla readers must not see a 180 sweep
            p.xRotO = x;
            p.yRotO = y;
        }
        inverted = next.inverted();
    }

    /** Mouse look while flying (from {@code Entity#turn}): true when handled here. */
    public static boolean mouseTurn(LocalPlayer p, double dx, double dy) {
        if (!flying(p)) return false;
        if (owner != p) {
            clearLocal();
            owner = p;
        }
        Minecraft mc = Minecraft.getInstance();
        boolean chase = !mc.options.getCameraType().isFirstPerson();
        float pt = mc.getTimer().getGameTimeDeltaPartialTick(true);
        // mouse axes follow the rolled view, so "up" on the mouse is always "up" on screen
        float a = cameraRoll(p, pt, chase) * Mth.DEG_TO_RAD;
        float x = (float) dx * MOUSE_DEGREES, y = (float) dy * MOUSE_DEGREES;
        FlightAim view = cameraAim(p, pt, chase);
        boolean upsideDown = view != null ? view.inverted() : inverted;
        float yaw = (upsideDown ? -1f : 1f) * (x * Mth.cos(a) - y * Mth.sin(a));
        float pitch = y * Mth.cos(a) + x * Mth.sin(a);
        turn(p, yaw, pitch, true);
        if (chase) FlightCamera.absorbTurn(yaw, pitch);
        return true;
    }

    /** Before the flight step: sample the aim for interpolation and turn the player through a flip. */
    public static void beforeMove(LocalPlayer p) {
        if (!flying(p)) {
            clearLocal();
            return;
        }
        if (owner != p) {
            clearLocal();
            owner = p;
        }
        rightIfSlow(p);
        previousAim = aim(p);
        previousApplied = applied;
        AirAction kind = trick(p);
        if (kind != null && kind.flip()) {
            float angle = kind.angle(trickAge(p, 1f));
            turn(p, 0, angle - applied, false);
            applied = angle;
        }
        if (boostFlash > 0) boostFlash--;
    }

    /**
     * Upside down after a loop with the speed gone (W let go, or slowed): the pilot rolls back upright. The look
     * direction is kept (vanilla's folded angles already hold it); only the half roll changes, and the camera turns it
     * smoothly instead of snapping.
     */
    private static void rightIfSlow(LocalPlayer p) {
        AirAction kind = trick(p);
        if (!inverted || (kind != null && kind.flip()) || loopable(p)) {
            slowInverted = 0;
            return;
        }
        if (++slowInverted < RIGHTING_TICKS) return;
        slowInverted = 0;
        inverted = false;
        // the folded angles are unchanged; drop the old interpolation sample so nothing sweeps through the pole
        p.xRotO = p.getXRot();
        p.yRotO = p.getYRot();
        FlightCamera.halfRoll();
    }

    // ------------------------------------------------------------------ motion

    /** After the flight step: tricks bend the path, the boom holds its speed, and its brake bleeds it off. */
    public static void afterPhysics(LocalPlayer p, FlightBody body, double speedBefore) {
        FlightInput input = FlightController.lastInput();
        // S brakes a boost even with W still held (they net to zero as input): the server ends it on S alone, and a
        // client still boosting after that would be put back every tick until it was grounded
        if (input.forward() < 0 || p.input.down) stopBoost(speedBefore, true);
        if (p.horizontalCollision || p.verticalCollision || p.onGround() || p.isInWater()) {
            stopBoost(speedBefore, false);
            brakeTicks = 0;
            return;
        }
        trickMotion(p, body);
        if (boostHeld) {
            if (trick(p) != null && body.speed() > 0.04) boostDirection = body.velocity().normalize();
            else boostDirection = ManualBoost.steer(FlightController.profile(), boostDirection, input, body.carve, boostSpeed);
            body.setVelocity(boostDirection.scale(boostSpeed));
        } else if (brakeTicks > 0) {
            double speed = ManualBoost.brakeSpeed(brakeEntry, body.speed(), brakeTicks--);
            Vec3 direction = body.velocity().dot(boostDirection) > 0.001 ? body.velocity().normalize() : boostDirection;
            body.setVelocity(direction.scale(speed));
        }
    }

    private static void stopBoost(double speed, boolean brake) {
        if (!boostHeld) return;
        boostHeld = false;
        brakeEntry = speed;
        brakeTicks = brake ? ManualBoost.BRAKE_TICKS : 0;
        PacketDistributor.sendToServer(new FlightPayloads.Command(AirAction.END_BOOST));
    }

    /** A flip carries the path along the aim; a barrel roll swings it round the aim in a corkscrew. */
    private static void trickMotion(LocalPlayer p, FlightBody body) {
        AirAction kind = trick(p);
        double speed = body.speed();
        if (kind == null || speed < 0.06) return;
        Vec3 forward = p.getLookAngle();
        if (FlightController.lastInput().forward() < 0) forward = forward.reverse();
        if (kind.flip()) {
            body.setVelocity(forward.scale(speed));
            return;
        }
        Vec3 right = Vec3.directionFromRotation(0, aim(p).yaw() + 90);
        Vec3 up = right.cross(forward).normalize();
        float a = trickRoll(p, 1f) * Mth.DEG_TO_RAD;
        float t = Mth.clamp(trickAge(p, 1f) / AirAction.SPIN_TICKS, 0f, 1f);
        double envelope = ROLL_SWING * Math.pow(Math.sin(Math.PI * t), 2);
        double sign = kind == AirAction.LEFT_ROLL ? -1 : 1;
        Vec3 tangent = right.scale(sign * Mth.cos(a)).add(up.scale(sign * Mth.sin(a)));
        body.setVelocity(forward.add(tangent.scale(envelope)).normalize().scale(speed));
    }

    // ------------------------------------------------------------------ the rig

    static void tick(ClientLevel level) {
        clientTicks++;
        BodyAttitude.tick(level);
    }

    public static @Nullable String loopClip(Player p) {
        return BodyAttitude.loopClip(p);
    }

    /** 0..1: how far the rig faces the aim instead of its path (a loop, a steep pull, a trick). */
    public static float bodyAim(Player p, float pt) {
        return BodyAttitude.weight(p, pt);
    }

    /** Turns the rig (or the regular model) to its flight attitude, before the renderer's own yaw. */
    public static void orient(PoseStack stack, Player p, float modelYaw, FlightView.Pose pose, float pt) {
        if (FlightHitbox.compact(p)) {
            // the low hitbox: drop the body so it lies in the box instead of above it
            float prone = Math.abs(Mth.sin(pose.pitch() * Mth.DEG_TO_RAD));
            stack.translate(0, -0.43f * Math.max(prone, bodyAim(p, pt)), 0);
        }
        Quaternionf attitude = BodyAttitude.at(p, pt);
        if (attitude == null) {
            FlightView.orient(stack, modelYaw, pose.pitch(), pose.bank(), 0.9f);
            return;
        }
        stack.rotateAround(attitude.rotateY(modelYaw * Mth.DEG_TO_RAD), 0, 0.9f, 0);
    }

    public static void clearLocal() {
        if (owner != null) SPINS.remove(owner);
        owner = null;
        inverted = false;
        previousAim = null;
        applied = previousApplied = 0;
        boostHeld = false;
        boostFlash = brakeTicks = 0;
        FlightCamera.clearChase();
    }

    public static void reset() {
        clearLocal();
        SPINS.clear();
        BodyAttitude.clear();
        boostFiredAt = Integer.MIN_VALUE / 2;
    }
}
