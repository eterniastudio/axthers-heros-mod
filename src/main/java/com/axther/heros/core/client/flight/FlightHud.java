package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightStyle;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import com.mojang.math.Axis;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor.ARGB32;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

/**
 * Flight on the HUD, kept to what is needed now: speed lines at the edges of the screen while surging (the middle
 * stays clear: one focal point, where you are going; in a dive they gather at the top and bottom edges), a short label
 * when the style changes, two small wings under the crosshair that droop and fade when a timed or draining flight is
 * about to end,
 * and for the first few flights a coach that teaches one lesson at a time below the crosshair (look and fly, then rise
 * and sink, then the surge, then the sway), each control fading out once used and the next lesson appearing only after
 * it (taught through play).
 */
public final class FlightHud {
    /** Vanilla's vignette, dark at the corners, drawn with its own multiply blend for the dive. */
    private static final ResourceLocation VIGNETTE = ResourceLocation.withDefaultNamespace("textures/misc/vignette.png");
    private FlightHud() {}

    public static final ResourceLocation LINES_ID = AxthersHeros.id("flight_speed_lines");
    public static final ResourceLocation LABELS_ID = AxthersHeros.id("flight_labels");

    /** The controls the coach teaches, in the order shown. */
    public enum Control { LOOK, FORWARD, RISE, SURGE, STYLE, BOOM, TRICK }

    /** The coach's lessons, one at a time: each shows its controls until all are used. */
    private static final Control[][] LESSONS = {{Control.LOOK, Control.FORWARD}, {Control.RISE}, {Control.SURGE}, {Control.STYLE}, {Control.BOOM}, {Control.TRICK}};
    /** A lesson nobody acts on gives way after this many ticks; the whole coach after the last. */
    private static final int LESSON_TICKS = 20 * 15, COACH_TICKS = LESSON_TICKS * LESSONS.length + 100;

    private static final int STREAKS = 44;
    private static final ResourceLocation WIND = AxthersHeros.id("flight_wind");
    private static boolean windActive;
    private static int clock;
    private static float lines, linesO;
    private static FlightStyle toastStyle;
    private static int toastTicks = -1;
    private static int coachTicks = -1;
    private static int lesson, lessonTicks;
    private static final EnumSet<Control> USED = EnumSet.noneOf(Control.class);
    private static final float[] FADE = new float[Control.values().length];
    private static boolean coachCanSurge, coachCanSway;

    public static void tick() {
        clock++;
        linesO = lines;
        float target = 0f;
        FlightProfile prof = FlightController.profile();
        if (prof != null && prof.canSurge()) {
            float s = FlightController.BODY.surge;
            float speed = (float) (FlightController.BODY.speed() / Math.max(0.2, prof.surge()));
            target = Mth.clamp((Math.min(s, speed) - 0.35f) / 0.55f, 0f, 1f);
        } else if (Minecraft.getInstance().player != null && FlightPoses.mounted(Minecraft.getInstance().player)) {
            // a fast mount draws them too
            float sp = FlightPoses.INSTANCE.pose(Minecraft.getInstance().player.getId(), 1f).speed01();
            target = Mth.clamp((sp - 0.55f) / 0.4f, 0f, 1f);
        }
        target = Math.max(target, Aerobatics.boostIntensity() * 1.55f);
        lines += (target - lines) * (target > lines ? 0.2f : 0.12f);
        if (toastTicks >= 0 && ++toastTicks > 40) toastTicks = -1;
        if (coachTicks >= 0) {
            coachTicks++;
            lessonTicks++;
            for (Control c : Control.values()) {
                if (USED.contains(c)) FADE[c.ordinal()] = Math.min(1f, FADE[c.ordinal()] + 0.06f);
            }
            // the next lesson once this one is learned (or ignored for long enough), then a short breath before it shows
            while (lesson < LESSONS.length && (learned(LESSONS[lesson]) || lessonTicks > LESSON_TICKS)) {
                for (Control c : LESSONS[lesson]) FADE[c.ordinal()] = 1f;
                lesson++;
                lessonTicks = -10;
            }
            if (lesson >= LESSONS.length || coachTicks > COACH_TICKS) coachTicks = -1;
        }
    }

