package com.nullandkale.nullspace.testing.mixin;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.TicketStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A level's ticket storage, for the census of what keeps chunks loaded (ChunkCensus). */
@Mixin(ServerChunkCache.class)
public interface ServerChunkCacheAccessor
{
    @Accessor("ticketStorage")
    TicketStorage nullspace$ticketStorage();
}
