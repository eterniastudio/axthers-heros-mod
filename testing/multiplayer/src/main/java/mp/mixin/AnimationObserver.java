package mp.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.flight.FlightAvatarEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records the clips each avatar's controllers play on drawn frames, by the player the avatar stands in for. */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class AnimationObserver {
    @Inject(method = "playing", at = @At("RETURN"))
    private static void played(FlightAvatarEntity avatar, long instance, CallbackInfoReturnable<String> result) {
        for (String clip : result.getReturnValue().split("[|]")) {
            if (!clip.isEmpty()) mp.MultiplayerCheck.played(avatar.playerId, clip);
        }
    }
}
