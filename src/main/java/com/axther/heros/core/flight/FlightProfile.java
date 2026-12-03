package com.axther.heros.core.flight;

import com.axther.heros.api.service.FlightService;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.common.ModConfigSpec.DoubleValue;

import java.util.Map;

/**
 * How one flight source flies right now: its handling from data ({@link FlightFeel}) combined with its speeds from the
 * server config. Speeds are blocks per tick; {@code accel}, {@code brake} and {@code coast} are the share of the gap to
 * the wanted velocity closed each tick; {@code turn} is how many degrees a tick the path can bend at cruise speed.
 *
 * @param powered  false for a glide: no climbing, speed comes only from height and energy never grows
 * @param flaps    winged: the body rises and falls on a wing beat that makes sound
 * @param weight   how much the pose lags and overshoots the motion (0 light, 1 heavy)
 * @param lift     glide only: share of an elytra's lift
 * @param bankGain how hard the body rolls for a given sideways acceleration
 * @param leanMax  furthest the body lies forward in the pose, degrees
 * @param coast    share of the speed above cruise shed each tick after letting go of forward
 */
public record FlightProfile(ResourceLocation id, boolean powered, double cruise, double surge, double climb, double sink, double strafe,
                            double accel, double brake, double turn, float bankMax, boolean flaps, float weight, double lift,
                            float bankGain, float leanMax, double coast) {

    /** A source's speed scales in the config. A null surge means the source can never surge. */
    private record Speeds(DoubleValue cruise, DoubleValue surge) {}

    private static final Speeds HERO_SPEEDS = new Speeds(FlightConfig.HERO_SPEED, FlightConfig.HERO_SURGE);
    private static final Map<ResourceLocation, Speeds> SPEEDS = Map.of(
            FlightService.HERO, HERO_SPEEDS,
            FlightService.LEVITATION, new Speeds(FlightConfig.LEVITATION_SPEED, null),
            FlightService.LICH, new Speeds(FlightConfig.LICH_SPEED, null),
            FlightService.BAT, new Speeds(FlightConfig.BAT_SPEED, FlightConfig.BAT_SURGE),
            FlightService.BIRD, new Speeds(FlightConfig.BIRD_SPEED, FlightConfig.BIRD_SURGE),
            FlightService.ASTRAL, new Speeds(FlightConfig.ASTRAL_SPEED, FlightConfig.ASTRAL_SURGE),
            FlightService.MOUNT, new Speeds(FlightConfig.MOUNT_SPEED, FlightConfig.MOUNT_SURGE),
            FlightService.GLIDE, new Speeds(FlightConfig.HERO_SPEED, null));

    public boolean canSurge() {
        return powered && surge > cruise + 1e-3;
    }

    /** The profile of a source (synced data and config, so both sides compute the same one). */
    public static FlightProfile of(ResourceLocation source) {
        FlightFeel f = FlightProfiles.feel(source);
        if (!f.powered()) {
            return new FlightProfile(source, false, 0, 0, 0, 0, 0, 0, 0, f.turn(), f.bankMax(), f.flaps(), f.weight(),
                    FlightConfig.get(FlightConfig.GLIDE_LIFT), f.bankGain(), f.leanMax(), f.coast());
        }
        // Unknown sources (addons) fly at hero speeds with their own handling.
        Speeds speeds = SPEEDS.getOrDefault(source, HERO_SPEEDS);
        double cruise = FlightConfig.get(FlightConfig.CRUISE_SPEED) * FlightConfig.get(speeds.cruise());
        double surgeScale = speeds.surge() == null ? 0 : FlightConfig.get(speeds.surge());
        double surge = FlightConfig.get(FlightConfig.ALLOW_SURGE) && surgeScale > 0
                ? FlightConfig.get(FlightConfig.SURGE_SPEED) * surgeScale : 0;
        return new FlightProfile(source, true, cruise, surge, f.climb(), f.sink(), cruise * f.strafe(), f.accel(), f.brake(),
                f.turn(), f.bankMax(), f.flaps(), f.weight(), 0, f.bankGain(), f.leanMax(), f.coast());
    }
}
