package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.systems.PlantAir;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Bone meal grows nothing where there is no air ({@link PlantAir}): the plant stays as it is and the bone meal is kept. */
@Mixin(BoneMealItem.class)
public abstract class BoneMealAirMixin
{
    @Inject(method = "growCrop", at = @At("HEAD"), cancellable = true)
    private static void nullspace$cropNeedsAir(ItemStack stack, Level level, BlockPos pos, CallbackInfoReturnable<Boolean> cir)
    {
        if (level instanceof ServerLevel server && PlantAir.starved(server, pos, level.getBlockState(pos)))
            cir.setReturnValue(false);
    }

    @Inject(method = "growWaterPlant", at = @At("HEAD"), cancellable = true)
    private static void nullspace$waterPlantNeedsAir(ItemStack stack, Level level, BlockPos pos, Direction side, CallbackInfoReturnable<Boolean> cir)
    {
        if (level instanceof ServerLevel server && !PlantAir.canGrow(server, pos))
            cir.setReturnValue(false);
    }
}
