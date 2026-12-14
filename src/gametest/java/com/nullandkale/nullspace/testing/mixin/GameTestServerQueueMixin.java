package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.QueuedServerTests;

import java.util.List;

import net.minecraft.gametest.framework.GameTestBatch;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.gametest.framework.MultipleTestTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;

import com.google.common.base.Stopwatch;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Replaces the GameTest server's fixed batches with the shared queue ({@link QueuedServerTests}). */
@Mixin(GameTestServer.class)
abstract class GameTestServerQueueMixin
{
    @Shadow
    private MultipleTestTracker testTracker;

    @Shadow
    @Final
    private Stopwatch stopwatch;

    @Inject(method = "evaluateTestsToRun", at = @At("HEAD"), cancellable = true)
    private void nullspace$selectExplicitDrivers(MinecraftServer server, CallbackInfoReturnable<List<GameTestBatch>> info)
    {
        // These batches are replaced by our queue. Vanilla removes manualOnly
        // tests even from an explicit selection and exits before startTests.
        // Let the queue validate and apply that selection, including drivers.
        String selection = System.getProperty("fabric-api.gametest.filter", "");
        if (!selection.isBlank())
            info.setReturnValue(List.of());
    }

    @Inject(method = "startTests", at = @At("HEAD"), cancellable = true)
    private void nullspace$startQueue(ServerLevel level, CallbackInfo info)
    {
        testTracker = QueuedServerTests.start((GameTestServer) (Object) this, level);
        // What the replaced method also did: the server stops this clock when the tests are done.
        stopwatch.reset();
        stopwatch.start();
        info.cancel();
    }

    @Redirect(method = "tickServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/gametest/framework/MultipleTestTracker;isDone()Z"))
    private boolean nullspace$queueDone(MultipleTestTracker tracker)
    {
        return QueuedServerTests.done(tracker);
    }
}
