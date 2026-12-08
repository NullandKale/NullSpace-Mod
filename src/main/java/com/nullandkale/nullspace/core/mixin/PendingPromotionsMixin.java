package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.core.PendingPromotions;

import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Tells the level's entity manager which chunks the chunk map holds full: a hidden one of those is waiting for its promotion ({@link PendingPromotions}). */
@Mixin(ServerLevel.class)
public abstract class PendingPromotionsMixin
{
    @Shadow
    @Final
    private PersistentEntitySectionManager<Entity> entityManager;

    @Inject(method = "<init>", at = @At("TAIL"))
    private void nullspace$tellPromotions(CallbackInfo info)
    {
        var level = (ServerLevel) (Object) this;
        ((PendingPromotions) entityManager).nullspace$promoting(chunk ->
        {
            var holder = level.getChunkSource().chunkMap.getUpdatingChunkIfPresent(chunk);
            return holder != null && holder.getFullStatus().isOrAfter(FullChunkStatus.FULL);
        });
    }
}
