package com.axther.heros.core.client.flight;

import com.axther.heros.AxthersHeros;
import com.axther.heros.api.service.FlightService;
import com.axther.heros.core.client.fx.FlightPost;
import com.axther.heros.core.client.fx.SourceLook;
import com.axther.heros.core.flight.FlightConfig;
import com.axther.heros.core.flight.FlightData;
import com.axther.heros.core.flight.FlightManager;
import com.axther.heros.core.flight.FlightProfile;
import com.axther.heros.core.flight.FlightStyle;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FastColor.ARGB32;
import net.minecraft.util.Mth;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

/**
 * Flight on the HUD, kept to what matters now: a style label when the handling changes, a burning fuse under the
 * crosshair when a timed flight is about to end, and a coach that teaches one lesson at a time on the first flights.
 * Speed lines live in the {@code axthers_heros:flight} shader; the GUI streaks here are only the fallback when post
 * effects are off or unavailable.
 */
public final class FlightHud {
    private FlightHud() {}

    public static final ResourceLocation LINES_ID = AxthersHeros.id("flight_speed_lines");
    public static final ResourceLocation LABELS_ID = AxthersHeros.id("flight_labels");
    private static final ResourceLocation VIGNETTE = ResourceLocation.withDefaultNamespace("textures/misc/vignette.png");

    /** The controls the coach teaches, in the order shown. */
    public enum Control { LOOK, FORWARD, RISE, SURGE, STYLE, BOOM, TRICK }

    private static final Control[][] LESSONS = {{Control.LOOK, Control.FORWARD}, {Control.RISE}, {Control.SURGE},
            {Control.STYLE}, {Control.BOOM}, {Control.TRICK}};
    /** A lesson nobody acts on gives way after this many ticks; the whole coach after the last. */
    private static final int LESSON_TICKS = 20 * 15, COACH_TICKS = LESSON_TICKS * LESSONS.length + 100;
    private static final int TOAST_TICKS = 40, STREAKS = 44;
    private static final int HALO = 0x0E0C0A;

    private static int clock;
    private static FlightStyle toastStyle;
    private static int toastTicks = -1;
    private static int coachTicks = -1;
    private static int lesson, lessonTicks;
    private static final EnumSet<Control> USED = EnumSet.noneOf(Control.class);
    private static final float[] FADE = new float[Control.values().length];
    private static boolean coachCanSurge, coachCanSway;

    public static void tick() {
        clock++;
        if (toastTicks >= 0 && ++toastTicks > TOAST_TICKS) toastTicks = -1;
        if (coachTicks < 0) return;
        coachTicks++;
        lessonTicks++;
        for (Control c : USED) FADE[c.ordinal()] = Math.min(1f, FADE[c.ordinal()] + 0.06f);
        // the next lesson once this one is learned (or ignored long enough), after a short breath
        while (lesson < LESSONS.length && (learned(LESSONS[lesson]) || lessonTicks > LESSON_TICKS)) {
            for (Control c : LESSONS[lesson]) FADE[c.ordinal()] = 1f;
            lesson++;
            lessonTicks = -10;
        }
        if (lesson >= LESSONS.length || coachTicks > COACH_TICKS) coachTicks = -1;
    }

