package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.QueuedClientTests;

import java.util.List;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Hands Fabric's client test runner one entrypoint, the queue ({@link QueuedClientTests}), in place of its fixed list. */
@Mixin(value = FabricClientGameTestRunner.class, remap = false)
abstract class ClientGameTestQueueMixin
{
    @Inject(method = "getTestToRun", at = @At("RETURN"), cancellable = true)
    private static void nullspace$queue(CallbackInfoReturnable<List<EntrypointContainer<FabricClientGameTest>>> info)
    {
        info.setReturnValue(QueuedClientTests.replace(info.getReturnValue()));
    }
}
