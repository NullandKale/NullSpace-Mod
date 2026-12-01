package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;

import java.util.*;
import java.util.concurrent.Executor;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.storage.*;

/** Recreates the saved planet levels before recovery and before players receive their dimension list. */
public final class PlanetDimensions
{
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<ResourceKey<Level>, Long>> SEEDS = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("planet-seeds", server -> new java.util.HashMap<>()));

    /**
     * The difficulty score of each planet surface by dimension id ({@link GalaxyPlan#score}: type points plus hops from Sol), set at world
     * load for every landable body, Sol's fixed surfaces included. World generation reads it from its own threads, so it is a plain
     * concurrent map and never asks the galaxy ({@link com.nullandkale.nullspace.worldgen.OreRichness},
     * {@link com.nullandkale.nullspace.worldgen.SignatureOreFeature}).
     */
    private static final java.util.concurrent.ConcurrentHashMap<String, Integer> SCORES = new java.util.concurrent.ConcurrentHashMap<>();

    /** A surface's difficulty score; 0 for Terra and anything that is not a planet surface. */
    public static int score(Level level)
    {
        return SCORES.getOrDefault(level.dimension().identifier().toString(), 0);
    }

    /** A surface's danger: its score capped at 3. */
    public static int band(Level level)
    {
        return Math.min(3, score(level));
    }

    public static Long seed(ServerLevel level)
    {
        var seeds = SEEDS.existing(level.getServer());
        return seeds == null ? null : seeds.get(level.dimension());
    }

    public static void create(MinecraftServer server, Executor executor, LevelStorageSource.LevelStorageAccess storage, Map<ResourceKey<Level>, ServerLevel> levels)
    {
        var seeds = SEEDS.state(server);
        var stems = server.registryAccess().lookupOrThrow(Registries.LEVEL_STEM);
        for (var system : StarSystems.galaxy(server).systems())
            for (var body : system.bodies())
            {
                if (!body.landable())
                    continue;
                var key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(body.surface()));
                SCORES.put(key.identifier().toString(), GalaxyPlan.score(StarSystems.galaxy(server), body.id()));
                if (levels.containsKey(key))
                    continue; // Existing level generators and seeds remain unchanged.
                if (!body.surface().equals(GalaxyPlan.planetDimension(body.id())))
                    throw new IllegalStateException("Missing saved planet dimension " + body.surface());
                var prototype = stems.getValue(ResourceKey.create(Registries.LEVEL_STEM, Identifier.fromNamespaceAndPath("nullspace", GalaxyPlan.surfaceSlot(body.type(), 0))));
                if (prototype == null)
                    throw new IllegalStateException("Missing planet terrain template for " + body.type());
                // Populate this before construction: ChunkMap asks getSeed while ServerLevel is being built.
                seeds.put(key, body.seed());
                var data = new DerivedLevelData(server.getWorldData(), server.getWorldData().overworldData());
                var level = new ServerLevel(server, executor, storage, data, key, new LevelStem(prototype.type(), prototype.generator()), false, BiomeManager.obfuscateSeed(body.seed()), List.of(), false);
                level.getWorldBorder().setAbsoluteMaxSize(server.getAbsoluteMaxWorldSize());
                server.getPlayerList().addWorldborderListener(level);
                levels.put(key, level);
            }
    }

    private PlanetDimensions()
    {
    }
}
