package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.*;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.network.PacketDistributor;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.WeakHashMap;

/** Each trick rotates about the pilot's current aim; mouse steering remains live throughout. */
public final class Aerobatics {
    private Aerobatics() {}
    private record Spin(AirAction kind, int start) {
        float age(Player p, float pt) { return p.tickCount - start - 1 + pt; }
    }
    private static final WeakHashMap<Player, Spin> spins = new WeakHashMap<>();
    private static final WeakHashMap<Player, BodyTurn> bodyTurns = new WeakHashMap<>();
    private static final class BodyTurn {
        final Quaternionf previous = new Quaternionf(), current = new Quaternionf();
        float weight, previousWeight;
        int recovery;
        boolean looping;
        float previousPitch;
    }
    private static LocalPlayer owner;
    private static boolean inverted;
    private static FlightAim previousAim;
    private static float applied, previousApplied;
    private static float chaseYaw, chaseYawO, chasePitch, chasePitchO;
    private static boolean boostHeld;
    private static int brakeTicks, boostFlash;
    private static double boostSpeed, brakeEntry;
    private static Vec3 boostDirection = Vec3.ZERO;

    public static boolean inverted(Player p) {
        return p instanceof LocalPlayer ? p == owner && inverted : FlightManager.data(p).inverted;
    }

    private static boolean flying(LocalPlayer p) {
        return FlightController.powered() && FlightService.HERO.equals(FlightController.source())
                && p == Minecraft.getInstance().player && p.getAbilities().flying && !p.onGround()
                && !p.isInWater() && !p.isPassenger() && p.isAlive();
    }

    public static void start(FlightPayloads.ActionStarted msg) {
        var mc = Minecraft.getInstance();
        if (mc.level == null || !(mc.level.getEntity(msg.entity()) instanceof Player p)) return;
        if (p instanceof LocalPlayer local && !flying(local)) return;
        if (msg.action() == AirAction.BOOM) {
            if (p == mc.player && !FlightManager.data(p).surgeLocked) {
                owner = mc.player;
                var body = FlightController.BODY;
                boostSpeed = ManualBoost.limit(FlightController.profile());
                boostDirection = body.speed() < 0.05 ? p.getLookAngle() : body.velocity().normalize();
                boostHeld = true;
                brakeTicks = 0;
                boostFlash = ManualBoost.FLASH_TICKS;
            }
        } else if (msg.action() != AirAction.END_BOOST) {
            spins.put(p, new Spin(msg.action(), p.tickCount));
            if (p == mc.player) { owner = mc.player; applied = previousApplied = 0; }
        }
    }

    public static AirAction trick(Player p) {
        var s = spins.get(p);
        if (s == null) return null;
        if (s.age(p, 1) > AirAction.SPIN_TICKS || !FlightManager.data(p).airborne || !p.isAlive()) {
            spins.remove(p);
            return null;
        }
        return s.kind;
    }

    private static float roll(Player p, float pt) {
        var s = spins.get(p);
        return s == null || s.kind.flip() ? 0 : s.kind.angle(s.age(p, pt));
    }

    static FlightAim cameraAim(LocalPlayer p, float pt, boolean chase) {
        if (owner != p || previousAim == null || !flying(p)) return null;
        FlightAim view = previousAim.interpolate(aim(p), pt);
        if (chase) view = view.turn(Mth.lerp(pt, chaseYawO, chaseYaw), Mth.lerp(pt, chasePitchO, chasePitch));
        var spin = spins.get(p);
        if (spin == null || !spin.kind.flip()) return view;
        float phase = spin.age(p, pt);
        float sampled = Mth.lerp(pt, previousApplied, applied);
        float turn = chase ? chaseAccent(spin, phase, 24f) : spin.kind.angle(phase);
        return view.turn(0, turn - sampled);
    }

    public static float cameraRoll(LocalPlayer p, float pt) {
        return cameraRoll(p, pt, false);
    }

    static float cameraRoll(LocalPlayer p, float pt, boolean chase) {
        var spin = spins.get(p);
        if (spin == null || spin.kind.flip()) return 0;
        float phase = spin.age(p, pt);
        return chase ? chaseAccent(spin, phase, 31f) : spin.kind.angle(phase);
    }

    private static float chaseAccent(Spin spin, float age, float amount) {
        float t = Mth.clamp(age / AirAction.SPIN_TICKS, 0, 1);
        float bell = Mth.sin(Mth.PI * t);
        float sign = spin.kind == AirAction.BACK || spin.kind == AirAction.LEFT_ROLL ? -1 : 1;
        return sign * amount * bell * bell;
    }

    private static FlightAim aim(Player p) {
        return FlightAim.unfold(p.getYRot(), p.getXRot(), inverted(p));
    }

