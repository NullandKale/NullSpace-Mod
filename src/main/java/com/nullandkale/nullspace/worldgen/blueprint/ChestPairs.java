package com.nullandkale.nullspace.worldgen.blueprint;

import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;

/**
 * Double chests left in halves. Generated blocks and damage are placed without neighbour shape updates, so when wreckage takes one half of a double
 * chest the other half keeps drawing as half a chest. A half whose partner is not the matching other half becomes a single chest, as it would when a
 * player broke the partner.
 */
public final class ChestPairs
{
    /** True when the chest at {@code p} is half of a pair whose other half is missing or does not match. */
    static boolean lone(BlockState s, BlockState partner)
    {
        if (!(s.getBlock() instanceof ChestBlock) || s.getValue(ChestBlock.TYPE) == ChestType.SINGLE)
            return false;
        return partner == null || partner.getBlock() != s.getBlock() || partner.getValue(ChestBlock.FACING) != s.getValue(ChestBlock.FACING) || partner.getValue(ChestBlock.TYPE) != s.getValue(ChestBlock.TYPE).getOpposite();
    }

    /** Settles a plan of blocks; returns how many halves became single chests. */
    public static int settle(Map<BlockPos, BlockState> blocks)
    {
        int changed = 0;
        for (var e : blocks.entrySet())
        {
            var s = e.getValue();
            if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE && lone(s, blocks.get(e.getKey().relative(ChestBlock.getConnectedDirection(s)))))
            {
                e.setValue(s.setValue(ChestBlock.TYPE, ChestType.SINGLE));
                changed++;
            }
        }
        return changed;
    }

    /** Settles the chests between two corners in the world; returns how many halves became single chests. */
    public static int settle(ServerLevel level, BlockPos min, BlockPos max)
    {
        int changed = 0;
        for (var p : BlockPos.betweenClosed(min, max))
        {
            var s = level.getBlockState(p);
            if (s.getBlock() instanceof ChestBlock && s.getValue(ChestBlock.TYPE) != ChestType.SINGLE && lone(s, level.getBlockState(p.relative(ChestBlock.getConnectedDirection(s)))))
            {
                level.setBlock(p, s.setValue(ChestBlock.TYPE, ChestType.SINGLE), 18);
                changed++;
            }
        }
        return changed;
    }

    private ChestPairs()
    {
    }
}
