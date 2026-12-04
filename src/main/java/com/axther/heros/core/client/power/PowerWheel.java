package com.axther.heros.core.client.power;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.power.Power;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4f;

/**
 * The power wheel: hold the wheel key and every power sits on a ring around the crosshair. Move the mouse toward one
 * (the view stays still while the wheel is open) or scroll, and let go to choose it. A quick tap without moving steps
 * to the next power instead.
 */
public final class PowerWheel {
    private PowerWheel() {}

    private static boolean open;
    private static float pointerX, pointerY, openTicks;
    private static int hovered = -1;
    private static boolean moved;
    private static long openedAt;

    static boolean open() {
        return open;
    }

    /** Whether the wheel takes the mouse right now (read by the mouse hook). */
    public static boolean isOpen() {
        return open;
    }

    static void openAt(Power current) {
        open = true;
        pointerX = pointerY = 0;
        hovered = current.ordinal();
        moved = false;
        openedAt = System.currentTimeMillis();
    }

    static void close() {
        open = false;
    }

    /** Closes the wheel; the power chosen, or null for a tap that never chose (the caller steps to the next one). */
    static @Nullable Power closeAndPick() {
        open = false;
        boolean tap = !moved && System.currentTimeMillis() - openedAt < 250;
        return tap || hovered < 0 ? null : Power.values()[hovered];
    }

    /** Raw mouse motion while the wheel is open (the camera does not turn). */
    public static void mouse(double dx, double dy) {
        pointerX += (float) dx / 140f;
        pointerY += (float) dy / 140f;
        float len = Mth.sqrt(pointerX * pointerX + pointerY * pointerY);
        if (len > 1f) {
            pointerX /= len;
            pointerY /= len;
        }
        if (len > 0.35f) {
            moved = true;
            hovered = slotAt(pointerX, pointerY);
        }
    }

    static void scroll(double amount) {
        if (amount == 0) return;
        int n = Power.values().length;
        hovered = Math.floorMod((hovered < 0 ? 0 : hovered) + (amount > 0 ? -1 : 1), n);
        moved = true;
        double a = angleOf(hovered);
        pointerX = (float) Math.cos(a) * 0.8f;
        pointerY = (float) Math.sin(a) * 0.8f;
    }

    /** Slot i sits at this screen angle (radians, 0 = right, clockwise with y down), slot 0 at the top. */
    private static double angleOf(int i) {
        return -Math.PI / 2 + i * Math.PI * 2 / Power.values().length;
    }

    private static int slotAt(float x, float y) {
        int n = Power.values().length;
        double a = Math.atan2(y, x) + Math.PI / 2 + Math.PI / n;
        return Math.floorMod((int) Math.floor(a / (Math.PI * 2 / n)), n);
    }

    static ResourceLocation icon(Power p) {
        return AxthersHeros.id("textures/gui/power/" + p.id + ".png");
    }

    // ------------------------------------------------------------------ drawing

    static void render(GuiGraphics g, DeltaTracker delta) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        float cx = w / 2f, cy = h / 2f;
        float outer = Math.min(w, h) * 0.36f, inner = outer * 0.42f;
        float grow = Mth.clamp((System.currentTimeMillis() - openedAt) / 120f, 0f, 1f);
        grow = 1 - (1 - grow) * (1 - grow);
        outer *= 0.85f + 0.15f * grow;
        int n = Power.values().length;
        double slice = Math.PI * 2 / n;

        g.flush();
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Matrix4f m = g.pose().last().pose();
        // the ring, each slice in its power's colour, the hovered one lit
        for (int i = 0; i < n; i++) {
            Power p = Power.values()[i];
            double a0 = angleOf(i) - slice / 2 + 0.012, a1 = angleOf(i) + slice / 2 - 0.012;
            boolean hot = i == hovered;
            int base = hot ? mixColor(p.color, 0x000000, 0.25f) : mixColor(p.color, 0x0A0810, 0.82f);
            int alpha = hot ? 0xE6 : 0xB8;
            sector(m, cx, cy, inner, outer * (hot ? 1.06f : 1f), a0, a1, (alpha << 24) | base, (alpha << 24) | mixColor(base, 0x000000, 0.35f));
            float cool = SpellFx.cooldown(p, pt);
            if (cool > 0) {
                // the part still cooling, drawn as a dark sweep over the slice
                double c1 = a0 + (a1 - a0) * cool;
                sector(m, cx, cy, inner, outer * (hot ? 1.06f : 1f), a0, c1, 0xA0000000, 0xA0000000);
            }
        }
        // the centre disc and a pointer toward the mouse
        sector(m, cx, cy, 0, inner * 0.94f, 0, Math.PI * 2, 0xD8080610, 0xD8141020);
        if (hovered >= 0) {
            double a = angleOf(hovered);
            Power p = Power.values()[hovered];
            sector(m, cx, cy, inner * 0.94f, inner, a - slice / 2, a + slice / 2, 0xFF000000 | p.color, 0xFF000000 | p.color);
        }
        RenderSystem.disableBlend();