    /** Every control of a lesson this profile has was used and has faded (controls it lacks count as learned). */
    private static boolean learned(Control[] lesson) {
        for (Control c : lesson) if (shown(c) && FADE[c.ordinal()] < 1f) return false;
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

    // ------------------------------------------------------------------ fallback speed lines

    public static void renderLines(GuiGraphics g, DeltaTracker delta) {
        if (FlightPost.attached()) return;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        float strength = FlightFx.speedEffect(pt) * (float) FlightClientConfig.get(FlightClientConfig.SPEED_LINES);
        if (strength < 0.01f) return;
        int w = g.guiWidth(), h = g.guiHeight();
        float cx = w / 2f, cy = h / 2f;
        float reach = Mth.sqrt(cx * cx + cy * cy);
        float time = clock + pt;
        int rgb = SourceLook.of(FlightController.source()).lines();
        float vertical = verticalBias();
        if (vertical > 0.01f) {
            // a dive closes the view in from the corners
            float k = Mth.clamp(vertical * strength * 0.55f, 0f, 1f);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ZERO, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
            g.setColor(k, k, k, 1);
            g.blit(VIGNETTE, 0, 0, 0f, 0f, w, h, w, h);
            g.setColor(1, 1, 1, 1);
            RenderSystem.defaultBlendFunc();
        }
        for (int i = 0; i < STREAKS; i++) {
            // each streak lives a short while, then is reborn at a new angle
            float life = 9f + (hash(i, 0) % 7);
            float phase = (hash(i, 1) % 100) / 100f * life;
            int gen = (int) ((time + phase) / life);
            float age = ((time + phase) % life) / life;
            float ang = (hash(i, gen + 7) % 3600) / 3600f * Mth.TWO_PI;
            if ((hash(i, gen + 17) % 100) / 100f < vertical * 0.6f) {
                // in a dive the streaks gather top and bottom, the way the world rushes
                ang = Mth.HALF_PI + (hash(i, gen + 19) % 2 == 0 ? 0 : Mth.PI) + ((hash(i, gen + 23) % 1000) / 1000f - 0.5f) * 1.2f;
            }
            float dx = Mth.cos(ang), dy = Mth.sin(ang);
            float edge = Math.min(Math.abs(dx) > 1e-3f ? cx / Math.abs(dx) : reach, Math.abs(dy) > 1e-3f ? cy / Math.abs(dy) : reach);
            float r0 = edge * (0.55f + (hash(i, gen + 13) % 20) / 100f) + age * edge * 0.25f;
            float len = edge * (0.16f + (hash(i, gen + 3) % 14) / 100f) * (0.6f + strength * 0.7f);
            float a = strength * Mth.sin(age * Mth.PI) * (0.36f + (hash(i, gen + 5) % 16) / 100f);
            if (a >= 0.01f) softStreak(g, cx + dx * r0, cy + dy * r0, dx, dy, len, 1.8f, rgb, a);
        }
    }

    /** 0 in level flight, 1 head down in a dive (or straight up). */
    private static float verticalBias() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return 0f;
        float lean = FlightPoses.INSTANCE.pose(mc.player.getId(), 1f).pitch();
        return Mth.clamp(Math.max((lean - 110f) / 40f, (Math.abs(mc.player.getXRot()) - 50f) / 30f), 0f, 1f);
    }

    private static int hash(int a, int b) {
        int h = a * 0x45D9F3B ^ b * 0x119DE1F3;
        h ^= h >>> 16;
        h *= 0x45D9F3B;
        h ^= h >>> 16;
        return h & 0x7FFFFFFF;
    }

    /** A tapered stroke over a faint dark halo, so it reads on snow and bright sky. */
    private static void softStreak(GuiGraphics g, float x0, float y0, float dx, float dy, float len, float width, int rgb, float alpha) {
        int segs = 6;
        for (int k = 0; k < segs; k++) {
            float s0 = k / (float) segs, s1 = (k + 1) / (float) segs, mid = (s0 + s1) * 0.5f;
            float hump = Mth.sin(mid * Mth.PI) * (0.55f + 0.45f * mid);
            float w = width * (0.45f + 0.55f * mid);
            float ax = x0 + dx * len * s0, ay = y0 + dy * len * s0, bx = x0 + dx * len * s1, by = y0 + dy * len * s1;
            line(g, ax, ay, bx, by, w * 1.5f, HALO, alpha * hump * 0.22f);
            line(g, ax, ay, bx, by, w, rgb, alpha * hump);
        }
    }

