package com.nullandkale.nullspace.testing.mixin;

import net.minecraft.server.level.Ticket;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A ticket's ticks left before it times out, for the census of what keeps chunks loaded (ChunkCensus): a renewed one stays near its timeout. */
@Mixin(Ticket.class)
public interface TicketAccessor
{
    @Accessor("ticksLeft")
    long nullspace$ticksLeft();
}
