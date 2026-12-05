package com.axther.heros.core.mixin;

import com.axther.heros.core.power.PowerTerrain;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets Rewind restore what fire started by a power burns. While a fire block on a logged spot ticks, every block it
 * burns away, catches alight, spreads into or burns out of is logged first ({@link PowerTerrain#fireChanges}), so the
 * log follows the fire as far as it spreads.
 */
@Mixin(FireBlock.class)
abstract class PowerFireMixin {
    private static final String TICK = "tick(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/server/level/ServerLevel;"
            + "Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V";

    @Inject(method = TICK, at = @At("HEAD"), cancellable = true)
    private void axthersHeros$fireTick(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        // a power's fire stands still while a Rewind in reach puts back what it took (and then puts it out)
        if (PowerTerrain.fireTick(level, pos)) {
            // still ticking later, should Rewind be refused this spot (a claim) and leave the fire burning
            level.scheduleTick(pos, state.getBlock(), 20);
            ci.cancel();
        }
    }

    @Inject(method = TICK, at = @At("RETURN"))
    private void axthersHeros$fireTickDone(BlockState state, ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci) {
        PowerTerrain.fireTickDone();
    }

    // spreading into the air beside it, and its own age
    @WrapOperation(method = TICK, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean axthersHeros$spread(ServerLevel level, BlockPos pos, BlockState to, int flags, Operation<Boolean> original) {
        PowerTerrain.fireChanges(level, pos, to);
        return original.call(level, pos, to, flags);
    }

    // burning out, or put out by rain
    @WrapOperation(method = TICK, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean axthersHeros$burnOut(ServerLevel level, BlockPos pos, boolean moving, Operation<Boolean> original) {
        PowerTerrain.fireChanges(level, pos, level.getFluidState(pos).createLegacyBlock());
        return original.call(level, pos, moving);
    }

    // a neighbour catching alight
    @WrapOperation(method = "checkBurnOut", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean axthersHeros$catch(Level level, BlockPos pos, BlockState to, int flags, Operation<Boolean> original) {
        PowerTerrain.fireChanges(level, pos, to);
        return original.call(level, pos, to, flags);
    }

    // a neighbour burnt away
    @WrapOperation(method = "checkBurnOut", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean axthersHeros$burnAway(Level level, BlockPos pos, boolean moving, Operation<Boolean> original) {
        PowerTerrain.fireChanges(level, pos, level.getFluidState(pos).createLegacyBlock());
        return original.call(level, pos, moving);
    }
}
