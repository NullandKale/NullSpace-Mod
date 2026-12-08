package com.nullandkale.nullspace.content;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The alien plants' data (scripts/art/generate_alien_plants.py, docs/design/planet-resources.md#plants): each drops what its vanilla relative drops, with
 * the alien block where the relative drops itself: a bush its own berries, picked or broken, a cap itself, which makes mushroom stew, grass and ferns only
 * themselves; each log makes the vanilla planks its cut end is coloured as.
 */
class AlienPlantsDataTest
{
    private static JsonObject read(String path)
    {
        var stream = AlienPlantsDataTest.class.getResourceAsStream(path);
        assertNotNull(stream, path);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    private static String loot(String block)
    {
        return read("/data/nullspace/loot_table/blocks/" + block + ".json").toString();
    }

    @Test
    void leavesDropTheAlienSaplingAndTheRelativesSticksAndApples()
    {
        var leaves = Map.of("rustwood_leaves", "acacia_sapling", "frostpine_leaves", "spruce_sapling", "ghostbirch_leaves", "birch_sapling", "blightwood_leaves", "oak_sapling");
        for (var entry : leaves.entrySet())
        {
            String table = loot(entry.getKey());
            String sapling = entry.getKey().replace("_leaves", "_sapling");
            assertTrue(table.contains("\"nullspace:" + sapling + "\"") && !table.contains("\"minecraft:" + entry.getValue() + "\""), entry.getKey() + " drops the " + sapling + ", not vanilla's");
            assertTrue(table.contains("\"nullspace:" + entry.getKey() + "\"") && table.contains("\"minecraft:stick\""), entry.getKey() + " drops itself with shears, and sticks");
        }
        assertTrue(loot("blightwood_leaves").contains("\"minecraft:apple\""), "Blightwood, the oak's kin, drops apples: food on a Toxic world");
    }

    @Test
    void aBushDropsItsOwnBerriesPickedOrBroken()
    {
        var berries = Map.of("rust_berry_bush", "rust_berries", "frost_berry_bush", "frost_berries", "dusk_berry_bush", "dusk_berries");
        for (var entry : berries.entrySet())
        {
            String own = "\"nullspace:" + entry.getValue() + "\"", bush = "\"nullspace:" + entry.getKey() + "\"";
            String broken = loot(entry.getKey());
            String picked = read("/data/nullspace/loot_table/harvest/" + entry.getKey() + ".json").toString();
            assertTrue(broken.contains(own) && broken.contains(bush) && !broken.contains("minecraft:sweet_berr"), entry.getKey() + " drops " + entry.getValue() + " by its own age when broken: " + broken);
            assertTrue(picked.contains(own) && picked.contains(bush) && picked.contains("\"nullspace:harvest/" + entry.getKey() + "\"") && !picked.contains("minecraft:sweet_berr"), entry.getKey() + " gives " + entry.getValue() + " when picked: " + picked);
        }
    }

    @Test
    void aCapDropsItselfAndMakesMushroomStew()
    {
        var mushrooms = read("/data/minecraft/tags/item/mushrooms.json").getAsJsonArray("values").toString();
        for (var cap : new String[]{"ember_cap", "ash_cap", "blight_cap", "murk_cap"})
        {
            assertTrue(loot(cap).contains("\"nullspace:" + cap + "\"") && !loot(cap).contains("_mushroom\""), cap + " drops itself, not a vanilla mushroom");
            assertTrue(mushrooms.contains("\"nullspace:" + cap + "\""), cap + " is in the mushrooms tag, two of which make mushroom stew");
        }
    }

    @Test
    void grassAndFernsDropOnlyThemselvesWithShears()
    {
        for (var small : new String[]{"dusk_grass", "blight_grass", "frost_fern"})
            assertTrue(loot(small).contains("\"nullspace:" + small + "\"") && loot(small).contains("can_shear") && !loot(small).contains("wheat_seeds"), small + " drops itself with shears and no wheat seeds, which no airless world grows");
    }

    @Test
    void theLogsDropThemselvesAndAreInTheLogTagOfThePlanksTheirColourMatches()
    {
        var tags = Map.of("rustwood_log", "acacia_logs", "frostpine_log", "pale_oak_logs", "cinder_stem", "dark_oak_logs", "ghostbirch_log", "birch_logs", "blightwood_log", "logs_that_burn");
        for (var entry : tags.entrySet())
        {
            assertTrue(loot(entry.getKey()).contains("\"nullspace:" + entry.getKey() + "\""), entry.getKey() + " drops itself");
            for (var registry : new String[]{"block", "item"})
                assertTrue(read("/data/minecraft/tags/" + registry + "/" + entry.getValue() + ".json").getAsJsonArray("values").toString().contains("\"nullspace:" + entry.getKey() + "\""), entry.getKey() + " is in the " + registry + " tag " + entry.getValue());
        }
        for (var gone : new String[]{"oak_logs", "spruce_logs", "crimson_stems"})
            assertFalse(read("/data/minecraft/tags/item/" + gone + ".json").toString().contains("nullspace:"), "No alien log is in " + gone + " any more");
        // Bamboo planks come from no log tag: blightwood has a recipe of its own, four planks from a log as any wood gives.
        var recipe = read("/data/nullspace/recipe/bamboo_planks_from_blightwood_log.json");
        assertEquals("nullspace:blightwood_log", recipe.getAsJsonArray("ingredients").get(0).getAsString());
        assertEquals("minecraft:bamboo_planks", recipe.getAsJsonObject("result").get("id").getAsString());
        assertEquals(4, recipe.getAsJsonObject("result").get("count").getAsInt());
    }
}
