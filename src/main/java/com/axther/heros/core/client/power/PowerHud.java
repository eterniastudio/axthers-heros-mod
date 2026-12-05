package com.axther.heros.core.client.power;

import com.axther.heros.core.power.Power;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

/**
 * The equipped power beside the hotbar: the same glyph as the wheel, a mark for its page, a shrinking arc and the
 * seconds while it cools down, and a rim that fills while it charges; its name for a moment after it is chosen. When
 * powers are off on the server, one plain status instead. While telekinesis holds something, a line under the
 * crosshair says how to throw it.
 */
final class PowerHud {
    private PowerHud() {}

    private static final int ANNOUNCE_TICKS = 50, REFUSED_TICKS = 40;
    private static Power announced;
    private static int announceTicks = -1, refusedTicks = -1;

    static void announce(Power p) {
        announced = p;
        announceTicks = 0;
    }

    /** A cast was refused before it was sent (powers off): say so, briefly. Nothing pretends it is ready. */
    static void refused() {
        refusedTicks = 0;
    }

    static void tick() {
        if (announceTicks >= 0 && ++announceTicks > ANNOUNCE_TICKS) announceTicks = -1;
        if (refusedTicks >= 0 && ++refusedTicks > REFUSED_TICKS) refusedTicks = -1;
    }

