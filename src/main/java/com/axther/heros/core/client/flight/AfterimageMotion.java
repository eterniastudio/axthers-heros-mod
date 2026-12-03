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

    /** Speed (blocks/tick) above which a skim is the committed, flattened one. */
    private static final double FAST_SKIM = 2.4;
    /** A skim this low (blocks over the water) and this fast trails a hand in the spray. */
    private static final double TRAIL_HEIGHT = 0.55, TRAIL_SPEED = 0.7;
    private static final int SKIM_ENTRY_TICKS = 12, SKIM_PULLUP_TICKS = 16;

    private double previousSpeed;
    private int driveTicks, pulloutTicks, diveTicks, candidateTicks, skimEntryTicks, skimPullupTicks;
    private boolean wasSkimming;
    private String candidate = HOVER;
    String clip = HOVER;

    void tick(Player pilot, FlightPoses.Track track, double speed, boolean reverse) {
        if (speed - previousSpeed > DRIVE_ACCEL) driveTicks = DRIVE_TICKS;
        else if (driveTicks > 0) driveTicks--;
        trackDive(track);
        boolean drifting = pilot.isLocalPlayer() ? FlightController.lastInput().forward() == 0 : speed < previousSpeed - 0.001;
        trackSkim(pilot, track);
        String next = select(pilot, track, speed, reverse, drifting);
        previousSpeed = speed;
        if (pulloutTicks > 0) pulloutTicks--;
        if (!next.equals(candidate)) {
            candidate = next;
            candidateTicks = 0;
        }
        if (candidateTicks < INTENT_TICKS && ++candidateTicks == INTENT_TICKS) clip = next;
    }

    /** Settling onto the water plays the flare; climbing hard off it plays the skim pull-up. */
    private void trackSkim(Player pilot, FlightPoses.Track track) {
        boolean skimming = WaterWake.skimming(pilot);
        if (skimming && !wasSkimming && (diveTicks > 0 || track.climb < -0.1f)) skimEntryTicks = SKIM_ENTRY_TICKS;
        if (!skimming && wasSkimming && track.climb > 0.15f) skimPullupTicks = SKIM_PULLUP_TICKS;
        if (skimEntryTicks > 0) skimEntryTicks--;
        if (skimPullupTicks > 0) skimPullupTicks--;
        wasSkimming = skimming;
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
        if (skimPullupTicks > 0) return "afterimage_skim_pullup";
        if (pulloutTicks > 0) return "afterimage_pullout";
        boolean skimming = Math.abs(track.path) < SKIM_PATH && WaterWake.skimming(pilot);
        boolean carving = clip.contains("carve");
        float carveAt = carving ? CARVE_EXIT : CARVE_ENTER;
        if (Math.abs(track.bank) > carveAt) {
            String side = track.bank > 0 ? "right" : "left";
            return skimming ? "afterimage_skim_carve_" + side : "afterimage_carve_" + side;
        }
        if (skimming) {
            if (skimEntryTicks > 0) return "afterimage_skim_entry";
            if (speed > FAST_SKIM) return "afterimage_skim_fast";
            double height = WaterWake.height(pilot);
            if (speed > TRAIL_SPEED && height < TRAIL_HEIGHT) return "afterimage_skim_trail";
            return "afterimage_skim";
        }
        if (track.path > DIVE_PATH) return "afterimage_dive";
        if (track.path < CLIMB_PATH) return "afterimage_climb";
        if (track.profile != null && track.profile.canSurge() && speed >= SonicPower.SECOND.threshold * track.profile.surge()) {
            return "afterimage_mach";
        }
        if (driveTicks > 0) return "afterimage_drive";
        return drifting ? "afterimage_drift" : "anime_rush";
    }
}
