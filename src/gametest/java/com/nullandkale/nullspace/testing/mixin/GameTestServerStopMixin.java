package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.QueuedServerTests;

import net.minecraft.server.MinecraftServer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Lets a test server whose world is thrown away skip the stop sequence: unloading and writing every chunk the tests loaded took a worker ten minutes and
 * more after its last test, and two workers ran out the run's time doing it. Only with {@code nullspace.test.discardWorld} (the parallel runner); the
 * restart scripts read their world back and keep the full stop.
 */
@Mixin(MinecraftServer.class)
abstract class GameTestServerStopMixin
{
    @Inject(method = "stopServer", at = @At("HEAD"), cancellable = true)
    private void nullspace$discardTestWorld(CallbackInfo info)
    {
        if (QueuedServerTests.discardWorldOnStop((MinecraftServer) (Object) this))
            info.cancel();
    }
}
