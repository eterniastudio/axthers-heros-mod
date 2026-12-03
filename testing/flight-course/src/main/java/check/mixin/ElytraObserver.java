package check.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records each time the flight rig draws a worn elytra. */
@Mixin(targets = "com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer$ElytraLayer", remap = false)
abstract class ElytraObserver {
    @Inject(method = "renderForBone", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/model/ElytraModel;renderToBuffer(Lcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;II)V"))
    private void elytra(CallbackInfo info) {
        check.FlightCourse.drew("elytra");
    }
}
