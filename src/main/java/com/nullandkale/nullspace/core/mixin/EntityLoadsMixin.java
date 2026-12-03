package com.nullandkale.nullspace.core.mixin;

import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;

import java.util.Queue;

import net.minecraft.world.level.entity.ChunkEntities;
import net.minecraft.world.level.entity.EntityAccess;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The event that a level has taken up entities whose chunks finished loading on the loader threads: the area loads waiting for them look once whether they
 * are complete (docs/design/operations.md), instead of every load looking every tick.
 */
@Mixin(PersistentEntitySectionManager.class)
public abstract class EntityLoadsMixin<T extends EntityAccess>
{
    @Shadow
    @Final
    private Queue<ChunkEntities<T>> loadingInbox;

    @Unique
    private boolean nullspace$takingUp;

    @Inject(method = "processPendingLoads", at = @At("HEAD"))
    private void nullspace$noteLoads(CallbackInfo info)
    {
        nullspace$takingUp = !loadingInbox.isEmpty();
    }

    @Inject(method = "processPendingLoads", at = @At("TAIL"))
    private void nullspace$tellLoads(CallbackInfo info)
    {
        if (nullspace$takingUp)
            HullEntities.entitiesTakenUp(this);
        nullspace$takingUp = false;
    }
}
