package com.nullandkale.nullspace.core.mixin;

import net.minecraft.network.protocol.PacketUtils;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A close only closes the screen it was sent for. Vanilla closes whatever container the player has open when a close arrives, whichever one it names; a
 * screen the server opens just after the player closed the last one (a machine's Back, a terminal returning to its machine) was then shut by that close
 * arriving late, and the player was left looking at a screen the server no longer served. A close naming an older container is now ignored.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ContainerCloseMixin
{
    @Shadow
    public ServerPlayer player;

    @Inject(method = "handleContainerClose", at = @At("HEAD"), cancellable = true)
    private void nullspace$onlyItsOwnScreen(ServerboundContainerClosePacket packet, CallbackInfo info)
    {
        PacketUtils.ensureRunningOnSameThread(packet, (ServerGamePacketListenerImpl) (Object) this, player.level());
        if (packet.getContainerId() != player.containerMenu.containerId)
            info.cancel();
    }
}
