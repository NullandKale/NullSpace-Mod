package com.nullandkale.nullspace.testing.mixin;

import com.nullandkale.nullspace.testing.TestPlayers;

import net.minecraft.gametest.framework.GameTestHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

/** Every vanilla mock player was "test-mock-player", so all of them were one crew member to the scoreboard; each gets a name of its own (TestPlayers). */
@Mixin(GameTestHelper.class)
public abstract class GameTestMockPlayerNameMixin
{
    @ModifyArg(method = {"makeMockPlayer", "makeMockServerPlayer", "makeMockServerPlayerInLevel"}, at = @At(value = "INVOKE", target = "Lcom/mojang/authlib/GameProfile;<init>(Ljava/util/UUID;Ljava/lang/String;)V"), index = 1)
    private String nullspace$ownName(String name)
    {
        return TestPlayers.name("mock");
    }
}
