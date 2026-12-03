package check.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import software.bernie.geckolib.cache.object.GeoBone;
import software.bernie.geckolib.model.GeoModel;

/** After the rig picks which parts show for the player drawn (slim or wide arms, the cape), records what it chose. */
@Mixin(targets = "com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer$Model", remap = false)
abstract class RigPartsObserver {
    @Inject(method = "showParts", at = @At("RETURN"))
    private void shown(CallbackInfo info) {
        GeoModel<?> model = (GeoModel<?>) (Object) this;
        if (visible(model, "right_arm_s") && visible(model, "left_forearm_s") && !visible(model, "right_arm_w")) check.FlightCourse.drew("arms:slim");
        if (visible(model, "right_arm_w") && visible(model, "left_forearm_w") && !visible(model, "right_arm_s")) check.FlightCourse.drew("arms:wide");
        if (visible(model, "cape")) check.FlightCourse.drew("cape");
    }

    private static boolean visible(GeoModel<?> model, String name) {
        return model.getBone(name).map(b -> !b.isHidden()).orElse(false);
    }
}
