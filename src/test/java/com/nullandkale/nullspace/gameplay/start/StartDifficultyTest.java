package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.gameplay.start.StartDifficulty.Level;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StartDifficultyTest
{
    @Test
    void thePlanetsTypeSetsItsBaseDifficulty()
    {
        assertEquals(Level.EASY, StartDifficulty.planet("terra"), "Terra scores 0");
        assertEquals(Level.NORMAL, StartDifficulty.planet("jungle"));
        assertEquals(Level.NORMAL, StartDifficulty.planet("ocean"));
        for (var choice : new String[]{"desert", "ice", "barren", "toxic"})
            assertEquals(Level.HARD, StartDifficulty.planet(choice), choice + " has no air");
        assertEquals(Level.VERY_HARD, StartDifficulty.planet("lava"), "Lava is the hardest type");
        assertEquals(Level.VERY_HARD, StartDifficulty.level(9), "Scores past 3 stay Very hard");
    }

    @Test
    void terraIsEasyAndARandomPlanetIsHard()
    {
        assertEquals(Level.EASY, StartDifficulty.describe("terra", false, null));
        assertEquals(Level.HARD, StartDifficulty.describe("random", true, null));
        assertEquals(Level.HARD, StartDifficulty.describe("random", false, null));
    }

    @Test
    void aBiggerShipMakesACrashEasierButNeverBelowWhatThePlanetAllows()
    {
        for (var choice : new String[]{"terra", "jungle", "ocean", "desert", "lava"})
        {
            var small = StartDifficulty.describe(choice, true, null, 0);
            var medium = StartDifficulty.describe(choice, true, null, 1);
            var large = StartDifficulty.describe(choice, true, null, 2);
            assertTrue(large.ordinal() <= medium.ordinal() && medium.ordinal() <= small.ordinal(), "A bigger ship is never harder on " + choice);
            assertTrue(large.ordinal() >= StartDifficulty.planet(choice).ordinal() - 2);
        }
        assertEquals(Level.HARD, StartDifficulty.describe("lava", true, null, 2), "Without air a crash is at least Hard, even in a large ship");
        assertEquals(Level.HARD, StartDifficulty.describe("desert", true, null, 2));
        assertEquals(Level.NORMAL, StartDifficulty.describe("ocean", true, null, 2), "Without trees it is at least Normal");
        assertEquals(Level.EASY, StartDifficulty.describe("jungle", true, null, 1), "With air and trees a bigger ship helps");
        assertEquals(Level.VERY_HARD, StartDifficulty.describe("lava", false, null, 2), "The ship only matters to a crash start");
        assertEquals(0, StartDifficulty.shipClass(1));
        assertEquals(1, StartDifficulty.shipClass(2));
        assertEquals(2, StartDifficulty.shipClass(3));
        assertEquals(2, StartDifficulty.shipClass(4));
    }

    @Test
    void theMenuShowsThePlanetsScoreTypePlusHops()
    {
        int checked = 0;
        for (long seed = 1; seed <= 200; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            var body = StartPlanets.find(galaxy, "jungle");
            if (body.isEmpty())
                continue;
            int jumps = StartPlanets.jumpsFromSol(galaxy, body.get());
            assertEquals(StartDifficulty.level(1 + jumps), StartDifficulty.describe("jungle", false, galaxy), "A jungle " + jumps + " jumps from Sol");
            assertEquals(1 + jumps, GalaxyPlan.score(galaxy, body.get().id()), "The menu and the chart give the same score");
            checked++;
        }
        assertTrue(checked > 0, "Some seeds have a jungle");
    }

    @Test
    void aDerelictStartIsAStepHarderThanTheOrbitStart()
    {
        assertEquals(StartDifficulty.Level.NORMAL, StartDifficulty.describe("terra", false, true, null, 0), "Terra from a derelict is a step above the orbit start's Easy");
        assertEquals(StartDifficulty.Level.VERY_HARD, StartDifficulty.describe("random", false, true, null, 0), "A random planet from a derelict is Very hard");
        assertEquals(StartDifficulty.describe("terra", false, null), StartDifficulty.describe("terra", false, false, null, 0), "The orbit start is unchanged");
    }
}
