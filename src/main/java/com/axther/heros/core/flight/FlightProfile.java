package com.axther.heros.core.flight;

import com.axther.heros.api.service.FlightService;
import net.minecraft.resources.ResourceLocation;

/**
 * How one flight source flies right now: its handling from data ({@link FlightFeel}, {@link FlightProfiles}) with its
 * speeds from the server config (cruise and surge speeds, scaled per source). Speeds in blocks per tick; responses are
 * the share of the gap to the wanted velocity closed each tick; {@code turn} is how many degrees a tick the path can
 * bend at cruise speed (it bends less the faster you go, which is what draws the long surge arcs).
 *
 * @param powered  false for a glide: no climbing, speed comes from height (elytra-like, energy never grows)
 * @param flaps    winged: the body rises and falls on a wing beat and the beat makes sound
 * @param weight   how much the body lags and overshoots in the pose (0 light, 1 heavy)
 * @param lift     glide only: share of an elytra's lift (config)
 * @param bankGain how hard the body rolls for a given sideways acceleration
 * @param leanMax  furthest the body lies forward in the pose, degrees
 * @param coast    share of the speed above cruise shed each tick after letting go of forward
 */
public record FlightProfile(ResourceLocation id, boolean powered, double cruise, double surge, double climb, double sink, double strafe,
                            double accel, double brake, double turn, float bankMax, boolean flaps, float weight, double lift,
                            float bankGain, float leanMax, double coast) {

    public boolean canSurge() {
        return powered && surge > cruise + 1e-3;
    }

    /** The profile of a source: its data handling and its configured speeds (synced, so both sides agree). */
    public static FlightProfile of(ResourceLocation source) {
        FlightFeel f = FlightProfiles.feel(source);
        double c = FlightConfig.get(FlightConfig.CRUISE_SPEED) * cruiseScale(source);
        double surgeScale = surgeScale(source);
        double s = FlightConfig.get(FlightConfig.ALLOW_SURGE) && surgeScale > 0 ? FlightConfig.get(FlightConfig.SURGE_SPEED) * surgeScale : 0;
        if (!f.powered()) {
            return new FlightProfile(source, false, 0, 0, 0, 0, 0, 0, 0, f.turn(), f.bankMax(), f.flaps(), f.weight(),
                    FlightConfig.get(FlightConfig.GLIDE_LIFT), f.bankGain(), f.leanMax(), f.coast());
        }
        return new FlightProfile(source, true, c, s, f.climb(), f.sink(), c * f.strafe(), f.accel(), f.brake(), f.turn(), f.bankMax(),
                f.flaps(), f.weight(), 0, f.bankGain(), f.leanMax(), f.coast());
    }

    /** Cruise speed of a source as a share of {@code cruise_speed} (server config). */
    static double cruiseScale(ResourceLocation source) {
        if (FlightService.LEVITATION.equals(source)) return FlightConfig.get(FlightConfig.LEVITATION_SPEED);
        if (FlightService.LICH.equals(source)) return FlightConfig.get(FlightConfig.LICH_SPEED);
        if (FlightService.BAT.equals(source)) return FlightConfig.get(FlightConfig.BAT_SPEED);
        if (FlightService.BIRD.equals(source)) return FlightConfig.get(FlightConfig.BIRD_SPEED);
        if (FlightService.ASTRAL.equals(source)) return FlightConfig.get(FlightConfig.ASTRAL_SPEED);
        if (FlightService.MOUNT.equals(source)) return FlightConfig.get(FlightConfig.MOUNT_SPEED);
        return FlightConfig.get(FlightConfig.HERO_SPEED);
    }

    /** Surge speed of a source as a share of {@code surge_speed}; 0 for sources that cannot surge. */
    static double surgeScale(ResourceLocation source) {
        if (FlightService.LEVITATION.equals(source) || FlightService.LICH.equals(source) || FlightService.GLIDE.equals(source)) return 0;
        if (FlightService.BAT.equals(source)) return FlightConfig.get(FlightConfig.BAT_SURGE);
        if (FlightService.BIRD.equals(source)) return FlightConfig.get(FlightConfig.BIRD_SURGE);
        if (FlightService.ASTRAL.equals(source)) return FlightConfig.get(FlightConfig.ASTRAL_SURGE);
        if (FlightService.MOUNT.equals(source)) return FlightConfig.get(FlightConfig.MOUNT_SURGE);
        return FlightConfig.get(FlightConfig.HERO_SURGE);
    }
}
