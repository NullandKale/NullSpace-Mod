package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.gameplay.start.CrashStart;

import java.io.IOException;
import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Items;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Every planet can be escaped (docs/design/planet-resources.md, escaping a crash). From the real recipe files it works out the raw materials the
 * machines a crash breaks (Engine, Generator, Air Supply) and the Pad Computer need, and for every planet type it finds a source for each one and
 * for fuel: the crash kit by the helm, the type's ground, its ores, trees and seas, or what the mobs that walk it drop (their loot tables). A type with a material that has no source
 * fails, naming the type and the material.
 */
public final class PlanetEscapeGameTest
{
    private static final List<String> MACHINES = List.of("nullspace:engine", "nullspace:generator", "nullspace:air_supply", "nullspace:pad_computer");

    /** The raw materials a repair is counted in, and the ingredients (items or tags) that stand for each. */
    private static final Map<String, List<String>> RAW = Map.of("iron", List.of("minecraft:iron_ingot"), "copper", List.of("minecraft:copper_ingot"), "redstone", List.of("minecraft:redstone"), "stone", List.of("minecraft:cobblestone", "#nullspace:rough_stone", "#minecraft:stone_crafting_materials", "#minecraft:stone_tool_materials"), "wood", List.of("#minecraft:planks", "#minecraft:logs"), "sand", List.of("#minecraft:smelts_to_glass", "minecraft:sand"));

    private static final List<String> TYPES = List.of("desert", "ice", "lava", "ocean", "jungle", "barren", "toxic");

    private static JsonObject json(MinecraftServer server, String id) throws IOException
    {
        var resource = server.getResourceManager().getResource(Identifier.parse(id)).orElseThrow(() -> new IllegalStateException("Missing " + id));
        try (var reader = resource.openAsReader())
        {
            return JsonParser.parseReader(reader).getAsJsonObject();
        }
    }

    private static String raw(String ingredient)
    {
        for (var entry : RAW.entrySet())
            if (entry.getValue().contains(ingredient))
                return entry.getKey();
        return null;
    }

    private static List<String> ingredients(JsonObject recipe)
    {
        var out = new ArrayList<String>();
        if (recipe.has("key"))
            for (var entry : recipe.getAsJsonObject("key").entrySet())
                out.add(text(entry.getValue()));
        if (recipe.has("ingredients"))
            for (var entry : recipe.getAsJsonArray("ingredients"))
                out.add(text(entry));
        if (recipe.has("ingredient"))
            out.add(text(recipe.get("ingredient")));
        return out;
    }

    private static String text(JsonElement e)
    {
        if (e.isJsonPrimitive())
            return e.getAsString();
        if (e.isJsonArray())
            return text(e.getAsJsonArray().get(0));
        var o = e.getAsJsonObject();
        return o.has("tag") ? "#" + o.get("tag").getAsString() : o.get("item").getAsString();
    }

    /** Adds the raw materials an ingredient comes down to, following each item's crafting or smelting recipe; {@code path} guards against a cycle. */
    private static void expand(MinecraftServer server, String ingredient, Set<String> needs, Set<String> path) throws IOException
    {
        var r = raw(ingredient);
        if (r != null)
        {
            needs.add(r);
            return;
        }
        if (ingredient.startsWith("#") || !path.add(ingredient))
            throw new AssertionError("No raw material or recipe for " + ingredient + " (via " + path + ")");
        var id = Identifier.parse(ingredient);
        var recipe = json(server, id.getNamespace() + ":recipe/" + id.getPath() + ".json");
        for (var next : ingredients(recipe))
            expand(server, next, needs, path);
        path.remove(ingredient);
    }

    private static List<String> features(MinecraftServer server, String biome) throws IOException
    {
        var id = Identifier.parse(biome);
        var out = new ArrayList<String>();
        for (var step : json(server, id.getNamespace() + ":worldgen/biome/" + id.getPath() + ".json").getAsJsonArray("features"))
            for (var feature : step.getAsJsonArray())
                out.add(feature.getAsString());
        return out;
    }

