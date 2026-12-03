package com.nullandkale.nullspace.testing.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec3;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Where the server has teleported a player and waits for the client to say it is there (ClientWaits.arrived); null once the client has acknowledged it. */
@Mixin(ServerGamePacketListenerImpl.class)
public interface TeleportAwaitAccessor
{
    @Accessor("awaitingPositionFromClient")
    Vec3 nullspace$awaitingPosition();
}
