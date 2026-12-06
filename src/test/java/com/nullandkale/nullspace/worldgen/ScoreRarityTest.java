package com.nullandkale.nullspace.worldgen;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** Green geodes grow rarer near Sol and commoner far out: one chunk in 96 / score (docs/design/planet-farms.md#decisions). */
class ScoreRarityTest
{
    @Test
    void theChanceGrowsWithTheScoreAndNothingScoringZeroHasIt()
    {
        assertEquals(0F, ScoreRarity.chance(96, 0), "Terra and anything that is not a planet surface has no geode");
        assertEquals(0F, ScoreRarity.chance(96, -1));
        assertEquals(1F / 48, ScoreRarity.chance(96, 2), 1e-6, "Luna and Ares, score 2: one chunk in 48");
        assertEquals(1F / 12, ScoreRarity.chance(96, 8), 1e-6, "score 8: one chunk in 12");
        assertEquals(1F, ScoreRarity.chance(96, 500), "never more than every chunk");
        for (int score = 1; score < 96; score++)
            assertTrue(ScoreRarity.chance(96, score + 1) > ScoreRarity.chance(96, score), "a harder planet has more: " + score);
    }

    @Test
    void theGreenGeodeIsPlacedByScoreAtNinetySixAndTheAmethystOneKeepsItsRarity()
    {
        var geode = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream("/data/nullspace/worldgen/placed_feature/green_geode.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        var first = geode.getAsJsonArray("placement").get(0).getAsJsonObject();
        assertEquals("nullspace:score_rarity", first.get("type").getAsString());
        assertEquals(96, first.get("per").getAsInt());
        var amethyst = JsonParser.parseReader(new InputStreamReader(getClass().getResourceAsStream("/data/nullspace/worldgen/placed_feature/amethyst_geode_surface.json"), StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("minecraft:rarity_filter", amethyst.getAsJsonArray("placement").get(0).getAsJsonObject().get("type").getAsString());
        for (var placement : geode.getAsJsonArray("placement"))
            assertNotEquals("minecraft:rarity_filter", placement.getAsJsonObject().get("type").getAsString(), "the old one-in-four rarity is gone");
    }
}
