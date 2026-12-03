package check.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.flight.FlightAvatarEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records every sustained clip the avatar renderer actually selects during play. */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class AnimationObserver {
    @Inject(method = "flyingClip", at = @At("RETURN"))
    private static void selected(FlightAvatarEntity avatar, CallbackInfoReturnable<String> result) {
        check.FlightCourse.CLIPS.add(result.getReturnValue());
    }
}
