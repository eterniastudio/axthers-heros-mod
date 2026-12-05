package com.axther.heros.core.client.power;

import com.axther.heros.AxthersHeros;
import com.axther.heros.core.client.fx.FlightPost;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.post.PostPipeline;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Owns {@code axthers_heros:powers}, the post pipeline that draws every power's set piece. Each frame the running
 * spells describe what is on screen ({@link #add}, {@link #domain}, {@link #whiteout}, {@link #rune}); this sends the
 * eight that matter most to the shader and keeps the pipeline attached only while something shows.
 */
public final class PowerPost {
    private static final ResourceLocation PIPELINE = AxthersHeros.id("powers");
    private static final int SLOTS = 8;

    /** What the shader draws; the ordinal plus one is its kind. */
    public enum Kind { SIGIL, HOLE, SUN, BOULDER, PILLAR, TORNADO, SHELL, BLADE, BUBBLE, CAGE, NUKE, AURA }

    record Obj(Kind kind, Vec3 at, float size, float amount, float a, float b, int rgb, float c) {}

    private static final List<Obj> FRAME = new ArrayList<>();
    private static int domainMode;
    private static float domainAmount, shimmer;
    private static float whiteR, whiteG, whiteB, whiteAmount;
    private static int domainRgb = 0xFFFFFF;
    /** How many times an overcharged cast's set pieces are blown up while it describes them (1: as they are). */
    private static float scope = 1f;
    private static float runeAmount, runeSlash, runeSplit, runeAngle;
    private static boolean attached, broken;

    /** The frame's strongest blast light: where, how bright, its colour and reach. And the exposure flash. */
    private static Vec3 lightAt = Vec3.ZERO;
    private static float lightPower, lightReach, exposure;
    private static int lightRgb;

    /** The latest impact frame: where, how hard, its colour, and when (real time, so a hit-stop does not hold it). */
    private static Vec3 impactAt = Vec3.ZERO;
    private static float impactStrength;
    private static int impactRgb;
    private static long impactNanos;
    private static final float IMPACT_SECONDS = 0.8f;

    private PowerPost() {}

    static boolean enabled() {
        return !broken && FlightPost.enabled();
    }

    /** Starts a frame's description. */
    static void begin() {
        FRAME.clear();
        domainMode = 0;
        domainAmount = shimmer = whiteAmount = runeAmount = runeSlash = runeSplit = 0;
        lightPower = exposure = 0;
    }

    private static final java.util.Set<Integer> SKIP = skipped();

    private static java.util.Set<Integer> skipped() {
        String v = System.getProperty("powers.skip", "");
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (String part : v.split(",")) if (!part.isBlank()) out.add(Integer.parseInt(part.trim()));
        return out;
    }

    static void add(Kind kind, Vec3 at, float size, float amount, float a, float b, int rgb, float c) {
        if (amount <= 0.002f || size <= 0.001f || SKIP.contains(kind.ordinal() + 1)) return;
        if (scope != 1f) {
            switch (kind) {
                case SIGIL, HOLE, SUN, BOULDER -> size *= scope;
                case PILLAR -> size *= (float) Math.sqrt(scope);
                default -> {}
            }
        }
        FRAME.add(new Obj(kind, at, size, amount, a, b, rgb, c));
    }

    /** Set pieces described until {@code scope(1)} are blown up {@code k} times (an overcharged cast). */
    static void scope(float k) {
        scope = k;
    }

    /** The colour a limit-break domain (mode 7) darkens the world toward. */
    static void domainTint(int rgb) {
        domainRgb = rgb;
    }

    /** The world recoloured: the strongest domain this frame wins. */
    static void domain(int mode, float amount) {
        // reduced effects: the world is never recoloured or inverted, only lightly tinted
        if (PowerClientConfig.reduced()) amount *= 0.25f;
        if (amount > domainAmount) {
            domainMode = mode;
            domainAmount = Mth.clamp(amount, 0, 1);
        }
    }

    static void whiteout(int rgb, float amount) {
        if (!PowerClientConfig.flashes()) return;
        if (amount <= whiteAmount) return;
        whiteAmount = Mth.clamp(amount, 0, 1);
        whiteR = ((rgb >> 16) & 255) / 255f;
        whiteG = ((rgb >> 8) & 255) / 255f;
        whiteB = (rgb & 255) / 255f;
    }

    /** A blast's light thrown across the world (with shadows and god rays); the brightest this frame wins. */
    static void light(Vec3 at, int rgb, float power, float reach) {
        if (power <= lightPower || power <= 0.001f) return;
        lightAt = at;
        lightRgb = rgb;
        lightPower = power;
        lightReach = reach;
    }

    /** A blinding flash: the whole picture overexposed (0..1). */
    static void exposure(float amount) {
        if (!PowerClientConfig.flashes()) amount *= 0.15f;
        exposure = Math.max(exposure, Mth.clamp(amount, 0, 1.5f));
    }

    static void shimmer(float amount) {
        shimmer = Math.max(shimmer, amount);
    }

    static void rune(float amount, float slash, float split, float angle) {
        if (PowerClientConfig.reduced()) return;
        if (amount <= runeAmount) return;
        runeAmount = amount;
        runeSlash = slash;
        runeSplit = split;
        runeAngle = angle;
    }

    /** An impact frame at {@code at}; a stronger or newer hit takes over. */
    static void impact(Vec3 at, float strength, int rgb) {
        if (strength <= 0.01f) return;
        float left = impactStrength * (1 - impactSeconds() / IMPACT_SECONDS);
        if (strength < left) return;
        impactAt = at;
        impactStrength = strength;
        impactRgb = rgb;
        impactNanos = System.nanoTime();
    }

    private static float impactSeconds() {
        return (System.nanoTime() - impactNanos) / 1e9f;
    }

    private static boolean impactLive() {
        return impactStrength > 0.01f && impactSeconds() < IMPACT_SECONDS;
    }

    static boolean active() {
        return impactLive() || !FRAME.isEmpty() || domainAmount > 0.001f || whiteAmount > 0.001f || runeAmount > 0.001f || shimmer > 0.001f
                || lightPower > 0.001f || exposure > 0.001f;
    }

    /** Pushes this frame to the pipeline, attaching or detaching it as needed. */
    static void render(float partialTick) {
        boolean wanted = enabled() && Minecraft.getInstance().level != null && active();
        try {
            var manager = VeilRenderSystem.renderer().getPostProcessingManager();
            if (wanted != attached) {
                if (wanted) {
                    attached = manager.add(PIPELINE);
                } else {
                    manager.remove(PIPELINE);
                    attached = false;
                }
            }
            if (!attached) return;
            PostPipeline pipeline = manager.getPipeline(PIPELINE);
            if (pipeline == null) return;
            upload(pipeline, partialTick);
        } catch (RuntimeException e) {
            AxthersHeros.LOGGER.error("Power post pipeline failed; power set pieces disabled for this session", e);
            broken = true;
            detach();
        }
    }

    private static void upload(PostPipeline p, float partialTick) {
        Minecraft mc = Minecraft.getInstance();
        com.axther.heros.core.client.fx.HeroCamera.upload(p);
        Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
        List<Obj> live = new ArrayList<>(FRAME);
        // the most visible ones win: big, bright and near (a mushroom cloud always)
        live.sort(Comparator.comparingDouble(o -> -o.amount() * (o.kind() == Kind.NUKE ? 1e6 : o.kind() == Kind.AURA ? 1e3 : 1) * (o.size() + 2) / (2 + Math.sqrt(o.at().distanceToSqr(cam)))));
        int n = Math.min(SLOTS, live.size());
        for (int i = 0; i < SLOTS; i++) {
            if (i < n) {
                Obj o = live.get(i);
                Vec3 rel = o.at().subtract(cam);
                p.getUniformSafe("P" + i).setVector((float) rel.x, (float) rel.y, (float) rel.z, o.size());
                p.getUniformSafe("D" + i).setVector(o.kind().ordinal() + 1, o.amount(), o.a(), o.b());
                p.getUniformSafe("C" + i).setVector(((o.rgb() >> 16) & 255) / 255f, ((o.rgb() >> 8) & 255) / 255f, (o.rgb() & 255) / 255f, o.c());
            } else {
                p.getUniformSafe("D" + i).setVector(0, 0, 0, 0);
            }
        }
        p.getUniformSafe("ObjCount").setInt(n);
        p.getUniformSafe("Domain").setVector(domainMode, domainAmount, 0, 0);
        p.getUniformSafe("DomainTint").setVector(((domainRgb >> 16) & 255) / 255f, ((domainRgb >> 8) & 255) / 255f, (domainRgb & 255) / 255f, 0);
        p.getUniformSafe("Whiteout").setVector(whiteR, whiteG, whiteB, whiteAmount);
        p.getUniformSafe("ScreenRune").setVector(runeAmount, runeSlash, runeSplit, runeAngle);
        var level = mc.level;
        float t = level == null ? 0 : ((level.getGameTime() % 24000L) + partialTick) / 20f;
        p.getUniformSafe("PowerTime").setFloat(t);
        p.getUniformSafe("Shimmer").setFloat(shimmer);
        p.getUniformSafe("ScreenHeight").setFloat(mc.getWindow().getHeight());
        p.getUniformSafe("Exposure").setFloat(exposure);
        p.getUniformSafe("Ambient").setFloat(level == null ? 1f : level.getSkyDarken(partialTick));
        if (lightPower > 0.001f) {
            Vec3 rel = lightAt.subtract(cam);
            p.getUniformSafe("BlastLight").setVector((float) rel.x, (float) rel.y, (float) rel.z, lightPower);
            p.getUniformSafe("BlastTint").setVector(((lightRgb >> 16) & 255) / 255f, ((lightRgb >> 8) & 255) / 255f, (lightRgb & 255) / 255f, lightReach);
        } else {
            p.getUniformSafe("BlastLight").setVector(0, 0, 0, 0);
        }
        if (impactLive()) {
            Vec3 rel = impactAt.subtract(cam);
            p.getUniformSafe("ImpactPos").setVector((float) rel.x, (float) rel.y, (float) rel.z, impactStrength);
            p.getUniformSafe("ImpactData").setVector(impactSeconds(), 0, 0, 0);
            p.getUniformSafe("ImpactTint").setVector(((impactRgb >> 16) & 255) / 255f, ((impactRgb >> 8) & 255) / 255f, (impactRgb & 255) / 255f);
        } else {
            p.getUniformSafe("ImpactPos").setVector(0, 0, 0, 0);
        }
    }

    /** Whether the shader failed and was switched off (for the test harness). */
    public static boolean broken() {
        return broken;
    }

    /** Whether the pipeline is on screen now (for the test harness). */
    public static boolean attached() {
        return attached;
    }

    /** How many set pieces the last frame described (for the test harness). */
    public static int described() {
        return FRAME.size();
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

    static void reset() {
        impactStrength = 0;
        begin();
        detach();
    }
}
