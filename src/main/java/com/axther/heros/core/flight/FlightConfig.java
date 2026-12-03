package com.axther.heros.core.flight;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.ModConfigSpec.BooleanValue;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;
import net.neoforged.neoforge.common.ModConfigSpec.IntValue;

/**
 * Flight balance and rules ({@code axthers_heros-flight-server.toml}, synced to clients so the client's prediction flies
 * exactly what the server allows). Speeds are blocks per tick: 0.55 is about 11 blocks a second, close to vanilla
 * creative flight. Read values through {@link #get}, which falls back to defaults before the config loads.
 */
public final class FlightConfig {
    private static final String LANG = "axthers_heros.flight.config.";

    public static final ModConfigSpec SPEC;

    public static final BooleanValue ENABLED;
    public static final DoubleValue CRUISE_SPEED;
    public static final DoubleValue SURGE_SPEED;
    public static final BooleanValue ALLOW_SURGE;
    public static final DoubleValue TAKEOFF_STRENGTH;
    public static final DoubleValue SPEED_LIMIT, BOOST_SPEED_LIMIT;
    public static final DoubleValue HARD_LANDING_SPEED;
    public static final IntValue WARN_TICKS;

    public static final DoubleValue HERO_SPEED, LEVITATION_SPEED, LICH_SPEED, BAT_SPEED, BIRD_SPEED, ASTRAL_SPEED;
    public static final DoubleValue HERO_SURGE, BAT_SURGE, BIRD_SURGE, ASTRAL_SURGE;
    public static final DoubleValue MOUNT_SPEED, MOUNT_SURGE;
    public static final DoubleValue GLIDE_LIFT;

    public static final DoubleValue EXHAUSTION_PER_SECOND;
    public static final DoubleValue SURGE_EXHAUSTION_PER_SECOND;

    public static final BooleanValue CRASH_DAMAGE;
    public static final DoubleValue CRASH_SPEED;
    public static final DoubleValue CRASH_DAMAGE_PER_SPEED;
    public static final BooleanValue HARD_LANDING_DAMAGE;
    public static final IntValue FADE_SLOW_FALL_TICKS;

    public static final BooleanValue WATER_SKIM;
    public static final DoubleValue SKIM_CLEARANCE;
    public static final DoubleValue DIVE_ANGLE, DIVE_EXIT_ANGLE;
    public static final IntValue DIVE_INTENT_TICKS;

    public static final BooleanValue VALIDATE_MOVEMENT;
    public static final DoubleValue MOVEMENT_SLACK;
    public static final IntValue VIOLATIONS_BEFORE_GROUNDING;
    public static final DoubleValue IMPULSE_ALLOWANCE;
    public static final DoubleValue SPIN_ALLOWANCE;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();

        section(b, "movement", "How hero flight moves");
        ENABLED = b.comment("Use the mod's camera-steered flight for its flight sources. Off: they give plain creative flight")
                .translation(LANG + "enabled").define("enabled", true);
        CRUISE_SPEED = number(b, "cruise_speed", "Top speed flying forward, in blocks per tick, before each source's scale", 0.55, 0.1, 2.0);
        SURGE_SPEED = number(b, "surge_speed", "Top speed of the surge (sprint while flying forward), in blocks per tick, before each source's scale", 1.5, 0.1, 3.0);
        ALLOW_SURGE = b.comment("Whether flight can surge at all").translation(LANG + "allow_surge").define("allow_surge", true);
        TAKEOFF_STRENGTH = number(b, "takeoff_strength", "Upward speed of the takeoff launch, in blocks per tick", 0.75, 0.0, 1.5);
        SPEED_LIMIT = number(b, "speed_limit", "Ordinary flight speed cap in blocks per tick (2.0 is 40 blocks a second)", 2.0, 0.2, 4.0);
        BOOST_SPEED_LIMIT = number(b, "boost_speed_limit", "Hero flight speed cap during a manual sonic boost, in blocks per tick", 4.8, 0.2, 8.0);
        HARD_LANDING_SPEED = number(b, "hard_landing_speed", "Impact speed, in blocks per tick, above which a landing is a hard landing", 0.85, 0.2, 5.0);
        WARN_TICKS = b.comment("Ticks of warning before a timed or draining flight runs out")
                .translation(LANG + "warn_ticks").defineInRange("warn_ticks", 60, 0, 400);
        b.pop();

