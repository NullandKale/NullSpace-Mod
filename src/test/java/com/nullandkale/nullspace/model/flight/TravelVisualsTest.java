package com.nullandkale.nullspace.model.flight;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TravelVisualsTest
{
    @Test
    void theStarsMoveFromTheBubbleOpeningUntilTheyStopAfterItCloses()
    {
        // Still until the bubble opens with the jolt (time zero), then gathering full speed over two and a half seconds.
        assertEquals(0, TravelVisuals.streaks(-1, 45));
        assertEquals(0, TravelVisuals.streaks(0, 45));
        assertEquals(.5, TravelVisuals.streaks(1.25, 45), 1e-9);
        assertEquals(1, TravelVisuals.streaks(2.5, 45));
        // Full speed right up to arrival, when the bubble closes with the jolt; then slowing to a stop over two and a half seconds.
        assertEquals(1, TravelVisuals.streaks(45, 45));
        assertEquals(.5, TravelVisuals.streaks(46.25, 45), 1e-9);
        assertEquals(0, TravelVisuals.streaks(47.5, 45));
        assertEquals(0, TravelVisuals.streaks(Double.NaN, 45));
    }

    @Test
    void theDistanceFlownFollowsTheScheduleSmoothly()
    {
        // The distance flown is the speed added up: nothing before the jump, then never backward and never in a jump.
        assertEquals(0, TravelVisuals.travel(0, 45));
        double last = 0;
        for (double t = 0; t <= 49; t += .01)
        {
            double gone = TravelVisuals.travel(t, 45);
            assertTrue(gone >= last - 1e-9, "Never backward at " + t);
            double expected = last + .01 * TravelVisuals.streaks(t - .005, 45);
            assertEquals(expected, gone, .002, "Speed is the streaks' envelope at " + t);
            last = gone;
        }
        // At full speed a second of journey is a second of flight; once stopped it goes no further.
        assertEquals(1, TravelVisuals.travel(21, 45) - TravelVisuals.travel(20, 45), 1e-9);
        assertEquals(TravelVisuals.travel(47.5, 45), TravelVisuals.travel(49, 45), 1e-9);
    }
}
