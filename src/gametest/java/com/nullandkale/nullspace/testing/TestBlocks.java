package com.nullandkale.nullspace.testing;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Replaces a block in a test fixture. A container overwritten with {@code setBlock} spills what it holds as item entities at random places (fixture
 * generators hold fuel, station barrels their loot), and where they land decides whether the test passes ({@link TestSpills}): this empties the container
 * first.
 */
public final class TestBlocks
{
    /** Empties any container at {@code at}, then sets {@code state} without block updates (flags 18, as the fixtures use). */
    public static void set(ServerLevel level, BlockPos at, BlockState state)
    {
        set(level, at, state, 18);
    }

    /** Empties any container at {@code at}, then sets {@code state} with {@code flags}. */
    public static void set(ServerLevel level, BlockPos at, BlockState state, int flags)
    {
        // A loot container not yet opened rolls its table when it spills: forget the table, then empty it.
        if (level.getBlockEntity(at) instanceof RandomizableContainer loot)
            loot.setLootTable(null);
        if (level.getBlockEntity(at) instanceof Container container)
            container.clearContent();
        level.setBlock(at, state, flags);
    }

    private TestBlocks()
    {
    }
}
