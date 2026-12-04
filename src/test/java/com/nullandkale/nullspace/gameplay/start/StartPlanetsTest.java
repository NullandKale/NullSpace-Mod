package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;

import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StartPlanetsTest
{
    @Test
    void terraAndTheOceanTypeAreDifferentChoices()
    {
        var galaxy = GalaxyPlan.generate(20261104L);
        assertEquals(LocalSpaces.HOME, StartPlanets.find(galaxy, "terra").orElseThrow().id());
        var home = new GalaxyPlan.Body(LocalSpaces.HOME, "Terra", GalaxyPlan.BodyType.OCEAN, null, 1, 0, 1, 0, 0, "terra");
        var ocean = body("other_ocean", null, 2, GalaxyPlan.BodyType.OCEAN);
        assertEquals(ocean, StartPlanets.find(chart(system("sol", 0, home, ocean)), "ocean").orElseThrow());
    }

    @Test
    void aTypeResolvesToALandableBodyOfThatTypeAndIsStable()
    {
        for (long seed = 1; seed <= 300; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            for (var choice : StartPlanets.CHOICES)
            {
                if (choice.equals("random"))
                    continue;
                var first = StartPlanets.find(galaxy, choice);
                assertEquals(first, StartPlanets.find(GalaxyPlan.generate(seed), choice), "The same seed resolves the same body");
                first.ifPresent(body ->
                {
                    assertTrue(body.landable(), "Only landable bodies are chosen");
                    if (!choice.equals("terra"))
                        assertEquals(choice, body.type().name().toLowerCase(), "The body has the chosen type");
                });
            }
        }
    }

    @Test
    void rankingUsesDistanceThenPlanetThenOrbitThenId()
    {
        var far = body("far", null, 1, GalaxyPlan.BodyType.BARREN);
        var moon = body("moon", "parent", 1, GalaxyPlan.BodyType.BARREN);
        var outer = body("outer", null, 50, GalaxyPlan.BodyType.BARREN);
        var innerZ = body("z_inner", null, 20, GalaxyPlan.BodyType.BARREN);
        var innerA = body("a_inner", null, 20, GalaxyPlan.BodyType.BARREN);
        var sol = system("sol", 0);
        var distant = system("distant", 40, far);
        assertEquals(moon, StartPlanets.find(chart(sol, distant, system("near", 10, moon)), "barren").orElseThrow(), "Chart distance precedes planet versus moon");
        assertEquals(outer, StartPlanets.find(chart(sol, distant, system("near", 10, moon, outer)), "barren").orElseThrow(), "Planets precede moons within a system");
        assertEquals(innerZ, StartPlanets.find(chart(sol, distant, system("near", 10, outer, innerZ, moon)), "barren").orElseThrow(), "Inner orbit precedes outer orbit");
        assertEquals(innerA, StartPlanets.find(chart(sol, distant, system("near", 10, outer, innerZ, innerA, moon)), "barren").orElseThrow(), "Id breaks an otherwise equal rank");
    }

    private static GalaxyPlan.Body body(String id, String parent, double orbit, GalaxyPlan.BodyType type)
    {
        return new GalaxyPlan.Body(id, id, type, parent, orbit, 0, 1, 0, 0, id);
    }

    private static GalaxyPlan.StarSystem system(String id, double x, GalaxyPlan.Body... bodies)
    {
        return new GalaxyPlan.StarSystem(id, id, x, 0, "G", 0, 1, 0, List.of(bodies));
    }

    private static GalaxyPlan.Galaxy chart(GalaxyPlan.StarSystem... systems)
    {
        return new GalaxyPlan.Galaxy(0, List.of(systems), List.of());
    }

    @Test
    void desertIsAlwaysAvailableBecauseSolHasAres()
    {
        for (long seed = 1; seed <= 300; seed++)
            assertEquals("sol_ares", StartPlanets.find(GalaxyPlan.generate(seed), "desert").orElseThrow().id());
    }

    @Test
    void randomIsAnyLandableBodyInAnyStarSystemAndStablePerSalt()
    {
        var galaxy = GalaxyPlan.generate(7L);
        var seen = new HashSet<String>();
        var systems = new HashSet<String>();
        for (long salt = 0; salt < 400; salt++)
        {
            var body = StartPlanets.random(galaxy, salt);
            assertTrue(body.landable());
            assertEquals(body, StartPlanets.random(galaxy, salt));
            seen.add(body.id());
            for (var system : galaxy.systems())
                if (system.bodies().contains(body))
                    systems.add(system.id());
        }
        assertTrue(seen.size() > 5 && systems.size() > 1, "Random draws from many bodies in more than one star system");
    }

    @Test
    void aMissingTypeFallsBackToARandomBodyInsteadOfFailing()
    {
        var galaxy = chart(system("sol", 0, body("desert", null, 1, GalaxyPlan.BodyType.DESERT), body("ice", null, 2, GalaxyPlan.BodyType.ICE)));
        assertTrue(StartPlanets.find(galaxy, "lava").isEmpty());
        assertFalse(StartPlanets.available(galaxy, "lava"));
        for (long salt = 0; salt < 100; salt++)
            assertEquals(StartPlanets.random(galaxy, salt), StartPlanets.resolve(galaxy, "lava", salt));
    }

    @Test
    void typesThatSolLacksAreOftenButNotAlwaysInTheChart()
    {
        int lava = 0, jungle = 0, toxic = 0;
        for (long seed = 1; seed <= 1000; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            lava += StartPlanets.available(galaxy, "lava") ? 1 : 0;
            jungle += StartPlanets.available(galaxy, "jungle") ? 1 : 0;
            toxic += StartPlanets.available(galaxy, "toxic") ? 1 : 0;
        }
        // The menu picks a seed that has the type, so rare types must still exist for some seeds.
        assertTrue(lava > 0 && jungle > 0 && toxic > 0, "Every type exists for some seeds: lava " + lava + ", jungle " + jungle + ", toxic " + toxic + " of 1000");
        assertTrue(lava < 1000 && jungle < 1000 && toxic < 1000, "Each type is also absent for some seeds");
    }
}
