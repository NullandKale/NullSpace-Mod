package com.nullandkale.nullspace.gameplay.farms;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;

/**
 * Where a Mining Laser's shot reaches (docs/design/planet-farms.md#mining-laser): the 3×3×3 core below the laser at the shaft's depth, and the ore sweep, the
 * rest of the 17×17 slab of the same three layers. A shot reads at most {@link #READS} blocks, the core and the slab together, whatever lies there.
 */
public final class LaserShot
{
    /** How far the sweep reaches from the shaft's centre, each way. */
    public static final int REACH = 8;

    /** The core's half width: the shaft is three blocks across. */
    public static final int CORE = 1;

    /** How deep each shot goes: the core is three layers, and the next shot starts below it. */
    public static final int LAYERS = 3;

    /** Every block a shot reads: the 17×17 slab three layers deep, which holds the core. */
    public static final int READS = (2 * REACH + 1) * (2 * REACH + 1) * LAYERS;

    /** The top layer of the core of the shot after {@code shots} shots, below a laser at height {@code laserY}. */
    public static int top(int laserY, int shots)
    {
        return laserY - 1 - LAYERS * shots;
    }

    /** The 27 blocks of the core, top layer first. */
    public static List<BlockPos> core(BlockPos laser, int top)
    {
        var cells = new ArrayList<BlockPos>(27);
        for (int y = top; y > top - LAYERS; y--)
            for (int dx = -CORE; dx <= CORE; dx++)
                for (int dz = -CORE; dz <= CORE; dz++)
                    cells.add(new BlockPos(laser.getX() + dx, y, laser.getZ() + dz));
        return cells;
    }

    /** The rest of the slab: the sweep's blocks, every block of the three layers out to {@link #REACH} that is not in the core. */
    public static List<BlockPos> sweep(BlockPos laser, int top)
    {
        var cells = new ArrayList<BlockPos>(READS - 27);
        for (int y = top; y > top - LAYERS; y--)
            for (int dx = -REACH; dx <= REACH; dx++)
                for (int dz = -REACH; dz <= REACH; dz++)
                    if (Math.abs(dx) > CORE || Math.abs(dz) > CORE)
                        cells.add(new BlockPos(laser.getX() + dx, y, laser.getZ() + dz));
        return cells;
    }

    /** The block area a laser's shots reach, {minX, minZ, maxX, maxZ}: what its ticket holds. */
    public static int[] reach(BlockPos laser)
    {
        return new int[]{laser.getX() - REACH, laser.getZ() - REACH, laser.getX() + REACH, laser.getZ() + REACH};
    }

    private LaserShot()
    {
    }
}
