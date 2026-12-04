package com.axther.heros.core.client.power;

import com.axther.heros.core.power.Power;
import net.neoforged.neoforge.common.ModConfigSpec;

/** The player's own power settings ({@code axthers_heros-powers-client.toml}): which power the wheel last chose. */
public final class PowerClientConfig {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.EnumValue<Power> SELECTED;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.push("powers");
        SELECTED = b.comment("The power the cast key uses (chosen on the power wheel)").translation("axthers_heros.power.config.selected")
                .defineEnum("selected", Power.TELEKINESIS);
        b.pop();
        SPEC = b.build();
    }

    private static Power current;

    private PowerClientConfig() {}

    static Power selected() {
        if (current == null) current = SPEC.isLoaded() ? SELECTED.get() : Power.TELEKINESIS;
        return current;
    }

    static void select(Power power) {
        current = power;
        if (SPEC.isLoaded()) SELECTED.set(power);
    }
}
