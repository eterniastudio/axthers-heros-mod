package com.axther.heros.core.mixin;

import com.axther.heros.core.flight.FlightHitbox;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Gives a player in powered flight the compact hitbox {@link FlightHitbox} asks for. */
@Mixin(Player.class)
abstract class PlayerFlightHitboxMixin implements FlightHitbox {
    // A little under one block tall, so a flier can enter a one-block gap without lining up to the pixel.
    @Unique
    private static final EntityDimensions axthersHeros$FLIGHT_SIZE = EntityDimensions.fixed(0.6f, 15f / 16).withEyeHeight(0.76f);
    @Unique
    private boolean axthersHeros$compactFlight;

    @Shadow
    protected abstract void updatePlayerPose();

    @Override
    public boolean axthersHeros$compactFlight() {
        return axthersHeros$compactFlight;
    }

    @Override
    public void axthersHeros$setCompactFlight(boolean compact) {
        if (axthersHeros$compactFlight == compact) return;
        axthersHeros$compactFlight = compact;
        Player player = (Player) (Object) this;
        Pose before = player.getPose();
        // Leaving flight inside a tunnel must fall back to vanilla crawling before the hitbox grows.
        if (!compact) updatePlayerPose();
        // A pose change already refreshed the dimensions.
        if (before == player.getPose()) player.refreshDimensions();
    }

    @Inject(method = "getDefaultDimensions", at = @At("HEAD"), cancellable = true)
    private void axthersHeros$flightSize(Pose pose, CallbackInfoReturnable<EntityDimensions> result) {
        if (axthersHeros$compactFlight && (pose == Pose.STANDING || pose == Pose.CROUCHING || pose == Pose.SWIMMING)) {
            result.setReturnValue(axthersHeros$FLIGHT_SIZE);
        }
    }
}
