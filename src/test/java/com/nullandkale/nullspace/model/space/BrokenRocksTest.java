package com.nullandkale.nullspace.model.space;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** A region's broken rocks ({@link BrokenRocks}): the fixed regrowth rate, one rock at a time, the list pruned as read, and the revision raised on each change. */
class BrokenRocksTest
{
    private static CompoundTag scene()
    {
        var scene = new CompoundTag();
        scene.putLong("revision", 1);
        return scene;
    }

    @Test
    void aFieldMinedOutComesBackInAWeekOneRockAtATimeAfterADaysRest()
    {
        assertEquals(BrokenRocks.WEEK / 1000, BrokenRocks.interval(1000));
        assertEquals(1, BrokenRocks.interval(1_000_000), "never faster than a rock a tick");
        assertEquals(BrokenRocks.WEEK, BrokenRocks.interval(0), "a region with no rocks counts as one");
        var scene = scene();
        int rocks = 4;
        long step = BrokenRocks.interval(rocks), first = 100 + BrokenRocks.REST;
        // The whole field broken at once: the first is back after a day's rest, and each other one interval after the one before it.
        for (int i = 0; i < rocks; i++)
            assertTrue(BrokenRocks.breakRock(scene, i, 100, rocks));
        assertEquals(first, BrokenRocks.nextBack(scene));
        assertFalse(BrokenRocks.regrow(scene, first - 1), "nothing back before its time");
        assertTrue(BrokenRocks.regrow(scene, first));
        assertArrayEquals(new int[]{1, 2, 3}, BrokenRocks.broken(scene), "the first broken is the first back");
        assertTrue(BrokenRocks.regrow(scene, first + 2 * step));
        assertArrayEquals(new int[]{3}, BrokenRocks.broken(scene), "two more by the third interval");
        assertTrue(BrokenRocks.regrow(scene, first + 3 * step));
        assertEquals(0, BrokenRocks.broken(scene).length, "the field is whole again: a day's rest and " + BrokenRocks.WEEK + " ticks for the rest of the field");
        assertEquals(Long.MAX_VALUE, BrokenRocks.nextBack(scene));
        assertFalse(scene.contains(BrokenRocks.BROKEN) || scene.contains(BrokenRocks.BACK), "an empty list leaves nothing in the scene");
    }

    @Test
    void aRockNeverComesBackWithinADayAndQueuesBehindTheOthersWaiting()
    {
        var scene = scene();
        int rocks = 1300;
        long step = BrokenRocks.interval(rocks);
        assertTrue(step < BrokenRocks.REST, "a large field's interval is seconds, far less than the rest");
        BrokenRocks.breakRock(scene, 5, 1000, rocks);
        assertEquals(1000 + BrokenRocks.REST, BrokenRocks.nextBack(scene), "a rock just shot stays gone for a day, though the field's interval is " + step);
        BrokenRocks.regrow(scene, 1000 + BrokenRocks.REST);
        // Broken long after the field came back whole, the next waits only its own rest, not a queue left from before.
        BrokenRocks.breakRock(scene, 6, 50_000, rocks);
        // A second rock broken a tick later queues an interval behind the first; a third broken a day later rests its own day.
        BrokenRocks.breakRock(scene, 7, 50_001, rocks);
        BrokenRocks.breakRock(scene, 8, 50_000 + BrokenRocks.REST, rocks);
        assertArrayEquals(new long[]{50_000 + BrokenRocks.REST, 50_000 + BrokenRocks.REST + step, 50_000 + 2 * BrokenRocks.REST}, scene.getLongArray(BrokenRocks.BACK).orElseThrow());
        var slow = scene();
        long week = BrokenRocks.interval(4);
        BrokenRocks.breakRock(slow, 0, 0, 4);
        BrokenRocks.breakRock(slow, 1, 1, 4);
        assertArrayEquals(new long[]{BrokenRocks.REST, BrokenRocks.REST + week}, slow.getLongArray(BrokenRocks.BACK).orElseThrow(), "in a small field the interval, longer than the rest, sets the pace");
    }

    @Test
    void eachChangeRaisesTheRevisionAndARockBreaksOnce()
    {
        var scene = scene();
        assertTrue(BrokenRocks.breakRock(scene, 3, 0, 10));
        assertEquals(2, scene.getLongOr("revision", 0));
        assertFalse(BrokenRocks.breakRock(scene, 3, 5, 10), "a broken rock cannot break again");
        assertEquals(2, scene.getLongOr("revision", 0), "and nothing changed");
        assertTrue(BrokenRocks.isBroken(scene, 3) && !BrokenRocks.isBroken(scene, 4));
        BrokenRocks.regrow(scene, Long.MAX_VALUE);
        assertEquals(3, scene.getLongOr("revision", 0), "a rock coming back is a change clients are sent");
    }

    @Test
    void theStandingRocksAreEveryInstanceButTheBroken()
    {
        var instances = new ArrayList<SpaceDefinition.Body>();
        for (int i = 0; i < 5; i++)
            instances.add(new SpaceDefinition.Body("rock" + i, 3, new Vec3(i * 10, 0, 0), Vec3.ZERO, 2, -1, 0, .15, i, 0));
        var scene = scene();
        assertSame(instances, BrokenRocks.standing(scene, instances), "nothing broken, nothing copied");
        BrokenRocks.breakRock(scene, 1, 0, 5);
        BrokenRocks.breakRock(scene, 3, 0, 5);
        assertEquals(List.of("rock0", "rock2", "rock4"), BrokenRocks.standing(scene, instances).stream().map(SpaceDefinition.Body::id).toList());
    }
}