        section(b, "sources", "Speed scale of each flight source (1 = cruise_speed or surge_speed; 0 surge = that source cannot surge)");
        HERO_SPEED = scale(b, "hero_speed", 1.0, 0.1, 3.0);
        LEVITATION_SPEED = scale(b, "levitation_speed", 0.45, 0.1, 3.0);
        LICH_SPEED = scale(b, "lich_speed", 0.5, 0.1, 3.0);
        BAT_SPEED = scale(b, "bat_speed", 0.9, 0.1, 3.0);
        BIRD_SPEED = scale(b, "bird_speed", 1.0, 0.1, 3.0);
        ASTRAL_SPEED = scale(b, "astral_speed", 1.4, 0.1, 3.0);
        HERO_SURGE = scale(b, "hero_surge", 1.0, 0.0, 2.0);
        BAT_SURGE = scale(b, "bat_surge", 0.95, 0.0, 2.0);
        BIRD_SURGE = scale(b, "bird_surge", 1.1, 0.0, 2.0);
        ASTRAL_SURGE = scale(b, "astral_surge", 1.3, 0.0, 2.0);
        MOUNT_SPEED = number(b, "mount_speed", "A flying mount's rider pose and camera: cruise speed as a share of cruise_speed", 1.1, 0.1, 3.0);
        MOUNT_SURGE = number(b, "mount_surge", "A flying mount's rider pose and camera: top speed as a share of surge_speed", 0.75, 0.0, 3.0);
        GLIDE_LIFT = number(b, "glide_lift", "Lift of an unpowered glide; 1 glides like an elytra", 0.85, 0.3, 1.0);
        b.pop();

        section(b, "costs", "What flight costs");
        EXHAUSTION_PER_SECOND = number(b, "exhaustion_per_second", "Hunger exhaustion per second of powered flight (sprinting on foot is about 0.6)", 0.05, 0.0, 10.0);
        SURGE_EXHAUSTION_PER_SECOND = number(b, "surge_exhaustion_per_second", "Hunger exhaustion per second while surging", 0.3, 0.0, 10.0);
        b.pop();

        section(b, "safety", "Crashes, landings and the end of flight");
        CRASH_DAMAGE = b.comment("Flying into a wall at speed hurts, like an elytra").translation(LANG + "crash_damage").define("crash_damage", true);
        CRASH_SPEED = number(b, "crash_speed", "Speed lost in one hit, in blocks per tick, above which a crash hurts", 0.9, 0.1, 5.0);
        CRASH_DAMAGE_PER_SPEED = number(b, "crash_damage_per_speed", "Damage per block per tick of speed lost above crash_speed", 8.0, 0.0, 100.0);
        HARD_LANDING_DAMAGE = b.comment("A dive into the ground hurts. Off: a hard landing is a kneeling stop with no damage")
                .translation(LANG + "hard_landing_damage").define("hard_landing_damage", false);
        FADE_SLOW_FALL_TICKS = b.comment("Slow Falling given when flight ends in mid-air, in ticks; it is renewed until the player lands (0: none)")
                .translation(LANG + "fade_slow_fall_ticks").defineInRange("fade_slow_fall_ticks", 50, 0, 600);
        b.pop();

        section(b, "water", "Powered flight over water: skim the surface unless diving on purpose");
        WATER_SKIM = b.comment("Powered fliers skim along exposed water instead of falling in by accident")
                .translation(LANG + "water_skim").define("water_skim", true);
        SKIM_CLEARANCE = number(b, "skim_clearance", "Gap kept between the flier's hitbox and the water surface, in blocks", 0.15, 0.02, 0.6);
        DIVE_ANGLE = number(b, "dive_angle", "How far below the horizon (degrees) the pilot must look before the water lets them in", 85.0, 60.0, 90.0);
        DIVE_EXIT_ANGLE = number(b, "dive_exit_angle", "Looking up past this angle below the horizon closes the dive again (hysteresis)", 80.0, 45.0, 90.0);
        DIVE_INTENT_TICKS = b.comment("Ticks the dive look must be held before it counts, so a flick of the mouse does not dive")
                .translation(LANG + "dive_intent_ticks").defineInRange("dive_intent_ticks", 2, 0, 20);
        b.pop();

        section(b, "validation", "The server's movement check");
        VALIDATE_MOVEMENT = b.comment("Hold flying players to the speed their flight allows; a client that flies faster is put back")
                .translation(LANG + "validate_movement").define("validate_movement", true);
        MOVEMENT_SLACK = number(b, "movement_slack", "Allowance over the top speed before a move counts as too fast (1.2 = 20%)", 1.2, 1.0, 4.0);
        VIOLATIONS_BEFORE_GROUNDING = b.comment("Too-fast moves in a row after which flight stops for a moment")
                .translation(LANG + "violations_before_grounding").defineInRange("violations_before_grounding", 20, 1, 1000);
        IMPULSE_ALLOWANCE = number(b, "impulse_allowance", "Extra blocks of movement a blow or an explosion allows a flier, once per blow", 8.0, 0.0, 64.0);
        SPIN_ALLOWANCE = number(b, "spin_allowance", "Extra blocks of movement a riptide spin allows, once per spin", 12.0, 0.0, 64.0);
        b.pop();

        SPEC = b.build();
    }

    private FlightConfig() {}

    private static void section(ModConfigSpec.Builder b, String name, String comment) {
        b.comment(comment).translation(LANG + name).push(name);
    }

    private static DoubleValue number(ModConfigSpec.Builder b, String key, String comment, double value, double min, double max) {
        return b.comment(comment).translation(LANG + key).defineInRange(key, value, min, max);
    }

    /** A per-source scale: the section comment explains them all. */
    private static DoubleValue scale(ModConfigSpec.Builder b, String key, double value, double min, double max) {
        return b.translation(LANG + key).defineInRange(key, value, min, max);
    }

    public static double get(DoubleValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static int get(IntValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static boolean get(BooleanValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }
}