    /** Every control of a lesson this profile has was used and has faded (controls it lacks count as learned). */
    private static boolean learned(Control[] l) {
        for (Control c : l) if (shown(c) && FADE[c.ordinal()] < 1f) return false;
        return true;
    }

    private static boolean shown(Control c) {
        return switch (c) {
            case SURGE -> coachCanSurge;
            case STYLE -> coachCanSway;
            case BOOM, TRICK -> FlightService.HERO.equals(FlightController.source());
            default -> true;
        };
    }

    // ------------------------------------------------------------------ events

    public static void styleChanged(FlightStyle style) {
        toastStyle = style;
        toastTicks = 0;
    }

    public static void coachUsed(Control c) {
        if (coachTicks >= 0) USED.add(c);
    }

    static void flightStarted(FlightProfile prof) {
        if (!FlightClientConfig.get(FlightClientConfig.COACH)) return;
        int left = FlightClientConfig.get(FlightClientConfig.COACH_FLIGHTS_LEFT);
        if (left <= 0) return;
        FlightClientConfig.COACH_FLIGHTS_LEFT.set(left - 1);
        FlightClientConfig.COACH_FLIGHTS_LEFT.save();
        coachTicks = 0;
        lesson = 0;
        lessonTicks = 0;
        USED.clear();
        Arrays.fill(FADE, 0f);
        coachCanSurge = prof.canSurge();
        coachCanSway = prof.powered();
    }

    static void flightEnded() {
        coachTicks = -1;
    }

    // ------------------------------------------------------------------ speed lines

    public static void renderWind(net.neoforged.neoforge.client.event.RenderLevelStageEvent event) {
        if (event.getStage() != net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_PARTICLES) return;
        float pt = event.getPartialTick().getGameTimeDeltaPartialTick(false);
        var mc = Minecraft.getInstance();
        float strength = Mth.lerp(pt, linesO, lines) * (float)FlightClientConfig.get(FlightClientConfig.SPEED_LINES);
        boolean visible = strength > 0.01f && mc.options.getCameraType().isFirstPerson() && mc.player != null;
        if (!visible && !windActive) return;
        var manager = foundry.veil.api.client.render.VeilRenderSystem.renderer().getPostProcessingManager();
        if (windActive != visible) {
            if (visible) manager.add(WIND);
            else manager.remove(WIND);
            windActive = visible;
        }
        var pipeline = visible ? manager.getPipeline(WIND) : null;
        if (pipeline != null) {
            pipeline.getUniformSafe("WindAmount").setFloat(strength);
            pipeline.getUniformSafe("Boost").setFloat(Aerobatics.boostIntensity() * strength);
            pipeline.getUniformSafe("WindTime").setFloat((clock + pt) / 20f);
            pipeline.getUniformSafe("WindBank").setFloat(FlightController.BODY.bank / 60f);
        }
    }

