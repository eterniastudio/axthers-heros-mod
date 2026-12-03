package mp.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer;
import com.axther.heros.core.client.flight.avatar.HeroRig;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import software.bernie.geckolib.util.Color;

/** Records whether the rig drew the watched guest solid or faint (an invisible player seen by a spectator is faint). */
@Mixin(value = FlightAvatarRenderer.class, remap = false)
abstract class RigColorObserver {
    @Inject(method = "getRenderColor", at = @At("RETURN"))
    private void color(HeroRig rig, float pt, int light, CallbackInfoReturnable<Color> result) {
        var e = ((FlightAvatarRenderer) (Object) this).getCurrentEntity();
        if (e != null && mp.MultiplayerCheck.watched(e.getId())) {
            mp.MultiplayerCheck.drew(result.getReturnValue().getAlpha() < 128 ? "body:faint" : "body:solid");
        }
    }
}
