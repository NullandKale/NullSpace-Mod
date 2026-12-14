package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.gameplay.pads.PadScanner;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;

/**
 * Where a Tree Farm plants and what it fells (docs/design/planet-farms.md#tree-farm), as plain arithmetic the unit tests read: the planting sites on its ring's
 * floor, and the blocks of one grown tree.
 */
public final class TreeGrid
{
    /** Blocks from one site to the next: a giant tree's 2×2 trunk and four blocks of room, so neighbouring trunks never touch. */
    public static final int PITCH = 6;

    /** The most blocks one tree may be: a giant jungle tree is about a thousand; past this the rest stays. */
    public static final int MAX_TREE = 2048;

    /** A cell of a tree as the flood fill sees it: {@link #LOG}, a leaf's distance to its nearest log (1 to 7), or {@link #OTHER}. */
    public static final int LOG = 0, OTHER = -1;

    @FunctionalInterface
    public interface Cells
    {
        /** A log, a leaf that is not a player's (its distance), or anything else; never loads a chunk. */
        int at(int x, int y, int z);
    }

    /** A planting site: its corner cell on the floor's first block up, and whether a giant tree's 2×2 fits there. */
    public record Site(BlockPos at, boolean wide)
    {
        /** The cells a tree of this site stands on: its corner, or all four of a 2×2. */
        public List<BlockPos> cells(boolean giant)
        {
            return giant ? List.of(at, at.east(), at.south(), at.south().east()) : List.of(at);
        }
    }

    /** The sites on a ring's floor, which is at {@code pad.y()}: every {@value #PITCH} blocks each way, centred in the floor. */
    public static List<Site> sites(PadScanner.Pad pad)
    {
        var xs = line(pad.minX(), pad.maxX());
        var zs = line(pad.minZ(), pad.maxZ());
        var sites = new ArrayList<Site>();
        for (int z : zs)
            for (int x : xs)
                sites.add(new Site(new BlockPos(x, pad.y() + 1, z), x + 1 <= pad.maxX() && z + 1 <= pad.maxZ()));
        return sites;
    }

    /** The site corners along one side of the floor: as many as fit a 2×2 at the pitch, centred; one in a floor too narrow for any. */
    static List<Integer> line(int min, int max)
    {
        int width = max - min + 1;
        if (width < 2)
            return List.of(min);
        int count = (width - 2) / PITCH + 1;
        int start = min + (width - 2 - (count - 1) * PITCH) / 2;
        var line = new ArrayList<Integer>();
        for (int i = 0; i < count; i++)
            line.add(start + i * PITCH);
        return line;
    }

    /**
     * The blocks of the tree standing on {@code seeds}, the order a drone takes them: its logs, connected to the seeds through any of their 26 neighbours, and
     * the leaves nearer this tree's logs than any other's (a leaf's distance counts to the nearest log, so a leaf whose count through this tree's leaves is no
     * more than its distance belongs to it, and a neighbour's stays). At most {@value #MAX_TREE} blocks, from the top down so nothing is left hanging.
     */
    public static List<BlockPos> tree(Cells cells, Collection<BlockPos> seeds)
    {
        var found = new LinkedHashSet<BlockPos>();
        var logs = new ArrayDeque<BlockPos>();
        for (var seed : seeds)
            if (cells.at(seed.getX(), seed.getY(), seed.getZ()) == LOG && found.add(seed))
                logs.add(seed);
        var trunk = new ArrayList<BlockPos>();
        while (!logs.isEmpty() && found.size() < MAX_TREE)
        {
            var log = logs.poll();
            trunk.add(log);
            for (int dx = -1; dx <= 1; dx++)
                for (int dy = -1; dy <= 1; dy++)
                    for (int dz = -1; dz <= 1; dz++)
                    {
                        var next = log.offset(dx, dy, dz);
                        if (found.size() < MAX_TREE && !found.contains(next) && cells.at(next.getX(), next.getY(), next.getZ()) == LOG)
                        {
                            found.add(next);
                            logs.add(next);
                        }
                    }
        }
        // The leaves: outward from every log a step at a time through leaves, as a leaf's distance is counted.
        var frontier = new ArrayList<>(found);
        for (int step = 1; step < 7 && !frontier.isEmpty() && found.size() < MAX_TREE; step++)
        {
            var next = new ArrayList<BlockPos>();
            for (var from : frontier)
                for (var direction : Direction.values())
                {
                    var leaf = from.relative(direction);
                    if (found.size() >= MAX_TREE || found.contains(leaf))
                        continue;
                    int distance = cells.at(leaf.getX(), leaf.getY(), leaf.getZ());
                    if (distance > 0 && step <= distance)
                    {
                        found.add(leaf);
                        next.add(leaf);
                    }
                }
            frontier = next;
        }
        var order = new ArrayList<>(found);
        order.sort(Comparator.comparingInt((BlockPos pos) -> -pos.getY()).thenComparingInt(BlockPos::getX).thenComparingInt(BlockPos::getZ));
        return order;
    }

    private TreeGrid()
    {
    }
}
