package com.axther.heros.core.client.flight.avatar;

import net.minecraft.util.Mth;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;

/**
 * Crossfades one avatar's rig between whatever its controllers play. GeckoLib only blends into a new clip, linearly,
 * and snaps back when a one-shot ends; this keeps the pose last shown and, whenever the playing set changes (a new
 * loop, a one-shot starting or ending), eases from that pose to the new one over a length chosen per change. Because
 * it starts from what was on screen, a change mid-blend never pops.
 */
final class PoseBlender {
    /**
     * The jointed bones every clip may move (slim/wide arm variants ride on their parents). The neck and shoulders are
     * driven procedurally after the blend, from smooth inputs, so they are not blended here.
     */
    static final String[] BONES = {"body", "hips", "chest", "torso", "head", "right_arm", "right_forearm", "left_arm",
            "left_forearm", "right_thigh", "right_shin", "left_thigh", "left_shin", "cape", "cape_mid", "cape_low"};
    private static final int CHANNELS = 6;
    /** A gap longer than this (seconds) since the last frame drawn (off screen, unloaded) starts clean instead. */
    private static final double STALE = 0.5;

    private final float[] shown = new float[BONES.length * CHANNELS];
    private final float[] from = new float[BONES.length * CHANNELS];
    private final boolean[] present = new boolean[BONES.length];
    private String playing = "";
    private double lastTime = Double.NaN, blendStart, blendLength;

    /**
     * Blends the bones GeckoLib just posed. {@code playing} names what the controllers play this frame; when it
     * changes, the blend restarts with {@code lengthFor}'s length in seconds.
     */
    void apply(GeoModel<HeroRig> model, double time, String playing, BlendLength lengthFor) {
        boolean fresh = Double.isNaN(lastTime) || time - lastTime > STALE || time < lastTime;
        if (!playing.equals(this.playing)) {
            double length = fresh ? 0 : lengthFor.seconds(this.playing, playing);
            if (length > 0) {
                System.arraycopy(shown, 0, from, 0, shown.length);
                blendStart = time;
                blendLength = length;
            } else {
                blendLength = 0;
            }
            this.playing = playing;
        } else if (fresh) {
            blendLength = 0;
        }
        lastTime = time;
        float w = blendLength <= 0 ? 1f : ease((float) ((time - blendStart) / blendLength));
        for (int i = 0; i < BONES.length; i++) {
            GeoBone bone = model.getBone(BONES[i]).orElse(null);
            present[i] = bone != null;
            if (bone == null) continue;
            int o = i * CHANNELS;
            if (w < 1f) {
                bone.setRotX(Mth.lerp(w, from[o], bone.getRotX()));
                bone.setRotY(Mth.lerp(w, from[o + 1], bone.getRotY()));
                bone.setRotZ(Mth.lerp(w, from[o + 2], bone.getRotZ()));
                bone.setPosX(Mth.lerp(w, from[o + 3], bone.getPosX()));
                bone.setPosY(Mth.lerp(w, from[o + 4], bone.getPosY()));
                bone.setPosZ(Mth.lerp(w, from[o + 5], bone.getPosZ()));
            }
            shown[o] = bone.getRotX();
            shown[o + 1] = bone.getRotY();
            shown[o + 2] = bone.getRotZ();
            shown[o + 3] = bone.getPosX();
            shown[o + 4] = bone.getPosY();
            shown[o + 5] = bone.getPosZ();
        }
        if (w >= 1f) blendLength = 0;
    }

    /** Smootherstep: zero velocity at both ends, so the blend neither jerks in nor lands with a bump. */
    private static float ease(float t) {
        t = Mth.clamp(t, 0f, 1f);
        return t * t * t * (t * (t * 6f - 15f) + 10f);
    }

    @FunctionalInterface
    interface BlendLength {
        /** Seconds to blend from what {@code before} showed to {@code after}. */
        double seconds(String before, String after);
    }
}
