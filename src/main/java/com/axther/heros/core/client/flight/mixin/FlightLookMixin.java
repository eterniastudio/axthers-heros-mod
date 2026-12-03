package com.axther.heros.core.client.flight.mixin;

import com.axther.heros.core.client.flight.Aerobatics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Hero flight takes over mouse look so the aim can pitch through the poles and follow a rolled view. */
@Mixin(Entity.class)
abstract class FlightLookMixin {
    @Inject(method = "turn", at = @At("HEAD"), cancellable = true)
    private void axthersHeros$turn(double yaw, double pitch, CallbackInfo ci) {
        if ((Object) this instanceof LocalPlayer pilot && Aerobatics.mouseTurn(pilot, yaw, pitch)) ci.cancel();
    }
}