    static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.player.isSpectator()) return;
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        int size = 16;
        int x = w / 2 + 91 + 10, y = h - 20;
        Power p = PowerClient.usable();
        if (p == null) {
            Component off = Component.translatable("axthers_heros.power.off_short");
            g.fill(x - 3, y - 2, x + font.width(off) + 3, y + 12, 0x90000000);
            g.drawString(font, off, x, y + 2, 0xFFB8B0C8, true);
            if (refusedTicks >= 0) {
                Component line = Component.translatable("axthers_heros.power.all_off");
                g.drawString(font, line, w / 2 - font.width(line) / 2, h - 72, 0xFFE8E0F0, true);
            }
            return;
        }
        float cx = x + size / 2f, cy = y + size / 2f;
        GuiDraw.disc(g, cx, cy, 12, 0xA0000000);
        // charging: the rim fills clockwise from the top
        float charge = Charges.localLevel(pt);
        if (charge >= 0 && Charges.localPower() != null) {
            double a0 = -Math.PI / 2;
            GuiDraw.sector(g, cx, cy, 10, 12.5f, a0, a0 + Math.PI * 2 * charge, 0xFF000000 | p.color, 0xFFFFFFFF);
        }
        RenderSystem.enableBlend();
        g.blit(PowerWheel.smallIcon(p), x, y, 0, 0, size, size, size, size);
        // cooling: a dark sweep that shrinks as it comes back, and the seconds
        float cool = SpellFx.cooldown(p, pt);
        if (cool > 0) {
            double a0 = -Math.PI / 2;
            GuiDraw.sector(g, cx, cy, 0, 10, a0, a0 + Math.PI * 2 * cool, 0xA0000000, 0xA0000000);
            float secs = SpellFx.secondsLeft(p);
            String s = secs >= 10 ? String.valueOf(Math.round(secs)) : String.format("%.1f", secs);
            g.drawString(font, s, x + size / 2 - font.width(s) / 2, y + 4, 0xFFFFFFFF, true);
        }
        // which page it is on: the bracket or the crown, small, above it
        RenderSystem.enableBlend();
        g.pose().pushPose();
        g.pose().translate(x + size - 2, y - 7, 0);
        g.pose().scale(0.5f, 0.5f, 1f);
        g.blit(p.ultimate ? PowerWheel.TAB_ULTIMATES : PowerWheel.TAB_POWERS, 0, 0, 0, 0, 16, 16, 16, 16);
        g.pose().popPose();
        String key = PowerClient.CAST.getTranslatedKeyMessage().getString();
        g.drawString(font, key, x + size + 5, y + 4, 0xFFB8B0C8, true);

        if (announceTicks >= 0 && announced != null) {
            float t = (announceTicks + pt) / ANNOUNCE_TICKS;
            float a = t < 0.1f ? t / 0.1f : t > 0.7f ? 1 - (t - 0.7f) / 0.3f : 1f;
            int alpha = Mth.clamp(Math.round(a * 255), 8, 255);
            Component name = Component.translatable(announced.langKey());
            g.drawString(font, name, w / 2 - font.width(name) / 2, h - 72, (alpha << 24) | announced.color, true);
        }
        if (charge >= 0 && Charges.localPower() != null) chargeMeter(g, font, w, h, charge, Charges.localMultiplier(pt), Charges.localPower());
        rewindProgress(g, font, w, h, mc);
        if (SpellFx.gripping()) {
            Component line = Component.translatable("axthers_heros.power.telekinesis.holding", PowerClient.CAST.getTranslatedKeyMessage());
            g.drawString(font, line, w / 2 - font.width(line) / 2, h / 2 + 14, 0xFFD8B8FF, true);
        }
    }

    /**
     * The local caster's Rewind: how much of what it found is really back (the server's count, not a timer), and when
     * the last block has landed, how many it put back.
     */
    private static void rewindProgress(GuiGraphics g, Font font, int w, int h, Minecraft mc) {
        SpellFx.Cast c = SpellFx.lastRewind();
        if (c == null || mc.player == null || c.msg.caster() != mc.player.getId() || c.empty || c.total <= 0) return;
        long now = mc.level.getGameTime();
        if (c.doneAt >= 0 && now - c.doneAt > 50) return;
        int barW = 120, x = w / 2 - barW / 2, y = h - 64;
        float share = c.doneAt >= 0 ? 1f : Math.min(1f, c.done / c.total);
        g.fill(x - 2, y - 2, x + barW + 2, y + 5, 0x90000000);
        g.fill(x, y, x + Math.round(barW * share), y + 3, 0xFF000000 | 0xFFD66B);
        Component label = c.doneAt >= 0 ? Component.translatable("axthers_heros.power.rewind.done", Math.round(c.total))
                : Component.translatable("axthers_heros.power.rewind.progress", Math.round(c.done), Math.round(c.total));
        g.drawString(font, label, w / 2 - font.width(label) / 2, y - 11, 0xFFFFE8A0, true);
    }

    /** A bar over the hotbar filling as the hero gathers power, with how many times bigger the blast will be. */
    private static void chargeMeter(GuiGraphics g, Font font, int w, int h, float k, float times, Power p) {
        int barW = 140, x = w / 2 - barW / 2, y = h - 64;
        boolean full = k >= 1f;
        Minecraft mc = Minecraft.getInstance();
        long tick = mc.level == null ? 0 : mc.level.getGameTime();
        boolean calm = PowerClientConfig.reduced();
        int shakeX = full && !calm ? (int) (tick * 7 % 3) - 1 : 0, shakeY = full && !calm ? (int) (tick * 5 % 3) - 1 : 0;
        x += shakeX;
        y += shakeY;
        g.fill(x - 2, y - 2, x + barW + 2, y + 6, 0xB0000000);
        int fill = Math.round(barW * k);
        int rgb = full && !calm && (tick / 2) % 2 == 0 ? 0xFFFFFF : p.color;
        g.fill(x, y, x + fill, y + 4, 0xFF000000 | rgb);
        g.fill(x, y, x + fill, y + 1, 0xFFFFFFFF);
        // the glyph rides the meter's head, so the charge reads as this power's
        RenderSystem.enableBlend();
        g.blit(PowerWheel.smallIcon(p), x - 20, y - 6, 0, 0, 16, 16, 16, 16);
        Component label = full ? Component.translatable("axthers_heros.power.overcharge.full", String.format("%.1f", times))
                : Component.translatable("axthers_heros.power.overcharge", Math.round(times * 100));
        g.drawString(font, label, w / 2 - font.width(label) / 2 + shakeX, y - 11, 0xFF000000 | (full ? 0xFFFFFF : p.color), true);
    }
}
