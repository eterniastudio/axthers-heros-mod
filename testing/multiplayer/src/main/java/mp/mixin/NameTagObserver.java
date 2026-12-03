package mp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records when the watched guest's name tag is drawn. */
@Mixin(PlayerRenderer.class)
abstract class NameTagObserver {
    @Inject(method = "renderNameTag(Lnet/minecraft/client/player/AbstractClientPlayer;Lnet/minecraft/network/chat/Component;Lcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;IF)V",
            at = @At("HEAD"))
    private void tag(AbstractClientPlayer p, Component name, PoseStack stack, MultiBufferSource buffers, int light, float pt, CallbackInfo info) {
        if (mp.MultiplayerCheck.watched(p.getId())) mp.MultiplayerCheck.drew("nametag");
    }
}
