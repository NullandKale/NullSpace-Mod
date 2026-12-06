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
    void aTreeFarmCostsOneGemADroneNoneAndBothAppearWithTheFirstGem()
    {
        assertTrue(read("/data/nullspace/recipe/tree_farm.json").getAsJsonObject("key").toString().contains("\"nullspace:green_gem\""), "a tree farm takes one gem (owner, December 5)");
        assertFalse(read("/data/nullspace/recipe/drone.json").toString().contains("green_gem"), "a drone takes none");
        for (var name : new String[]{"tree_farm", "drone"})
        {
            var unlock = read("/data/nullspace/advancement/recipes/farm/" + name + ".json");
            assertTrue(unlock.getAsJsonObject("criteria").toString().contains("\"nullspace:green_gem\""), name + " appears with the first green gem");
            assertEquals("nullspace:" + name, unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
        }
        read("/assets/nullspace/items/drone.json");
        read("/assets/nullspace/models/item/drone.json");
        var lang = read("/assets/nullspace/lang/en_us.json");
        assertTrue(lang.has("item.nullspace.drone") && lang.has("entity.nullspace.drone"), "the drone has its names");
        assertNotNull(FarmDataTest.class.getResourceAsStream("/assets/nullspace/textures/entity/drone.png"), "and its own skin");
    }

    @Test
    void aCargoScoopCostsOneGemAndAppearsWithTheFirstGem()
    {
        var recipe = read("/data/nullspace/recipe/cargo_scoop.json");
        assertTrue(recipe.getAsJsonObject("key").toString().contains("\"nullspace:green_gem\""), "a scoop takes one gem (owner, December 5)");
        assertNotEquals(read("/data/nullspace/recipe/tree_farm.json").getAsJsonArray("pattern"), recipe.getAsJsonArray("pattern"), "and its own shape, not the tree farm's");
        var unlock = read("/data/nullspace/advancement/recipes/farm/cargo_scoop.json");
        assertTrue(unlock.getAsJsonObject("criteria").toString().contains("\"nullspace:green_gem\""), "it appears with the first green gem");
        assertEquals("nullspace:cargo_scoop", unlock.getAsJsonObject("rewards").getAsJsonArray("recipes").get(0).getAsString());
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
        for (var name : new String[]{"charcoal_block", "mining_laser", "tree_farm", "cargo_scoop"})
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
