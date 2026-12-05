package com.axther.heros.core.client.power;

import com.axther.heros.core.power.Power;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;

/**
 * A small looping diagram of where each power reaches, seen from the side, drawn with flat shapes on the wheel's card:
 * a cone fanning, a seam opening, a ring travelling, a level cut passing through posts. It is a footprint, not a
 * preview of the world.
 */
final class WheelDiagram {
    private WheelDiagram() {}

    private static final int GROUND = 0xFF5A5468, HERO = 0xFFE8E4F0, DIM = 0x80FFFFFF;

    static void draw(GuiGraphics g, Power p, int x, int y, int w, int h, float seconds) {
        g.fill(x, y, x + w, y + h, 0xC0100C18);
        g.renderOutline(x, y, w, h, 0x60FFFFFF);
        float gy = y + h - 7;
        g.fill(x + 2, (int) gy, x + w - 2, (int) gy + 1, GROUND);
        float hx = x + 9;
        // the hero: a small upright mark at the left
        g.fill((int) hx - 1, (int) gy - 9, (int) hx + 2, (int) gy, HERO);
        float t = (seconds % 2.2f) / 2.2f;
        int col = 0xFF000000 | p.color;
        float reach = x + w - 8;
        switch (p) {
            case TELEKINESIS -> {
                float ox = Mth.lerp(t, reach - 10, hx + 18), oy = gy - 6 - 6 * Mth.sin(t * Mth.PI);
                float lag = 3 * Mth.sin(t * Mth.TWO_PI);
                GuiDraw.line(g, hx + 2, gy - 8, (hx + ox) / 2, (gy - 8 + oy) / 2 + lag, 1, col);
                GuiDraw.line(g, (hx + ox) / 2, (gy - 8 + oy) / 2 + lag, ox, oy, 1, col);
                g.fill((int) ox - 3, (int) oy - 3, (int) ox + 3, (int) oy + 3, 0xFFDCC8FF);
                for (int k = 0; k < 4; k++) {
                    int sx = (k & 1) == 0 ? -1 : 1, sy = (k & 2) == 0 ? -1 : 1;
                    float bx = ox + sx * 5, by = oy + sy * 5;
                    GuiDraw.line(g, bx, by, bx - sx * 2, by, 1, col);
                    GuiDraw.line(g, bx, by, bx, by - sy * 2, 1, col);
                }
            }
            case EMBER -> {
                float bx = Mth.lerp(Math.min(1, t * 1.6f), hx + 4, reach), by = gy - 6;
                if (t < 0.62f) {
                    g.fill((int) bx - 2, (int) by - 1, (int) bx + 2, (int) by + 2, 0xFFFFE0A0);
                    GuiDraw.line(g, bx - 10, by, bx - 2, by, 1, 0xA0FF7A2E);
                } else {
                    float k = (t - 0.62f) / 0.38f;
                    for (int i = 0; i < 5; i++) {
                        double a = -Math.PI / 2 + i * Math.PI * 2 / 5 + k * 0.6;
                        GuiDraw.line(g, reach, by, reach + (float) Math.cos(a) * 8 * k, by + (float) Math.sin(a) * 8 * k, 2, col);
                    }
                    g.fill((int) reach - 1, (int) by - 1, (int) reach + 2, (int) by + 2, 0xFF200808);
                }
            }
            case FROST -> {
                float k = Math.min(1, t * 1.4f);
                float len = (reach - hx) * k;
                GuiDraw.tri(g, hx + 3, gy - 7, hx + 3 + len, gy - 7 - len * 0.45f, hx + 3 + len, gy - 7 + Math.min(len * 0.45f, 6), 0x408FE3FF);
                for (int i = 0; i < 3; i++) {
                    float ex = hx + 3 + len * (0.5f + i * 0.25f), ey = gy - 7 - (i - 1) * len * 0.2f;
                    GuiDraw.line(g, hx + 3, gy - 7, ex, ey, 1, col);
                    GuiDraw.line(g, ex - 4, ey, ex - 1, ey - 3, 1, 0xFFFFFFFF);
                }
            }
            case CRIMSON_RIFT -> {
                float mx = (hx + reach) / 2 + 6;
                float open = t < 0.5f ? 0 : Mth.sin((t - 0.5f) * 2 * Mth.PI);
                g.fill((int) mx - 8, (int) gy - 22, (int) mx + 6, (int) gy, 0xFF8A8494);
                GuiDraw.line(g, mx - 14, gy + 4, mx + 12, gy - 26, 1 + 3 * open, open > 0.05f ? 0xFF000000 : col);
                if (open > 0.05f) GuiDraw.line(g, mx - 14, gy + 4, mx + 12, gy - 26, 1, col);
                if (t < 0.5f) {
                    g.fill((int) mx - 16, (int) gy + 3, (int) mx - 12, (int) gy + 6, col);
                    g.fill((int) mx + 10, (int) gy - 28, (int) mx + 14, (int) gy - 25, col);
                }
            }
            case BLACK_SUN -> {
                float mx = (hx + reach) / 2 + 6, sy = y + 8;
                g.fill((int) mx - 5, (int) sy - 3, (int) mx + 6, (int) sy + 4, 0xFF000000);
                g.renderOutline((int) mx - 6, (int) sy - 4, 13, 9, col);
                for (int i = 0; i < 4; i++) {
                    float px = mx - 12 + i * 8, py = Mth.lerp((t * 1.5f + i * 0.2f) % 1f, gy - 1, sy + 6);
                    g.fill((int) px, (int) py, (int) px + 1, (int) py + 3, DIM);
                }
                if (t > 0.6f) {
                    float r = (t - 0.6f) / 0.4f * (w / 2f - 10);
                    g.fill((int) (mx - r), (int) gy - 1, (int) (mx - r + 3), (int) gy + 1, col);
                    g.fill((int) (mx + r - 3), (int) gy - 1, (int) (mx + r), (int) gy + 1, col);
                }
            }
            case DETONATION -> {
                float mx = (hx + reach) / 2 + 6;
                for (int i = 0; i < 3; i++) {
                    if (t > 0.12f + i * 0.12f && t < 0.5f) g.fill((int) mx - 7 + i, (int) gy - 3 - i * 5, (int) mx + 8 - i, (int) gy - 2 - i * 5, col);
                }
                if (t >= 0.5f) {
                    float k = (t - 0.5f) / 0.5f;
                    float top = gy - 4 - 22 * k;
                    g.fill((int) mx - 1, (int) top, (int) mx + 2, (int) gy, 0xFFC85A20);
                    GuiDraw.sector(g, mx, top, 0, 4 + 5 * k, Math.PI, Math.PI * 2, 0xFFFFC870, 0xFFFF8A30);
                }
            }
            case SINGULARITY -> {
                float mx = (hx + reach) / 2 + 6, my = gy - 10;
                for (int i = 0; i < 3; i++) {
                    float r = (1 - (t + i / 3f) % 1f) * 14;
                    double a = (t * 6 + i * 2.1);
                    GuiDraw.line(g, mx + (float) Math.cos(a) * r, my + (float) Math.sin(a) * r * 0.6f,
                            mx + (float) Math.cos(a + 0.8) * r * 0.8f, my + (float) Math.sin(a + 0.8) * r * 0.48f, 1, col);
                }
                g.fill((int) mx, (int) my, (int) mx + 1, (int) my + 1, 0xFFFFFFFF);
            }
            case TEMPEST -> {
                float bx = Mth.lerp(t, hx + 20, reach - 6);
                for (int i = 0; i < 5; i++) {
                    float wy = gy - 2 - i * 5, ww = 2 + i * 2.2f;
                    GuiDraw.line(g, bx - ww, wy, bx + ww, wy - 1, 1, 0xFFE8EEF8);
                }
                for (int i = 0; i < 6; i++) g.fill((int) (bx - 8 - i * 5), (int) gy - 1, (int) (bx - 6 - i * 5), (int) gy, DIM);
            }
            case REWIND -> {
                float mx = (hx + reach) / 2, my = y + h / 2f - 2;
                GuiDraw.sector(g, mx, my, 9, 11, 0, Math.PI * 2, col, col);
                double a = -Math.PI / 2 - t * Math.PI * 2;
                GuiDraw.line(g, mx, my, mx + (float) Math.cos(a) * 8, my + (float) Math.sin(a) * 8, 2, 0xFFFFF4D0);
                for (int i = 0; i < 3; i++) {
                    float k = (t + i / 3f) % 1f;
                    float px = Mth.lerp(k, reach - 4, mx + 12);
                    g.fill((int) px, (int) gy - 3, (int) px + 2, (int) gy - 1, col);
                }
            }
            case STASIS -> {
                float mx = (hx + reach) / 2, my = gy - 10;
                float r = Math.min(1, t * 2) * 13;
                for (int i = 0; i < 6; i++) {
                    double a0 = i * Math.PI / 3 + Math.PI / 6, a1 = a0 + Math.PI / 3;
                    GuiDraw.line(g, mx + (float) Math.cos(a0) * r, my + (float) Math.sin(a0) * r, mx + (float) Math.cos(a1) * r, my + (float) Math.sin(a1) * r, 1, col);
                }
                float ax = t < 0.5f ? Mth.lerp(t * 2, hx + 4, mx - 2) : mx - 2;
                GuiDraw.line(g, ax - 6, my, ax, my, 1, 0xFFFFFFFF);
            }
            case HORIZON_CLEAVE -> {
                float ly = gy - 9;
                float front = Mth.lerp(t, hx + 4, reach);
                for (int i = 0; i < 4; i++) {
                    float px = hx + 22 + i * ((reach - hx - 26) / 3.5f);
                    boolean cut = front > px;
                    g.fill((int) px - 2, (int) ly, (int) px + 2, (int) gy, 0xFFD8D0C0);
                    int slide = cut ? (int) Math.min(5, (front - px) / 4) : 0;
                    g.fill((int) px - 2 + slide, (int) ly - 9, (int) px + 2 + slide, (int) ly - 1, 0xFFB8B0A0);
                }
                GuiDraw.line(g, hx + 2, ly, front, ly, 1, 0xFFFFFFFF);
            }
            case STARFALL -> {
                float mx = (hx + reach) / 2 + 6;
                if (t < 0.55f) {
                    float ry = Mth.lerp(t / 0.55f, y + 4, gy - 6);
                    g.fill((int) mx - 4, (int) ry - 4, (int) mx + 4, (int) ry + 4, 0xFF4A3A34);
                    g.fill((int) mx - 4, (int) ry + 3, (int) mx + 4, (int) ry + 5, col);
                } else {
                    float k = (t - 0.55f) / 0.45f;
                    for (int i = 0; i < 6; i++) {
                        float dx = (i - 2.5f) * 5, peak = 6 + (i * 7 % 5) * 3;
                        float yy = gy - 2 - peak * 4 * k * (1 - k) * (1 + (i % 2) * 0.4f);
                        g.fill((int) (mx + dx * (1 + k)), (int) yy, (int) (mx + dx * (1 + k)) + 2, (int) yy + 2, 0xFF7A6050);
                    }
                }
            }
            case ZENITH -> {
                float mx = (hx + reach) / 2 + 6;
                float sy = Mth.lerp(Math.min(1, t * 1.5f), y + 8, gy);
                GuiDraw.sector(g, mx, sy, 0, 7, Math.PI, Math.PI * 2, 0xFFFFE070, 0xFFFF9A10);
                if (t > 0.66f) {
                    float r = (t - 0.66f) / 0.34f * (w / 2f - 6);
                    g.fill((int) (mx - r), (int) gy - 3, (int) (mx + r), (int) gy - 1, 0xC0FFF4D0);
                }
            }
        }
    }
}
