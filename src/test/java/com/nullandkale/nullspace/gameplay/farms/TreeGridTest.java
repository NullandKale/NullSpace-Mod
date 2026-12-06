package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.gameplay.pads.PadScanner;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The Tree Farm's grid and flood fill ({@link TreeGrid}): where it plants on any floor, and which blocks make one tree, bounded. */
class TreeGridTest
{
    @Test
    void theLargestFloorHoldsThirtySixGiantSitesCornerToCorner()
    {
        var sites = TreeGrid.sites(new PadScanner.Pad(0, 31, 64, 100, 131));
        assertEquals(36, sites.size());
        assertTrue(sites.stream().allMatch(TreeGrid.Site::wide), "every site of a full floor takes a 2x2");
        assertEquals(new BlockPos(0, 65, 100), sites.getFirst().at(), "sites stand on the floor's first block up");
        assertEquals(new BlockPos(30, 65, 130), sites.getLast().at(), "the last 2x2 reaches the floor's far corner");
        for (int i = 1; i < 6; i++)
            assertEquals(TreeGrid.PITCH, sites.get(i).at().getX() - sites.get(i - 1).at().getX());
    }

    @Test
    void smallFloorsCentreTheirSitesAndANarrowOneStillPlantsOne()
    {
        assertEquals(List.of(2), TreeGrid.line(0, 6), "a seven-block floor has its 2x2 in the middle");
        assertEquals(List.of(0, 6), TreeGrid.line(0, 7));
        assertEquals(List.of(5), TreeGrid.line(5, 5), "a one-block floor plants its one block");
        var narrow = TreeGrid.sites(new PadScanner.Pad(5, 5, 64, 0, 9));
        assertTrue(narrow.stream().noneMatch(TreeGrid.Site::wide), "no 2x2 fits a one-block strip");
        assertEquals(4, new TreeGrid.Site(BlockPos.ZERO, true).cells(true).size());
    }

    /** A sparse world of logs and leaf distances; anything unset is neither. */
    private static TreeGrid.Cells world(Map<BlockPos, Integer> cells)
    {
        return (x, y, z) -> cells.getOrDefault(new BlockPos(x, y, z), TreeGrid.OTHER);
    }

    @Test
    void aTreeIsItsConnectedLogsAndTheLeavesNearestThemTakenFromTheTop()
    {
        var cells = new HashMap<BlockPos, Integer>();
        // Two trunks four blocks apart, each with a leaf beside it, and a leaf between them nearer the second.
        for (int y = 0; y < 4; y++)
        {
            cells.put(new BlockPos(0, y, 0), TreeGrid.LOG);
            cells.put(new BlockPos(4, y, 0), TreeGrid.LOG);
        }
        cells.put(new BlockPos(1, 3, 0), 1);
        cells.put(new BlockPos(2, 3, 0), 2);
        cells.put(new BlockPos(3, 3, 0), 1);
        cells.put(new BlockPos(0, 4, 0), 1);
        // A branch reaching off diagonally still belongs.
        cells.put(new BlockPos(-1, 4, 1), TreeGrid.LOG);
        var tree = TreeGrid.tree(world(cells), List.of(new BlockPos(0, 0, 0)));
        assertTrue(tree.containsAll(List.of(new BlockPos(0, 0, 0), new BlockPos(0, 3, 0), new BlockPos(-1, 4, 1))), "its trunk and branch: " + tree);
        assertTrue(tree.contains(new BlockPos(1, 3, 0)) && tree.contains(new BlockPos(0, 4, 0)), "its own leaves");
        assertTrue(tree.contains(new BlockPos(2, 3, 0)), "a leaf as near this tree as any other goes with it");
        assertFalse(tree.contains(new BlockPos(3, 3, 0)) || tree.contains(new BlockPos(4, 0, 0)), "the neighbour's leaf and trunk stay");
        for (int i = 1; i < tree.size(); i++)
            assertTrue(tree.get(i - 1).getY() >= tree.get(i).getY(), "taken from the top down: " + tree);
        assertEquals(new BlockPos(0, 0, 0), tree.getLast(), "the base goes last, so nothing is left hanging");
    }

    @Test
    void aTreeStopsAtItsBound()
    {
        // A trunk taller than any tree: the fill takes at most its bound, so one tree is never unbounded work.
        TreeGrid.Cells pillar = (x, y, z) -> x == 0 && z == 0 && y >= 0 ? TreeGrid.LOG : TreeGrid.OTHER;
        var tree = TreeGrid.tree(pillar, List.of(BlockPos.ZERO));
        assertEquals(TreeGrid.MAX_TREE, tree.size());
        assertTrue(TreeGrid.tree(pillar, List.of(new BlockPos(5, 0, 5))).isEmpty(), "no log on the site, no tree");
    }
}
