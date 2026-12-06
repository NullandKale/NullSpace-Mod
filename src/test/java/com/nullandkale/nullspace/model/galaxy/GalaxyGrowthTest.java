package com.nullandkale.nullspace.model.galaxy;

import java.util.HashSet;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A creative Scanner grows the saved chart: new systems and feature zones stay reachable, unique and spaced. */
class GalaxyGrowthTest
{
    @Test
    void aNewSystemIsUniqueSpacedFromTheRestAndWithinOneHopAtTheStartingRange()
    {
        var galaxy = GalaxyPlan.generate(77);
        assertTrue(GalaxyPlan.connected(galaxy, GalaxyPlan.STARTING_RANGE));
        var near = galaxy.systems().get(2).id();
        var grown = GalaxyPlan.withSystem(galaxy, near, 5);
        assertEquals(galaxy.systems().size() + 1, grown.systems().size());
        var added = grown.systems().getLast();
        assertTrue(added.id().matches("sys_[a-z]"), added.id());
        assertEquals(grown.systems().size(), new HashSet<>(grown.systems().stream().map(GalaxyPlan.StarSystem::id).toList()).size());
        assertEquals(grown.zones().size(), new HashSet<>(grown.zones()).size(), "Every zone id is unique");
        assertTrue(!added.bodies().isEmpty() && added.bodies().stream().allMatch(b -> LocalSpaces.known(b.id())), "Its zones have valid ids");
        for (var other : galaxy.systems())
            assertTrue(GalaxyPlan.distance(added, other) >= 18 - 1e-9, "Systems keep their spacing");
        assertTrue(GalaxyPlan.distance(added, galaxy.place(near)) <= GalaxyPlan.STARTING_RANGE, "A hop from where it was spawned");
        assertTrue(GalaxyPlan.connected(grown, GalaxyPlan.STARTING_RANGE), "The grown chart is still connected at the starting range");
        assertEquals(grown, GalaxyPlan.withSystem(galaxy, near, 5), "The same seed grows the same system");
    }

    @Test
    void aNewFeatureGetsTheNextLetterAndStaysReachable()
    {
        var galaxy = GalaxyPlan.generate(31);
        var grown = GalaxyPlan.withFeature(galaxy, "sol", GalaxyPlan.FeatureType.ASTEROID_FIELD, "Test signal", 9);
        var added = grown.features().getLast();
        assertTrue(added.id().matches("feature_[a-z]") && LocalSpaces.known(added.id()), added.id());
        assertEquals(grown.features().size(), new HashSet<>(grown.features().stream().map(GalaxyPlan.Feature::id).toList()).size());
        assertTrue(GalaxyPlan.connected(grown, GalaxyPlan.STARTING_RANGE));
        assertTrue(grown.zones().contains(added.id()));
        assertEquals("Test signal", added.name());
    }

    @Test
    void aCrowdedChartWithAThinArcLeftAlwaysFindsIt()
    {
        // Sol and three systems 19 from it, at 0, 114 and 228 degrees: the only room for a system 18 from all of them and at most 20 from Sol is an arc of
        // about 19 degrees between 228 and 360. Random tries missed it about one seed in forty.
        var systems = new java.util.ArrayList<GalaxyPlan.StarSystem>();
        systems.add(new GalaxyPlan.StarSystem("sol", "Sol", 50, 50, "G", 0, 1, 0, java.util.List.of()));
        for (int i = 0; i < 3; i++)
        {
            double angle = Math.toRadians(114 * i);
            systems.add(new GalaxyPlan.StarSystem("sys_" + (char) ('a' + i), "Star " + i, 50 + 19 * Math.cos(angle), 50 + 19 * Math.sin(angle), "G", 0, 1, i, java.util.List.of()));
        }
        var crowded = new GalaxyPlan.Galaxy(5, systems, java.util.List.of());
        for (long seed = 0; seed < 100; seed++)
        {
            var added = GalaxyPlan.withSystem(crowded, "sol", seed).systems().getLast();
            for (var other : crowded.systems())
                assertTrue(GalaxyPlan.distance(added, other) >= 18 - 1e-9, "Seed " + seed + " keeps its spacing from " + other.id());
            assertTrue(GalaxyPlan.distance(added, crowded.place("sol")) <= 20 + 1e-9, "Seed " + seed + " is a hop from Sol");
        }
    }

    @Test
    void theChartHoldsAtMostTwentySixSystems()
    {
        var systems = new java.util.ArrayList<GalaxyPlan.StarSystem>();
        // A controlled full chart reaches the capacity guard directly; a failed
        // search for a geometrically available position cannot count as success.
        for (int i = 0; i < 27; i++)
            systems.add(new GalaxyPlan.StarSystem(i == 0 ? "sol" : "sys_" + (char) ('a' + i - 1), "Star " + i, i * 20, 0, "G", 0, 1, i, java.util.List.of()));
        var full = new GalaxyPlan.Galaxy(5, systems, java.util.List.of());
        var error = assertThrows(IllegalArgumentException.class, () -> GalaxyPlan.withSystem(full, "sol", 0));
        assertEquals("The chart cannot hold another star system", error.getMessage());
    }
}
