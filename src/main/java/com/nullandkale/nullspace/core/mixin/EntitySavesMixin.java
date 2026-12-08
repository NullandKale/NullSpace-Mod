package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.core.PendingPromotions;

import java.util.function.Consumer;
import java.util.function.LongPredicate;

import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A hidden chunk that is loaded and waiting for its promotion has its entities saved and kept, not unloaded ({@link PendingPromotions}). Only a chunk that
 * has left the chunk map, or fallen below full, is unloaded as before; a demotion marks the chunk for unloading again, so nothing is kept for ever.
 */
@Mixin(PersistentEntitySectionManager.class)
public abstract class EntitySavesMixin<T extends EntityAccess> implements PendingPromotions
{
    @Unique
    private LongPredicate nullspace$promoting;

    @Shadow
    private boolean storeChunkSections(long chunkPos, Consumer<T> savedEntityVisitor)
    {
        throw new AssertionError();
    }

    @Override
    public void nullspace$promoting(LongPredicate promoting)
    {
        nullspace$promoting = promoting;
    }

    @Inject(method = "processChunkUnload", at = @At("HEAD"), cancellable = true)
    private void nullspace$keepPromoting(long chunkKey, CallbackInfoReturnable<Boolean> info)
    {
        if (nullspace$promoting != null && nullspace$promoting.test(chunkKey))
            info.setReturnValue(storeChunkSections(chunkKey, entity ->
            {}));
    }
}
