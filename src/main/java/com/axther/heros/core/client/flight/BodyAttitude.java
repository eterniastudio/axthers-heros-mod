package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.AirAction;
import com.axther.heros.core.flight.FlightAim;
import com.axther.heros.core.flight.FlightManager;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * The world-space attitude of each hero flier's rig. In ordinary flight the body follows its path (heading, lean,
 * bank from {@link FlightPoses}); when the pilot pulls steeply, loops or runs a trick, it swings over to face the aim
 * instead, so a loop reads as a loop rather than a body sliding round its own path.
 */
final class BodyAttitude {
    private BodyAttitude() {}

    /** Aim pitch past which a pull counts as steep, and the span over which the body hands over to the aim. */
    private static final float STEEP_FROM = 40f, STEEP_SPAN = 54f;
    /** Per-tick share of the gap closed by the hand-over weight and by the orientation itself. */
    private static final float WEIGHT_RATE = 0.28f, SLERP_RATE = 0.42f;
    /** How far the aimed pose bends toward the actual path (the body never flies sideways through the air). */
    private static final float PATH_PULL = 0.68f;
    private static final int RECOVERY_TICKS = 8;
    /**
     * Ticks a steep pull must keep going one way before it reads as a loop. A mouse wiggled near the vertical turns
     * back and forth faster than this, so it never flickers the loop clips on and off.
     */
    private static final int PULL_TICKS = 8;
    /** Ticks a loop must have lasted for its recovery clip to play after it. */
    private static final int LOOP_MIN_TICKS = 6;
    /** Degrees between the body and its path below which a released hand-over is finished. */
    private static final float SETTLED = 1.5f;

    private static final class State {
        final Quaternionf previous = new Quaternionf(), current = new Quaternionf();
        float weight, previousWeight, previousPitch;
        int recovery, pull, pullSign, loopTicks;
        boolean looping;
        /** Not flying freely any more (a beat or the ground took over): the body eases back onto its path. */
        boolean releasing;
    }

    private static final Map<Player, State> STATES = new WeakHashMap<>();

    static void tick(ClientLevel level) {
        STATES.keySet().removeIf(p -> p.level() != level || p.isRemoved());
        for (Player p : level.players()) {
            FlightView.Pose pose = FlightPoses.INSTANCE.pose(p.getId(), 1f);
            float heading = FlightPoses.INSTANCE.heading(p.getId(), 1f, p.yBodyRot);
            Quaternionf path = FlightView.orientation(heading, pose.pitch(), pose.bank()).rotateY(-heading * Mth.DEG_TO_RAD);
            if (!tracked(p, pose.mode())) {
                // a beat (a landing, a dive into water) or the ground takes over: ease back onto the path instead of
                // snapping to it, then let go
                State s = STATES.get(p);
                if (s == null || pose.mode() == FlightView.Mode.NONE || release(s, path)) STATES.remove(p);
                continue;
            }
            FlightAim aim = Aerobatics.aim(p);
            State s = STATES.computeIfAbsent(p, k -> {
                State fresh = new State();
                fresh.current.set(path);
                fresh.previous.set(path);
                fresh.previousPitch = aim.pitch();
                return fresh;
            });
            s.releasing = false;
            step(p, s, path, aim);
        }
    }

    /** One step of the hand-back to the path; true once the body has arrived. */
    private static boolean release(State s, Quaternionf path) {
        s.releasing = true;
        s.looping = false;
        s.recovery = 0;
        s.pull = 0;
        s.loopTicks = 0;
        s.previousWeight = s.weight;
        s.weight *= 1f - WEIGHT_RATE;
        s.previous.set(s.current);
        s.current.slerp(path, SLERP_RATE);
        float gap = 2f * (float) Math.acos(Math.min(1f, Math.abs(s.current.dot(path)))) * Mth.RAD_TO_DEG;
        return gap < SETTLED;
    }

    private static boolean tracked(Player p, FlightView.Mode mode) {
        return FlightService.HERO.equals(FlightManager.data(p).source) && switch (mode) {
            case NONE, TAKEOFF, LANDING, FALL -> false;
            default -> true;
        };
    }