        // icons, and the selected one ringed
        Power selected = PowerClient.selected();
        for (int i = 0; i < n; i++) {
            Power p = Power.values()[i];
            double a = angleOf(i);
            float r = (inner + outer) / 2f;
            int size = i == hovered ? 26 : 20;
            int x = Math.round(cx + (float) Math.cos(a) * r - size / 2f), y = Math.round(cy + (float) Math.sin(a) * r - size / 2f);
            RenderSystem.enableBlend();
            float dim = SpellFx.cooldown(p, pt) > 0 ? 0.45f : 1f;
            g.setColor(dim, dim, dim, 1f);
            g.blit(icon(p), x, y, 0, 0, size, size, size, size);
            g.setColor(1f, 1f, 1f, 1f);
            if (p == selected) g.renderOutline(x - 2, y - 2, size + 4, size + 4, 0xFFFFFFFF);
            float secs = SpellFx.secondsLeft(p);
            if (secs > 0) {
                String s = secs >= 10 ? String.valueOf(Math.round(secs)) : String.format("%.1f", secs);
                g.drawString(font, s, x + size / 2 - font.width(s) / 2, y + size + 1, 0xFFE0E0E0, true);
            }
        }

        // the name and what it does
        if (hovered >= 0) {
            Power p = Power.values()[hovered];
            Component name = Component.translatable(p.langKey()).withStyle(ChatFormatting.BOLD);
            int tw = font.width(name);
            g.drawString(font, name, Math.round(cx - tw / 2f), Math.round(cy - 14), 0xFF000000 | p.color, true);
            Component tag = Component.translatable(p.ultimate ? "axthers_heros.power.ultimate" : "axthers_heros.power.basic");
            g.drawString(font, tag, Math.round(cx - font.width(tag) / 2f), Math.round(cy - 3), 0xFFB8B0C8, true);
            var lines = font.split(Component.translatable(p.langKey() + ".desc"), Math.round(inner * 1.7f));
            int ly = Math.round(cy + 8);
            for (int k = 0; k < Math.min(3, lines.size()); k++) {
                var line = lines.get(k);
                g.drawString(font, line, Math.round(cx - font.width(line) / 2f), ly, 0xFFDAD4E6, true);
                ly += 9;
            }
        }
        Component hint = Component.translatable("axthers_heros.power.wheel_hint", PowerClient.CAST.getTranslatedKeyMessage());
        g.drawString(font, hint, Math.round(cx - font.width(hint) / 2f), Math.round(cy + outer + 10), 0xFFC8C0D8, true);
    }

    private static void sector(Matrix4f m, float cx, float cy, float r0, float r1, double a0, double a1, int inColor, int outColor) {
        int steps = Math.max(2, (int) Math.ceil((a1 - a0) / 0.06));
        BufferBuilder b = Tesselator.getInstance().begin(VertexFormat.Mode.TRIANGLES, DefaultVertexFormat.POSITION_COLOR);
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
        BufferUploader.drawWithShader(b.buildOrThrow());
    }

    static int mixColor(int a, int b, float k) {
        int r = Math.round(((a >> 16) & 255) * (1 - k) + ((b >> 16) & 255) * k);
        int gg = Math.round(((a >> 8) & 255) * (1 - k) + ((b >> 8) & 255) * k);
        int bb = Math.round((a & 255) * (1 - k) + (b & 255) * k);
        return (r << 16) | (gg << 8) | bb;
    }
}
