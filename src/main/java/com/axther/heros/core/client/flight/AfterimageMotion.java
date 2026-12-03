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

    /** Vertical speed (blocks/tick) that reads as rising or sinking on the spot. */
    private static final double SPOT_CLIMB = 0.1;
    /** A sideways slide: lateral speed over this, and at least this share of the horizontal motion. */
    private static final double STRAFE_SPEED = 0.08, STRAFE_SHARE = 0.75;
    /** Vertical speed that tilts backward flight into a backward climb or sink. */
    private static final double BACK_CLIMB = 0.1;
    /** Bank (degrees) of a hard carve, and the bank that drops back to the normal carve. */
    private static final float HARD_CARVE_ENTER = 48f, HARD_CARVE_EXIT = 40f;
    /** Path angle (degrees) past which a dive or climb is near vertical. */
    private static final float STEEP_PATH = 62f;
    /** A low pass: faster than this (blocks/tick), flatter than this path, with solid ground this close below. */
    private static final double LOW_PASS_SPEED = 0.9, LOW_PASS_HEIGHT = 1.8;
    private static final float LOW_PASS_PATH = 15f;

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
        double hs = track.vel.horizontalDistance();
        // the same test that keeps the body upright: a slow, mostly vertical move on the jump or sneak key
        boolean onSpot = track.profile != null && Math.abs(track.climb) > Math.max(hs, SPOT_CLIMB)
                && speed < Math.max(track.profile.climb(), track.profile.sink()) * 1.15 + 0.02;
        if (onSpot && !reverse) return track.climb > 0 ? "afterimage_hover_rise" : "afterimage_hover_sink";
        String strafe = strafe(pilot, track, hs);
        if (strafe != null && !reverse) return strafe;
        if (track.mode == Mode.HOVER) return HOVER;
        if (reverse) {
            if (track.climb > BACK_CLIMB) return "afterimage_backflight_climb";
            if (track.climb < -BACK_CLIMB) return "afterimage_backflight_sink";
            return "afterimage_backflight";
        }
        if (skimPullupTicks > 0) return "afterimage_skim_pullup";
        if (pulloutTicks > 0) return "afterimage_pullout";
        if (FlightSpace.tight(pilot)) return "afterimage_squeeze";
        boolean skimming = Math.abs(track.path) < SKIM_PATH && WaterWake.skimming(pilot);
        String carve = carve(track, skimming);
        if (carve != null) return carve;
        if (skimming) {
            if (skimEntryTicks > 0) return "afterimage_skim_entry";
            if (speed > FAST_SKIM) return "afterimage_skim_fast";
            double height = WaterWake.height(pilot);
            if (speed > TRAIL_SPEED && height < TRAIL_HEIGHT) return "afterimage_skim_trail";
            return "afterimage_skim";
        }
        if (Aerobatics.boosting(pilot, speed)) return "afterimage_boost";
        if (track.path > DIVE_PATH) return track.path > STEEP_PATH ? "afterimage_dive_steep" : "afterimage_dive";
        if (track.path < CLIMB_PATH) return track.path < -STEEP_PATH ? "afterimage_climb_steep" : "afterimage_climb";
        if (speed > LOW_PASS_SPEED && Math.abs(track.path) < LOW_PASS_PATH && FlightSpace.groundWithin(pilot, LOW_PASS_HEIGHT)) {
            return "afterimage_low_pass";
        }
        if (track.profile != null && track.profile.canSurge() && speed >= SonicPower.SECOND.threshold * track.profile.surge()) {
            return "afterimage_mach";
        }
        if (driveTicks > 0) return "afterimage_drive";
        return drifting ? "afterimage_drift" : "anime_rush";
    }

    /** A slide to one side at low speed (the body still faces where the player looks), or null. */
    private static String strafe(Player pilot, FlightPoses.Track track, double hs) {
        if (hs < STRAFE_SPEED || track.profile == null || hs > track.profile.cruise() * 0.7) return null;
        double yaw = Math.toRadians(pilot.getYRot());
        // the player's right, in world space
        double lateral = track.vel.x * -Math.cos(yaw) + track.vel.z * -Math.sin(yaw);
        if (Math.abs(lateral) < STRAFE_SPEED || Math.abs(lateral) < hs * STRAFE_SHARE) return null;
        return lateral > 0 ? "afterimage_strafe_right" : "afterimage_strafe_left";
    }

    /** The carve for the bank, held through a lower bank once it has started (hard carves only in the air). */
    private String carve(FlightPoses.Track track, boolean skimming) {
        float bank = Math.abs(track.bank);
        String side = track.bank > 0 ? "right" : "left";
        if (skimming) return bank > (clip.contains("carve") ? CARVE_EXIT : CARVE_ENTER) ? "afterimage_skim_carve_" + side : null;
        if (bank > (clip.contains("carve_hard") ? HARD_CARVE_EXIT : HARD_CARVE_ENTER)) return "afterimage_carve_hard_" + side;
        if (bank > (clip.contains("carve") ? CARVE_EXIT : CARVE_ENTER)) return "afterimage_carve_" + side;
        return null;
    }
}
