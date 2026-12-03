package com.axther.heros.core.client.flight.avatar;

import com.axther.heros.api.client.FlightView;
import com.axther.heros.core.client.flight.Aerobatics;
import com.axther.heros.core.client.flight.FlightPoses;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import software.bernie.geckolib.cache.object.GeoBone;

/**
 * Inverse kinematics for the skim's trailing hand: the arm is solved so the palm meets the real water surface under
 * the flier, whatever height the skim settles at and however the body is pitched and banked, instead of the height the
 * clip was authored for.
 *
 * <p>The solve is analytic. The shoulder's world position comes from the arm bone's tracked matrix (GeckoLib records it
 * in the avatar's oriented frame; the flight attitude is applied here). The palm's goal is the point on the surface,
 * trailing behind the shoulder along the path, that a straight arm just reaches: straight down when the shoulder is
 * too high, swept back as it gets lower. That direction is carried into the frame of the arm's parent (the
 * shoulder girdle bone, which the renderer lifts and turns) and turned into the arm's two angles (GeckoLib rotates Z, then Y, then X; the rest arm hangs along -Y), and the elbow straightens.
 * The angles ease toward the solution, so the hand follows the water rather than snapping. Matrices are one frame
 * old, which the easing hides.
 */
public final class HandReach {
    /** Palm height over the surface it aims for (blocks; a little under zero dips the fingers in). */
    static final double TARGET = -0.02;
    /** Shoulder pivot to palm pivot on the rig: a 4-pixel upper arm and a 6-pixel forearm. */
    private static final double ARM = 10 / 16.0;
    /** Seconds for the solved angles to close most of the gap, and for the reach to blend in or out. */
    private static final float EASE = 0.06f, BLEND = 0.12f;

    private static double lastPalm = Double.NaN;
    private static int solvedFrames;

    private HandReach() {}

    /** The trailing palm's last measured height over the water (blocks), or NaN while no reach is solving. */
    public static double palmHeight() {
        return lastPalm;
    }

    /** Frames on which the reach has been solved so far. */
    public static int solvedFrames() {
        return solvedFrames;
    }

    /**
     * @param active whether the hand-trail pose is on and owns the trailing arm this frame
     * @param right  whether the trailing hand is the right one (the mirrored trail)
     */
    static void apply(FlightAvatarRenderer.Model model, FlightAvatars.StandIn s, AbstractClientPlayer p, FlightView.Pose pose,
                      float yaw, float pt, double time, boolean active, boolean right) {
        double dt = Double.isNaN(s.reachTime) ? 0 : Mth.clamp(time - s.reachTime, 0, 0.1);
        s.reachTime = time;
        double height = FlightPoses.heightOverWater(p);
        boolean live = active && height < 3;
        s.reachWeight += ((live ? 1f : 0f) - s.reachWeight) * (float) (1 - Math.exp(-dt / BLEND));
        String side = right ? "right" : "left";
        GeoBone torso = model.getBone(side + "_shoulder").or(() -> model.getBone("torso")).orElse(null);
        GeoBone arm = model.getBone(side + "_arm").orElse(null);
        GeoBone forearm = model.getBone(side + "_forearm").orElse(null);
        GeoBone hand = model.getBone(side + "_item").orElse(null);
        if (torso == null || arm == null || forearm == null || hand == null) return;
        torso.setTrackingMatrices(true);
        arm.setTrackingMatrices(true);
        hand.setTrackingMatrices(true);
        boolean fresh = !s.reachSeen || s.reachSide != right;
        if (!live || fresh) {
            lastPalm = Double.NaN;
        } else {
            PoseStack attitude = new PoseStack();
            Aerobatics.orient(attitude, p, yaw, pose, pt);
            Matrix4f oriented = attitude.last().pose();
            Vec3 base = new Vec3(Mth.lerp(pt, p.xOld, p.getX()), Mth.lerp(pt, p.yOld, p.getY()), Mth.lerp(pt, p.zOld, p.getZ()));
            double surface = base.y - height;
            Vector4f palm = oriented.transform(joint(hand.getLocalSpaceMatrix()));
            lastPalm = base.y + palm.y - surface;
            solvedFrames++;

            Vector4f shoulder = oriented.transform(joint(arm.getLocalSpaceMatrix()));
            double drop = Math.max(0.05, base.y + shoulder.y - surface - TARGET);
            Vec3 travel = new Vec3(p.getX() - p.xOld, 0, p.getZ() - p.zOld);
            Vec3 back = travel.lengthSqr() > 1e-6 ? travel.normalize().scale(-1) : Vec3.directionFromRotation(0, yaw).scale(-1);
            // the surface point a straight arm just reaches, trailing behind the shoulder
            double sweep = drop >= ARM ? 0 : Math.sqrt(ARM * ARM - drop * drop);
            Vec3 reach = back.scale(sweep).add(0, -drop, 0).normalize();
            Matrix4f toTorso = new Matrix4f(oriented).mul(torso.getLocalSpaceMatrix()).invert();
            Vector4f d = toTorso.transform(new Vector4f((float) reach.x, (float) reach.y, (float) reach.z, 0f));
            float length = (float) Math.sqrt(d.x * d.x + d.y * d.y + d.z * d.z);
            if (length > 1e-4f) {
                // (0,-1,0) turned by X then Z: (cos x sin z, -cos x cos z, -sin x)
                float x = (float) Math.asin(Mth.clamp(-d.z / length, -1f, 1f));
                float z = (float) Mth.atan2(d.x / length, -d.y / length);
                float k = (float) (1 - Math.exp(-dt / EASE));
                s.reachX = wrap(s.reachX + wrap(x - s.reachX) * k);
                s.reachZ = wrap(s.reachZ + wrap(z - s.reachZ) * k);
            }
        }
        if (fresh) {
            // first frame for this hand: start from the clip's own angles so the blend-in has no jump
            s.reachX = wrap(arm.getRotX());
            s.reachZ = wrap(arm.getRotZ());
        }
        s.reachSide = right;
        s.reachSeen = true;
        float w = s.reachWeight;
        if (w <= 0.001f) return;
        // blend along the shorter way round, so easing in or out never swings the arm through a full turn
        arm.setRotX(arm.getRotX() + wrap(s.reachX - arm.getRotX()) * w);
        arm.setRotY(arm.getRotY() + wrap(-arm.getRotY()) * w);
        arm.setRotZ(arm.getRotZ() + wrap(s.reachZ - arm.getRotZ()) * w);
        forearm.setRotX(Mth.lerp(w, forearm.getRotX(), 0f));
        forearm.setRotY(Mth.lerp(w, forearm.getRotY(), 0f));
        forearm.setRotZ(Mth.lerp(w, forearm.getRotZ(), 0f));
    }

    /** An angle brought into -pi..pi. */
    private static float wrap(float radians) {
        return Mth.wrapDegrees(radians * Mth.RAD_TO_DEG) * Mth.DEG_TO_RAD;
    }

    /**
     * A bone's joint: GeckoLib records the matrix after moving to the pivot and turning, before moving back, so the
     * matrix's own origin is the pivot point.
     */
    private static Vector4f joint(Matrix4f matrix) {
        return matrix.transform(new Vector4f(0f, 0f, 0f, 1f));
    }
}
