package com.nullandkale.nullspace.worldgen;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The generated planet data ({@code scripts/art/generate_planet_surfaces.py}) against the planet design (docs/design/planet-resources.md): every
 * type can be escaped (iron, copper, redstone and coal ore in every type's biomes, and sand in its ground, under its water or from its crews), every
 * type has signature ores, and airless types grow none of vanilla's plants, only their own alien plants (scripts/art/generate_alien_plants.py).
 */
class PlanetSurfacesDataTest
{
    private static final Map<String, List<String>> BIOMES = Map.of("desert", List.of("desert", "badlands", "eroded_badlands", "wooded_badlands"), "ice", List.of("ice_spikes", "frozen_peaks", "snowy_slopes", "frozen_ocean"), "lava", List.of("basalt_deltas", "soul_sand_valley"), "ocean", List.of("deep_ocean", "warm_ocean", "mushroom_fields"), "jungle", List.of("jungle", "bamboo_jungle", "swamp"), "barren", List.of("stony_peaks", "stony_shore"), "toxic", List.of("swamp", "mangrove_swamp", "dripstone_caves"));

    private static final Set<String> BREATHABLE = Set.of("ocean", "jungle");

    private static final List<String> PLANT_WORDS = List.of("roots", "fungus", "vines", "sprouts", "mushroom", "lichen", "flower", "grass", "tree", "bamboo", "cactus", "cane", "pumpkin", "melon", "bush", "kelp", "seagrass", "moss");

    private static JsonObject json(String path) throws IOException
    {
        var in = PlanetSurfacesDataTest.class.getResourceAsStream("/data/nullspace/" + path);
        assertNotNull(in, "Missing " + path);
        try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8))
        {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static List<String> features(String type) throws IOException
    {
        var out = new ArrayList<String>();
        for (var biome : BIOMES.get(type))
            for (var step : json("worldgen/biome/planet/" + type + "_" + biome + ".json").getAsJsonArray("features"))
                for (var feature : step.getAsJsonArray())
                    out.add(feature.getAsString());
        return out;
    }

    @Test
    void everyTypeHasTheOresARepairNeedsAndSandSomewhere() throws IOException
    {
        for (var type : BIOMES.keySet())
        {
            var features = features(type);
            for (var ore : List.of("ore_iron", "ore_copper", "ore_redstone", "ore_coal"))
                assertTrue(features.stream().anyMatch(f -> f.contains(ore)), type + " has " + ore + ": a crash there can be repaired");
            String ground = json("worldgen/material_rule/planet/" + type + ".json").toString();
            var settings = json("worldgen/noise_settings/planet_" + type + ".json");
            var fluid = settings.get("default_fluid");
            String fluidName = fluid.isJsonObject() ? fluid.getAsJsonObject().get("Name").getAsString() : fluid.getAsString();
            boolean water = fluidName.equals("minecraft:water") && settings.get("sea_level").getAsInt() > -63;
            boolean sand = ground.contains("minecraft:sand") || ground.contains("minecraft:red_sand") || water && features.contains("minecraft:disk_sand");
            assertTrue(sand || !BREATHABLE.contains(type), type + " has sand in its ground or under its water; only an airless type may rely on its crews for it");
        }
    }

    @Test
    void everyTypeHasSignatureOresWhoseVeinsGrowWithTheScore() throws IOException
    {
        for (var type : BIOMES.keySet())
        {
            var signatures = features(type).stream().filter(f -> f.startsWith("nullspace:signature/")).distinct().toList();
            assertFalse(signatures.isEmpty(), type + " has signature ores");
            var required = switch (type)
            {
                case "desert" -> List.of("ore_gold", "ore_copper");
                case "ice" -> List.of("ore_diamond", "ore_lapis");
                case "lava" -> List.of("ore_gold", "ore_quartz", "ore_ancient_debris");
                case "ocean" -> List.of("ore_copper");
                case "jungle" -> List.of("ore_iron");
                case "barren" -> List.of("ore_redstone", "ore_emerald");
                case "toxic" -> List.of("ore_copper", "ore_lapis");
                default -> throw new AssertionError("Unknown planet type " + type);
            };
            for (var family : required)
                assertTrue(signatures.stream().anyMatch(id -> id.startsWith("nullspace:signature/" + family)), type + " must wire every signature family: " + family);

            for (var placed : signatures)
            {
                var name = placed.substring("nullspace:".length());
                var feature = json("worldgen/placed_feature/" + name + ".json").get("feature").getAsString();
                assertEquals("nullspace:signature_ore", json("worldgen/feature/" + feature.substring("nullspace:".length()) + ".json").get("type").getAsString(), placed + " grows with the score");
            }
        }
    }

    /** Each airless type's alien plants, as the biomes list them: a tree (a fungus on a lava world) and its small plants. */
    private static final Map<String, List<String>> ALIEN = Map.of("desert", List.of("rustwood_tree", "rust_berry_bush", "rust_bramble"), "ice", List.of("frostpine_tree", "frost_berry_bush", "frost_fern"), "lava", List.of("cinder_fungus", "cinder_roots", "ember_cap", "ash_cap"), "barren", List.of("ghostbirch_tree", "dusk_berry_bush", "dusk_grass"), "toxic", List.of("blightwood_tree", "blight_cap", "murk_cap", "blight_grass"));

    @Test
    void airlessTypesGrowOnlyTheirOwnAlienPlants() throws IOException
    {
        for (var type : BIOMES.keySet())
        {
            if (BREATHABLE.contains(type))
                continue;
            var features = features(type);
            for (var feature : features)
                if (PLANT_WORDS.stream().anyMatch(feature::contains))
                    assertTrue(feature.startsWith("nullspace:alien/") && ALIEN.get(type).contains(feature.substring("nullspace:alien/".length())), type + " is airless and grows only its own alien plants, but lists " + feature);
            for (var plant : ALIEN.get(type))
            {
                assertTrue(features.contains("nullspace:alien/" + plant), type + " grows its " + plant);
                var placed = json("worldgen/placed_feature/alien/" + plant + ".json");
                String feature = placed.get("feature").getAsString();
                assertTrue(feature.startsWith("nullspace:"), plant + " places our own feature: " + feature);
                json("worldgen/feature/" + feature.substring("nullspace:".length()) + ".json");
            }
        }
    }
}