    public static void renderLines(GuiGraphics g, DeltaTracker delta) {
        float strength = Mth.lerp(delta.getGameTimeDeltaPartialTick(false), linesO, lines)
                * (float) FlightClientConfig.get(FlightClientConfig.SPEED_LINES);
        if (strength < 0.01f || windActive) return;
        int w = g.guiWidth(), h = g.guiHeight();
        float cx = w / 2f, cy = h / 2f;
        float reach = Mth.sqrt(cx * cx + cy * cy);
        float time = clock + delta.getGameTimeDeltaPartialTick(false);
        int rgb = tint();
        // in a dive (or a steep climb) the streaks gather at the top and bottom edges, the direction the world rushes, and
        // the view closes in from the corners (vanilla's own vignette texture and blend, darker at the corners)
        float vertical = verticalBias();
        if (vertical > 0.01f) {
            float k = Mth.clamp(vertical * strength * 0.55f, 0f, 1f);
            com.mojang.blaze3d.systems.RenderSystem.enableBlend();
            com.mojang.blaze3d.systems.RenderSystem.blendFunc(com.mojang.blaze3d.platform.GlStateManager.SourceFactor.ZERO, com.mojang.blaze3d.platform.GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
            g.setColor(k, k, k, 1);
            g.blit(VIGNETTE, 0, 0, 0f, 0f, w, h, w, h);
            g.setColor(1, 1, 1, 1);
            com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        }
        for (int i = 0; i < STREAKS; i++) {
            // each streak lives a short while, then is reborn at a new angle (a hash of its slot and generation)
            float life = 9f + (hash(i, 0) % 7);
            float phase = (hash(i, 1) % 100) / 100f * life;
            int gen = (int) ((time + phase) / life);
            float age = ((time + phase) % life) / life;
            float ang = (hash(i, gen + 7) % 3600) / 3600f * Mth.TWO_PI;
            if ((hash(i, gen + 17) % 100) / 100f < vertical * 0.6f) {
                // folded into the bands around straight up and straight down
                ang = Mth.HALF_PI + ((hash(i, gen + 19) % 2 == 0) ? 0 : Mth.PI) + ((hash(i, gen + 23) % 1000) / 1000f - 0.5f) * 1.2f;
            }
            // keep the middle clear: streaks start 55 to 75 % of the way to the screen's edge along their own direction
            // (so the ones straight up and down, which gather in a dive, are on screen too) and run outward
            float dx0 = Mth.cos(ang), dy0 = Mth.sin(ang);
            float edge = Math.min(Math.abs(dx0) > 1e-3f ? cx / Math.abs(dx0) : reach, Math.abs(dy0) > 1e-3f ? cy / Math.abs(dy0) : reach);
            float r0 = edge * (0.55f + (hash(i, gen + 13) % 20) / 100f) + age * edge * 0.25f;
            // fewer, longer streaks as the surge peaks
            float len = edge * (0.16f + (hash(i, gen + 3) % 14) / 100f) * (0.6f + strength * 0.7f);
            float a = strength * Mth.sin(age * Mth.PI) * (0.36f + (hash(i, gen + 5) % 16) / 100f);
            if (a < 0.01f) continue;
            float dx = Mth.cos(ang), dy = Mth.sin(ang);
            float x0 = cx + dx * r0, y0 = cy + dy * r0;
            // one soft tapered stroke: alpha rises from nothing at the head and falls to nothing at the tail, widest past
            // the middle; a faint dark halo half again as wide under it keeps it readable on a bright sky or snow
            softStreak(g, x0, y0, dx, dy, len, 1.8f, rgb, a);
        }
    }

    /** 0 in level flight, 1 head down in a dive (or straight up): the share of streaks gathered top and bottom. */
    private static float verticalBias() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0f;
        float lean = FlightPoses.INSTANCE.pose(mc.player.getId(), 1f).pitch();
        float pitch = Math.abs(mc.player.getXRot());
        return Mth.clamp(Math.max((lean - 110f) / 40f, (pitch - 50f) / 30f), 0f, 1f);
    }

    private static int tint() {
        ResourceLocation src = FlightController.source();
        if (FlightService.BAT.equals(src)) return 0xD9C6BE;
        if (FlightService.ASTRAL.equals(src)) return 0xC9D6EE;
        if (FlightService.BIRD.equals(src)) return 0xE4E0CF;
        return 0xE8E4DA;
    }

    private static int hash(int a, int b) {
        int h = a * 0x45D9F3B ^ b * 0x119DE1F3;
        h ^= h >>> 16;
        h *= 0x45D9F3B;
        h ^= h >>> 16;
        return h & 0x7FFFFFFF;
    }

    /** A streak as a few segments: alpha and width follow a soft hump along it (no hard ends), over a faint dark halo. */
    private static void softStreak(GuiGraphics g, float x0, float y0, float dx, float dy, float len, float width, int rgb, float alpha) {
        int segs = 6;
        for (int k = 0; k < segs; k++) {
            float s0 = k / (float) segs, s1 = (k + 1) / (float) segs;
            float mid = (s0 + s1) * 0.5f;
            float hump = Mth.sin(mid * Mth.PI) * (0.55f + 0.45f * mid);
            float w = width * (0.45f + 0.55f * mid);
            float ax = x0 + dx * len * s0, ay = y0 + dy * len * s0, bx = x0 + dx * len * s1, by = y0 + dy * len * s1;
            streak(g, ax, ay, bx, by, w * 1.5f, 0x0E0C0A, alpha * hump * 0.22f);
            streak(g, ax, ay, bx, by, w, rgb, alpha * hump);
        }
    }

