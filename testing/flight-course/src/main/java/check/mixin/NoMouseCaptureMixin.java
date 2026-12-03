package check.mixin;

import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Automated test clients never touch the real mouse (applied only in self-test / playthrough mode, see
 * {@link com.arcanamod.arcana.selftest.SelfTestMixinPlugin}). The game still believes the mouse is grabbed, so
 * gameplay code that checks it behaves as in normal play, but the OS cursor is never warped, hidden or locked into
 * relative mode, and grabbing does not require the window to have focus. The tester keeps full use of their mouse.
 */
@Mixin(MouseHandler.class)
abstract class NoMouseCaptureMixin {
    @Redirect(method = "grabMouse", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;isWindowActive()Z"))
    private boolean arcana$grabWithoutFocus(Minecraft minecraft) {
        return true;
    }

    @Redirect(method = "grabMouse", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/InputConstants;grabOrReleaseMouse(JIDD)V"))
    private void arcana$noOsGrab(long window, int mode, double x, double y) {
        // intentionally empty: no cursor warp, no relative mouse mode
    }

    @Redirect(method = "releaseMouse", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/InputConstants;grabOrReleaseMouse(JIDD)V"))
    private void arcana$noOsRelease(long window, int mode, double x, double y) {
        // intentionally empty: the cursor was never captured
    }
}
