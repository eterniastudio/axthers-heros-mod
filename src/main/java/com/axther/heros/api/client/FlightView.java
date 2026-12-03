package com.axther.heros.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import org.joml.Quaternionf;

import java.util.Objects;

/**
 * How a flying player looks this frame, for renderers that draw a flier in their own model (Bat Form, the druid's
 * bird). <b>Client side only.</b> Core's flight client installs the live view; it tracks every flying player it
 * can see (the local player from its own prediction, others from their motion), so a renderer only reads it.
 * <p>
 * Angles are degrees in world terms: {@code pitch} is how far the body lies forward from upright (0 standing, 90
 * flat, past 90 nose down in a dive), {@code bank} is the roll into a turn (positive: right side down), {@code path} is
 * the pitch of the line of travel (positive descending, 0 level or hovering), for creatures whose rest pose is already
 * flying level.
 */
public interface FlightView {
    /**
     * What the flier is doing, for choosing a clip. {@code FALL}: the flight ended in the air and the body drifts down
     * under its safe fall until it lands. More modes may be added: give a switch over it a default.
     */
    enum Mode { NONE, HOVER, CRUISE, SURGE, DIVE, SWAY, GLIDE, TAKEOFF, LANDING, FALL }

    /**
     * @param speed01 speed as a fraction of the profile's surge speed (0..1)
     * @param flap    the wing-beat phase 0..1 for winged fliers (0 at the top of the upstroke)
     * @param climb   vertical speed in blocks per tick (positive up)
     * @param modeTime seconds since the mode began
     */
    record Pose(Mode mode, float pitch, float bank, float speed01, float flap, float climb, float modeTime, float path) {
        public static final Pose NONE = new Pose(Mode.NONE, 0, 0, 0, 0, 0, 0, 0);

        public boolean active() {
            return mode != Mode.NONE;
        }
    }

    /** The pose of entity {@code entityId} at {@code partialTick}, or {@link Pose#NONE}. */
    Pose pose(int entityId, float partialTick);

    FlightView NONE = (id, pt) -> Pose.NONE;

    /**
     * Rotates {@code pose} (at an entity's feet, world axes, before its renderer turns it to {@code yaw}) so a body
     * facing {@code yaw} tips {@code lean} degrees forward and banks {@code bank} degrees (right side down) about a
     * point {@code pivotY} blocks up. The bank rolls about the forward axis while upright and about the spine once the
     * body lies flat or dives. Apply it before the model's own rotation (GeckoLib: in {@code preRenderPass}).
     */
    static void orient(PoseStack pose, float yaw, float lean, float bank, float pivotY) {
        if (Math.abs(lean) < 0.05f && Math.abs(bank) < 0.05f) return;
        pose.rotateAround(orientation(yaw, lean, bank), 0, pivotY, 0);
    }

    static Quaternionf orientation(float yaw, float lean, float bank) {
        double y = Math.toRadians(yaw);
        float fx = (float) -Math.sin(y), fz = (float) Math.cos(y);
        float rx = -fz, rz = fx;
        double l = Math.toRadians(lean);
        // the top tips toward the heading with a negative turn about the right axis (right x up points backward)
        Quaternionf q = new Quaternionf().rotateAxis((float) -l, rx, 0, rz);
        float ax = fx, ay = 0, az = fz;
        if (lean > 90f) {
            ax = (float) (Math.sin(l) * fx);
            ay = (float) Math.cos(l);
            az = (float) (Math.sin(l) * fz);
        }
        Quaternionf b = new Quaternionf().rotateAxis((float) Math.toRadians(bank), ax, ay, az);
        return b.mul(q);
    }

    static FlightView get() {
        return Holder.view;
    }

    static void install(FlightView view) {
        Holder.view = Objects.requireNonNull(view);
    }

    final class Holder {
        private Holder() {}

        private static volatile FlightView view = NONE;
    }
}
