package check.mixin;

import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records every sound the game asks to play (the run is muted, so this is what would be heard, not a recording). */
@Mixin(SoundManager.class)
abstract class SoundObserver {
    @Inject(method = "play(Lnet/minecraft/client/resources/sounds/SoundInstance;)V", at = @At("HEAD"))
    private void play(SoundInstance sound, CallbackInfo info) {
        check.FlightCourse.sound(sound);
    }
}
