package com.axther.heros.core.client.power;

import com.axther.heros.core.power.Power;
import net.neoforged.neoforge.common.ModConfigSpec;

/** The player's own power settings ({@code axthers_heros-powers-client.toml}): which power the wheel last chose. */
public final class PowerClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.EnumValue<Power> SELECTED;
    public static final ModConfigSpec.BooleanValue IMPACT_FRAMES;
    public static final ModConfigSpec.BooleanValue HIT_STOP;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("powers");
        SELECTED = b.comment("The power the cast key uses (chosen on the power wheel)").translation("axthers_heros.power.config.selected")
                .defineEnum("selected", Power.TELEKINESIS);
        IMPACT_FRAMES = b.comment("Big hits flash a few frames of black-and-white ink and speed lines, like an anime impact frame. "
                + "Turn off if flashing images bother you").translation("axthers_heros.power.config.impact_frames").define("impact_frames", true);
        HIT_STOP = b.comment("Big hits freeze the world for a beat").translation("axthers_heros.power.config.hit_stop").define("hit_stop", true);
        b.pop();
        SPEC = b.build();
    }

    private static Power current;

    private PowerClientConfig() {}

    static boolean impactFrames() {
        return !SPEC.isLoaded() || IMPACT_FRAMES.get();
    }

    static boolean hitStop() {
        return !SPEC.isLoaded() || HIT_STOP.get();
    }

    static Power selected() {
        if (current == null) current = SPEC.isLoaded() ? SELECTED.get() : Power.TELEKINESIS;
        return current;
    }

    static void select(Power power) {
        current = power;
        if (SPEC.isLoaded()) SELECTED.set(power);
    }
}
