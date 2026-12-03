package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView.Mode;
import com.axther.heros.core.flight.SonicPower;
import net.minecraft.world.entity.player.Player;

/**
 * Picks the hero's sustained travel clip from the flight path, the same way for the local pilot and for observers.
 * A new silhouette needs a few ticks of consistent intent before it is taken, so a brief correction never flickers
 * the pose; the avatar crossfades whatever is chosen.
 */
final class AfterimageMotion {
    static final String HOVER = "anime_hover";

    /** Ticks a new choice must hold before it replaces the current clip. */
    private static final int INTENT_TICKS = 3;
    /** Acceleration (blocks/tick per tick) that reads as driving forward, and how long the drive pose lingers. */
    private static final double DRIVE_ACCEL = 0.028;
    private static final int DRIVE_TICKS = 9, DIVE_MEMORY = 14, PULLOUT_TICKS = 13;
    /** Bank (degrees) that starts a carve, and the lower bank that ends it. */
    private static final float CARVE_ENTER = 22f, CARVE_EXIT = 13f;
    /** Path angle (degrees below level) of a dive, and above level of a climb. */
    private static final float DIVE_PATH = 25f, CLIMB_PATH = -23f, SKIM_PATH = 18f;

    private double previousSpeed;
    private int driveTicks, pulloutTicks, diveTicks, candidateTicks;
    private String candidate = HOVER;
    String clip = HOVER;

    void tick(Player pilot, FlightPoses.Track track, double speed, boolean reverse) {
        if (speed - previousSpeed > DRIVE_ACCEL) driveTicks = DRIVE_TICKS;
        else if (driveTicks > 0) driveTicks--;
        trackDive(track);
        boolean drifting = pilot.isLocalPlayer() ? FlightController.lastInput().forward() == 0 : speed < previousSpeed - 0.001;
        String next = select(pilot, track, speed, reverse, drifting);
        previousSpeed = speed;
        if (pulloutTicks > 0) pulloutTicks--;
        if (!next.equals(candidate)) {
            candidate = next;
            candidateTicks = 0;
        }
        if (candidateTicks < INTENT_TICKS && ++candidateTicks == INTENT_TICKS) clip = next;
    }

    /** A dive remembered for a moment: climbing out of it plays the pull-out. */
    private void trackDive(FlightPoses.Track track) {
        if (track.path > DIVE_PATH && track.climb < -0.16f) {
            diveTicks = DIVE_MEMORY;
        } else if (diveTicks > 0) {
            diveTicks--;
            if (track.climb > 0.08f) {
                pulloutTicks = PULLOUT_TICKS;
                diveTicks = 0;
            }
        }
    }

    private String select(Player pilot, FlightPoses.Track track, double speed, boolean reverse, boolean drifting) {
        if (track.mode == Mode.HOVER) return HOVER;
        if (reverse) return "afterimage_backflight";
        if (pulloutTicks > 0) return "afterimage_pullout";
        float carveAt = clip.startsWith("afterimage_carve") ? CARVE_EXIT : CARVE_ENTER;
        if (Math.abs(track.bank) > carveAt) return track.bank > 0 ? "afterimage_carve_right" : "afterimage_carve_left";
        if (Math.abs(track.path) < SKIM_PATH && WaterWake.skimming(pilot)) return "afterimage_skim";
        if (track.path > DIVE_PATH) return "afterimage_dive";
        if (track.path < CLIMB_PATH) return "afterimage_climb";
        if (track.profile != null && track.profile.canSurge() && speed >= SonicPower.SECOND.threshold * track.profile.surge()) {
            return "afterimage_mach";
        }
        if (driveTicks > 0) return "afterimage_drive";
        return drifting ? "afterimage_drift" : "anime_rush";
    }
}
