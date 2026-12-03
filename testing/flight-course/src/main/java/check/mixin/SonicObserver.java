package check.mixin;
import com.axther.heros.core.client.flight.FlightFx;
import com.axther.heros.core.flight.FlightPayloads;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
@Mixin(value=FlightFx.class,remap=false)
abstract class SonicObserver {
    @Inject(method="onSonicBoom",at=@At("TAIL"))
    private static void crossed(FlightPayloads.SonicBoom msg,CallbackInfo ci){check.FlightCourse.observe(msg);}
}