    private static void turn(LocalPlayer p, float yaw, float pitch, boolean mouse) {
        float wasX = p.getXRot(), wasY = p.getYRot();
        FlightAim next = aim(p).turn(yaw, pitch);
        float x = next.vanillaPitch();
        float y = wasY + Mth.wrapDegrees(next.vanillaYaw() - wasY);
        p.setXRot(x);
        p.setYRot(y);
        if (mouse) {
            // Vanilla applies mouse movement immediately. Shift both render samples with it.
            previousAim = previousAim == null ? next : previousAim.turn(yaw, pitch);
            p.xRotO = Mth.clamp(p.xRotO + (x - wasX), -90, 90);
            p.yRotO += y - wasY;
        } else if (inverted != next.inverted()) {
            // Only the camera and flight rig interpolate through the pole. Other vanilla consumers
            // should not sweep through a synthetic 180-degree change in heading.
            p.xRotO = x;
            p.yRotO = y;
        }
        inverted = next.inverted();
    }

    public static boolean mouseTurn(LocalPlayer p, double dx, double dy) {
        if (!flying(p)) return false;
        if (owner != p) { clearLocal(); owner = p; }
        var mc = Minecraft.getInstance();
        boolean chase = !mc.options.getCameraType().isFirstPerson();
        float partial = mc.getTimer().getGameTimeDeltaPartialTick(true);
        float a = cameraRoll(p, partial, chase) * Mth.DEG_TO_RAD;
        float x = (float)dx * 0.15f, y = (float)dy * 0.15f;
        FlightAim view = cameraAim(p, partial, chase);
        float yaw = ((view != null ? view.inverted() : inverted) ? -1 : 1) * (x * Mth.cos(a) - y * Mth.sin(a));
        float pitch = y * Mth.cos(a) + x * Mth.sin(a);
        turn(p, yaw, pitch, true);
        if (chase) {
            // Most of the mouse motion reaches the lens immediately. Only a bounded remainder settles.
            float oldYaw = chaseYaw, oldPitch = chasePitch;
            chaseYaw = Mth.clamp(chaseYaw - yaw * 0.30f, -12f, 12f);
            chasePitch = Mth.clamp(chasePitch - pitch * 0.24f, -8f, 8f);
            chaseYawO = Mth.clamp(chaseYawO + chaseYaw - oldYaw, -12f, 12f);
            chasePitchO = Mth.clamp(chasePitchO + chasePitch - oldPitch, -8f, 8f);
        }
        return true;
    }

    public static void beforeMove(LocalPlayer p) {
        if (!flying(p)) { clearLocal(); return; }
        if (owner != p) { clearLocal(); owner = p; }
        previousAim = aim(p);
        chaseYawO = chaseYaw;
        chasePitchO = chasePitch;
        chaseYaw *= 0.68f;
        chasePitch *= 0.68f;
        previousApplied = applied;
        var kind = trick(p);
        if (kind != null && kind.flip()) {
            float angle = kind.angle(spins.get(p).age(p, 1));
            turn(p, 0, angle - applied, false);
            applied = angle;
        }
        if (boostFlash > 0) boostFlash--;
    }

    static float boostIntensity() {
        float flash = ManualBoost.strength(boostFlash);
        return boostHeld ? 0.74f + 0.26f * flash : flash * 0.5f;
    }

    private static void stopBoost(double speed, boolean brake) {
        if (!boostHeld) return;
        boostHeld = false;
        brakeEntry = speed;
        brakeTicks = brake ? ManualBoost.BRAKE_TICKS : 0;
        PacketDistributor.sendToServer(new FlightPayloads.Command(AirAction.END_BOOST));
    }

