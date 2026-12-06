package com.nullandkale.nullspace.gameplay.farms;

import java.util.HashSet;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The bounds of a Mining Laser's shot (docs/development/0.10.0-build-plan.md#performance): what one shot may read, and the chunks its ticket holds. */
class LaserShotTest
{
    @Test
    void aShotReadsTheCoreAndTheSlabAndNothingMore()
    {
        var laser = new BlockPos(5, 70, -9);
        int top = LaserShot.top(laser.getY(), 0);
        var core = LaserShot.core(laser, top);
        var sweep = LaserShot.sweep(laser, top);
        assertEquals(27, core.size());
        assertEquals(17 * 17 * 3 - 27, sweep.size());
        assertEquals(867, LaserShot.READS);
        var all = new HashSet<BlockPos>(core);
        all.addAll(sweep);
        assertEquals(LaserShot.READS, all.size(), "the core and the sweep never overlap, and together are the slab");
        for (var cell : all)
        {
            assertTrue(Math.abs(cell.getX() - laser.getX()) <= 8 && Math.abs(cell.getZ() - laser.getZ()) <= 8, "within eight blocks: " + cell);
            assertTrue(cell.getY() <= laser.getY() - 1 && cell.getY() >= laser.getY() - 3, "the three layers under the laser: " + cell);
        }
        for (var cell : core)
            assertTrue(Math.abs(cell.getX() - laser.getX()) <= 1 && Math.abs(cell.getZ() - laser.getZ()) <= 1, "the core is the 3x3 shaft: " + cell);
    }

    @Test
    void eachShotGoesThreeBlocksLower()
    {
        assertEquals(69, LaserShot.top(70, 0));
        assertEquals(66, LaserShot.top(70, 1));
        assertEquals(69 - 3 * 55, LaserShot.top(70, 55));
    }

    @Test
    void theTicketHoldsTheTwoByTwoChunksOfTheSlabWhereverTheLaserStands()
    {
        for (int x = -40; x <= 40; x++)
            for (int z = -3; z <= 3; z++)
            {
                var chunks = FarmArea.chunks(LaserShot.reach(new BlockPos(x, 64, z * 7)));
                assertEquals(4, chunks.size(), "a 17-block slab always covers two chunks each way: " + x + ", " + z * 7);
            }
    }
}
