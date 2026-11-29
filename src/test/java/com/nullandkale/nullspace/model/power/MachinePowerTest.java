package com.nullandkale.nullspace.model.power;

import com.nullandkale.nullspace.model.power.MachinePower.Kind;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MachinePowerTest
{
    @Test
    void aMachineIdlesCheaplyAndDrawsItsLevelInUse()
    {
        assertEquals(1, MachinePower.draw(Kind.AIR, 4, 4, false), "An Air Supply whose rooms are full idles at 1");
        assertEquals(4, MachinePower.draw(Kind.AIR, 4, 4, true), "Filling, it draws its level");
        assertEquals(0, MachinePower.draw(Kind.CAMERAS, 2, 2, false), "A camera nobody looks through draws nothing");
        assertEquals(2, MachinePower.draw(Kind.CAMERAS, 2, 2, true));
        assertEquals(1, MachinePower.draw(Kind.CONTROLS, 2, 2, false), "The helm idles at 1");
        assertEquals(2, MachinePower.draw(Kind.CONTROLS, 2, 2, true), "and draws its level while the ship flies");
        assertEquals(0, MachinePower.draw(Kind.AIR, 0, 4, true), "Level 0 is off");
    }

    @Test
    void theHelmsLevelIsTheMostAMachineOfItsKindMayUse()
    {
        assertEquals(3, MachinePower.effective(Kind.AIR, 8, 3), "A machine set higher runs at the helm's level");
        assertEquals(6, MachinePower.effective(Kind.ENGINES, 6, 8));
        assertEquals(0, MachinePower.effective(Kind.ENGINES, 6, 0), "The helm at 0 switches the kind off");
        assertEquals(1, MachinePower.draw(Kind.AIR, 8, 1, true), "Never above the helm, even in use");
        assertEquals(1, MachinePower.draw(Kind.AIR, 8, 1, false));
    }

    @Test
    void onlyAirSuppliesAndEnginesOverclock()
    {
        assertEquals(8, MachinePower.effective(Kind.AIR, 8, 8));
        assertEquals(8, MachinePower.effective(Kind.ENGINES, 8, 8));
        assertEquals(2, MachinePower.effective(Kind.CAMERAS, 8, 8), "Other machines stop at their normal level");
        assertEquals(2, MachinePower.effective(Kind.CONTROLS, 8, 8));
        assertEquals(1, MachinePower.effective(Kind.DOORS, 8, 8));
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
    }
}
