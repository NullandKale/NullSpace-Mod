package com.nullandkale.nullspace.testing.mixin;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The test a helper belongs to, so the chunks a test held can be let go once it is done (TestWaits.releaseFinished). */
@Mixin(GameTestHelper.class)
public interface GameTestHelperAccessor
{
    @Accessor("testInfo")
    GameTestInfo nullspace$testInfo();
}
