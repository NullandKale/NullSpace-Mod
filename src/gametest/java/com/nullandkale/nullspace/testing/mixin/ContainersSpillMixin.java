package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.TestSpills;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.Containers;
import net.minecraft.world.level.Level;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Names a container spill that test code caused by overwriting the block ({@link TestSpills}). */
@Mixin(Containers.class)
abstract class ContainersSpillMixin
{
    @Inject(method = "dropContents(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/Container;)V", at = @At("HEAD"))
    private static void nullspace$spill(Level level, BlockPos pos, Container container, CallbackInfo ci)
    {
        if (!level.isClientSide())
            TestSpills.dropping(pos, container);
    }
}
