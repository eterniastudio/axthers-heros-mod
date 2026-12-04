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
        if (SpellFx.gripping()) {
            Component line = Component.translatable("axthers_heros.power.telekinesis.holding", PowerClient.CAST.getTranslatedKeyMessage());
            g.drawString(font, line, w / 2 - font.width(line) / 2, h / 2 + 14, 0xFFD8B8FF, true);
        }
    }
}
