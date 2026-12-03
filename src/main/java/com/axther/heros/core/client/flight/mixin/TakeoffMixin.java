package com.axther.heros.core.client.flight.mixin;

import com.axther.heros.core.client.flight.FlightController;
import com.axther.heros.core.flight.FlightPhysics;
import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(LocalPlayer.class)
abstract class TakeoffMixin {
    /** Keep vanilla auto-landing from interrupting the takeoff or a gentle floor skim. */
    @ModifyExpressionValue(method = "aiStep",
            slice = @Slice(from = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/AbstractClientPlayer;aiStep()V")),
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;onGround()Z"))
    private boolean axthersHeros$canLand(boolean grounded) {
        int takeoff = FlightController.BODY.takeoff;
        boolean gathering = FlightController.engaged() && takeoff >= 0 && takeoff <= FlightPhysics.TAKEOFF_WINDUP;
        return grounded && !gathering && !FlightController.skimmingFloor((LocalPlayer) (Object) this);
    }
}