    @GameTest(maxTicks = 100)
    public void everyPlanetTypeHasASourceForEverythingARepairNeeds(GameTestHelper ctx) throws IOException
    {
        var server = ctx.getLevel().getServer();
        var needs = new TreeSet<String>();
        for (var machine : MACHINES)
            expand(server, machine, needs, new HashSet<>());
        ctx.assertTrue(needs.containsAll(Set.of("iron", "copper", "redstone", "stone", "wood", "sand")), "The recipes come down to iron, copper, redstone, stone, wood and sand: " + needs);

        var kit = CrashStart.kit();

        var missing = new ArrayList<String>();
        for (var type : TYPES)
        {
            var dimension = json(server, "nullspace:dimension/surface_" + type + "_a.json");
            var biomes = new ArrayList<String>();
            for (var entry : dimension.getAsJsonObject("generator").getAsJsonObject("biome_source").getAsJsonArray("biomes"))
                biomes.add(entry.getAsJsonObject().get("biome").getAsString());
            var features = new ArrayList<String>();
            for (var biome : biomes)
                features.addAll(features(server, biome));
            // What the mobs that walk this type drop: their own loot tables, read for every one of our mobs in its spawn lists.
            var drops = new HashSet<String>();
            for (var biome : biomes)
            {
                var id = Identifier.parse(biome);
                var spawns = json(server, id.getNamespace() + ":worldgen/biome/" + id.getPath() + ".json").getAsJsonObject("attributes").getAsJsonObject("minecraft:gameplay/natural_mob_spawns");
                var monsters = spawns == null ? null : spawns.getAsJsonObject("argument").getAsJsonObject("spawns_by_category").getAsJsonArray("monster");
                if (monsters != null)
                    for (var entry : monsters)
                    {
                        var mob = Identifier.parse(entry.getAsJsonObject().get("type").getAsString());
                        if (!mob.getNamespace().equals("nullspace"))
                            continue;
                        for (var pool : json(server, "nullspace:loot_table/entities/" + mob.getPath() + ".json").getAsJsonArray("pools"))
                            for (var item : pool.getAsJsonObject().getAsJsonArray("entries"))
                            {
                                var name = item.getAsJsonObject().has("name") ? item.getAsJsonObject().get("name").getAsString() : "";
                                drops.add(switch (name)
                                {
                                    case "minecraft:raw_iron" -> "iron";
                                    case "minecraft:raw_copper" -> "copper";
                                    case "minecraft:redstone" -> "redstone";
                                    case "minecraft:sand" -> "sand";
                                    case "minecraft:stick" -> "wood";
                                    case "minecraft:coal" -> "fuel";
                                    default -> name;
                                });
                            }
                    }
            }
            var settings = json(server, "nullspace:worldgen/noise_settings/planet_" + type + ".json");
            var fluid = settings.get("default_fluid");
            String sea = fluid.isJsonObject() ? fluid.getAsJsonObject().get("Name").getAsString() : fluid.getAsString();
            boolean water = sea.equals("minecraft:water") && settings.get("sea_level").getAsInt() > -63;
            boolean airless = !List.of("ocean", "jungle").contains(type);
            String ground = json(server, "nullspace:worldgen/material_rule/planet/" + type + ".json").toString();

            var sources = new TreeMap<String, List<String>>();
            for (var need : needs)
                sources.put(need, new ArrayList<>());
            sources.put("fuel", new ArrayList<>());
            for (var ore : List.of("iron", "copper", "redstone"))
                if (features.stream().anyMatch(f -> f.contains("ore_" + ore)))
                    sources.get(ore).add("ore");
            if (kit.contains(Items.WATER_BUCKET) && kit.contains(Items.LAVA_BUCKET))
                sources.get("stone").add("kit");
            if (kit.contains(Items.OAK_SAPLING) && kit.contains(Items.DIRT))
                sources.get("wood").add("kit sapling, grown in a room with air");
            if (!airless && features.stream().anyMatch(f -> f.contains("tree")))
                sources.get("wood").add("trees");
            // An airless world's alien tree, or the lava world's huge fungus, whose stems make dark oak planks (AlienPlants).
            if (airless && features.stream().anyMatch(f -> f.startsWith("nullspace:alien/") && (f.endsWith("_tree") || f.endsWith("_fungus"))))
                sources.get("wood").add("alien trees");
            if (ground.contains("minecraft:sand") || ground.contains("minecraft:red_sand"))
                sources.get("sand").add("ground");
            if (water && features.contains("minecraft:disk_sand"))
                sources.get("sand").add("under water");
            if (features.stream().anyMatch(f -> f.contains("ore_coal")))
                sources.get("fuel").add("coal ore");
            if (sea.equals("minecraft:lava"))
                sources.get("fuel").add("lava sea");
            // Wood burns, the alien logs and the cinder stem too (AlienPlantsGameTest checks their fuel).
            if (features.stream().anyMatch(f -> f.contains("tree") || f.endsWith("_fungus")))
                sources.get("fuel").add(airless ? "alien wood" : "wood");
            for (var need : sources.keySet())
                if (drops.contains(need))
                    sources.get(need).add("our mobs");
            for (var entry : sources.entrySet())
                if (entry.getValue().isEmpty())
                    missing.add(type + " has no source of " + entry.getKey() + " " + sources);
        }
        ctx.assertTrue(missing.isEmpty(), "Every planet can be escaped: " + missing);
        ctx.succeed();
    }
}
