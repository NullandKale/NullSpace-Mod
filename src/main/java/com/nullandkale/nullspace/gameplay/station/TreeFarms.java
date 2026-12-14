package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.worldgen.encounters.SitePoints;
import com.nullandkale.nullspace.worldgen.stations.StationRooms;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Sol's tree farm (docs/design/stations.md): on neutral ground, where nobody else may change a block, anyone may cut the oaks of its beds, and a bed's
 * bottom log, once cut, is planted again with a sapling, so the beds never empty. The beds are the points its room design marked.
 */
public final class TreeFarms
{
    /** How far a bed's oak reaches from its bottom log: its crown two blocks to each side, its top below the ceiling. */
    static final int REACH = 2, HEIGHT = 7;

    /** Whether anyone may break this block: an oak log or leaf of one of a neutral station's tree beds. */
    public static boolean cuttable(ServerLevel level, BlockPos at, BlockState state)
    {
        if (!state.is(Blocks.OAK_LOG) && !state.is(Blocks.OAK_LEAVES))
            return false;
        var s = WorldStore.get(level.getServer()).at(level, at);
        if (!WarpCores.neutral(s))
            return false;
        var local = at.subtract(WorldStore.pos(s, "base"));
        for (var point : SitePoints.read(s))
        {
            var bed = point.pos();
            if (point.name().equals(StationRooms.TREE_BED) && Math.abs(local.getX() - bed.getX()) <= REACH && Math.abs(local.getZ() - bed.getZ()) <= REACH && local.getY() >= bed.getY() && local.getY() <= bed.getY() + HEIGHT)
                return true;
        }
        return false;
    }

    /** After a block is broken: a tree bed's bottom log, once cut, becomes an oak sapling in its sunk bed. */
    public static void replant(ServerLevel level, BlockPos at, BlockState was)
    {
        if (!was.is(Blocks.OAK_LOG) || !level.getBlockState(at).isAir())
            return;
        var s = WorldStore.get(level.getServer()).at(level, at);
        if (!WarpCores.neutral(s))
            return;
        var local = at.subtract(WorldStore.pos(s, "base"));
        for (var point : SitePoints.read(s))
            if (point.name().equals(StationRooms.TREE_BED) && point.pos().equals(local))
            {
                level.setBlock(at, Blocks.OAK_SAPLING.defaultBlockState(), 3);
                return;
            }
    }

    private TreeFarms()
    {
    }
}
