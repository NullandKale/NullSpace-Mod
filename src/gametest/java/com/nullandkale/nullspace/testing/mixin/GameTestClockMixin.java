package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.TestWaits;

import net.minecraft.gametest.framework.GameTestInfo;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A test's tick clock stands still while it waits for work done off the server's ticks: an area's entities loading on the loader threads, the light engine
 * working out light (see {@link TestWaits#holdsClock}). A test server spins through its ticks as fast as it can while those threads may be starved on a busy
 * machine, so a tick limit counted through such a wait measured the machine, not the test.
 */
@Mixin(GameTestInfo.class)
public abstract class GameTestClockMixin
{
    @Inject(method = "tickInternal", at = @At("HEAD"), cancellable = true)
    private void nullspace$holdForWork(CallbackInfo info)
    {
        if (TestWaits.holdsClock((GameTestInfo) (Object) this))
            info.cancel();
    }
}
