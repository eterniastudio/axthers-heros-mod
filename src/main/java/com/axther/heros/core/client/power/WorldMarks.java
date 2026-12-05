package com.axther.heros.core.client.power;

import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;

/**
 * The world-space shapes every power's signature is drawn with: glowing seams, dark slits, flat rings on the ground,
 * ribbons, facets. They are plain depth-tested geometry in the world (vanilla's position-colour shader, additive for
 * light, blended for shadow), drawn after particles, so they need neither the post pipeline nor bloom: with post
 * effects off, or under a shaderpack, every power still shows its shape. Shapes are described in world coordinates each
 * frame and drawn at once.
 */
final class WorldMarks {
    private WorldMarks() {}

    /** Light: added to what is behind it. */
    static final RenderType ADD = Types.ADD;
    /** Shadow and solid colour: blended over what is behind it. */
    static final RenderType BLEND = Types.BLEND;

    /** Keeps one frame's shapes bounded whatever runs at once. */
    private static final int MAX_QUADS = 24_000;

    private static final MultiBufferSource.BufferSource ADD_BUF = MultiBufferSource.immediate(new ByteBufferBuilder(1 << 19));
    private static final MultiBufferSource.BufferSource BLEND_BUF = MultiBufferSource.immediate(new ByteBufferBuilder(1 << 18));

    private static VertexConsumer add, blend;
    private static Matrix4f pose;
    private static Vec3 cam = Vec3.ZERO;
    private static int quads;

    /** Opens a frame's drawing (camera-relative, as the particles stage expects). */
    static void begin(PoseStack stack, Vec3 camera) {
        pose = stack.last().pose();
        cam = camera;
        add = ADD_BUF.getBuffer(ADD);
        blend = BLEND_BUF.getBuffer(BLEND);
        quads = 0;
    }

    static void end() {
        if (pose == null) return;
        BLEND_BUF.endBatch();
        ADD_BUF.endBatch();
        pose = null;
    }

    static Vec3 camera() {
        return cam;
    }

    /** How many shapes the last frame drew (for the test harness). */
    static int lastQuads() {
        return quads;
    }

    private static boolean full() {
        return pose == null || quads >= MAX_QUADS;
    }

    private static void vertex(VertexConsumer c, Vec3 p, int argb) {
        c.addVertex(pose, (float) (p.x - cam.x), (float) (p.y - cam.y), (float) (p.z - cam.z)).setColor(argb);
    }

    /** A quad (both faces drawn). */
    static void quad(boolean light, Vec3 a, Vec3 b, Vec3 c, Vec3 d, int argbAB, int argbCD) {
        if (full() || ((argbAB >>> 24) == 0 && (argbCD >>> 24) == 0)) return;
        VertexConsumer v = light ? add : blend;
        vertex(v, a, argbAB);
        vertex(v, b, argbAB);
        vertex(v, c, argbCD);
        vertex(v, d, argbCD);
        quads++;
    }

    static void quad(boolean light, Vec3 a, Vec3 b, Vec3 c, Vec3 d, int argb) {
        quad(light, a, b, c, d, argb, argb);
    }

    static void tri(boolean light, Vec3 a, Vec3 b, Vec3 c, int argb) {
        quad(light, a, b, c, c, argb, argb);
    }

    /** A ribbon from {@code a} to {@code b}, turned to face the camera, {@code width} blocks wide. */
    static void line(boolean light, Vec3 a, Vec3 b, float width, int argbA, int argbB) {
        if (full()) return;
        Vec3 along = b.subtract(a);
        Vec3 view = a.add(b).scale(0.5).subtract(cam);
        Vec3 side = along.cross(view);
        double len = side.length();
        if (len < 1e-6) return;
        side = side.scale(width * 0.5 / len);
        quad(light, a.add(side), a.subtract(side), b.subtract(side), b.add(side), argbA, argbB);
    }

