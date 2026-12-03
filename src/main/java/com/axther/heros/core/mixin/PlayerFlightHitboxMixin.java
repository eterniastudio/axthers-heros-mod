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

@Mixin(Player.class)
abstract class PlayerFlightHitboxMixin implements FlightHitbox {
    // A little headroom lets a pilot enter a one-block gap without lining up to a fraction of a pixel.
    @Unique private static final EntityDimensions AXTHERS_FLIGHT_SIZE = EntityDimensions.fixed(0.6f, 15f / 16).withEyeHeight(0.76f);
    @Unique private boolean axthersHeros$compactFlight;

    @Shadow protected abstract void updatePlayerPose();

    @Override
    public boolean axthersHeros$compactFlight() {
        return axthersHeros$compactFlight;
    }

    @Override
    public void axthersHeros$setCompactFlight(boolean compact) {
        if (axthersHeros$compactFlight == compact) return;
        axthersHeros$compactFlight = compact;
        Player player = (Player) (Object) this;
        Pose previous = player.getPose();
        // Releasing flight in a tunnel can give way to vanilla crawling before the hitbox expands.
        if (!compact) updatePlayerPose();
        if (previous == player.getPose()) player.refreshDimensions();
    }

    @Inject(method = "getDefaultDimensions", at = @At("HEAD"), cancellable = true)
    private void axthersHeros$flightSize(Pose pose, CallbackInfoReturnable<EntityDimensions> result) {
        if (axthersHeros$compactFlight && (pose == Pose.STANDING || pose == Pose.CROUCHING || pose == Pose.SWIMMING)) {
            result.setReturnValue(AXTHERS_FLIGHT_SIZE);
        }
    }
}
