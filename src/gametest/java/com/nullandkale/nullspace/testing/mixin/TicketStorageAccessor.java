package com.nullandkale.nullspace.testing.mixin;

import java.util.List;

import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.TicketStorage;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A level's chunk tickets by chunk, for the census of what keeps chunks loaded (ChunkCensus). */
@Mixin(TicketStorage.class)
public interface TicketStorageAccessor
{
    @Accessor("tickets")
    Long2ObjectOpenHashMap<List<Ticket>> nullspace$tickets();
}
