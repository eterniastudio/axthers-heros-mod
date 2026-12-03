package mp.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Test-only: the host's LAN world accepts the guest's offline development account (no Mojang session exists). */
@Mixin(MinecraftServer.class)
abstract class OfflineLan {
    @Inject(method = "usesAuthentication", at = @At("HEAD"), cancellable = true)
    private void offline(CallbackInfoReturnable<Boolean> result) {
        result.setReturnValue(false);
    }
}
