package check.mixin;

import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Lets the course fly as a slim-armed player wearing a cape: an offline test player has neither, so the course swaps
 * in the default slim skin (Alex) and a cape texture of its own while the flag is set.
 */
@Mixin(AbstractClientPlayer.class)
abstract class SkinOverride {
    private static final ResourceLocation ALEX = ResourceLocation.withDefaultNamespace("textures/entity/player/slim/alex.png");
    private static final ResourceLocation CAPE = ResourceLocation.fromNamespaceAndPath("flight_check", "textures/test_cape.png");

    @Inject(method = "getSkin", at = @At("RETURN"), cancellable = true)
    private void skin(CallbackInfoReturnable<PlayerSkin> result) {
        if (!check.FlightCourse.slimCaped) return;
        PlayerSkin skin = result.getReturnValue();
        result.setReturnValue(new PlayerSkin(ALEX, null, CAPE, null, PlayerSkin.Model.SLIM, skin.secure()));
    }
}
