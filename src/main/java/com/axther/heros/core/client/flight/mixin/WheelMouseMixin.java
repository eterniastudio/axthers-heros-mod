package com.axther.heros.core.client.flight.mixin;

import com.axther.heros.core.client.power.PowerWheel;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** While the power wheel is open, the mouse steers the wheel's pointer instead of turning the view. */
@Mixin(MouseHandler.class)
abstract class WheelMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void axthersHeros$wheel(double movementTime, CallbackInfo ci) {
        if (!PowerWheel.isOpen()) return;
        PowerWheel.mouse(accumulatedDX, accumulatedDY);
        ci.cancel();
    }
}
