package com.axther.heros.core.client.flight;

import com.axther.heros.api.client.FlightView.Mode;
import com.axther.heros.core.flight.SonicPower;
import net.minecraft.world.entity.player.Player;

/** Selects the sustained body pose from the same flight path local pilots and observers see. */
final class AfterimageMotion {
    private double previousSpeed;
    private int driveTicks, pulloutTicks, diveTicks, candidateTicks;
    private String candidate = "anime_hover";
    String clip = candidate;

    void tick(Player pilot, FlightPoses.Track track, double speed, boolean reverse) {
        if (speed - previousSpeed > 0.028) driveTicks = 9;
        else if (driveTicks > 0) driveTicks--;

        if (track.path > 25 && track.climb < -0.16f) diveTicks = 14;
        else if (diveTicks > 0) {
            diveTicks--;
            if (track.climb > 0.08f) {
                pulloutTicks = 13;
                diveTicks = 0;
            }
        }
        boolean drifting = pilot.isLocalPlayer() ? FlightController.lastInput().forward() == 0
                : speed < previousSpeed - 0.001;
        String next = select(pilot, track, speed, reverse, drifting);
        previousSpeed = speed;
        if (pulloutTicks > 0) pulloutTicks--;
        if (!next.equals(candidate)) {
            candidate = next;
            candidateTicks = 0;
        }
        // Give a new silhouette three ticks of intent before crossfading. Brief corrections stay in the same pose.
        if (candidateTicks < 3 && ++candidateTicks == 3) clip = next;
    }

    private String select(Player pilot, FlightPoses.Track track, double speed, boolean reverse, boolean drifting) {
        if (track.mode == Mode.HOVER) return "anime_hover";
        if (reverse) return "afterimage_backflight";
        if (pulloutTicks > 0) return "afterimage_pullout";
        if (Math.abs(track.bank) > (clip.startsWith("afterimage_carve") ? 13 : 22))
            return track.bank > 0 ? "afterimage_carve_right" : "afterimage_carve_left";
        if (Math.abs(track.path) < 18 && WaterWake.skimming(pilot)) return "afterimage_skim";
        if (track.path > 25) return "afterimage_dive";
        if (track.path < -23) return "afterimage_climb";
        if (track.profile.canSurge() && speed >= SonicPower.SECOND.threshold * track.profile.surge()) return "afterimage_mach";
        if (driveTicks > 0) return "afterimage_drive";
        return drifting ? "afterimage_drift" : "anime_rush";
    }
}
