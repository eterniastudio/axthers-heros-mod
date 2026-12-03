package check.mixin;

import com.axther.heros.core.client.flight.avatar.FlightAvatars;
import com.axther.heros.core.flight.FlightPayloads;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records every one-shot beat clip (takeoff, landings, water entry and exit) the avatar triggers during play. */
@Mixin(value = FlightAvatars.class, remap = false)
abstract class BeatObserver {
    @Inject(method = "beatClip", at = @At("RETURN"))
    private static void beat(FlightPayloads.EventKind ev, Player p, boolean hero, CallbackInfoReturnable<String> result) {
        check.FlightCourse.CLIPS.add(result.getReturnValue());
    }
}
