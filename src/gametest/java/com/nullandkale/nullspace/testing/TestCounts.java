package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.core.save.WorldStore;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/** Counts tests compare: items in a container, and blocks standing within a vessel's saved bounds. */
public final class TestCounts
{
    /** How many of {@code item} the container holds, over all its slots. */
    public static int items(Container container, Item item)
    {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++)
            if (container.getItem(i).is(item))
                total += container.getItem(i).getCount();
        return total;
    }

    /** How many {@code block}s stand in the level within the vessel's bounds. */
    public static long blocks(ServerLevel level, CompoundTag ship, Block block)
    {
        long n = 0;
        var bounds = WorldStore.bounds(ship);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (level.getBlockState(at).is(block))
                n++;
        return n;
    }

    private TestCounts()
    {
    }
}
