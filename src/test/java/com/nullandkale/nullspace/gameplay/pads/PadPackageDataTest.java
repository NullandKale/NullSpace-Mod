package com.nullandkale.nullspace.gameplay.pads;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The Pad Package's data (scripts/art/generate_site_loot.py, scripts/art/generate_room_loot.py, scripts/art/build-farm-art.py): found in loot, never
 * crafted (docs/design/procedural-generation.md#pad-package).
 */
class PadPackageDataTest
{
    private static final String PACKAGE = "\"nullspace:pad_package\"";

    private static JsonObject read(String path)
    {
        var stream = PadPackageDataTest.class.getResourceAsStream(path);
        assertNotNull(stream, path);
        return JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    /** Only a treasure chest holds one, one in three, so no vessel has more than one (playtest, December 7: five came out of one derelict). */
    @Test
    void itIsFoundOnlyInTreasureChests()
    {
        for (int danger = 1; danger <= 3; danger++)
        {
            var treasure = read("/data/nullspace/loot_table/site/treasure_" + danger + ".json");
            assertTrue(treasure.toString().contains(PACKAGE), "a treasure chest of danger " + danger);
            for (var pool : treasure.getAsJsonArray("pools"))
                if (pool.toString().contains(PACKAGE))
                    assertEquals(0.3333, pool.getAsJsonObject().getAsJsonArray("conditions").get(0).getAsJsonObject().get("chance").getAsDouble(), 1e-4, "one treasure chest in three");
        }
        assertFalse(read("/data/nullspace/loot_table/site/treasure_0.json").toString().contains(PACKAGE), "not the safest zones' treasure");
        assertFalse(read("/data/nullspace/loot_table/site/cargo.json").toString().contains(PACKAGE), "not a journey site's cargo");
        for (var room : new String[]{"bridge", "cargo_hold", "armory"})
            for (int tier = 0; tier <= 3; tier++)
                assertFalse(read("/data/nullspace/loot_table/site/derelict/" + room + "_" + tier + ".json").toString().contains(PACKAGE), "not a found vessel's " + room + " at tier " + tier);
    }

    @Test
    void itHasNoRecipeAndHasItsFiles()
    {
        InputStream recipe = PadPackageDataTest.class.getResourceAsStream("/data/nullspace/recipe/pad_package.json");
        assertNull(recipe, "the package is never crafted");
        read("/assets/nullspace/items/pad_package.json");
        read("/assets/nullspace/models/item/pad_package.json");
        assertNotNull(PadPackageDataTest.class.getResourceAsStream("/assets/nullspace/textures/item/pad_package.png"), "its texture");
        assertTrue(read("/assets/nullspace/lang/en_us.json").has("item.nullspace.pad_package"), "its name");
    }
}
