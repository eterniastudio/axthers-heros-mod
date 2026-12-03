package check.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Marks while the flight rig draws a player, so item draws can be told apart from the HUD's and the world's. */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class RigDrawObserver {
    @Inject(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("HEAD"))
    private void begin(AbstractClientPlayer p, float yaw, float pt, PoseStack stack, MultiBufferSource buffers, int light, CallbackInfo info) {
        check.FlightCourse.inRig = true;
        check.FlightCourse.drew("rig");
    }

    @Inject(method = "render(Lnet/minecraft/client/player/AbstractClientPlayer;FFLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;I)V",
            at = @At("RETURN"))
    private void end(AbstractClientPlayer p, float yaw, float pt, PoseStack stack, MultiBufferSource buffers, int light, CallbackInfo info) {
        check.FlightCourse.inRig = false;
    }
}
