package com.nullandkale.nullspace.model.galaxy;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.*;

import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GalaxyPlanTest
{
    private static final int SEEDS = 5000;

    @Test
    void migrationKeepsAssignedLegacyTerrainAndEveryBodyField()
    {
        var old = new Body("old", "Existing world", BodyType.DESERT, null, 123, .7, 1400, 0xff123456, 71, "nullspace:surface_desert_a");
        var missing = new Body("new", "Unassigned world", BodyType.TOXIC, null, 345, .9, 1300, 0xff987654, 99, null);
        var system = new StarSystem("legacy", "Saved system", 14, 22, "G", 0xffffffff, 1700, 87, List.of(old, missing));
        var repaired = GalaxyPlan.repairMissingLandings(new Galaxy(42, List.of(system), List.of()));
        assertEquals(old, repaired.systems().getFirst().bodies().getFirst());
        var added = repaired.systems().getFirst().bodies().get(1);
        assertEquals(new Body(missing.id(), missing.name(), missing.type(), missing.parent(), missing.orbitRadius(), missing.angle(), missing.radius(), missing.color(), missing.seed(), GalaxyPlan.planetDimension(missing.id())), added);
        assertSame(repaired, GalaxyPlan.repairMissingLandings(repaired));
    }

    @Test
    void oldChartsGainMissingLandingsWithoutReplacingExistingWorldAssignments()
    {
        var original = GalaxyPlan.generate(42);
        var legacy = new Galaxy(original.seed(), original.systems().stream().map(s -> s.id().equals(GalaxyPlan.HOME) ? s : new StarSystem(s.id(), s.name(), s.x(), s.y(), s.spectralClass(), s.color(), s.starRadius(), s.seed(), s.bodies().stream().map(b -> new Body(b.id(), b.name(), b.type(), b.parent(), b.orbitRadius(), b.angle(), b.radius(), b.color(), b.seed(), null)).toList())).toList(), original.features());
        var repaired = GalaxyPlan.repairMissingLandings(legacy);
        assertEquals(original.systems().getFirst(), repaired.systems().getFirst());
        assertEquals(legacy.zones(), repaired.zones());
        assertEquals(legacy.features(), repaired.features());
        var surfaces = new HashSet<String>();
        for (int i = 0; i < repaired.systems().size(); i++)
        {
            var before = legacy.systems().get(i);
            var after = repaired.systems().get(i);
            assertEquals(before.id(), after.id());
            assertEquals(before.seed(), after.seed());
            assertEquals(before.x(), after.x());
            assertEquals(before.y(), after.y());
            assertTrue(after.bodies().stream().anyMatch(Body::landable));
            for (var body : after.bodies())
                if (body.landable())
                    assertTrue(surfaces.add(body.surface()), "Each landing keeps its own dimension");
        }
        assertSame(repaired, GalaxyPlan.repairMissingLandings(repaired));
    }

    @Test
    void everyPlaceIsReachableWithTheStartingEngineOnThousandsOfSeeds()
    {
        for (long seed = 0; seed < SEEDS; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed * 7919 - 31);
            assertTrue(GalaxyPlan.connected(galaxy, GalaxyPlan.STARTING_RANGE), "seed " + seed + " is split");
            for (var place : galaxy.places())
            {
                assertTrue(place.x() >= 0 && place.x() <= GalaxyPlan.SIZE, "on the chart");
                assertTrue(place.y() >= 0 && place.y() <= GalaxyPlan.SIZE, "on the chart");
            }
        }
    }

    @Test
    void chartHasFiveSystemsSpreadPlanetCountsAndFeatures()
    {
        var counts = new int[10];
        for (long seed = 0; seed < SEEDS; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            assertEquals(5, galaxy.systems().size());
            assertEquals(GalaxyPlan.HOME, galaxy.systems().getFirst().id());
            assertTrue(galaxy.features().size() >= 3, "at least three features");
            assertEquals(1, galaxy.features().stream().filter(f -> f.type() == FeatureType.PULSAR || f.type() == FeatureType.BLACK_HOLE).count(), "one rare oddity");
            var nonHome = galaxy.systems().subList(1, 5).stream().map(s -> s.planets().size()).sorted().toList();
            // One system from each band: 1-2, 3-4, 5-6, 7-9.
            assertTrue(nonHome.get(0) <= 2 && nonHome.get(1) >= 3 && nonHome.get(1) <= 4, nonHome.toString());
            assertTrue(nonHome.get(2) >= 5 && nonHome.get(2) <= 6 && nonHome.get(3) >= 7, nonHome.toString());
            for (var s : galaxy.systems())
                counts[s.planets().size()]++;
            for (int i = 0; i < 5; i++)
                for (int j = i + 1; j < 5; j++)
                    assertTrue(GalaxyPlan.distance(galaxy.systems().get(i), galaxy.systems().get(j)) >= GalaxyPlan.SYSTEM_SPACING, "systems are sparse");
        }
        for (int planets = 1; planets <= 9; planets++)
            assertTrue(counts[planets] > 0, "some system has " + planets + " planets");
    }

    @Test
    void everyNongasBodyHasItsOwnStableDimension()
    {
        long landable = 0, bodies = 0;
        for (long seed = 0; seed < SEEDS; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            var zones = galaxy.zones();
            assertEquals(zones.size(), new HashSet<>(zones).size(), "unique zone ids");
            for (var zone : zones)
                assertTrue(zone.matches("[a-z0-9_]+"), zone);
            var surfaces = new HashSet<String>();
            for (var s : galaxy.systems())
                for (var b : s.bodies())
                {
                    bodies++;
                    assertEquals(b.type() != BodyType.GAS_GIANT, b.landable(), "Every nongas body is landable");
                    if (!b.landable())
                        continue;
                    landable++;
                    assertTrue(b.type().surface, "only surface types can be landed on");
                    assertTrue(surfaces.add(b.surface()), "a surface belongs to one body");
                    if (b.moon())
                        assertTrue(s.bodies().stream().anyMatch(p -> p.id().equals(b.parent()) && !p.moon()), "a moon orbits a planet of its system");
                }

        }
        for (long seed = 0; seed < SEEDS; seed++)
            for (var s : GalaxyPlan.generate(seed).systems())
                assertTrue(s.bodies().stream().anyMatch(Body::landable), "every system can be landed in");
        double share = landable / (double) bodies;
        assertTrue(share > .55, "All nongas planets and moons are landable, was " + share);
    }

    @Test
    void solKeepsTheHomeWorldsAndTheirOwnDimensions()
    {
        var sol = GalaxyPlan.generate(42).systems().getFirst();
        var byId = new HashMap<String, Body>();
        for (var b : sol.bodies())
            byId.put(b.id(), b);
        assertEquals("minecraft:overworld", byId.get(LocalSpaces.HOME).surface());
        assertEquals("nullspace:sol_luna", byId.get("sol_luna").surface());
        assertEquals(LocalSpaces.HOME, byId.get("sol_luna").parent());
        assertEquals("nullspace:sol_ares", byId.get("sol_ares").surface());
        assertEquals(BodyType.GAS_GIANT, byId.get("sol_3").type());
    }

    @Test
    void sameSeedSameChartDifferentSeedDifferentChart()
    {
        assertEquals(GalaxyPlan.generate(7), GalaxyPlan.generate(7));
        var a = GalaxyPlan.generate(7).systems().get(2);
        var b = GalaxyPlan.generate(8).systems().get(2);
        assertNotEquals(a.x(), b.x());
    }

    @Test
    void routesHopWithinRangeAndBetterEnginesNeedFewerHops()
    {
        int shorter = 0;
        for (long seed = 0; seed < 500; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            for (var target : galaxy.places())
            {
                var route = GalaxyPlan.route(galaxy, GalaxyPlan.HOME, target.id(), GalaxyPlan.STARTING_RANGE);
                assertFalse(route.isEmpty());
                assertEquals(GalaxyPlan.HOME, route.getFirst().id());
                assertEquals(target.id(), route.getLast().id());
                for (int i = 1; i < route.size(); i++)
                    assertTrue(GalaxyPlan.distance(route.get(i - 1), route.get(i)) <= GalaxyPlan.STARTING_RANGE);
                var far = GalaxyPlan.route(galaxy, GalaxyPlan.HOME, target.id(), GalaxyPlan.RANGES[3]);
                assertTrue(far.size() <= route.size());
                if (far.size() < route.size())
                    shorter++;
            }
        }
        assertTrue(shorter > 0, "upgraded engines skip hops somewhere");
        assertEquals(3.5, GalaxyPlan.jumpFuel(25), 1e-9);
    }

    @Test
    void generatedPlacesAreSparse()
    {
        for (long seed = 0; seed < 500; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            var population = GalaxyPlan.population(galaxy);
            assertEquals(population, GalaxyPlan.population(galaxy), "stable");
            var home = population.get(LocalSpaces.HOME);
            assertTrue(home.waypoint() && home.exchange(), "Sol keeps its Waypoint and Exchange");
            long stations = population.entrySet().stream().filter(e -> !e.getKey().equals(LocalSpaces.HOME)).filter(e -> e.getValue().waypoint() || e.getValue().exchange()).count();
            assertTrue(stations >= 2 && stations <= 3, "two or three stations away from Sol");
            long derelicts = galaxy.features().stream().filter(f -> population.getOrDefault(f.id(), GalaxyPlan.Population.NONE).salvage() > 0).count();
            assertTrue(derelicts >= 1 && derelicts <= 2, "one or two derelicts at features");
            assertTrue(population.size() <= 6, "most zones start empty");
            for (var zone : population.keySet())
                assertTrue(galaxy.zones().contains(zone), zone);
            for (var s : galaxy.systems())
                for (var b : s.bodies())
                    if (b.landable() && !s.id().equals(GalaxyPlan.HOME))
                    {
                        var p = population.get(b.id());
                        assertTrue(p == null || !(p.waypoint() || p.exchange()) || s.bodies().stream().noneMatch(o -> !o.landable() && !o.moon()), "stations prefer zones you cannot land in");
                    }
        }
    }

    @Test
    void theScoreIsTypePointsPlusHopsAndDangerIsTheScoreCappedAtThree()
    {
        var levels = new int[4];
        for (long seed = 0; seed < 500; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            for (var zone : galaxy.zones())
            {
                var place = galaxy.placeOfZone(zone);
                int hops = GalaxyPlan.hops(galaxy, place), score = GalaxyPlan.score(galaxy, zone), danger = GalaxyPlan.danger(galaxy, zone);
                if (place instanceof StarSystem system)
                {
                    var body = system.bodies().stream().filter(b -> b.id().equals(zone)).findFirst().orElseThrow();
                    assertEquals(GalaxyPlan.typePoints(body) + hops, score, "A body scores its type's points plus the hops to its system");
                    if (place.id().equals(GalaxyPlan.HOME))
                        assertEquals(0, hops, "Sol is no hops away");
                }
                else if (place instanceof Feature f)
                {
                    boolean extra = f.type() == FeatureType.NEBULA || f.type() == FeatureType.PULSAR || f.type() == FeatureType.BLACK_HOLE;
                    assertEquals(score, hops, "Away from planets the score is the hops");
                    assertTrue(!extra || hops >= 2, "A nebula, pulsar or black hole counts as one more hop than the jumps to it");
                }
                assertEquals(Math.min(3, score), danger, "Danger is the score, capped at 3");
                levels[danger]++;
            }
            assertEquals(0, GalaxyPlan.score(galaxy, LocalSpaces.HOME), "Terra scores 0");
            assertEquals(2, GalaxyPlan.score(galaxy, "sol_ares"), "Ares, a desert in Sol, scores an airless type's 2");
        }
        for (int d = 0; d < 4; d++)
            assertTrue(levels[d] > 0, "Danger " + d + " occurs");
    }

    @Test
    void zonesMapBackToTheirChartPlace()
    {
        var galaxy = GalaxyPlan.generate(3);
        assertEquals(GalaxyPlan.HOME, galaxy.placeOfZone("sol_luna").id());
        var feature = galaxy.features().getFirst();
        assertSame(feature, galaxy.placeOfZone(feature.id()));
    }

    @org.junit.jupiter.api.Test
    void theSpaceWithersNestIsAtLeastThreeJumpsFromSolWheneverTheChartReachesThatFar()
    {
        for (long seed = 0; seed < 200; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            var nest = galaxy.features().stream().filter(f -> f.type() == GalaxyPlan.FeatureType.PULSAR || f.type() == GalaxyPlan.FeatureType.BLACK_HOLE).findFirst().orElseThrow();
            int farthest = galaxy.features().stream().mapToInt(f -> GalaxyPlan.jumps(galaxy, f)).max().orElse(0);
            int jumps = GalaxyPlan.jumps(galaxy, nest);
            org.junit.jupiter.api.Assertions.assertTrue(jumps >= GalaxyPlan.NEST_JUMPS || jumps == farthest, "seed " + seed + ": the nest is " + jumps + " jumps from Sol, the farthest feature " + farthest);
        }
    }
}