    static void line(boolean light, Vec3 a, Vec3 b, float width, int argb) {
        line(light, a, b, width, argb, argb);
    }

    /** A bright line with a soft halo round it: the core, then three times as wide and faint. */
    static void glow(Vec3 a, Vec3 b, float width, int rgb, float alpha) {
        line(true, a, b, width * 3.2f, argb(alpha * 0.22f, rgb));
        line(true, a, b, width, argb(alpha, mixWhite(rgb, 0.45f)));
    }

    /** A flat band lying in a plane: {@code u} and {@code v} are the plane's unit axes, radii r0..r1, angles a0..a1. */
    static void ring(boolean light, Vec3 center, Vec3 u, Vec3 v, float r0, float r1, double a0, double a1, int argbIn, int argbOut) {
        if (full() || r1 <= r0) return;
        int segs = Mth.clamp((int) ((a1 - a0) * Math.max(8, r1 * 1.2)), 6, 160);
        for (int i = 0; i < segs; i++) {
            double t0 = a0 + (a1 - a0) * i / segs, t1 = a0 + (a1 - a0) * (i + 1) / segs;
            Vec3 d0 = u.scale(Math.cos(t0)).add(v.scale(Math.sin(t0))), d1 = u.scale(Math.cos(t1)).add(v.scale(Math.sin(t1)));
            quad(light, center.add(d0.scale(r0)), center.add(d1.scale(r0)), center.add(d1.scale(r1)), center.add(d0.scale(r1)), argbIn, argbOut);
        }
    }

    /** A flat ring on the ground (in the horizontal plane). */
    static void groundRing(boolean light, Vec3 center, float r0, float r1, int argbIn, int argbOut) {
        ring(light, center, new Vec3(1, 0, 0), new Vec3(0, 0, 1), r0, r1, 0, Math.PI * 2, argbIn, argbOut);
    }

    static int argb(float alpha, int rgb) {
        return Mth.clamp(Math.round(alpha * 255), 0, 255) << 24 | (rgb & 0xFFFFFF);
    }

    static int mixWhite(int rgb, float k) {
        int r = (rgb >> 16) & 255, g = (rgb >> 8) & 255, b = rgb & 255;
        return Math.round(r + (255 - r) * k) << 16 | Math.round(g + (255 - g) * k) << 8 | Math.round(b + (255 - b) * k);
    }

    /** Two unit vectors spanning the plane with normal {@code n}. */
    static Vec3[] basis(Vec3 n) {
        Vec3 up = Math.abs(n.y) < 0.9 ? new Vec3(0, 1, 0) : new Vec3(1, 0, 0);
        Vec3 u = n.cross(up).normalize();
        Vec3 v = n.cross(u).normalize();
        return new Vec3[]{u, v};
    }

    /** The render states, reached through a subclass (their shards are protected). */
    private abstract static class Types extends RenderType {
        private Types() {
            super("axthers_heros_marks_dummy", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 256, false, false, () -> {}, () -> {});
        }

        static final RenderType ADD = create("axthers_heros_marks_add", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1 << 16, false, false,
                CompositeState.builder()
                        .setShaderState(POSITION_COLOR_SHADER)
                        .setTransparencyState(LIGHTNING_TRANSPARENCY)
                        .setWriteMaskState(COLOR_WRITE)
                        .setCullState(NO_CULL)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .createCompositeState(false));
        static final RenderType BLEND = create("axthers_heros_marks_blend", DefaultVertexFormat.POSITION_COLOR, VertexFormat.Mode.QUADS, 1 << 16, false, true,
                CompositeState.builder()
                        .setShaderState(POSITION_COLOR_SHADER)
                        .setTransparencyState(TRANSLUCENT_TRANSPARENCY)
                        .setWriteMaskState(COLOR_WRITE)
                        .setCullState(NO_CULL)
                        .setDepthTestState(LEQUAL_DEPTH_TEST)
                        .createCompositeState(false));
    }
}
