package com.axther.heros.core.power;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec.BooleanValue;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;

/** Server rules for powers ({@code axthers_heros-powers-server.toml}). */
public final class PowerConfig {
    private static final String LANG = "axthers_heros.power.config.";

    public static final ModConfigSpec SPEC;
    public static final BooleanValue ENABLED;
    public static final BooleanValue ULTIMATES;
    public static final BooleanValue DESTRUCTIVE;
    public static final BooleanValue AFFECT_PLAYERS;
    public static final DoubleValue DAMAGE_SCALE;
    public static final DoubleValue COOLDOWN_SCALE;
    public static final DoubleValue OVERCHARGE;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("Superpowers (the power wheel)").translation(LANG + "section").push("powers");
        ENABLED = b.comment("Players can use powers at all").translation(LANG + "enabled").define("enabled", true);
        ULTIMATES = b.comment("The large powers (everything past Frost on the wheel)").translation(LANG + "ultimates").define("ultimates", true);
        DESTRUCTIVE = b.comment("Powers blow up terrain: craters, fissures, flung blocks that land where they fall (every change is "
                + "logged, so Rewind puts it back; claims, spawn protection and block entities such as chests are always spared). "
                + "Off: the ground shatters only visually").translation(LANG + "destructive").define("destructive", true);
        AFFECT_PLAYERS = b.comment("Powers hit other players when the server allows PvP").translation(LANG + "affect_players")
                .define("affect_players", true);
        DAMAGE_SCALE = b.comment("Multiplier on all power damage").translation(LANG + "damage_scale")
                .defineInRange("damage_scale", 1.0, 0.0, 10.0);
        COOLDOWN_SCALE = b.comment("Multiplier on every cooldown (0 removes them)").translation(LANG + "cooldown_scale")
                .defineInRange("cooldown_scale", 1.0, 0.0, 10.0);
        OVERCHARGE = b.comment("Limit break: how many times bigger a fully overcharged blast is (hold the cast key on a blast power; "
                + "1 turns overcharging off). Craters, shock waves and flattened ground are capped whatever this says")
                .translation(LANG + "overcharge").defineInRange("overcharge", 2.5, 1.0, 4.0);
        b.pop();
        SPEC = b.build();
    }

    private PowerConfig() {}

    public static boolean get(BooleanValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static double get(DoubleValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    /** The most a full overcharge multiplies a blast by (1: off). */
    public static float overcharge() {
        return overchargeOverride != null ? overchargeOverride : (float) get(OVERCHARGE);
    }

    /** Test hook: overrides the overcharge setting until reset to null. */
    static Float overchargeOverride;

    /** Test hook: overrides the destructive switch until reset to null. */
    static Boolean destructiveOverride;

    public static boolean destructive() {
        return destructiveOverride != null ? destructiveOverride : get(DESTRUCTIVE);
    }
}
