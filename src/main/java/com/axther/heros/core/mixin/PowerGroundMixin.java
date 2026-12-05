package com.axther.heros.core.mixin;

import com.axther.heros.core.power.PowerTerrain;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.SpreadingSnowyDirtBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Lets Rewind put back what grass did next to power damage. While a crater stands open, grass creeps onto the dirt it
 * exposed, and grass under a fallen chunk dies to dirt; neither is the power's own change, so neither was logged and
 * Rewind left the ground a different colour from before. Every such change on or beside a logged spot is now logged
 * first ({@link PowerTerrain#groundChanges}), so Rewind restores the exact ground.
 */
@Mixin(SpreadingSnowyDirtBlock.class)
abstract class PowerGroundMixin {
    @WrapOperation(method = "randomTick", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    private boolean axthersHeros$spreadOrDie(ServerLevel level, BlockPos pos, BlockState to, Operation<Boolean> original) {
        // false: a restored block is flying home beside it, and the ground holds still until it lands
        if (!PowerTerrain.groundChanges(level, pos, to)) return false;
        return original.call(level, pos, to);
    }
}
