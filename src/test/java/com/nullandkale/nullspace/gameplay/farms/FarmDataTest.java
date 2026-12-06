package com.nullandkale.nullspace.gameplay.farms;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The farm blocks' data (scripts/art/build-farm-art.py): what they cost, when their recipes appear, and that each has its files. */
class FarmDataTest
{
    private static JsonObject read(String path)
    {
        var stream = FarmDataTest.class.getResourceAsStream(path);
        assertNotNull(stream, path);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void theLaserCostsAGreenGemBlockAndItsRecipeAppearsWithTheFirstGem()
    {
        assertTrue(read("/data/nullspace/recipe/mining_laser.json").getAsJsonObject("key").toString().contains("nullspace:green_gem_block"), "a laser takes a gem block (owner, December 5)");
        var unlock = read("/data/nullspace/advancement/recipes/farm/mining_laser.json");
        assertTrue(unlock.getAsJsonObject("criteria").toString().contains("\"nullspace:green_gem\""), "it appears in the recipe book when the first green gem is picked up");
        assertEquals("nullspace:mining_laser", unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
    }

    @Test
    void nineCharcoalMakeABlockAndABlockMakesNine()
    {
        var block = read("/data/nullspace/recipe/charcoal_block.json");
        assertEquals(3, block.getAsJsonArray("pattern").size());
        assertTrue(block.getAsJsonObject("key").toString().contains("minecraft:charcoal"));
        var back = read("/data/nullspace/recipe/charcoal_from_block.json");
        assertEquals(9, back.getAsJsonObject("result").get("count").getAsInt());
        assertTrue(read("/data/nullspace/advancement/recipes/farm/charcoal_block.json").getAsJsonObject("criteria").toString().contains("minecraft:charcoal"));
    }

    @Test
    void everyFarmBlockHasItsModelLootAndName()
    {
        var lang = read("/assets/nullspace/lang/en_us.json");
        var pickaxe = read("/data/minecraft/tags/block/mineable/pickaxe.json").getAsJsonArray("values").toString();
        for (var name : new String[]{"charcoal_block", "mining_laser"})
        {
            read("/assets/nullspace/blockstates/" + name + ".json");
            read("/assets/nullspace/models/block/" + name + ".json");
            read("/assets/nullspace/items/" + name + ".json");
            read("/data/nullspace/loot_table/blocks/" + name + ".json");
            assertTrue(lang.has("block.nullspace." + name), name);
            assertTrue(pickaxe.contains("nullspace:" + name), name + " is mined with a pickaxe");
        }
        assertTrue(lang.has("gamerule.nullspace.chunk_loaded_machines"), "the game rule has a name in the game rule screen");
    }
}
