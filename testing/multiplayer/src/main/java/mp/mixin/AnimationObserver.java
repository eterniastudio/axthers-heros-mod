package mp.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records the clips each flier's rig plays on drawn frames, by player (the rig's instance id is the player's entity id). */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class AnimationObserver {
    @Inject(method = "playing", at = @At("RETURN"))
    private static void played(long instance, CallbackInfoReturnable<String> result) {
        for (String clip : result.getReturnValue().split("[|]")) {
            if (!clip.isEmpty()) mp.MultiplayerCheck.played((int) instance, clip);
        }
    }
}
