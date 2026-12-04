package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.TestWaits;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Native mock players belong to their test, even when an assertion interrupts its explicit cleanup. */
@Mixin(GameTestHelper.class)
public abstract class GameTestPlayerCleanupMixin
{
    @Inject(method = "makeMockServerPlayerInLevel", at = @At("RETURN"))
    private void nullspace$rememberMockPlayer(CallbackInfoReturnable<ServerPlayer> result)
    {
        TestWaits.mockPlayer((GameTestHelper) (Object) this, result.getReturnValue());
    }
}
