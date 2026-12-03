package com.axther.heros.core.client.flight.mixin;

import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

/** Whether the regular renderer would show this entity's name (distance, teams, invisibility, the hidden HUD). */
@Mixin(LivingEntityRenderer.class)
public interface LivingRendererAccess {
    @Invoker("shouldShowName")
    boolean axh$shouldShowName(LivingEntity entity);
}
