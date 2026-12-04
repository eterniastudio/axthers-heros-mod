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
 * The chosen power beside the hotbar: its icon, a dark sweep while it cools down, the cast key, and its name for a
 * moment after it is chosen. While telekinesis holds something, a line under the crosshair says how to throw it.
 */
final class PowerHud {
    private PowerHud() {}

    private static final int ANNOUNCE_TICKS = 50;
    private static Power announced;
    private static int announceTicks = -1;

    static void announce(Power p) {
        announced = p;
        announceTicks = 0;
    }

    static void tick() {
        if (announceTicks >= 0 && ++announceTicks > ANNOUNCE_TICKS) announceTicks = -1;
    }

    static void render(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.options.hideGui || mc.player.isSpectator()) return;
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        Power p = PowerClient.selected();
        int size = 18;
        int x = w / 2 + 91 + 8, y = h - 21;
        g.fill(x - 2, y - 2, x + size + 2, y + size + 2, 0x90000000);
        RenderSystem.enableBlend();
        g.blit(PowerWheel.icon(p), x, y, 0, 0, size, size, size, size);
        float cool = SpellFx.cooldown(p, pt);
        if (cool > 0) {
            int covered = Math.round(size * cool);
            g.fill(x, y + size - covered, x + size, y + size, 0xB0000000);
            float secs = SpellFx.secondsLeft(p);
            String s = secs >= 10 ? String.valueOf(Math.round(secs)) : String.format("%.1f", secs);
            g.drawString(font, s, x + size / 2 - font.width(s) / 2, y + 5, 0xFFFFFFFF, true);
        }
        String key = PowerClient.CAST.getTranslatedKeyMessage().getString();
        g.drawString(font, key, x + size + 4, y + 5, 0xFFB8B0C8, true);

        if (announceTicks >= 0 && announced != null) {
            float t = (announceTicks + pt) / ANNOUNCE_TICKS;
            float a = t < 0.1f ? t / 0.1f : t > 0.7f ? 1 - (t - 0.7f) / 0.3f : 1f;
            int alpha = Mth.clamp(Math.round(a * 255), 8, 255);
            Component name = Component.translatable(announced.langKey());
            g.drawString(font, name, w / 2 - font.width(name) / 2, h - 72, (alpha << 24) | announced.color, true);
        }
        float charge = Charges.localLevel(pt);
        if (charge >= 0 && Charges.localPower() != null) chargeMeter(g, font, w, h, charge, Charges.localMultiplier(pt), Charges.localPower());
        if (SpellFx.gripping()) {
            Component line = Component.translatable("axthers_heros.power.telekinesis.holding", PowerClient.CAST.getTranslatedKeyMessage());
            g.drawString(font, line, w / 2 - font.width(line) / 2, h / 2 + 14, 0xFFD8B8FF, true);
        }
    }

    /** A bar over the hotbar filling as the hero gathers power, with how many times bigger the blast will be. */
    private static void chargeMeter(GuiGraphics g, Font font, int w, int h, float k, float times, Power p) {
        int barW = 140, x = w / 2 - barW / 2, y = h - 64;
        boolean full = k >= 1f;
        Minecraft mc = Minecraft.getInstance();
        long tick = mc.level == null ? 0 : mc.level.getGameTime();
        int shakeX = full ? (int) (tick * 7 % 3) - 1 : 0, shakeY = full ? (int) (tick * 5 % 3) - 1 : 0;
        x += shakeX;
        y += shakeY;
        g.fill(x - 2, y - 2, x + barW + 2, y + 6, 0xB0000000);
        int fill = Math.round(barW * k);
        int rgb = full && (tick / 2) % 2 == 0 ? 0xFFFFFF : p.color;
        g.fill(x, y, x + fill, y + 4, 0xFF000000 | rgb);
        g.fill(x, y, x + fill, y + 1, 0xFFFFFFFF);
        Component label = full ? Component.translatable("axthers_heros.power.overcharge.full", String.format("%.1f", times))
                : Component.translatable("axthers_heros.power.overcharge", Math.round(times * 100));
        g.drawString(font, label, w / 2 - font.width(label) / 2 + shakeX, y - 11, 0xFF000000 | (full ? 0xFFFFFF : p.color), true);
    }
}