    public static void afterPhysics(LocalPlayer p, FlightBody body, double before) {
        var input = FlightController.lastInput();
        if (input.forward() < 0) stopBoost(before, true);
        if (p.horizontalCollision || p.verticalCollision || p.onGround() || p.isInWater()) {
            stopBoost(before, false);
            brakeTicks = 0;
            return;
        }
        applyTrickMotion(p, body);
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

    private static void applyTrickMotion(LocalPlayer p, FlightBody body) {
        AirAction kind = trick(p);
        if (kind == null) return;
        double speed = body.speed();
        if (speed < 0.06) return;
        Vec3 forward = p.getLookAngle();
        if (FlightController.lastInput().forward() < 0) forward = forward.reverse();
        if (kind.flip()) {
            body.setVelocity(forward.scale(speed));
            return;
        }
        Vec3 right = Vec3.directionFromRotation(0, aim(p).yaw() + 90);
        Vec3 up = right.cross(forward).normalize();
        float a = roll(p, 1) * Mth.DEG_TO_RAD;
        float t = Mth.clamp(spins.get(p).age(p, 1) / AirAction.SPIN_TICKS, 0, 1);
        double envelope = 0.34 * Math.pow(Math.sin(Math.PI * t), 2);
        double sign = kind == AirAction.LEFT_ROLL ? -1 : 1;
        Vec3 tangent = right.scale(sign * Mth.cos(a)).add(up.scale(sign * Mth.sin(a)));
        body.setVelocity(forward.add(tangent.scale(envelope)).normalize().scale(speed));
    }

    /** Track a single world-space body orientation. The camera is free to lead the turn. */
    static void tick(ClientLevel level) {
        bodyTurns.keySet().removeIf(p -> p.level() != level || p.isRemoved());
        for (Player p : level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1);
            var mode = pose.mode();
            if (!FlightService.HERO.equals(FlightManager.data(p).source) || mode == FlightView.Mode.NONE
                    || mode == FlightView.Mode.TAKEOFF || mode == FlightView.Mode.LANDING || mode == FlightView.Mode.FALL) {
                bodyTurns.remove(p);
                continue;
            }
            float heading = FlightPoses.INSTANCE.heading(p.getId(), 1, p.yBodyRot);
            var path = FlightView.orientation(heading, pose.pitch(), pose.bank()).rotateY(-heading * Mth.DEG_TO_RAD);
            FlightAim aim = aim(p);
            BodyTurn body = bodyTurns.computeIfAbsent(p, player -> {
                BodyTurn turn = new BodyTurn();
                turn.current.set(path);
                turn.previousPitch = aim.pitch();
                return turn;
            });
            var spin = spins.get(p);
            boolean upsideDown = inverted(p);
            Vec3 movement = FlightPoses.INSTANCE.velocity(p.getId());
            boolean steering = p.isLocalPlayer() ? FlightController.lastInput().forward() > 0
                    : movement.dot(p.getLookAngle()) > 0.08;
            float trickWeight = 0;
            boolean trickActive = spin != null && trick(p) != null;
            boolean guided = steering || trickActive;
            float steep = guided ? Mth.clamp((Math.abs(aim.pitch()) - 40) / 54f, 0, 1) : 0;
            if (trickActive) {
                float age = spin.age(p, 1);
                trickWeight = Math.min(Mth.clamp(age / 7, 0, 1), Mth.clamp((AirAction.SPIN_TICKS - age) / 9, 0, 1));
            }
            float pitchRate = Math.abs(Mth.wrapDegrees(aim.pitch() - body.previousPitch));
            body.previousPitch = aim.pitch();
            boolean looping = guided && (upsideDown || (steep >= 0.45f && pitchRate > 1.2f));
            if (looping) body.recovery = 8;
            else if (body.recovery > 0) body.recovery--;
            body.looping = looping;
            body.previousWeight = body.weight;
            body.weight += (Math.max(steep, trickWeight) - body.weight) * 0.28f;
            var target = guidedPose(p, aim, roll(p, 1));
            float weight = body.weight * body.weight * (3 - 2 * body.weight);
            body.previous.set(body.current);
            body.current.slerp(path.slerp(target, weight), 0.42f);
        }
    }

    private static Quaternionf guidedPose(Player p, FlightAim aim, float roll) {
        var target = new Quaternionf().rotateY(-aim.yaw() * Mth.DEG_TO_RAD)
                .rotateX(aim.pitch() * Mth.DEG_TO_RAD)
                .rotateZ(roll * Mth.DEG_TO_RAD).rotateX(Mth.HALF_PI);
        Vec3 movement = p.isLocalPlayer() ? FlightController.BODY.velocity()
                : p.position().subtract(p.xo, p.yo, p.zo);
        if (movement.lengthSqr() < 0.03) return target;
        Vector3f direction = movement.normalize().toVector3f();
        Vector3f forward = target.transform(0f, 1f, 0f, new Vector3f());
        if (forward.dot(direction) < -0.15f) return target;
        var correction = new Quaternionf().rotationTo(forward, direction);
        return target.premul(new Quaternionf().slerp(correction, 0.68f));
    }

    public static String loopClip(Player p) {
        var body = bodyTurns.get(p);
        if (body == null || (p.isLocalPlayer() && FlightController.BODY.speed() < 0.16)) return null;
        if (body.looping && inverted(p)) return "loop_inverted";
        if (body.looping) return "loop_entry";
        return body.recovery > 0 ? "loop_recover" : null;
    }

    public static float bodyAim(Player p, float pt) {
        var body = bodyTurns.get(p);
        return body == null ? 0 : Mth.lerp(pt, body.previousWeight, body.weight);
    }

    public static void orient(PoseStack stack, Player p, float modelYaw, FlightView.Pose pose, float pt) {
        var body = bodyTurns.get(p);
        if (FlightHitbox.compact(p)) {
            float prone = Math.abs(Mth.sin(pose.pitch() * Mth.DEG_TO_RAD));
            stack.translate(0, -0.43f * Math.max(prone, bodyAim(p, pt)), 0);
        }
        if (body == null) {
            FlightView.orient(stack, modelYaw, pose.pitch(), pose.bank(), 0.9f);
            return;
        }
        stack.rotateAround(new Quaternionf(body.previous).slerp(body.current, pt).rotateY(modelYaw * Mth.DEG_TO_RAD), 0, 0.9f, 0);
    }

    public static void clearLocal() {
        if (owner != null) spins.remove(owner);
        owner = null;
        inverted = false;
        previousAim = null;
        chaseYaw = chaseYawO = chasePitch = chasePitchO = 0;
        applied = previousApplied = 0;
        boostHeld = false;
        boostFlash = brakeTicks = 0;
    }
    public static void reset() { clearLocal(); spins.clear(); bodyTurns.clear(); }
}
