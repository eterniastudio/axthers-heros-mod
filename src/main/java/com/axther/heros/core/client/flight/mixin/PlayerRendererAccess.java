package com.axther.heros.core.client.flight.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The player's own name tag (with the below-name score), drawn over a flier on the flight rig. */
@Mixin(PlayerRenderer.class)
public interface PlayerRendererAccess {
    @Invoker("renderNameTag")
    void axh$renderNameTag(AbstractClientPlayer player, Component name, PoseStack stack, MultiBufferSource buffers, int light, float partialTick);
}
