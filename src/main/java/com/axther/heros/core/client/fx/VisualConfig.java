package com.axther.heros.core.client.fx;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Veil-driven visual quality ({@code axthers_heros-visuals-client.toml}). Every effect degrades to nothing at 0. */
public final class VisualConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue POST_EFFECTS;
    public static final ModConfigSpec.BooleanValue GLOW;
    public static final ModConfigSpec.DoubleValue GLOW_STRENGTH;
    public static final ModConfigSpec.BooleanValue DYNAMIC_LIGHTS;
    public static final ModConfigSpec.DoubleValue SHOCKWAVE_DISTORTION;
    public static final ModConfigSpec.DoubleValue SPEED_BLUR;
    public static final ModConfigSpec.DoubleValue ABERRATION;
    public static final ModConfigSpec.DoubleValue FLASH;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("Shader effects rendered through Veil").push("visuals");
        POST_EFFECTS = b.comment("Screen effects while flying: shockwave refraction, speed blur, wind, colour grading")
                .define("post_effects", true);
        GLOW = b.comment("HDR glow on energy trails, sonic rings and impacts").define("glow", true);
        GLOW_STRENGTH = b.comment("Bloom strength of the glow").defineInRange("glow_strength", 1.0, 0.0, 2.0);
        DYNAMIC_LIGHTS = b.comment("Booms, boosts and landings light up the world (Veil deferred lights)")
                .define("dynamic_lights", true);
        SHOCKWAVE_DISTORTION = b.comment("How strongly sonic booms and landings bend the image")
                .defineInRange("shockwave_distortion", 1.0, 0.0, 2.0);
        SPEED_BLUR = b.comment("Radial motion blur at high speed").defineInRange("speed_blur", 1.0, 0.0, 1.5);
        ABERRATION = b.comment("Chromatic aberration at the edges under boost").defineInRange("aberration", 1.0, 0.0, 2.0);
        FLASH = b.comment("Exposure flash on sonic booms and hard impacts").defineInRange("flash", 1.0, 0.0, 1.0);
        b.pop();
        SPEC = b.build();
    }

    private VisualConfig() {}

    public static boolean on(ModConfigSpec.BooleanValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static float get(ModConfigSpec.DoubleValue v) {
        return (float) (double) (SPEC.isLoaded() ? v.get() : v.getDefault());
    }
}
