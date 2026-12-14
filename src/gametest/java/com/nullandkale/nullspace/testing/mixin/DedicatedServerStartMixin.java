package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.TestWaits;

import net.fabricmc.fabric.impl.client.gametest.util.DedicatedServerImplUtil;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.ModifyConstant;

/**
 * Fabric gives a test's dedicated server ten seconds to come up and then fails the test, though the server is still on its way: in the release check of
 * November 29 the local multiplayer pilot's server missed it with the machine paging under eight other test JVMs. Fabric waits for the server's own ready
 * event; this only moves its limit to the one limit of the test waits ({@link com.nullandkale.nullspace.testing.TestWaits#LIMIT_MINUTES}).
 */
@Mixin(value = DedicatedServerImplUtil.class, remap = false)
abstract class DedicatedServerStartMixin
{
    @ModifyConstant(method = "start", constant = @Constant(longValue = 10L))
    private static long nullspace$serverStartSeconds(long seconds)
    {
        return TestWaits.LIMIT_MINUTES * 60L;
    }
}
