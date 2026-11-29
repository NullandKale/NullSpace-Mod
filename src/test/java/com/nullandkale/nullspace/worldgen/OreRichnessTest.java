package com.nullandkale.nullspace.worldgen;

import net.minecraft.util.RandomSource;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class OreRichnessTest
{
    @Test
    void terraKeepsItsOreWhereVanillaPutsIt()
    {
        var random = RandomSource.create(7);
        for (int i = 0; i < 200; i++)
            assertEquals(37, OreRichness.lifted(0, 37, 90, random), "a score of 0 never lifts a vein");
    }

    @Test
    void theLiftIsHalfTheOldBandsAndFollowsTheScore()
    {
        assertEquals(0, OreRichness.lift(0));
        assertEquals(8, OreRichness.lift(1));
        assertEquals(16, OreRichness.lift(2));
        assertEquals(24, OreRichness.lift(3), "Half the old farthest band's 48");
        assertEquals(24, OreRichness.lift(9), "No score lifts a vein further");
        for (int score = 1; score <= 3; score++)
            assertTrue(OreRichness.lift(score) > OreRichness.lift(score - 1));
    }

    @Test
    void veinsRiseTowardTheSurfaceButNeverBreakThroughItOrSinkBack()
    {
        var random = RandomSource.create(11);
        for (int score = 1; score <= 4; score++)
        {
            int highest = Integer.MIN_VALUE;
            for (int i = 0; i < 2000; i++)
            {
                int y = OreRichness.lifted(score, 20, 120, random);
                assertTrue(y >= 20, "never lower than the vanilla height");
                assertTrue(y <= 120 - 3, "never into the open air: " + y);
                assertTrue(y <= 20 + OreRichness.lift(score), "never more than the score's lift: " + y);
                highest = Math.max(highest, y);
            }
            assertTrue(highest > 20 + OreRichness.lift(score) / 2, "score " + score + " lifts veins a good way");
        }
        for (int i = 0; i < 200; i++)
            assertEquals(100, OreRichness.lifted(3, 100, 101, random), "a vein already above the cover is left alone");
    }

    @Test
    void signatureVeinsGrowAQuarterPerPointOfScore()
    {
        assertEquals(9, OreRichness.veinSize(9, 0), "Terra-sized at a score of 0");
        assertEquals(11, OreRichness.veinSize(9, 1));
        assertEquals(14, OreRichness.veinSize(9, 2), "Ares, a desert in Sol, scores 2: 1.5 times");
        assertEquals(23, OreRichness.veinSize(9, 6), "2.5 times at a score of 6");
        assertEquals(64, OreRichness.veinSize(40, 9), "Never past the largest vein Minecraft allows");
    }
}
