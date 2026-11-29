package com.nullandkale.nullspace.model.space;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GroundGridTest
{
    @Test
    void levelsNestAndTheCoarsestPassesTheHorizonFromTheBuildLimit()
    {
        for (int level = 1; level < GroundGrid.NEAR_LEVELS; level++)
            assertEquals(2 * GroundGrid.cell(level - 1), GroundGrid.cell(level));
        // The finest level reaches past a 16-chunk render distance, so real terrain always ends over fine ground.
        assertTrue(GroundGrid.NEAR_SIZE / 2. * GroundGrid.cell(0) - GroundGrid.step(0) / 2. > 256);
        // From y=320 the horizon of a planet of BLOCK_RADIUS blocks is about sqrt(2 R h) away; the coarsest level must reach it.
        double horizon = Math.sqrt(2 * GroundGrid.BLOCK_RADIUS * 255);
        int last = GroundGrid.NEAR_LEVELS - 1;
        assertTrue(GroundGrid.NEAR_SIZE / 2. * GroundGrid.cell(last) - GroundGrid.step(last) / 2. > horizon);
    }

    @Test
    void onlyTheLevelsTheHorizonReachesAreNeeded()
    {
        // On the ground the finest two; from 80 blocks up four; from the build limit all five.
        assertEquals(2, GroundGrid.levelsNeeded(2));
        assertEquals(4, GroundGrid.levelsNeeded(86));
        assertEquals(GroundGrid.NEAR_LEVELS, GroundGrid.levelsNeeded(256));
        for (int h = 0; h < 400; h += 7)
            assertTrue(GroundGrid.levelsNeeded(h) <= GroundGrid.levelsNeeded(h + 7));
    }

    @Test
    void aLevelMovesOnlyInWholeStepsAndStaysAroundTheViewer()
    {
        for (int level = 0; level < GroundGrid.NEAR_LEVELS; level++)
            for (double x : new double[]{-30000.3, -1, 0, 47.9, 48.1, 12345.6})
            {
                int c = GroundGrid.center(level, x);
                assertEquals(0, Math.floorMod(c, GroundGrid.step(level)));
                assertTrue(Math.abs(c - x) <= GroundGrid.step(level) / 2. + 1e-9);
                // Cell centres run evenly across the level, half in front of the centre and half behind.
                assertEquals(c - (GroundGrid.NEAR_SIZE / 2. - .5) * GroundGrid.cell(level), GroundGrid.cellCenter(level, c, 0), 1e-9);
                assertEquals(c + (GroundGrid.NEAR_SIZE / 2. - .5) * GroundGrid.cell(level), GroundGrid.cellCenter(level, c, GroundGrid.NEAR_SIZE - 1), 1e-9);
            }
    }

    @Test
    void thePlanetProjectionRoundTripsAndKeepsDistancesFromTheOrigin()
    {
        for (double[] world : new double[][]{{0, 0}, {300, -50}, {-9000, 4000}, {20000, 15000}, {-35000, -1000}})
        {
            var n = GroundGrid.worldToNormal(world[0], world[1]);
            assertEquals(1, Math.sqrt(n[0] * n[0] + n[1] * n[1] + n[2] * n[2]), 1e-12);
            var back = GroundGrid.normalToWorld(n[0], n[1], n[2]);
            assertEquals(world[0], back[0], 1e-6);
            assertEquals(world[1], back[1], 1e-6);
            // Great-circle distance from the pole is the distance from the origin in blocks.
            assertEquals(Math.hypot(world[0], world[1]), Math.acos(n[2]) * GroundGrid.BLOCK_RADIUS, 1e-6);
        }
        // Spawn is at the middle of the map and the map's corners lie outside the disk.
        assertNotNull(GroundGrid.planetWorld(GroundGrid.PLANET_SIZE / 2, GroundGrid.PLANET_SIZE / 2));
        assertNull(GroundGrid.planetWorld(0, 0));
        var middle = GroundGrid.planetWorld(GroundGrid.PLANET_SIZE / 2, GroundGrid.PLANET_SIZE / 2);
        assertTrue(Math.hypot(middle[0], middle[1]) < GroundGrid.planetSpan() / GroundGrid.PLANET_SIZE);
    }
}
