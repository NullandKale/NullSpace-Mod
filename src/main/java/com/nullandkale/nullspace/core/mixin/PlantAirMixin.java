package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.systems.PlantAir;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A plant's random tick (growing, spreading, ripening) does nothing where there is no air ({@link PlantAir}). */
@Mixin(BlockBehaviour.BlockStateBase.class)
public abstract class PlantAirMixin
{
    @Inject(method = "randomTick", at = @At("HEAD"), cancellable = true)
    private void nullspace$needsAir(ServerLevel level, BlockPos pos, RandomSource random, CallbackInfo ci)
    {
        if (PlantAir.starved(level, pos, (BlockState) (Object) this))
            ci.cancel();
    }
}
