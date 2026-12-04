package check.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Records every clip a flier's rig controllers are actually playing when a frame is drawn ("main|action|gesture"), so
 * a clip only counts once GeckoLib has started it on screen, not merely when the picker named it.
 */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class AnimationObserver {
    @Inject(method = "playing", at = @At("RETURN"))
    private static void played(long instance, CallbackInfoReturnable<String> result) {
        check.FlightCourse.lastPlaying = result.getReturnValue();
        for (String clip : result.getReturnValue().split("\\|")) {
            if (!clip.isEmpty()) check.FlightCourse.played(clip);
        }
    }
}