    private static void streak(GuiGraphics g, float x0, float y0, float x1, float y1, float width, int rgb, float alpha) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = Mth.sqrt(dx * dx + dy * dy);
        if (len < 0.5f) return;
        var m = g.pose();
        m.pushPose();
        m.translate(x0, y0, 0);
        m.mulPose(Axis.ZP.rotation((float)Math.atan2(dy, dx)));
        m.translate(0, -width / 2f, 0);
        m.scale(len, width, 1);
        g.fill(0, 0, 1, 1, ARGB32.color(Mth.clamp(Math.round(alpha * 255), 0, 255), rgb));
        m.popPose();
    }

    // ------------------------------------------------------------------ labels: style toast and coach

    public static void renderLabels(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Font font = mc.font;
        int w = g.guiWidth(), h = g.guiHeight();
        // the style label and the ending line share one slot under the crosshair; the ending wins
        boolean ending = endingLine(mc.player, delta.getGameTimeDeltaPartialTick(false)) > 0f;
        if (toastTicks >= 0 && toastStyle != null && !ending) {
            float t = (toastTicks + delta.getGameTimeDeltaPartialTick(false)) / 40f;
            float a = t < 0.15f ? t / 0.15f : t > 0.7f ? 1 - (t - 0.7f) / 0.3f : 1f;
            Component label = Component.translatable("axthers_heros.flight.style." + toastStyle.getSerializedName());
            int tw = font.width(label);
            int y = h / 2 + 14 - Math.round((1 - Math.min(1, t / 0.15f)) * 3);
            g.drawString(font, label, (w - tw) / 2, y, ARGB32.color(Math.round(a * 235), 0xEDE6D6), true);
            // a short rule under the word, wider for sway
            int rw = toastStyle == FlightStyle.SWAY ? tw + 10 : tw / 2;
            g.fill((w - rw) / 2, y + 11, (w + rw) / 2, y + 12, ARGB32.color(Math.round(a * 140), 0xB8A888));
        }
        renderEnding(g, font, mc.player, w, h, delta.getGameTimeDeltaPartialTick(false));
        if (coachTicks >= 0) renderCoach(g, font, w, h, (coachTicks + delta.getGameTimeDeltaPartialTick(false)));
    }

    /**
     * A timed or draining flight in its last seconds: a fuse, one thin line under the crosshair in the color of what is
     * running out (Aether's pale gold, Vitae's crimson, a soul's grey-green), tapered at both ends and burning in toward
     * the middle as the time runs out, a flickering ember at each burning end and ash dropping off, over a dark halo (it
     * reads on snow and on a bright sky), with a pulse in the last second; a quiet line takes the label slot as it begins.
     * (Strokes beside or under the crosshair read as a figure or a face; a straight burning line reads as a fuse.)
     */
    private static void renderEnding(GuiGraphics g, Font font, LocalPlayer p, int w, int h, float pt) {
        FlightData d = FlightManager.data(p);
        if (d.endsAt <= 0 || !d.active()) return;
        float window = Math.max(1, FlightConfig.get(FlightConfig.WARN_TICKS));
        float left = d.endsAt - (p.level().getGameTime() + pt);
        if (left <= 0) return;
        float share = Mth.clamp(left / window, 0f, 1f);
        float shown = Mth.clamp((window - left) / 6f, 0f, 1f);
        float pulse = left < 20 ? 0.55f + 0.45f * Mth.sin((p.tickCount + pt) * 1.4f) : 1f;
        // it never fades below 55%: the last seconds are when it matters most
        float a = shown * pulse * (0.55f + 0.45f * share);
        float cx = w / 2f, cy = h / 2f;
        // a fuse: one thin line 12 px under the crosshair in the color of what is running out, tapered at both ends,
        // burning in from both ends toward the middle as the time runs out (32 px across at the start, 4 at the end);
        // an ember at each burning end flickers, and ash drops off it
        float half = Mth.lerp(share, 2f, 16f);
        float y = cy + 12f;
        int fuse = fuseColor(d.source);
        float time = p.tickCount + pt;
        int segs = 12;
        for (int pass = 0; pass < 2; pass++) {
            boolean halo = pass == 0;
            for (int k = 0; k < segs; k++) {
                float s0 = k / (float) segs, s1 = (k + 1) / (float) segs, mid = (s0 + s1) * 0.5f;
                float taper = Mth.sqrt(Mth.sin(mid * Mth.PI));
                float x0 = cx - half + 2 * half * s0, x1 = cx - half + 2 * half * s1;
                if (halo) streak(g, x0, y, x1, y, 2.8f, 0x0E0C0A, a * 0.5f * taper);
                else streak(g, x0, y, x1, y, 1.2f, fuse, a * 0.95f * taper);
            }
        }
        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * half;
            float flicker = 0.65f + 0.2f * Mth.sin(time * 2.9f + side * 1.7f) + 0.15f * Mth.sin(time * 7.3f + side);
            // the burning tip: a 1 px hot core and a 1 px warm glow along the line on either side of it, never above or
            // below it (no box)
            streak(g, ex - 1.5f, y, ex + 1.5f, y, 1f, mix(fuse, 0xFF8A3A, 0.6f), a * 0.85f * flicker);
            streak(g, ex - 0.5f, y, ex + 0.5f, y, 1f, 0xFFF4DC, a * Math.min(1f, flicker + 0.25f));
            // a spark flicks off it every few ticks and dies within two
            int beat = Mth.floor(time / 7f + (side > 0 ? 0.5f : 0f));
            float sparkAge = (time / 7f + (side > 0 ? 0.5f : 0f)) - beat;
            if (sparkAge < 0.3f) {
                float sx = ex + side * (1f + sparkAge * 10f), sy = y - 1f - sparkAge * 6f;
                streak(g, sx - 0.5f, sy, sx + 0.5f, sy, 1f, 0xFFD08A, a * (1f - sparkAge / 0.3f));
            }
            // ash: a dark fleck drops off each end and falls 6 px before it is gone
            float phase = (time * 0.06f + (side > 0 ? 0.5f : 0f)) % 1f;
            float ax = ex + side * 0.5f, ay = y + 1.5f + phase * 6f;
            streak(g, ax - 0.5f, ay, ax + 0.5f, ay, 1f, 0x3A3632, a * 0.9f * (1f - phase * phase));
        }
        float line = endingLine(p, pt);
        if (line > 0f) {
            Component msg = Component.translatable("axthers_heros.flight.msg.ending");
            g.drawString(font, msg, (w - font.width(msg)) / 2, h / 2 + 20, ARGB32.color(Math.round(line * 210), 0xE6DCC6), true);
        }
    }

    /** What is running out, by source: Aether's pale gold, Vitae's crimson, a soul's grey-green, a spell's pale silver. */
    static int fuseColor(ResourceLocation src) {
        if (FlightService.BAT.equals(src)) return 0xC23A3A;
        if (FlightService.LICH.equals(src)) return 0xA8C4A6;
        if (FlightService.LEVITATION.equals(src) || FlightService.ASTRAL.equals(src)) return 0xD4DCE6;
        return 0xE8C98A;
    }

    private static int mix(int a, int b, float f) {
        int r = Math.round(((a >> 16) & 255) * (1 - f) + ((b >> 16) & 255) * f);
        int g = Math.round(((a >> 8) & 255) * (1 - f) + ((b >> 8) & 255) * f);
        int bl = Math.round((a & 255) * (1 - f) + (b & 255) * f);
        return (r << 16) | (g << 8) | bl;
    }

    /** The ending line's opacity (0 when it is not showing): it shows for the first two seconds of the warning. */
    private static float endingLine(LocalPlayer p, float pt) {
        FlightData d = FlightManager.data(p);
        if (d.endsAt <= 0 || !d.active()) return 0f;
        float window = Math.max(1, FlightConfig.get(FlightConfig.WARN_TICKS));
        float left = d.endsAt - (p.level().getGameTime() + pt);
        float since = window - left;
        if (left <= 0 || since < 0 || since >= 40) return 0f;
        return Mth.clamp(since / 6f, 0f, 1f) * Mth.clamp((40 - since) / 10f, 0f, 1f);
    }

    private static void renderCoach(GuiGraphics g, Font font, int w, int h, float t) {
        float appear = Mth.clamp((t - 10) / 10f, 0f, 1f) * Mth.clamp((lessonTicks + 10) / 10f, 0f, 1f);
        if (appear <= 0 || lesson >= LESSONS.length) return;
        Minecraft mc = Minecraft.getInstance();
        List<Control> controls = new ArrayList<>();
        List<String[]> chips = new ArrayList<>();
        for (Control c : LESSONS[lesson]) {
            if (!shown(c)) continue;
            controls.add(c);
            chips.add(new String[]{keyOf(c, mc).getString(), textOf(c).getString()});
        }
        if (chips.isEmpty()) return;
        List<CoachLayout.Placed> placed = CoachLayout.layout(chips, w, h, font::width,
                (text, max) -> font.getSplitter().splitLines(text, max, Style.EMPTY).stream().map(l -> l.getString()).toList());
        for (int i = 0; i < placed.size(); i++) {
            CoachLayout.Placed c = placed.get(i);
            float fade = FADE[controls.get(i).ordinal()];
            float a = appear * (1f - fade);
            if (a <= 0.02f) continue;
            int x = c.x(), y = c.y() - Math.round(fade * 4);
            g.fill(x, y, x + c.width(), y + c.height(), ARGB32.color(Math.round(a * 150), 0x14100E));
            g.fill(x, y + c.height() - 1, x + c.width(), y + c.height(), ARGB32.color(Math.round(a * 200), 0x6E5E46));
            int kx = x + CoachLayout.PAD;
            // the key in a key cap: a dark box with a 1 px light rim, so key and action never read as one phrase
            int kw = font.width(c.key());
            // 2 px of padding on every side of the key's glyphs (a cap 12 px tall)
            int cx0 = kx - 2, cy0 = y + CoachLayout.PAD - 2, cx1 = kx + kw + 2, cy1 = cy0 + 12;
            g.fill(cx0, cy0, cx1, cy1, ARGB32.color(Math.round(a * 220), 0x0A0807));
            int rim = ARGB32.color(Math.round(a * 150), 0xB8A888);
            g.fill(cx0, cy0, cx1, cy0 + 1, rim);
            g.fill(cx0, cy1 - 1, cx1, cy1, rim);
            g.fill(cx0, cy0, cx0 + 1, cy1, rim);
            g.fill(cx1 - 1, cy0, cx1, cy1, rim);
            g.drawString(font, c.key(), kx, y + CoachLayout.PAD, ARGB32.color(Math.round(a * 255), 0xF2D79A), false);
            int tx = kx + font.width(c.key()) + CoachLayout.KEY_GAP;
            for (int l = 0; l < c.lines().size(); l++) {
                g.drawString(font, c.lines().get(l), tx, y + CoachLayout.PAD + l * CoachLayout.LINE, ARGB32.color(Math.round(a * 235), 0xE6E0D2), false);
            }
        }
    }

    private static Component keyOf(Control c, Minecraft mc) {
        return switch (c) {
            case LOOK -> Component.translatable("axthers_heros.flight.coach.mouse");
            case FORWARD -> key(mc.options.keyUp);
            case RISE -> Component.translatable("axthers_heros.flight.coach.rise_keys", key(mc.options.keyJump), key(mc.options.keyShift));
            case SURGE -> key(mc.options.keySprint);
            case STYLE -> key(FlightClient.STYLE);
            case BOOM -> key(FlightClient.BOOM);
            case TRICK -> key(FlightClient.TRICK);
        };
    }

    private static Component textOf(Control c) {
        return Component.translatable(switch (c) {
            case LOOK -> "axthers_heros.flight.coach.look";
            case FORWARD -> "axthers_heros.flight.coach.forward";
            case RISE -> "axthers_heros.flight.coach.rise";
            case SURGE -> "axthers_heros.flight.coach.surge";
            case STYLE -> "axthers_heros.flight.coach.sway";
            case BOOM -> "axthers_heros.flight.coach.boom";
            case TRICK -> "axthers_heros.flight.coach.trick";
        });
    }

    private static Component key(KeyMapping k) {
        return k.getTranslatedKeyMessage();
    }

    public static void reset() {
        if (windActive) {
            foundry.veil.api.client.render.VeilRenderSystem.renderer().getPostProcessingManager().remove(WIND);
            windActive = false;
        }
        lines = linesO = 0;
        toastTicks = coachTicks = -1;
    }
}
