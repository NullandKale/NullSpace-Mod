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
 * the alien block where the relative drops itself and vanilla food where it is food, and the logs are in their relative's log tags.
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
    void theFoodIsVanillaFood()
    {
        assertTrue(loot("ember_cap").contains("\"minecraft:red_mushroom\"") && !loot("ember_cap").contains("\"nullspace:ember_cap\""), "The ember cap drops a red mushroom");
        assertTrue(loot("blight_cap").contains("\"minecraft:red_mushroom\""), "The blight cap drops a red mushroom");
        assertTrue(loot("ash_cap").contains("\"minecraft:brown_mushroom\"") && loot("murk_cap").contains("\"minecraft:brown_mushroom\""), "The ash and murk caps drop brown mushrooms");
        for (var bush : new String[]{"rust_berry_bush", "frost_berry_bush", "dusk_berry_bush"})
            assertTrue(loot(bush).contains("\"minecraft:sweet_berries\"") && loot(bush).contains("\"nullspace:" + bush + "\"") && !loot(bush).contains("\"minecraft:sweet_berry_bush\""), bush + " drops sweet berries by its own age");
    }

    @Test
    void theLogsDropThemselvesAndAreInTheirRelativesLogTags()
    {
        var tags = Map.of("rustwood_log", "acacia_logs", "frostpine_log", "spruce_logs", "cinder_stem", "crimson_stems", "ghostbirch_log", "birch_logs", "blightwood_log", "oak_logs");
        for (var entry : tags.entrySet())
        {
            assertTrue(loot(entry.getKey()).contains("\"nullspace:" + entry.getKey() + "\""), entry.getKey() + " drops itself");
            for (var registry : new String[]{"block", "item"})
                assertTrue(read("/data/minecraft/tags/" + registry + "/" + entry.getValue() + ".json").getAsJsonArray("values").toString().contains("\"nullspace:" + entry.getKey() + "\""), entry.getKey() + " is in the " + registry + " tag " + entry.getValue() + ", which makes its relative's planks");
        }
    }
}
