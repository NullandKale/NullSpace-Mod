package com.nullandkale.nullspace.model.power;

import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PowerBusTest
{
    private static PowerBus.Load load(PowerBus.System system, int allowance, int demand)
    {
        return new PowerBus.Load(system, allowance, demand);
    }

    @Test
    void conservesEnergyAcrossBrownoutsAndFullBatteries()
    {
        var random = new Random(41);
        for (int n = 0; n < 5000; n++)
        {
            int energy = random.nextInt(1201), generation = random.nextInt(15);
            var loads = new ArrayList<PowerBus.Load>();
            for (var system : PowerBus.System.values())
                if (random.nextBoolean())
                    loads.add(load(system, random.nextInt(9), random.nextInt(9)));
            var result = PowerBus.tick(generation, energy, 1200, 4, 4, loads);
            assertEquals(result.generated() + result.discharged(), result.consumed() + result.charged() + result.curtailed());
            assertEquals(energy - result.discharged() + result.charged(), result.energy());
            assertTrue(result.energy() >= 0 && result.energy() <= 1200);
            assertFalse(result.charged() > 0 && result.discharged() > 0);
            int wanted = loads.stream().mapToInt(l -> Math.min(l.allowance(), l.demand())).sum();
            assertEquals(Math.min(wanted, generation + Math.min(energy, 4)), result.consumed(), "The pool serves everything it can: " + loads);
        }
    }

    @Test
    void idleMachinesDoNotStarveWorkingOnes()
    {
        var result = PowerBus.tick(8, 0, 1200, 4, 4, List.of(load(PowerBus.System.DOORS, 8, 0), load(PowerBus.System.AIR, 2, 2)));
        // Air is served first; the idle doors may use what is left (their headroom), and draw none of it.
        assertEquals(2, result.delivered().get(PowerBus.System.AIR));
        assertEquals(6, result.delivered().get(PowerBus.System.DOORS));
        assertEquals(2, result.consumed());
        assertEquals(4, result.charged());
    }

    @Test
    void airComesFirstThenTheHelmThenDoors()
    {
        var result = PowerBus.tick(5, 0, 1200, 4, 4, List.of(load(PowerBus.System.CONTROLS, 2, 2), load(PowerBus.System.DOORS, 1, 1), load(PowerBus.System.AIR, 4, 4), load(PowerBus.System.ENGINES, 4, 4)));
        assertEquals(4, result.delivered().get(PowerBus.System.AIR), "Air is served first, whatever the list's order");
        assertEquals(1, result.delivered().get(PowerBus.System.CONTROLS), "The helm gets what air left");
        assertEquals(0, result.delivered().get(PowerBus.System.DOORS));
        assertEquals(0, result.delivered().get(PowerBus.System.ENGINES));
        assertTrue(result.shortOf(PowerBus.System.CONTROLS, 2));
    }

    @Test
    void everythingElseSharesWhatIsLeftByWhatItDraws()
    {
        // 12 power: air takes 2, controls 1, doors none; 9 left for engines 8, weapons 4 and a Drone Bay 2 wanting 14.
        var result = PowerBus.tick(12, 0, 1200, 4, 4, List.of(load(PowerBus.System.AIR, 4, 2), load(PowerBus.System.CONTROLS, 2, 1), load(PowerBus.System.DOORS, 1, 0), load(PowerBus.System.ENGINES, 8, 8), load(PowerBus.System.WEAPONS, 4, 4), load(PowerBus.System.DRONES, 2, 2)));
        int engines = result.delivered().get(PowerBus.System.ENGINES), weapons = result.delivered().get(PowerBus.System.WEAPONS), drones = result.delivered().get(PowerBus.System.DRONES);
        assertEquals(9, engines + weapons + drones, "All that is left is shared");
        assertTrue(engines > weapons && weapons >= drones && drones >= 1, "In proportion to what each draws: " + engines + " " + weapons + " " + drones);
        assertTrue(result.shortOf(PowerBus.System.ENGINES, 8) && !result.shortOf(PowerBus.System.AIR, 2));
        assertEquals(12, result.consumed());
    }

    @Test
    void aMachineWithAllItDrawsMayUseSparePowerUpToItsLevel()
    {
        // Engines idle at 1 but allowed 6: with power to spare they may use up to 6, which the thrust reads.
        var result = PowerBus.tick(16, 0, 2400, 8, 8, List.of(load(PowerBus.System.AIR, 4, 4), load(PowerBus.System.ENGINES, 6, 1), load(PowerBus.System.CAMERAS, 2, 2)));
        assertEquals(6, result.delivered().get(PowerBus.System.ENGINES));
        assertEquals(2, result.delivered().get(PowerBus.System.CAMERAS));
        assertEquals(7, result.consumed());
        assertEquals(8, result.charged());
    }

    @Test
    void storedEnergyBoundsDeliveredPower()
    {
        var result = PowerBus.tick(0, 1, 1200, 4, 4, List.of(load(PowerBus.System.AIR, 2, 2), load(PowerBus.System.ENGINES, 3, 3)));
        assertEquals(1, result.delivered().get(PowerBus.System.AIR));
        assertEquals(0, result.delivered().get(PowerBus.System.ENGINES));
        assertEquals(0, result.energy());
    }
}
