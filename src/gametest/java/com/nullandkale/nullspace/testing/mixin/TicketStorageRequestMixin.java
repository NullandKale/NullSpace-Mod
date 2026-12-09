package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.ChunkRequests;

import net.minecraft.server.level.Ticket;
import net.minecraft.world.level.TicketStorage;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Every ticket added, for {@link ChunkRequests}: each way of loading a chunk ends here. */
@Mixin(TicketStorage.class)
abstract class TicketStorageRequestMixin
{
    @Inject(method = "addTicket(JLnet/minecraft/server/level/Ticket;)Z", at = @At("HEAD"))
    private void nullspace$ticket(long key, Ticket ticket, CallbackInfoReturnable<Boolean> cir)
    {
        ChunkRequests.ticket(key, ticket.getTicketLevel());
    }
}
