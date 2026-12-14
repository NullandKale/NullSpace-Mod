package com.nullandkale.nullspace.worldgen;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/**
 * Jungle worlds' ruins (the owner, after the playtest of November 26): jungle temples on jungle planets, which never had one, every 16 chunks rather than
 * the overworld's 32, and three times vanilla's mossy-cobblestone dungeons in jungle biomes. Checks the temple's structure set and biomes (the test server makes worlds without structures) and the dungeons.
 */
public final class JungleRuinsGameTest
{
    @GameTest(maxTicks = 600)
    public void jungleWorldsHaveTemplesAndThreeTimesTheDungeons(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse("nullspace:surface_jungle_a")));
        ctx.assertTrue(level != null, "The jungle planet dimension exists");
        // The test server makes its worlds without structures, so this checks the wiring: the planet temple, placed every 16 chunks, in the jungle biomes.
        var temple = level.registryAccess().lookupOrThrow(Registries.STRUCTURE).getOrThrow(ResourceKey.create(Registries.STRUCTURE, Identifier.parse("nullspace:planet_jungle_temple")));
        var set = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).getOrThrow(ResourceKey.create(Registries.STRUCTURE_SET, Identifier.parse("nullspace:planet_jungle_temples")));
        ctx.assertTrue(set.value().structures().stream().anyMatch(s -> s.structure().is(temple.key())), "The planet temple has its own structure set");
        ctx.assertTrue(set.value().placement() instanceof RandomSpreadStructurePlacement spread && spread.spacing() == 16, "Temples on jungle worlds are spaced every 16 chunks, four times the overworld's");
        var biomes = level.registryAccess().lookupOrThrow(Registries.BIOME);
        for (String name : new String[]{"jungle_jungle", "jungle_bamboo_jungle"})
            ctx.assertTrue(temple.value().biomes().contains(biomes.getOrThrow(ResourceKey.create(Registries.BIOME, Identifier.parse("nullspace:planet/" + name)))), "A temple can stand in " + name);
        for (String name : new String[]{"jungle_jungle", "jungle_bamboo_jungle", "jungle_swamp"})
        {
            var biome = biomes.getOrThrow(ResourceKey.create(Registries.BIOME, Identifier.parse("nullspace:planet/" + name)));
            var features = biome.value().getGenerationSettings().features().stream().flatMap(step -> step.stream()).map(h -> h.unwrapKey().map(k -> k.identifier().toString()).orElse("")).toList();
            ctx.assertTrue(features.contains("nullspace:monster_room_jungle") && features.contains("nullspace:monster_room_deep_jungle") && features.contains("minecraft:monster_room"), name + " has vanilla's dungeons and twice as many again: " + features.stream().filter(f -> f.contains("monster")).toList());
        }
        ctx.succeed();
    }
}
