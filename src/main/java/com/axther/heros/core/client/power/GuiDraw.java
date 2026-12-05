package com.axther.heros.core.client.power;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import org.joml.Matrix4f;

/** Flat coloured shapes for the wheel and the HUD: ring sectors, thick lines and triangles, in GUI pixels. */
final class GuiDraw {
    private GuiDraw() {}

    private static BufferBuilder begin(GuiGraphics g) {
        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        // the GUI culls back faces: these flat shapes are drawn whichever way they wind
        RenderSystem.disableCull();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        return Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
    }

    private static void end(BufferBuilder b) {
        var mesh = b.build();
        if (mesh != null) BufferUploader.drawWithShader(mesh);
        RenderSystem.enableCull();
        RenderSystem.disableBlend();
    }

    /** A ring sector between radii {@code r0} and {@code r1}, angles {@code a0}..{@code a1} (radians, clockwise from 3 o'clock). */
    static void sector(GuiGraphics g, float cx, float cy, float r0, float r1, double a0, double a1, int inColor, int outColor) {
        if (a1 <= a0 || r1 <= r0) return;
        Matrix4f m = g.pose().last().pose();
        BufferBuilder b = begin(g);
        int steps = Math.max(2, (int) Math.ceil((a1 - a0) / 0.05));
        for (int s = 0; s < steps; s++) {
            double t0 = a0 + (a1 - a0) * s / steps, t1 = a0 + (a1 - a0) * (s + 1) / steps;
            float x00 = cx + (float) Math.cos(t0) * r0, y00 = cy + (float) Math.sin(t0) * r0;
            float x01 = cx + (float) Math.cos(t1) * r0, y01 = cy + (float) Math.sin(t1) * r0;
            float x10 = cx + (float) Math.cos(t0) * r1, y10 = cy + (float) Math.sin(t0) * r1;
            float x11 = cx + (float) Math.cos(t1) * r1, y11 = cy + (float) Math.sin(t1) * r1;
            b.addVertex(m, x00, y00, 0).setColor(inColor);
            b.addVertex(m, x10, y10, 0).setColor(outColor);
            b.addVertex(m, x11, y11, 0).setColor(outColor);
            b.addVertex(m, x00, y00, 0).setColor(inColor);
            b.addVertex(m, x11, y11, 0).setColor(outColor);
            b.addVertex(m, x01, y01, 0).setColor(inColor);
        }
        end(b);
    }

    static void disc(GuiGraphics g, float cx, float cy, float r, int color) {
        sector(g, cx, cy, 0, r, 0, Math.PI * 2, color, color);
    }

    /** A line {@code width} pixels thick. */
    static void line(GuiGraphics g, float x0, float y0, float x1, float y1, float width, int color) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 1e-3f) return;
        float nx = -dy / len * width / 2, ny = dx / len * width / 2;
        Matrix4f m = g.pose().last().pose();
        BufferBuilder b = begin(g);
        b.addVertex(m, x0 + nx, y0 + ny, 0).setColor(color);
        b.addVertex(m, x0 - nx, y0 - ny, 0).setColor(color);
        b.addVertex(m, x1 - nx, y1 - ny, 0).setColor(color);
        b.addVertex(m, x0 + nx, y0 + ny, 0).setColor(color);
        b.addVertex(m, x1 - nx, y1 - ny, 0).setColor(color);
        b.addVertex(m, x1 + nx, y1 + ny, 0).setColor(color);
        end(b);
    }

    static void tri(GuiGraphics g, float x0, float y0, float x1, float y1, float x2, float y2, int color) {
        Matrix4f m = g.pose().last().pose();
        BufferBuilder b = begin(g);
        b.addVertex(m, x0, y0, 0).setColor(color);
        b.addVertex(m, x1, y1, 0).setColor(color);
        b.addVertex(m, x2, y2, 0).setColor(color);
        end(b);
    }

    static int argb(int alpha, int rgb) {
        return (alpha & 255) << 24 | (rgb & 0xFFFFFF);
    }

    static int mix(int a, int b, float k) {
        int r = Math.round(((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k);
        int gg = Math.round(((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k);
        int bb = Math.round((a & 255) * (1 - k) + (b & 255) * k);
        return (r << 16) | (gg << 8) | bb;
    }

    /** The colour's grey (for a disabled slot). */
    static int grey(int rgb) {
        int v = Math.round(((rgb >> 16) & 255) * 0.3f + ((rgb >> 8) & 255) * 0.59f + (rgb & 255) * 0.11f);
        return v << 16 | v << 8 | v;
    }
}
