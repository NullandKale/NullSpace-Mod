package com.nullandkale.nullspace.model.power;

import com.nullandkale.nullspace.model.power.MachinePower.Kind;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MachinePowerTest
{
    @Test
    void aMachineIdlesCheaplyAndDrawsItsLevelInUse()
    {
        assertEquals(1, MachinePower.draw(Kind.AIR, 4, false), "An Air Supply whose rooms are full idles at 1");
        assertEquals(4, MachinePower.draw(Kind.AIR, 4, true), "Filling, it draws its level");
        assertEquals(0, MachinePower.draw(Kind.CAMERAS, 2, false), "A camera nobody looks through draws nothing");
        assertEquals(2, MachinePower.draw(Kind.CAMERAS, 2, true));
        assertEquals(1, MachinePower.draw(Kind.CONTROLS, 2, false), "The helm idles at 1");
        assertEquals(2, MachinePower.draw(Kind.CONTROLS, 2, true), "and draws its level while the ship flies");
        assertEquals(0, MachinePower.draw(Kind.AIR, 0, true), "Level 0 is off");
    }

    @Test
    void aDroneBayDrawsOnlyWhileItsDronesAreOut()
    {
        assertEquals(0, MachinePower.draw(Kind.DRONES, 2, false), "With its drones home it draws nothing");
        assertEquals(2, MachinePower.draw(Kind.DRONES, 2, true));
    }

    @Test
    void aMachinesOwnLevelIsAllThatLimitsIt()
    {
        assertEquals(6, MachinePower.effective(Kind.ENGINES, 6));
        assertEquals(0, MachinePower.effective(Kind.ENGINES, 0), "Level 0 switches it off");
        assertEquals(8, MachinePower.draw(Kind.AIR, 8, true), "An overclocked Air Supply draws all of its level in use");
        assertEquals(1, MachinePower.draw(Kind.AIR, 8, false));
    }

    @Test
    void onlyAirSuppliesAndEnginesOverclock()
    {
        assertEquals(8, MachinePower.effective(Kind.AIR, 8));
        assertEquals(8, MachinePower.effective(Kind.ENGINES, 8));
        assertEquals(2, MachinePower.effective(Kind.CAMERAS, 8), "Other machines stop at their normal level");
        assertEquals(2, MachinePower.effective(Kind.CONTROLS, 8));
        assertEquals(1, MachinePower.effective(Kind.DOORS, 8));
        assertEquals(2, MachinePower.effective(Kind.DRONES, 8));
    }

    @Test
    void overclockingGivesMoreOutputLessEfficiently()
    {
        assertEquals(2, MachinePower.output(2, 4), 1e-9);
        assertEquals(4, MachinePower.output(4, 4), 1e-9, "Normal output at the normal level");
        assertEquals(5, MachinePower.output(6, 4), 1e-9);
        assertEquals(6, MachinePower.output(8, 4), 1e-9, "Twice the power gives 150%");
        assertEquals(6, MachinePower.output(12, 4), 1e-9, "Never past level 8");
    }

    @Test
    void theKindsFollowThePowerBusOrder()
    {
        for (var kind : Kind.values())
            assertEquals(kind.name(), kind.system().name());
        assertEquals(Kind.values().length, PowerBus.System.values().length);
    }
}
