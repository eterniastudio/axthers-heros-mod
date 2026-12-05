package com.axther.heros.core.client.power;

import com.axther.heros.core.client.flight.FlightPoses;
import com.axther.heros.core.power.Power;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/**
 * The caster's hand for each power. On the flight rig a power plays its own one-shot upper-body gesture over the pose
 * (left-handed fliers get the mirrored twin), so steering, the camera and the legs are untouched; on foot the vanilla
 * model swings its arm as before. No second body is ever drawn.
 */
final class Gestures {
    private Gestures() {}

    /** The gesture clip a power uses, or the plain cast. */
    static String clip(Power p) {
        return switch (p) {
            case TELEKINESIS -> "cast_grip";
            case EMBER -> "cast_flick";
            case FROST -> "cast_sweep";
            case CRIMSON_RIFT -> "cast_cut";
            case HORIZON_CLEAVE -> "cast_level";
            case ZENITH -> "cast_raise";
            case SINGULARITY -> "cast_draw";
            case REWIND -> "cast_turn";
            default -> "cast";
        };
    }

    static void cast(Player p, Power power, Vec3 target) {
        if (FlightPoses.INSTANCE.pose(p.getId(), 1f).active()) {
            String clip = clip(power);
            if (!clip.equals("cast") && p.getMainArm() == HumanoidArm.LEFT) clip += "_mirror";
            FlightPoses.gesture(p.getId(), clip);
        } else {
            p.swing(InteractionHand.MAIN_HAND);
        }
    }
}