    private static void step(Player p, State s, Quaternionf path, FlightAim aim) {
        Vec3 motion = FlightPoses.INSTANCE.velocity(p.getId());
        boolean steering = p.isLocalPlayer() ? FlightController.lastInput().forward() > 0 : motion.dot(p.getLookAngle()) > 0.08;
        @Nullable AirAction trick = Aerobatics.trick(p);
        boolean guided = steering || trick != null;
        float steep = guided ? Mth.clamp((Math.abs(aim.pitch()) - STEEP_FROM) / STEEP_SPAN, 0f, 1f) : 0f;
        float trickWeight = 0f;
        if (trick != null) {
            float age = Aerobatics.trickAge(p, 1f);
            trickWeight = Math.min(Mth.clamp(age / 7f, 0f, 1f), Mth.clamp((AirAction.SPIN_TICKS - age) / 9f, 0f, 1f));
        }
        float pitchStep = Mth.wrapDegrees(aim.pitch() - s.previousPitch);
        s.previousPitch = aim.pitch();
        // a pull counts while it keeps turning the same way; a reversal starts the count again
        int sign = pitchStep > 0 ? 1 : -1;
        boolean pulling = guided && steep >= 0.45f && Math.abs(pitchStep) > 1.2f;
        s.pull = pulling ? (sign == s.pullSign ? s.pull + 1 : 1) : 0;
        if (pulling) s.pullSign = sign;
        boolean wasLooping = s.looping;
        s.looping = guided && (Aerobatics.inverted(p) || s.pull >= PULL_TICKS || (wasLooping && s.pull > 0));
        if (s.looping) {
            s.loopTicks++;
            if (s.loopTicks >= LOOP_MIN_TICKS) s.recovery = RECOVERY_TICKS;
        } else {
            s.loopTicks = 0;
            if (s.recovery > 0) s.recovery--;
        }

        s.previousWeight = s.weight;
        s.weight += (Math.max(steep, trickWeight) - s.weight) * WEIGHT_RATE;
        float w = s.weight * s.weight * (3f - 2f * s.weight);
        Quaternionf target = new Quaternionf(path).slerp(guidedPose(p, aim, Aerobatics.trickRoll(p, 1f)), w);
        s.previous.set(s.current);
        s.current.slerp(target, SLERP_RATE);
    }

    /** The body laid along the aim (and a barrel roll's roll), bent most of the way toward the actual path. */
    private static Quaternionf guidedPose(Player p, FlightAim aim, float roll) {
        Quaternionf target = new Quaternionf().rotateY(-aim.yaw() * Mth.DEG_TO_RAD)
                .rotateX(aim.pitch() * Mth.DEG_TO_RAD)
                .rotateZ(roll * Mth.DEG_TO_RAD)
                .rotateX(Mth.HALF_PI);
        Vec3 motion = p.isLocalPlayer() ? FlightController.BODY.velocity() : p.position().subtract(p.xo, p.yo, p.zo);
        if (motion.lengthSqr() < 0.03) return target;
        Vector3f direction = motion.normalize().toVector3f();
        Vector3f forward = target.transform(0f, 1f, 0f, new Vector3f());
        if (forward.dot(direction) < -0.15f) return target;
        Quaternionf toPath = new Quaternionf().rotationTo(forward, direction);
        return target.premul(new Quaternionf().slerp(toPath, PATH_PULL));
    }

    /** The interpolated attitude (model yaw not yet applied), or null when the body just follows its path. */
    static @Nullable Quaternionf at(Player p, float pt) {
        State s = STATES.get(p);
        return s == null ? null : new Quaternionf(s.previous).slerp(s.current, pt);
    }

    /** 0..1: how far the body has handed over from its path to the aim. */
    static float weight(Player p, float pt) {
        State s = STATES.get(p);
        return s == null ? 0f : Mth.lerp(pt, s.previousWeight, s.weight);
    }

    static @Nullable String loopClip(Player p) {
        State s = STATES.get(p);
        if (s == null || s.releasing || (p.isLocalPlayer() && FlightController.BODY.speed() < 0.16)) return null;
        if (s.looping) return Aerobatics.inverted(p) ? "loop_inverted" : "loop_entry";
        return s.recovery > 0 ? "loop_recover" : null;
    }

    static void clear() {
        STATES.clear();
    }
}
