package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.LatePromotion;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;

import net.minecraft.server.level.ChunkHolder;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** Holds a chunk's promotion, once the main thread would run it, for the start of the next tick ({@link LatePromotion}). */
@Mixin(ChunkHolder.class)
abstract class ChunkHolderLatePromotionMixin
{
    @Redirect(method = "scheduleFullChunkPromotion", at = @At(value = "INVOKE", target = "Ljava/util/concurrent/CompletableFuture;thenRunAsync(Ljava/lang/Runnable;Ljava/util/concurrent/Executor;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<Void> nullspace$promoteNextTick(CompletableFuture<Void> confirmation, Runnable promotion, Executor mainThread)
    {
        return confirmation.thenRunAsync(() ->
        {
            if (LatePromotion.holding())
                LatePromotion.hold(promotion);
            else
                promotion.run();
        }, mainThread);
    }
}
