package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.LatePromotion;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.world.level.ChunkPos;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Drops a held promotion ({@link LatePromotion}) that the chunk no longer warrants: unloaded, or demoted after it was scheduled. A demotion is applied at
 * once and is never held, so a promotion run after it would otherwise raise the chunk again.
 */
@Mixin(ChunkMap.class)
abstract class ChunkMapLatePromotionMixin
{
    @Shadow
    public abstract ChunkHolder getUpdatingChunkIfPresent(long key);

    @Inject(method = "onFullChunkStatusChange", at = @At("HEAD"), cancellable = true)
    private void nullspace$dropStalePromotion(ChunkPos pos, FullChunkStatus status, CallbackInfo info)
    {
        if (!LatePromotion.running())
            return;
        var holder = getUpdatingChunkIfPresent(pos.pack());
        if (holder == null || !holder.getFullStatus().isOrAfter(status))
            info.cancel();
    }
}
