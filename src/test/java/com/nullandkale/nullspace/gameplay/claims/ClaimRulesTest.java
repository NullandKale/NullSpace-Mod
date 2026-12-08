package com.nullandkale.nullspace.gameplay.claims;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The numbers of power and claims (docs/design/crews-and-claims.md#power), as the owner set them. */
class ClaimRulesTest
{
    private static final double EPSILON = 1e-9;

    @Test
    void twoHoursOfPlayFillAnEmptyPlayerAndTheTopIsTen()
    {
        assertEquals(5, ClaimRules.online(0, 1), EPSILON);
        assertEquals(10, ClaimRules.online(0, 2), EPSILON);
        assertEquals(10, ClaimRules.online(8, 3), EPSILON);
        assertEquals(10.0 / 60, ClaimRules.online(0, 1200 / ClaimRules.HOUR) * 2, EPSILON, "A minute online is a twelfth of an hour's five");
    }

    @Test
    void offlinePowerFallsEvenlyToNothingOverTwoDays()
    {
        assertEquals(5, ClaimRules.offline(10, 24), EPSILON);
        assertEquals(0, ClaimRules.offline(10, 48), EPSILON);
        assertEquals(0, ClaimRules.offline(3, 48), EPSILON);
        assertEquals(2.5, ClaimRules.offline(5, 12), EPSILON);
    }

    @Test
    void aDeathCostsTwoAndAHalfAndHalfAnHourWinsItBack()
    {
        assertEquals(7.5, ClaimRules.died(10), EPSILON);
        assertEquals(0, ClaimRules.died(1), EPSILON);
        assertEquals(10, ClaimRules.online(ClaimRules.died(10), 0.5), EPSILON);
    }

    @Test
    void chargeRunsDownOverTwoDaysAndFillsInTwoHoursWithTheCrewThere()
    {
        assertEquals(0.5, ClaimRules.charge(1, 24, false), EPSILON);
        assertEquals(0, ClaimRules.charge(1, 60, false), EPSILON);
        assertEquals(1, ClaimRules.charge(0, 2, true), EPSILON);
        assertEquals(0.75, ClaimRules.charge(0.5, 0.5, true), EPSILON);
    }

    @Test
    void aClaimHoldsAtItsCrewsPowerButNoMoreThanItsChargeAllows()
    {
        assertEquals(14, ClaimRules.holds(14, 2, 1), EPSILON);
        assertEquals(10, ClaimRules.holds(14, 2, 0.5), EPSILON);
        assertEquals(0, ClaimRules.holds(14, 2, 0), EPSILON);
        assertEquals(5, ClaimRules.holds(10, 1, 0.5), EPSILON);
        // A crew entirely away: its power and the charge fall at the same rate, so the claim falls as fast as the crew, not twice as fast.
        double away = 24;
        assertEquals(ClaimRules.offline(10, away), ClaimRules.holds(ClaimRules.offline(10, away), 1, ClaimRules.charge(1, away, false)), EPSILON);
    }

    @Test
    void moreRaidsAndEqualIsAStalemate()
    {
        assertTrue(ClaimRules.raids(10.1, 10));
        assertFalse(ClaimRules.raids(10, 10));
        assertFalse(ClaimRules.raids(9, 10));
        assertFalse(ClaimRules.raids(0, 0));
    }

    @Test
    void powerShowsOneDecimalPlaceAndNoneWhenWhole()
    {
        assertEquals("10", ClaimRules.shown(10));
        assertEquals("7.5", ClaimRules.shown(7.5));
        assertEquals("0.2", ClaimRules.shown(0.166));
        assertEquals("0", ClaimRules.shown(0.01));
    }
}
