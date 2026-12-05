package com.axther.heros.core.client.power;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.power.Power;
import com.axther.heros.core.power.PowerTabs;
import com.axther.heros.core.power.PowerTabs.Tab;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.ChatFormatting;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.util.FormattedCharSequence;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The power wheel: two pages, Powers (three wide wedges) and Ultimates (ten equal sectors), whose slots never move.
 * Hold the wheel key, point or scroll (or step with the wheel's arrow keys), switch page with the wheel's page key, and
 * let go to equip what is under the pointer. A quick tap with no deliberate movement steps to the next power on the
 * equipped page. Pointing back into the middle after moving cancels; Escape, a lost focus or any interruption cancels
 * too, and nothing is equipped until the release confirms it. Browsing never casts and never starts a cooldown.
 */
public final class PowerWheel {
    private PowerWheel() {}

    /** A press shorter than this, without moving, is a tap. */
    static final long TAP_MS = 250;
    private static final float DEAD = 0.35f, CENTER = 0.2f;

    private static boolean open, statusOnly;
    private static float pointerX, pointerY;
    private static Tab page = Tab.POWERS;
    private static int hovered = -1;
    /** The pointer, a scroll, a step or a page switch chose something on purpose. */
    private static boolean moved, dragged;
    private static long openedAt;
    /** Where the hover was last left on each page this session. */
    private static final int[] PAGE_HOVER = {-1, -1};

    static boolean open() {
        return open;
    }

    /** Whether the wheel takes the mouse right now (read by the mouse hook). */
    public static boolean isOpen() {
        return open;
    }

    /** The page on show and the slot under the pointer (-1: none), for the test harness. */
    public static Tab page() {
        return page;
    }

    public static int hovered() {
        return hovered;
    }

    static void openAt(Power equipped) {
        open = true;
        statusOnly = false;
        pointerX = pointerY = 0;
        page = PowerTabs.of(equipped);
        hovered = PowerTabs.slot(equipped);
        PAGE_HOVER[page.ordinal()] = hovered;
        moved = dragged = false;
        openedAt = System.currentTimeMillis();
    }

    /** Powers are off on this server: the wheel only says so while the key is held. */
    static void openStatus() {
        open = true;
        statusOnly = true;
        hovered = -1;
        moved = false;
        openedAt = System.currentTimeMillis();
    }

    /** Closed without choosing anything (Escape, focus lost, a screen opened, logged out): the equipped power stays. */
    static void cancel() {
        open = false;
        statusOnly = false;
    }

    static void close() {
        cancel();
    }

    /**
     * Closes on the key's release. Returns the power to equip, or null to keep the current one: a tap steps to the next
     * power on the equipped page; a deliberate choice equips it (unless its page is switched off); a long hold without
     * moving, or a drag back into the middle, keeps what was equipped.
     */
    static @Nullable Power closeAndPick(Power equipped) {
        boolean wasStatus = statusOnly;
        cancel();
        if (wasStatus) return null;
        boolean tap = !moved && System.currentTimeMillis() - openedAt < TAP_MS;
        if (tap) return PowerTabs.next(equipped);
        if (!moved || hovered < 0) return null;
        Power p = PowerTabs.members(page).get(hovered);
        return PowerClient.mayEquip(p) ? p : null;
    }

    /** Raw mouse motion while the wheel is open (the camera does not turn). */
    public static void mouse(double dx, double dy) {
        if (!open || statusOnly) return;
        pointerX += (float) dx / 140f;
        pointerY += (float) dy / 140f;
        float len = Mth.sqrt(pointerX * pointerX + pointerY * pointerY);
        if (len > 1f) {
            pointerX /= len;
            pointerY /= len;
            len = 1f;
        }
        if (len > DEAD) {
            moved = dragged = true;
            hovered = PowerTabs.slotAt(page, Math.atan2(pointerY, pointerX), hovered);
            PAGE_HOVER[page.ordinal()] = hovered;
        } else if (dragged && len < CENTER) {
            // pointed back into the middle: nothing will be equipped
            hovered = -1;
        }
    }

    static void scroll(double amount) {
        if (amount == 0 || !open || statusOnly) return;
        step(amount > 0 ? -1 : 1);
    }

    /** One slot clockwise (+1) or counterclockwise (-1), from the keyboard or the scroll wheel. */
    static void step(int steps) {
        if (!open || statusOnly) return;
        hovered = PowerTabs.step(page, hovered, steps);
        PAGE_HOVER[page.ordinal()] = hovered;
        moved = true;
        dragged = false;
        double a = PowerTabs.angle(page, hovered);
        pointerX = (float) Math.cos(a) * 0.8f;
        pointerY = (float) Math.sin(a) * 0.8f;
    }

    /** Shows the other page (previews only: nothing is equipped until the release). */
    static void switchPage() {
        if (!open || statusOnly) return;
        PAGE_HOVER[page.ordinal()] = hovered;
        page = page.other();
        int keep = PAGE_HOVER[page.ordinal()];
        if (keep < 0) {
            Power fav = PowerClientConfig.favorite(page);
            keep = fav == null ? 0 : PowerTabs.slot(fav);
        }
        hovered = keep;
        moved = true;
        dragged = false;
        double a = PowerTabs.angle(page, hovered);
        pointerX = (float) Math.cos(a) * 0.8f;
        pointerY = (float) Math.sin(a) * 0.8f;
        PowerClientConfig.taughtTabs(true);
    }

    static ResourceLocation icon(Power p) {
        return AxthersHeros.id("textures/gui/power/" + p.id + ".png");
    }

    static ResourceLocation smallIcon(Power p) {
        return AxthersHeros.id("textures/gui/power/" + p.id + "_small.png");
    }

    static final ResourceLocation TAB_POWERS = AxthersHeros.id("textures/gui/power/tab_powers_small.png"),
            TAB_ULTIMATES = AxthersHeros.id("textures/gui/power/tab_ultimates_small.png"),
            LOCK = AxthersHeros.id("textures/gui/power/lock_small.png");

    // ------------------------------------------------------------------ drawing

    static void render(GuiGraphics g, DeltaTracker delta) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        float cx = w / 2f, cy = h / 2f - 2;
        if (statusOnly) {
            drawStatus(g, font, cx, cy);
            return;
        }
        boolean compact = PowerClientConfig.compact() || h < 250 || w < 360;
        float outer = Math.min(w, h) * (compact ? 0.26f : 0.29f), inner = outer * 0.5f;
        float grow = Mth.clamp((System.currentTimeMillis() - openedAt) / 110f, 0f, 1f);
        grow = 1 - (1 - grow) * (1 - grow);
        float r1 = outer * (0.9f + 0.1f * grow);
        List<Power> slots = PowerTabs.members(page);
        int n = slots.size();
        double half = PowerTabs.half(page);
        boolean pageOff = !PowerClient.pageAllowed(page);
        Power equipped = PowerClient.selected();
        long now = System.currentTimeMillis();

        // a dark backing, so the wheel reads against a bright sky
        GuiDraw.disc(g, cx, cy, r1 * 1.16f, 0xB0080610);
        for (int i = 0; i < n; i++) {
            Power p = slots.get(i);
            double mid = PowerTabs.angle(page, i);
            double a0 = mid - half + 0.025, a1 = mid + half - 0.025;
            boolean hot = i == hovered;
            int rgb = pageOff ? GuiDraw.grey(p.color) : p.color;
            int base = GuiDraw.mix(rgb, 0x0A0810, hot ? 0.45f : 0.8f);
            GuiDraw.sector(g, cx, cy, inner, r1, a0, a1, GuiDraw.argb(0xE0, base), GuiDraw.argb(0xE0, GuiDraw.mix(base, 0, 0.35f)));
            // hovered: the rim extends
            if (hot) GuiDraw.sector(g, cx, cy, r1, r1 * 1.09f, a0, a1, GuiDraw.argb(0xF0, rgb), GuiDraw.argb(0xF0, GuiDraw.mix(rgb, 0xFFFFFF, 0.3f)));
            // cooling: an arc along the inner edge shrinks as it comes back, with the seconds left by the glyph
            float cool = SpellFx.cooldown(p, pt);
            if (cool > 0) {
                double c1 = a0 + (a1 - a0) * cool;
                GuiDraw.sector(g, cx, cy, inner + 1, inner + 4, a0, c1, 0xF0FFFFFF, 0xF0FFFFFF);
                GuiDraw.sector(g, cx, cy, inner + 4, r1, a0, c1, 0x70000000, 0x70000000);
            }
            // equipped: a fixed notch on the outer rim, pointing in
            if (p == equipped) {
                float nx = cx + (float) Math.cos(mid) * r1, ny = cy + (float) Math.sin(mid) * r1;
                float ix = cx + (float) Math.cos(mid) * (r1 - 7), iy = cy + (float) Math.sin(mid) * (r1 - 7);
                float tx = (float) -Math.sin(mid) * 4, ty = (float) Math.cos(mid) * 4;
                GuiDraw.tri(g, nx + tx, ny + ty, nx - tx, ny - ty, ix, iy, 0xFFFFFFFF);
            }
        }
        GuiDraw.disc(g, cx, cy, inner - 2, 0xE00A0812);
        if (hovered >= 0) {
            double mid = PowerTabs.angle(page, hovered);
            Power p = slots.get(hovered);
            GuiDraw.sector(g, cx, cy, inner - 3, inner - 1, mid - half, mid + half, 0xFF000000 | p.color, 0xFF000000 | p.color);
        }

        // the glyphs; a slot's seconds of cooldown under it; a lock on a page the server switched off
        float ring = (inner + r1) / 2f;
        boolean bigGlyphs = r1 - inner >= 34;
        for (int i = 0; i < n; i++) {
            Power p = slots.get(i);
            double a = PowerTabs.angle(page, i);
            int size = bigGlyphs ? 32 : 16;
            int x = Math.round(cx + (float) Math.cos(a) * ring - size / 2f), y = Math.round(cy + (float) Math.sin(a) * ring - size / 2f);
            float dim = pageOff ? 0.35f : SpellFx.cooldown(p, pt) > 0 ? 0.55f : i == hovered ? 1f : 0.85f;
            RenderSystem.enableBlend();
            g.setColor(dim, dim, dim, 1f);
            g.blit(bigGlyphs ? icon(p) : smallIcon(p), x, y, 0, 0, size, size, size, size);
            g.setColor(1f, 1f, 1f, 1f);
            if (pageOff) g.blit(LOCK, x + size - 10, y + size - 10, 0, 0, 16, 16, 16, 16);
            float secs = SpellFx.secondsLeft(p);
            if (secs > 0 && !pageOff) {
                String s = secs >= 10 ? String.valueOf(Math.round(secs)) : String.format("%.1f", secs);
                g.drawString(font, s, x + size / 2 - font.width(s) / 2, y + size - 4, 0xFFFFFFFF, true);
            }
        }

        float tabsY = Math.max(24, cy - r1 * 1.16f - 16);
        drawTabs(g, font, cx, tabsY, pageOff);
        drawCenter(g, font, slots, cx, cy, inner, pageOff, compact, pt);
        // the controls above the page names, clear of the wheel and the hotbar
        // on a short screen the one-line hint (and the one-time tip under it) fit above the tabs
        boolean shortHint = compact || h < 320;
        drawHint(g, font, cx, Math.max(2, tabsY - (shortHint ? 26 : 36)), shortHint);
        if (!compact && hovered >= 0) drawCard(g, font, slots.get(hovered), cx + r1 * 1.16f + 10, cy - 46, w, now);
    }

    private static void drawStatus(GuiGraphics g, Font font, float cx, float cy) {
        Component line = Component.translatable("axthers_heros.power.all_off");
        int tw = font.width(line);
        g.fill(Math.round(cx - tw / 2f) - 24, Math.round(cy) - 12, Math.round(cx + tw / 2f) + 8, Math.round(cy) + 12, 0xD0080610);
        RenderSystem.enableBlend();
        g.blit(LOCK, Math.round(cx - tw / 2f) - 20, Math.round(cy) - 8, 0, 0, 16, 16, 16, 16);
        g.drawString(font, line, Math.round(cx - tw / 2f), Math.round(cy) - 4, 0xFFE8E0F0, true);
    }

    /** The two page names: a three-notch bracket for Powers, a split crown for Ultimates; the shown one underlined. */
    private static void drawTabs(GuiGraphics g, Font font, float cx, float y, boolean pageOff) {
        Component pw = Component.translatable("axthers_heros.power.tab.powers"), ul = Component.translatable("axthers_heros.power.tab.ultimates");
        int gap = 14, wp = 18 + font.width(pw), wu = 18 + font.width(ul);
        int x0 = Math.round(cx - (wp + gap + wu) / 2f), yy = Math.round(y);
        drawTab(g, font, pw, TAB_POWERS, x0, yy, wp, page == Tab.POWERS, false);
        drawTab(g, font, ul, TAB_ULTIMATES, x0 + wp + gap, yy, wu, page == Tab.ULTIMATES, !PowerClient.pageAllowed(Tab.ULTIMATES));
    }

    private static void drawTab(GuiGraphics g, Font font, Component name, ResourceLocation mark, int x, int y, int width, boolean on, boolean off) {
        g.fill(x - 4, y - 4, x + width + 4, y + 14, on ? 0xE0201A2C : 0xA0100C18);
        RenderSystem.enableBlend();
        float k = on ? 1f : 0.6f;
        g.setColor(k, k, k, 1f);
        g.blit(off ? LOCK : mark, x, y - 3, 0, 0, 16, 16, 16, 16);
        g.setColor(1f, 1f, 1f, 1f);
        g.drawString(font, name, x + 18, y + 1, on ? 0xFFFFFFFF : 0xFF9890A8, true);
        if (on) g.fill(x, y + 12, x + width, y + 14, 0xFFFFFFFF);
    }

    /** The middle: the glyph, the name, one instruction, and whether it is ready. */
    private static void drawCenter(GuiGraphics g, Font font, List<Power> slots, float cx, float cy, float inner, boolean pageOff, boolean compact, float pt) {
        if (hovered < 0) {
            Component c = Component.translatable(moved ? "axthers_heros.power.wheel_cancel" : "axthers_heros.power.wheel_keep");
            g.drawString(font, c, Math.round(cx - font.width(c) / 2f), Math.round(cy - 4), 0xFFB8B0C8, true);
            return;
        }
        Power p = slots.get(hovered);
        boolean bigGlyph = inner >= 56 && !compact;
        int gs = bigGlyph ? 32 : 16;
        RenderSystem.enableBlend();
        g.blit(bigGlyph ? icon(p) : smallIcon(p), Math.round(cx - gs / 2f), Math.round(cy - inner * 0.62f), 0, 0, gs, gs, gs, gs);
        int y = Math.round(cy - inner * 0.62f) + gs + 2;
        Component name = Component.translatable(p.langKey()).withStyle(ChatFormatting.BOLD);
        g.drawString(font, name, Math.round(cx - font.width(name) / 2f), y, 0xFF000000 | GuiDraw.mix(p.color, 0xFFFFFF, 0.35f), true);
        y += 10;
        Component state;
        int stateColor;
        float secs = SpellFx.secondsLeft(p);
        if (pageOff) {
            state = Component.translatable("axthers_heros.power.state.off");
            stateColor = 0xFFFF9090;
        } else if (secs > 0) {
            state = Component.translatable("axthers_heros.power.state.cooling", secs >= 10 ? String.valueOf(Math.round(secs)) : String.format("%.1f", secs));
            stateColor = 0xFFD0C8E0;
        } else {
            state = Component.translatable("axthers_heros.power.state.ready");
            stateColor = 0xFFFFFFFF;
        }
        // the instruction in small type, so it fits the middle
        g.pose().pushPose();
        g.pose().translate(cx, y, 0);
        g.pose().scale(0.75f, 0.75f, 1f);
        List<FormattedCharSequence> lines = font.split(Component.translatable(p.langKey() + ".how"), Math.round(inner * 2.3f));
        int ly = 0;
        for (int k = 0; k < Math.min(2, lines.size()); k++) {
            g.drawString(font, lines.get(k), -font.width(lines.get(k)) / 2, ly, 0xFFDAD4E6, true);
            ly += 10;
        }
        g.drawString(font, state, -font.width(state) / 2, ly + 2, stateColor, true);
        g.pose().popPose();
    }

    private static void drawHint(GuiGraphics g, Font font, float cx, float y, boolean compact) {
        Component hint = compact
                ? Component.translatable("axthers_heros.power.wheel_hint_short", PowerClient.WHEEL_TAB.getTranslatedKeyMessage())
                : Component.translatable("axthers_heros.power.wheel_hint", PowerClient.WHEEL_LEFT.getTranslatedKeyMessage(),
                PowerClient.WHEEL_RIGHT.getTranslatedKeyMessage(), PowerClient.WHEEL_TAB.getTranslatedKeyMessage(),
                PowerClient.CAST.getTranslatedKeyMessage());
        List<FormattedCharSequence> lines = font.split(hint, 300);
        int yy = Math.round(y);
        for (FormattedCharSequence line : lines) {
            g.drawString(font, line, Math.round(cx - font.width(line) / 2f), yy, 0xFFC8C0D8, true);
            yy += 10;
        }
        if (!PowerClientConfig.taughtTabs()) {
            Component teach = Component.translatable("axthers_heros.power.wheel_teach", PowerClient.WHEEL_TAB.getTranslatedKeyMessage());
            g.drawString(font, teach, Math.round(cx - font.width(teach) / 2f), yy + 2, 0xFFFFE08A, true);
        }
    }

    /** Beside the wheel when there is room: what the power does, and a diagram of where it reaches. */
    private static void drawCard(GuiGraphics g, Font font, Power p, float x, float y, int screenW, long now) {
        int cw = 150;
        if (x + cw > screenW - 4) return;
        int xi = Math.round(x), yi = Math.round(y);
        List<FormattedCharSequence> lines = font.split(Component.translatable(p.langKey() + ".desc"), cw - 8);
        int th = Math.min(5, lines.size()) * 10;
        g.fill(xi, yi, xi + cw, yi + th + 62, 0xC0080610);
        int ly = yi + 4;
        for (int k = 0; k < Math.min(5, lines.size()); k++) {
            g.drawString(font, lines.get(k), xi + 4, ly, 0xFFDAD4E6, true);
            ly += 10;
        }
        WheelDiagram.draw(g, p, xi + 4, ly + 4, cw - 8, 50, (now % 100000L) / 1000f);
    }
}
