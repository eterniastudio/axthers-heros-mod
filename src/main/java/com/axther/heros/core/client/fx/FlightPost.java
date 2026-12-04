package com.axther.heros.core.client.fx;

import com.axther.heros.AxthersHeros;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.post.PostPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.joml.Vector4f;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Owns {@code axthers_heros:flight}, the single post pipeline behind every screen effect of flight. Gameplay code
 * reports what happened ({@link #shockwave}, {@link #flash}) and what the pilot feels each frame ({@link Feel});
 * this class turns that into uniforms and keeps the pipeline attached only while something is visible.
 */
public final class FlightPost {
    private static final ResourceLocation PIPELINE = AxthersHeros.id("flight");
    private static final int MAX_WAVES = 6;
    private static final double CULL = 160;

    /** How the shell or ring is drawn; the ordinal is the shader's {@code kind}. */
    public enum WaveKind { AIR_SHELL, GROUND_WARM, GROUND_COOL }

    private record Wave(Vec3 origin, WaveKind kind, float radius, float strength, float thickness, float life, float born) {
        float age(float now) { return (now - born) / life; }
    }

    /**
     * What the local pilot feels this frame, each 0..1 except {@code bank} (-1..1) and {@code focus} (the screen point
     * the world streams out of, 0..1).
     */
    public record Feel(float speed, float boost, float turn, float bank, float dive, float streaks, boolean firstPerson,
                       float focusX, float focusY, int windRgb) {
        public static final Feel NONE = new Feel(0, 0, 0, 0, 0, 0, true, 0.5f, 0.5f, 0xE8ECF4);

        boolean visible() {
            return speed > 0.01f || boost > 0.01f || turn > 0.02f || dive > 0.02f;
        }
    }

    private static final List<Wave> WAVES = new ArrayList<>();
    private static float flash, flashFrom, flashAt;
    private static boolean attached, broken;

    private FlightPost() {}

    private static float now(float partialTick) {
        var level = Minecraft.getInstance().level;
        return level == null ? 0 : level.getGameTime() + partialTick;
    }

    public static boolean enabled() {
        return !broken && VisualConfig.on(VisualConfig.POST_EFFECTS);
    }

    /**
     * A refracting wave: an air shell expanding to {@code radius} over {@code life} ticks, or a ring running across the
     * terrain. {@code strength} is the peak (about 1 for a full sonic boom).
     */
    public static void shockwave(Vec3 origin, WaveKind kind, float radius, float strength, float thickness, int life) {
        if (!enabled() || strength <= 0.01f) return;
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        if (cam.distanceToSqr(origin) > CULL * CULL) return;
        WAVES.add(new Wave(origin, kind, radius, strength, thickness, Math.max(2, life), now(0)));
        if (WAVES.size() > MAX_WAVES * 2) WAVES.removeFirst();
    }

    /** An exposure flash seen from {@code origin}, falling off with distance and decaying over {@code ticks}. */
    public static void flash(Vec3 origin, float amount, float reach, int ticks) {
        float scale = VisualConfig.get(VisualConfig.FLASH);
        if (scale <= 0) return;
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        float falloff = Mth.clamp(1f - (float) cam.distanceTo(origin) / reach, 0f, 1f);
        float value = amount * scale * falloff * falloff;
        float current = flashNow(now(0));
        if (value <= current) return;
        flashFrom = value;
        flashAt = now(0);
        flash = Math.max(1, ticks);
    }

    private static float flashNow(float t) {
        if (flash <= 0) return 0;
        float k = Mth.clamp((t - flashAt) / flash, 0f, 1f);
        return flashFrom * (1 - k) * (1 - k);
    }

    public static void tick() {
        float t = now(0);
        WAVES.removeIf(w -> w.age(t) >= 1f);
        if (flash > 0 && t - flashAt > flash) flash = 0;
    }

    /** Pushes this frame's state to the pipeline, attaching or detaching it as needed. */
    public static void render(Feel feel, float partialTick) {
        boolean glow = FlightGlow.exists() && FlightGlow.recent();
        float t = now(partialTick);
        float flashValue = flashNow(t);
        boolean wanted = enabled() && Minecraft.getInstance().level != null
                && (feel.visible() || !WAVES.isEmpty() || flashValue > 0.005f || glow);
        try {
            var manager = VeilRenderSystem.renderer().getPostProcessingManager();
            if (wanted != attached) {
                if (wanted) {
                    // the glow stages read our framebuffer: it must exist before the pipeline does
                    if (!FlightGlow.exists() && !FlightGlow.beginFrame()) return;
                    attached = manager.add(PIPELINE);
                } else {
                    manager.remove(PIPELINE);
                    attached = false;
                }
            }
            if (!attached) return;
            PostPipeline pipeline = manager.getPipeline(PIPELINE);
            if (pipeline == null) return;
            upload(pipeline, feel, t, partialTick, flashValue, glow);
        } catch (RuntimeException e) {
            AxthersHeros.LOGGER.error("Flight post pipeline failed; screen effects disabled for this session", e);
            broken = true;
            detach();
        }
    }

    private static void upload(PostPipeline p, Feel feel, float t, float partialTick, float flashValue, boolean glow) {
        HeroCamera.upload(p);
        Vec3 cam = Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        List<Wave> live = new ArrayList<>(WAVES);
        // the strongest waves win when more are alive than the shader takes
        live.sort(Comparator.comparingDouble(w -> -strengthAt(w, t)));
        int n = Math.min(MAX_WAVES, live.size());
        for (int i = 0; i < MAX_WAVES; i++) {
            if (i < n) {
                Wave w = live.get(i);
                float age = Mth.clamp(w.age(t), 0f, 1f);
                float grow = 1f - (1f - age) * (1f - age) * (1f - age);
                Vec3 rel = w.origin().subtract(cam);
                p.getUniformSafe("Wave" + i).setVector((float) rel.x, (float) rel.y, (float) rel.z, w.radius() * (0.08f + 0.92f * grow));
                p.getUniformSafe("WaveData" + i).setVector(strengthAt(w, t), w.kind().ordinal(),
                        w.thickness() * (0.6f + 0.8f * age), age);
            } else {
                p.getUniformSafe("WaveData" + i).setVector(0, 0, 1, 1);
            }
        }
        p.getUniformSafe("WaveCount").setInt(n);

        float streaks = feel.firstPerson() ? feel.streaks() : 0f;
        p.getUniformSafe("Speed").setFloat(feel.speed() * (feel.firstPerson() ? 1f : 0.45f));
        p.getUniformSafe("Boost").setFloat(feel.boost());
        p.getUniformSafe("Turn").setFloat(feel.turn());
        p.getUniformSafe("Bank").setFloat(feel.bank());
        p.getUniformSafe("Dive").setFloat(feel.dive());
        p.getUniformSafe("Flash").setFloat(flashValue);
        p.getUniformSafe("Streaks").setFloat(streaks);
        p.getUniformSafe("FlightTime").setFloat((t % 24000f) / 20f);
        p.getUniformSafe("Focus").setVector(feel.focusX(), feel.focusY());
        p.getUniformSafe("WindTint").setVector(SourceLook.r(feel.windRgb()), SourceLook.g(feel.windRgb()), SourceLook.b(feel.windRgb()));
        p.getUniformSafe("GlowStrength").setFloat(glow ? VisualConfig.get(VisualConfig.GLOW_STRENGTH) : 0f);
        p.getUniformSafe("Distortion").setFloat(VisualConfig.get(VisualConfig.SHOCKWAVE_DISTORTION));
        p.getUniformSafe("BlurScale").setFloat(VisualConfig.get(VisualConfig.SPEED_BLUR));
        p.getUniformSafe("Aberration").setFloat(VisualConfig.get(VisualConfig.ABERRATION));
    }

    private static float strengthAt(Wave w, float t) {
        float age = Mth.clamp(w.age(t), 0f, 1f);
        float fadeIn = Mth.clamp(age * 8f, 0f, 1f);
        return w.strength() * fadeIn * (float) Math.pow(1f - age, 1.4f);
    }

    /**
     * Where the travel direction {@code velocity} lands on screen (0..1), or the centre when flying away from the view.
     */
    public static float[] focus(Vec3 velocity, Matrix4f modelView, Matrix4f projection) {
        if (velocity.lengthSqr() < 1e-4) return new float[]{0.5f, 0.5f};
        Vector3f dir = modelView.transformDirection(new Vector3f((float) velocity.x, (float) velocity.y, (float) velocity.z).normalize());
        if (dir.z > -0.2f) return new float[]{0.5f, 0.5f};
        Vector4f clip = projection.transform(new Vector4f(dir, 1f));
        float x = clip.x / clip.w * 0.5f + 0.5f, y = clip.y / clip.w * 0.5f + 0.5f;
        return new float[]{Mth.clamp(x, 0.2f, 0.8f), Mth.clamp(y, 0.2f, 0.8f)};
    }

    public static boolean attached() {
        return attached;
    }

    private static void detach() {
        if (!attached) return;
        try {
            VeilRenderSystem.renderer().getPostProcessingManager().remove(PIPELINE);
        } catch (RuntimeException ignored) {
            // Veil already torn down
        }
        attached = false;
    }

    public static void reset() {
        WAVES.clear();
        flash = 0;
        detach();
    }
}
