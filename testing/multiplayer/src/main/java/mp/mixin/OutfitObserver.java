package mp.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ArmorItem;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Records each armor piece the flight rig draws on the watched guest, by slot. */
@Mixin(targets = "com.axther.heros.core.client.flight.avatar.FlightAvatarRenderer$RigArmorLayer", remap = false)
abstract class OutfitObserver {
    @Inject(method = "vanillaPiece", at = @At("HEAD"))
    private static void piece(PoseStack stack, AbstractClientPlayer p, ArmorItem item, ItemStack armor, EquipmentSlot slot,
                              ModelPart part, MultiBufferSource buffers, int light, int overlay, CallbackInfo info) {
        if (mp.MultiplayerCheck.watched(p.getId())) mp.MultiplayerCheck.drew("armor:" + slot.getName());
    }
}
