package com.nullandkale.nullspace.worldgen;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Green geodes grow rarer near Sol and commoner far out: one chunk in 192 / score (docs/design/planet-farms.md#decisions). */
class ScoreRarityTest
{
    @Test
    void theChanceGrowsWithTheScoreAndNothingScoringZeroHasIt()
    {
        assertEquals(0F, ScoreRarity.chance(192, 0), "Terra and anything that is not a planet surface has no geode");
        assertEquals(0F, ScoreRarity.chance(192, -1));
        assertEquals(1F / 96, ScoreRarity.chance(192, 2), 1e-6, "Luna and Ares, score 2: one chunk in 96");
        assertEquals(1F / 24, ScoreRarity.chance(192, 8), 1e-6, "score 8: one chunk in 24");
        assertEquals(1F, ScoreRarity.chance(192, 500), "never more than every chunk");
        for (int score = 1; score < 192; score++)
            assertTrue(ScoreRarity.chance(192, score + 1) > ScoreRarity.chance(192, score), "a harder planet has more: " + score);
    }

    @Test
    void theGreenGeodeIsPlacedByScoreAtOneNinetyTwoAndTheAmethystOneKeepsItsRarity()
    {
        var geode = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream("/data/nullspace/worldgen/placed_feature/green_geode.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        var first = geode.getAsJsonArray("placement").get(0).getAsJsonObject();
        assertEquals("nullspace:score_rarity", first.get("type").getAsString());
        assertEquals(192, first.get("per").getAsInt(), "half the 0.10.2 rate, which players found twice too many (playtest, December 12)");
        var amethyst = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream("/data/nullspace/worldgen/placed_feature/amethyst_geode_surface.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("minecraft:rarity_filter", amethyst.getAsJsonArray("placement").get(0).getAsJsonObject().get("type").getAsString());
        for (var placement : geode.getAsJsonArray("placement"))
            assertNotEquals("minecraft:rarity_filter", placement.getAsJsonObject().get("type").getAsString(), "the old one-in-four rarity is gone");
    }
}
