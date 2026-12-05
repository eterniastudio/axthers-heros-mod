package com.axther.heros.core.client.flight.mixin;

import com.axther.heros.core.client.power.PowerWheel;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * While the power wheel is open, the mouse steers the wheel's pointer instead of turning the view. The motion is used
 * up here, so none of it is left over to jerk the camera when the wheel closes.
 */
@Mixin(MouseHandler.class)
abstract class WheelMouseMixin {
    @Shadow private double accumulatedDX;
    @Shadow private double accumulatedDY;
    @Shadow private double lastHandleMovementTime;

    @Inject(method = "turnPlayer", at = @At("HEAD"), cancellable = true)
    private void axthersHeros$wheel(double movementTime, CallbackInfo ci) {
        if (!PowerWheel.isOpen()) return;
        PowerWheel.mouse(accumulatedDX, accumulatedDY);
        accumulatedDX = 0;
        accumulatedDY = 0;
        lastHandleMovementTime = com.mojang.blaze3d.Blaze3D.getTime();
        ci.cancel();
    }
}
