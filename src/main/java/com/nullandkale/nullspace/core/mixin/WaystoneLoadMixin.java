package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.travel.TransferredBlockEntity;
import com.nullandkale.nullspace.gameplay.travel.TravelService;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Structure placement creates the entity before loading its saved waystone UUID. */
@Pseudo
@Mixin(targets = "net.blay09.mods.waystones.block.entity.WaystoneBlockEntityBase", remap = false)
public abstract class WaystoneLoadMixin implements TransferredBlockEntity
{
    @Unique
    private boolean nullspace$restoring;

    @Shadow(remap = false)
    public abstract void onLoad();

    @Unique
    private BlockPos nullspace$basePosition(BlockPos position)
    {
        var state = ((BlockEntity) (Object) this).getBlockState();
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER ? position.below() : position;
    }

    // Both halves share one identity. Loading the upper entity must not move its
    // database entry one block above the actual waystone and its bound references.
    @ModifyArg(method = "loadBackingWaystone", at = @At(value = "INVOKE", target = "Lnet/blay09/mods/waystones/api/MutableWaystone;setPos(Lnet/minecraft/core/BlockPos;)V"), index = 0, remap = false)
    private BlockPos nullspace$backingPosition(BlockPos position)
    {
        return nullspace$basePosition(position);
    }

    @ModifyArg(method = "onLoad", at = @At(value = "INVOKE", target = "Lnet/blay09/mods/waystones/core/WaystoneImpl;setPos(Lnet/minecraft/core/BlockPos;)V"), index = 0, remap = false)
    private BlockPos nullspace$loadedPosition(BlockPos position)
    {
        return nullspace$basePosition(position);
    }

    @Inject(method = "onLoad", at = @At("HEAD"), cancellable = true, remap = false)
    private void nullspace$deferRegistration(CallbackInfo callback)
    {
        if (TravelService.worldMutation() && !nullspace$restoring)
            callback.cancel();
    }

    @Override
    public void nullspace$afterTransferLoad()
    {
        nullspace$restoring = true;
        try
        {
            onLoad();
        }
        finally
        {
            nullspace$restoring = false;
        }
    }
}
