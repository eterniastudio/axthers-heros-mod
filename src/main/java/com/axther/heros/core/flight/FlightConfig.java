package com.axther.heros.core.flight;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Flight balance and rules ({@code axthers_heros-flight-server.toml}, synced to clients so the client's prediction flies
 * exactly what the server allows). Speeds are blocks per tick (20 ticks a second): 0.55 is about 11 blocks a second,
 * close to vanilla creative flight.
 */
public final class FlightConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.BooleanValue ENABLED;
    public static final ModConfigSpec.DoubleValue CRUISE_SPEED;
    public static final ModConfigSpec.DoubleValue SURGE_SPEED;
    public static final ModConfigSpec.BooleanValue ALLOW_SURGE;
    public static final ModConfigSpec.DoubleValue TAKEOFF_STRENGTH;
    public static final ModConfigSpec.DoubleValue SPEED_LIMIT, BOOST_SPEED_LIMIT;
    public static final ModConfigSpec.DoubleValue MOUNT_SPEED;
    public static final ModConfigSpec.DoubleValue MOUNT_SURGE;
    public static final ModConfigSpec.DoubleValue HARD_LANDING_SPEED;
    public static final ModConfigSpec.IntValue WARN_TICKS;
    public static final ModConfigSpec.DoubleValue IMPULSE_ALLOWANCE;
    public static final ModConfigSpec.DoubleValue SPIN_ALLOWANCE;

    public static final ModConfigSpec.DoubleValue HERO_SPEED, LEVITATION_SPEED, LICH_SPEED, BAT_SPEED, BIRD_SPEED, ASTRAL_SPEED;
    public static final ModConfigSpec.DoubleValue HERO_SURGE, BAT_SURGE, BIRD_SURGE, ASTRAL_SURGE;
    public static final ModConfigSpec.DoubleValue GLIDE_LIFT;

    public static final ModConfigSpec.DoubleValue EXHAUSTION_PER_SECOND;
    public static final ModConfigSpec.DoubleValue SURGE_EXHAUSTION_PER_SECOND;

    public static final ModConfigSpec.BooleanValue CRASH_DAMAGE;
    public static final ModConfigSpec.DoubleValue CRASH_SPEED;
    public static final ModConfigSpec.DoubleValue CRASH_DAMAGE_PER_SPEED;
    public static final ModConfigSpec.BooleanValue HARD_LANDING_DAMAGE;
    public static final ModConfigSpec.IntValue FADE_SLOW_FALL_TICKS;

    public static final ModConfigSpec.BooleanValue VALIDATE_MOVEMENT;
    public static final ModConfigSpec.DoubleValue MOVEMENT_SLACK;
    public static final ModConfigSpec.IntValue VIOLATIONS_BEFORE_GROUNDING;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("How hero flight moves").translation("axthers_heros.flight.config.movement").push("movement");
        ENABLED = b.comment("Use the mod's camera-steered flight for its flight sources. Off: they give plain creative flight")
                .translation("axthers_heros.flight.config.enabled").define("enabled", true);
        CRUISE_SPEED = b.comment("Top speed flying forward, in blocks per tick, before each source's scale")
                .translation("axthers_heros.flight.config.cruise_speed").defineInRange("cruise_speed", 0.55, 0.1, 2.0);
        SURGE_SPEED = b.comment("Top speed of the surge (sprint while flying forward), in blocks per tick, before each source's scale")
                .translation("axthers_heros.flight.config.surge_speed").defineInRange("surge_speed", 1.5, 0.1, 3.0);
        ALLOW_SURGE = b.comment("Whether flight can surge at all")
                .translation("axthers_heros.flight.config.allow_surge").define("allow_surge", true);
        TAKEOFF_STRENGTH = b.comment("Upward speed of the takeoff launch, in blocks per tick")
                .translation("axthers_heros.flight.config.takeoff_strength").defineInRange("takeoff_strength", 0.75, 0.0, 1.5);
        SPEED_LIMIT = b.comment("Ordinary flight speed cap in blocks per tick (2.0 is 40 blocks a second)")
                .translation("axthers_heros.flight.config.speed_limit").defineInRange("speed_limit", 2.0, 0.2, 4.0);
        BOOST_SPEED_LIMIT = b.comment("Hero flight speed cap during a manual sonic boost, in blocks per tick")
                .translation("axthers_heros.flight.config.boost_speed_limit").defineInRange("boost_speed_limit", 4.8, 0.2, 8.0);
        HARD_LANDING_SPEED = b.comment("Impact speed, in blocks per tick, above which a landing is a hard landing")
                .translation("axthers_heros.flight.config.hard_landing_speed").defineInRange("hard_landing_speed", 0.85, 0.2, 5.0);
        WARN_TICKS = b.comment("Ticks of warning before a timed or draining flight runs out")
                .translation("axthers_heros.flight.config.warn_ticks").defineInRange("warn_ticks", 60, 0, 400);
        b.pop();

        b.comment("Speed scale of each flight source (1 = cruise_speed or surge_speed; 0 surge = that source cannot surge)")
                .translation("axthers_heros.flight.config.sources").push("sources");
        HERO_SPEED = b.translation("axthers_heros.flight.config.hero_speed").defineInRange("hero_speed", 1.0, 0.1, 3.0);
        LEVITATION_SPEED = b.translation("axthers_heros.flight.config.levitation_speed").defineInRange("levitation_speed", 0.45, 0.1, 3.0);
        LICH_SPEED = b.translation("axthers_heros.flight.config.lich_speed").defineInRange("lich_speed", 0.5, 0.1, 3.0);
        BAT_SPEED = b.translation("axthers_heros.flight.config.bat_speed").defineInRange("bat_speed", 0.9, 0.1, 3.0);
        BIRD_SPEED = b.translation("axthers_heros.flight.config.bird_speed").defineInRange("bird_speed", 1.0, 0.1, 3.0);
        ASTRAL_SPEED = b.translation("axthers_heros.flight.config.astral_speed").defineInRange("astral_speed", 1.4, 0.1, 3.0);
        HERO_SURGE = b.translation("axthers_heros.flight.config.hero_surge").defineInRange("hero_surge", 1.0, 0.0, 2.0);
        BAT_SURGE = b.translation("axthers_heros.flight.config.bat_surge").defineInRange("bat_surge", 0.95, 0.0, 2.0);
        BIRD_SURGE = b.translation("axthers_heros.flight.config.bird_surge").defineInRange("bird_surge", 1.1, 0.0, 2.0);
        ASTRAL_SURGE = b.translation("axthers_heros.flight.config.astral_surge").defineInRange("astral_surge", 1.3, 0.0, 2.0);
        MOUNT_SPEED = b.comment("A flying mount's rider pose and camera: cruise speed as a share of cruise_speed")
                .translation("axthers_heros.flight.config.mount_speed").defineInRange("mount_speed", 1.1, 0.1, 3.0);
        MOUNT_SURGE = b.comment("A flying mount's rider pose and camera: top speed as a share of surge_speed")
                .translation("axthers_heros.flight.config.mount_surge").defineInRange("mount_surge", 0.75, 0.0, 3.0);
        GLIDE_LIFT = b.comment("Lift of an unpowered glide; 1 glides like an elytra")
                .translation("axthers_heros.flight.config.glide_lift").defineInRange("glide_lift", 0.85, 0.3, 1.0);
        b.pop();

        b.comment("What flight costs").translation("axthers_heros.flight.config.costs").push("costs");
        EXHAUSTION_PER_SECOND = b.comment("Hunger exhaustion per second of powered flight (sprinting on foot is about 0.6)")
                .translation("axthers_heros.flight.config.exhaustion_per_second").defineInRange("exhaustion_per_second", 0.05, 0.0, 10.0);
        SURGE_EXHAUSTION_PER_SECOND = b.comment("Hunger exhaustion per second while surging")
                .translation("axthers_heros.flight.config.surge_exhaustion_per_second").defineInRange("surge_exhaustion_per_second", 0.3, 0.0, 10.0);
        b.pop();

        b.comment("Crashes, landings and the end of flight").translation("axthers_heros.flight.config.safety").push("safety");
        CRASH_DAMAGE = b.comment("Flying into a wall at speed hurts, like an elytra")
                .translation("axthers_heros.flight.config.crash_damage").define("crash_damage", true);
        CRASH_SPEED = b.comment("Speed lost in one hit, in blocks per tick, above which a crash hurts")
                .translation("axthers_heros.flight.config.crash_speed").defineInRange("crash_speed", 0.9, 0.1, 5.0);
        CRASH_DAMAGE_PER_SPEED = b.comment("Damage per block per tick of speed lost above crash_speed")
                .translation("axthers_heros.flight.config.crash_damage_per_speed").defineInRange("crash_damage_per_speed", 8.0, 0.0, 100.0);
        HARD_LANDING_DAMAGE = b.comment("A dive into the ground hurts. Off: a hard landing is a kneeling stop with no damage")
                .translation("axthers_heros.flight.config.hard_landing_damage").define("hard_landing_damage", false);
        FADE_SLOW_FALL_TICKS = b.comment("Slow Falling given when flight ends in mid-air, in ticks; it is renewed until the player lands (0: none)")
                .translation("axthers_heros.flight.config.fade_slow_fall_ticks").defineInRange("fade_slow_fall_ticks", 50, 0, 600);
        b.pop();

        b.comment("The server's movement check").translation("axthers_heros.flight.config.validation").push("validation");
        VALIDATE_MOVEMENT = b.comment("Hold flying players to the speed their flight allows; a client that flies faster is put back")
                .translation("axthers_heros.flight.config.validate_movement").define("validate_movement", true);
        MOVEMENT_SLACK = b.comment("Allowance over the top speed before a move counts as too fast (1.2 = 20%)")
                .translation("axthers_heros.flight.config.movement_slack").defineInRange("movement_slack", 1.2, 1.0, 4.0);
        VIOLATIONS_BEFORE_GROUNDING = b.comment("Too-fast moves in a row after which flight stops for a moment")
                .translation("axthers_heros.flight.config.violations_before_grounding").defineInRange("violations_before_grounding", 20, 1, 1000);
        IMPULSE_ALLOWANCE = b.comment("Extra blocks of movement a blow or an explosion allows a flier, once per blow")
                .translation("axthers_heros.flight.config.impulse_allowance").defineInRange("impulse_allowance", 8.0, 0.0, 64.0);
        SPIN_ALLOWANCE = b.comment("Extra blocks of movement a riptide spin allows, once per spin")
                .translation("axthers_heros.flight.config.spin_allowance").defineInRange("spin_allowance", 12.0, 0.0, 64.0);
        b.pop();
        SPEC = b.build();
    }

    private FlightConfig() {}

    public static double get(ModConfigSpec.DoubleValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static int get(ModConfigSpec.IntValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }

    public static boolean get(ModConfigSpec.BooleanValue v) {
        return SPEC.isLoaded() ? v.get() : v.getDefault();
    }
}
