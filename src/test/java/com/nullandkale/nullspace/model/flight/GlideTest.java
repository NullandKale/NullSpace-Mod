package com.nullandkale.nullspace.model.flight;

import com.nullandkale.nullspace.model.docking.DockingMotion;

import java.util.List;

import net.minecraft.world.phys.Vec3;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GlideTest
{
    /** Speed (distance per tick) around tick {@code t}, from the covered distance. */
    private static double speed(Glide glide, double t)
    {
        return (glide.covered(t + .001) - glide.covered(t - .001)) / .002;
    }

    @Test
    void aGlideStartsAndEndsAtRestAndNeverJumpsInSpeed()
    {
        for (var glide : List.of(new Glide(500, .8, 40), new Glide(10, .8, 40), new Glide(112, .35, 40), new Glide(Math.PI, Math.toRadians(2), 20)))
        {
            double total = glide.ticks();
            assertEquals(0, glide.covered(0));
            assertEquals(glide.length(), glide.covered(total), 1e-9);
            assertEquals(0, speed(glide, .001), 1e-3, "Starts from rest");
            assertEquals(0, speed(glide, total - .001), 1e-3, "Ends at rest");
            double last = 0, lastSpeed = 0;
            for (double t = .5; t < total; t += .5)
            {
                double now = glide.covered(t), v = speed(glide, t);
                assertTrue(now >= last, "Never goes back");
                assertTrue(v <= glide.speed() + 1e-6, "Never faster than its top speed");
                assertTrue(Math.abs(v - lastSpeed) < glide.speed() * .1, "No jump in speed at " + t + ": " + lastSpeed + " -> " + v);
                last = now;
                lastSpeed = v;
            }
        }
    }

    @Test
    void aLongGlideCruisesAndAShortOneEasesStraightBackDown()
    {
        var cruise = new Glide(500, .8, 40);
        assertEquals(500 / .8 + 40, cruise.ticks(), 1e-9);
        assertEquals(.8, speed(cruise, cruise.ticks() / 2), 1e-6);
        // Too short to cruise: it eases up to .8 and straight back down over shorter ramps, so a short hop is quick.
        var hop = new Glide(10, .8, 40);
        assertEquals(25, hop.ticks(), 1e-9);
        assertEquals(.8, speed(hop, 12.5), 1e-6);
        assertEquals(0, new Glide(0, .8, 40).ticks(), "Nothing to cover takes no time");
    }

    @Test
    void aRunUpEasesToItsSpeedAndHoldsIt()
    {
        assertEquals(0, Glide.runUp(0, 2.5, 60));
        assertEquals(2.5 * 30, Glide.runUp(60, 2.5, 60), 1e-9);
        assertEquals(2.5 * 30 + 2.5 * 10, Glide.runUp(70, 2.5, 60), 1e-9);
        assertTrue(Glide.runUp(1, 2.5, 60) < .01, "It leaves slowly");
    }

    @Test
    void pathsAreRoundedAtTheirCornersButStartAndEndWhereTheyDid()
    {
        var path = List.of(new Vec3(0, 0, 0), new Vec3(64, 0, 0), new Vec3(64, 0, 64));
        var round = Glide.rounded(path, 3);
        assertEquals(path.getFirst(), round.getFirst());
        assertEquals(path.getLast(), round.getLast());
        assertTrue(round.size() > path.size());
        assertTrue(round.stream().noneMatch(p -> p.equals(new Vec3(64, 0, 0))), "The corner is cut");
        assertEquals(path.getLast(), Glide.along(round, Glide.length(round) + 5));
        assertEquals(new Vec3(32, 0, 0), Glide.along(path, 32));
    }

    @Test
    void aStairStepRouteIsStraightenedWhereTheWayIsClear()
    {
        var steps = List.of(new Vec3(0, 0, 0), new Vec3(64, 0, 0), new Vec3(64, 0, 64), new Vec3(128, 0, 64), new Vec3(128, 0, 128));
        assertEquals(List.of(steps.getFirst(), steps.getLast()), DockingMotion.straightened(steps, List.of(), 29), "Nothing in the way: one straight line");
        // A rock on the diagonal keeps the corner that goes round it.
        var rock = new DockingMotion.Obstacle(new Vec3(64, 0, 64).add(-20, 0, 20), 10);
        var around = DockingMotion.straightened(List.of(new Vec3(0, 0, 0), new Vec3(128, 0, 0), new Vec3(128, 0, 128)), List.of(rock), 29);
        assertEquals(3, around.size());
    }
}