    private static void line(GuiGraphics g, float x0, float y0, float x1, float y1, float width, int rgb, float alpha) {
        float dx = x1 - x0, dy = y1 - y0;
        float len = Mth.sqrt(dx * dx + dy * dy);
        if (len < 0.5f) return;
        var m = g.pose();
        m.pushPose();
        m.translate(x0, y0, 0);
        m.mulPose(Axis.ZP.rotation((float) Math.atan2(dy, dx)));
        m.translate(0, -width / 2f, 0);
        m.scale(len, width, 1);
        g.fill(0, 0, 1, 1, ARGB32.color(Mth.clamp(Math.round(alpha * 255), 0, 255), rgb));
        m.popPose();
    }

    // ------------------------------------------------------------------ labels: style toast, fuse and coach

    public static void renderLabels(GuiGraphics g, DeltaTracker delta) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return;
        Font font = mc.font;
        float pt = delta.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        // the style label and the ending line share the slot under the crosshair; the ending wins
        if (toastTicks >= 0 && toastStyle != null && endingLine(mc.player, pt) <= 0f) renderToast(g, font, w, h, pt);
        renderFuse(g, font, mc.player, w, h, pt);
        if (coachTicks >= 0) renderCoach(g, font, w, h, coachTicks + pt);
    }

    private static void renderToast(GuiGraphics g, Font font, int w, int h, float pt) {
        float t = (toastTicks + pt) / TOAST_TICKS;
        float a = t < 0.15f ? t / 0.15f : t > 0.7f ? 1 - (t - 0.7f) / 0.3f : 1f;
        Component label = Component.translatable("axthers_heros.flight.style." + toastStyle.getSerializedName());
        int tw = font.width(label);
        int y = h / 2 + 14 - Math.round((1 - Math.min(1, t / 0.15f)) * 3);
        g.drawString(font, label, (w - tw) / 2, y, ARGB32.color(Math.round(a * 235), 0xEDE6D6), true);
        int rw = toastStyle == FlightStyle.SWAY ? tw + 10 : tw / 2;
        g.fill((w - rw) / 2, y + 11, (w + rw) / 2, y + 12, ARGB32.color(Math.round(a * 140), 0xB8A888));
    }

    /**
     * A timed flight's last seconds: a thin line under the crosshair in the colour of what is running out, burning in
     * from both ends, an ember flickering at each end and ash dropping off, pulsing in the last second.
     */
    private static void renderFuse(GuiGraphics g, Font font, LocalPlayer p, int w, int h, float pt) {
        FlightData d = FlightManager.data(p);
        if (d.endsAt <= 0 || !d.active()) return;
        float window = Math.max(1, FlightConfig.get(FlightConfig.WARN_TICKS));
        float left = d.endsAt - (p.level().getGameTime() + pt);
        if (left <= 0) return;
        float share = Mth.clamp(left / window, 0f, 1f);
        float shown = Mth.clamp((window - left) / 6f, 0f, 1f);
        float pulse = left < 20 ? 0.55f + 0.45f * Mth.sin((p.tickCount + pt) * 1.4f) : 1f;
        float a = shown * pulse * (0.55f + 0.45f * share);
        float cx = w / 2f, y = h / 2f + 12f;
        float half = Mth.lerp(share, 2f, 16f);
        int fuse = SourceLook.of(d.source).fuse();
        float time = p.tickCount + pt;
        int segs = 12;
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < segs; k++) {
                float s0 = k / (float) segs, s1 = (k + 1) / (float) segs;
                float taper = Mth.sqrt(Mth.sin((s0 + s1) * 0.5f * Mth.PI));
                float x0 = cx - half + 2 * half * s0, x1 = cx - half + 2 * half * s1;
                if (pass == 0) line(g, x0, y, x1, y, 2.8f, HALO, a * 0.5f * taper);
                else line(g, x0, y, x1, y, 1.2f, fuse, a * 0.95f * taper);
            }
        }
        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * half;
            float shift = side > 0 ? 0.5f : 0f;
            float flicker = 0.65f + 0.2f * Mth.sin(time * 2.9f + side * 1.7f) + 0.15f * Mth.sin(time * 7.3f + side);
            line(g, ex - 1.5f, y, ex + 1.5f, y, 1f, SourceLook.mix(fuse, 0xFF8A3A, 0.6f), a * 0.85f * flicker);
            line(g, ex - 0.5f, y, ex + 0.5f, y, 1f, 0xFFF4DC, a * Math.min(1f, flicker + 0.25f));
            float beat = time / 7f + shift;
            float sparkAge = beat - Mth.floor(beat);
            if (sparkAge < 0.3f) {
                float sx = ex + side * (1f + sparkAge * 10f), sy = y - 1f - sparkAge * 6f;
                line(g, sx - 0.5f, sy, sx + 0.5f, sy, 1f, 0xFFD08A, a * (1f - sparkAge / 0.3f));
            }
            float ash = (time * 0.06f + shift) % 1f;
            float ax = ex + side * 0.5f, ay = y + 1.5f + ash * 6f;
            line(g, ax - 0.5f, ay, ax + 0.5f, ay, 1f, 0x3A3632, a * 0.9f * (1f - ash * ash));
        }
        float msg = endingLine(p, pt);
        if (msg > 0f) {
            Component text = Component.translatable("axthers_heros.flight.msg.ending");
            g.drawString(font, text, (w - font.width(text)) / 2, h / 2 + 20, ARGB32.color(Math.round(msg * 210), 0xE6DCC6), true);
        }
    }

    /** The ending line's opacity: it shows for the first two seconds of the warning. */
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
                (text, max) -> font.getSplitter().splitLines(text, max, Style.EMPTY).stream().map(FormattedText::getString).toList());
        for (int i = 0; i < placed.size(); i++) {
            CoachLayout.Placed c = placed.get(i);
            float fade = FADE[controls.get(i).ordinal()];
            float a = appear * (1f - fade);
            if (a <= 0.02f) continue;
            int x = c.x(), y = c.y() - Math.round(fade * 4);
            g.fill(x, y, x + c.width(), y + c.height(), ARGB32.color(Math.round(a * 150), 0x14100E));
            g.fill(x, y + c.height() - 1, x + c.width(), y + c.height(), ARGB32.color(Math.round(a * 200), 0x6E5E46));
            int kx = x + CoachLayout.PAD;
            int kw = font.width(c.key());
            // the key in a key cap, so key and action never read as one phrase
            int cx0 = kx - 2, cy0 = y + CoachLayout.PAD - 2, cx1 = kx + kw + 2, cy1 = cy0 + 12;
            g.fill(cx0, cy0, cx1, cy1, ARGB32.color(Math.round(a * 220), 0x0A0807));
            g.renderOutline(cx0, cy0, cx1 - cx0, cy1 - cy0, ARGB32.color(Math.round(a * 150), 0xB8A888));
            g.drawString(font, c.key(), kx, y + CoachLayout.PAD, ARGB32.color(Math.round(a * 255), 0xF2D79A), false);
            int tx = kx + kw + CoachLayout.KEY_GAP;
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
            case TRICK -> Component.translatable("axthers_heros.flight.coach.trick_keys", key(FlightClient.TRICK), key(mc.options.keyUp),
                    key(mc.options.keyLeft), key(mc.options.keyDown), key(mc.options.keyRight));
        };
    }

    private static Component textOf(Control c) {
        return Component.translatable("axthers_heros.flight.coach." + switch (c) {
            case LOOK -> "look";
            case FORWARD -> "forward";
            case RISE -> "rise";
            case SURGE -> "surge";
            case STYLE -> "sway";
            case BOOM -> "boom";
            case TRICK -> "trick";
        });
    }

    private static Component key(KeyMapping k) {
        return k.getTranslatedKeyMessage();
    }

    public static void reset() {
        toastTicks = coachTicks = -1;
    }
}
