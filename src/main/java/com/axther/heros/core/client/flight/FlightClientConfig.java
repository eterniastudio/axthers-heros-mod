package com.axther.heros.core.client.flight;

import net.neoforged.neoforge.common.ModConfigSpec;

/** Per-player flight feel and comfort ({@code axthers_heros-flight-client.toml}). */
public final class FlightClientConfig {
    public static final ModConfigSpec SPEC;

    public static final ModConfigSpec.DoubleValue SHAKE_SCALE;
    public static final ModConfigSpec.DoubleValue CAMERA_ROLL;
    public static final ModConfigSpec.DoubleValue FOV_EFFECT;
    public static final ModConfigSpec.DoubleValue DIVE_FOV;
    public static final ModConfigSpec.DoubleValue CHASE_CAMERA;
    public static final ModConfigSpec.BooleanValue LANDING_HITCH;
    public static final ModConfigSpec.DoubleValue SPEED_LINES;
    public static final ModConfigSpec.DoubleValue WIND_VOLUME;
    public static final ModConfigSpec.BooleanValue STYLIZED_POSE;
    public static final ModConfigSpec.BooleanValue COACH;
    public static final ModConfigSpec.IntValue COACH_FLIGHTS_LEFT;

    static {
        ModConfigSpec.Builder b = new ModConfigSpec.Builder();
        b.comment("How flying feels on your screen").translation("axthers_heros.flight.config.client").push("flight");
        SHAKE_SCALE = b.comment("Flight impact shake (0 disables)").defineInRange("shake_scale", 1.0, 0.0, 2.0);
        CAMERA_ROLL = b.comment("How far the camera rolls into banked turns (0 = never roll, for comfort; 1 = full)")
                .translation("axthers_heros.flight.config.camera_roll").defineInRange("camera_roll", 0.6, 0.0, 1.0);
        FOV_EFFECT = b.comment("How much the view widens with speed (0 = never)")
                .translation("axthers_heros.flight.config.fov_effect").defineInRange("fov_effect", 1.0, 0.0, 1.0);
        DIVE_FOV = b.comment("How much the view widens as a dive steepens, on top of the speed widening (0 turns it off)")
                .translation("axthers_heros.flight.config.dive_fov").defineInRange("dive_fov", 1.0, 0.0, 1.0);
        CHASE_CAMERA = b.comment("Third person: how much the camera eases behind your turns, leans into long carves and drops back at speed (0 = rigid)")
                .translation("axthers_heros.flight.config.chase_camera").defineInRange("chase_camera", 1.0, 0.0, 1.0);
        LANDING_HITCH = b.comment("The world holds for a beat on a hard landing or a crash")
                .translation("axthers_heros.flight.config.landing_hitch").define("landing_hitch", true);
        SPEED_LINES = b.comment("Strength of the speed lines at the edge of the screen (0 = none)")
                .translation("axthers_heros.flight.config.speed_lines").defineInRange("speed_lines", 1.0, 0.0, 1.0);
        WIND_VOLUME = b.comment("Volume of the rushing wind while flying")
                .translation("axthers_heros.flight.config.wind_volume").defineInRange("wind_volume", 1.0, 0.0, 1.0);
        STYLIZED_POSE = b.comment("Draw fliers in the mod's flight poses. Off: the regular model leans and banks instead, "
                        + "which keeps every cosmetic layer other mods add")
                .translation("axthers_heros.flight.config.stylized_pose").define("stylized_pose", true);
        COACH = b.comment("Show the flight controls while you learn them")
                .translation("axthers_heros.flight.config.coach").define("coach", true);
        COACH_FLIGHTS_LEFT = b.comment("Flights left on which the controls are shown (counts down by itself)")
                .translation("axthers_heros.flight.config.coach_flights_left").defineInRange("coach_flights_left", 3, 0, 100);
        b.pop();
        SPEC = b.build();
    }

    private FlightClientConfig() {}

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
