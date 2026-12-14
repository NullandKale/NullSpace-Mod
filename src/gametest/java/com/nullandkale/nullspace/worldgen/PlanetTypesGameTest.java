package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.AlienPlants;

import java.util.List;
import java.util.Map;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * A visit to each planet type's terrain (docs/design/planet-resources.md): the airless types grow none of vanilla's plants, only their own alien plants,
 * the breathable types keep theirs, and each type's signature ores are there. Generates a patch of every type's template surface.
 */
public final class PlanetTypesGameTest
{
    private static final Map<String, List<Block>> SIGNATURE = Map.of("desert", List.of(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE, Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE), "ice", List.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE, Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE), "lava", List.of(Blocks.ANCIENT_DEBRIS, Blocks.NETHER_QUARTZ_ORE, Blocks.NETHER_GOLD_ORE, Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE), "ocean", List.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE), "jungle", List.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE), "barren", List.of(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE, Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE), "toxic", List.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE, Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE));

    private static final List<String> BREATHABLE = List.of("ocean", "jungle");

    /** A growing thing: flowers, grass, crops, saplings, mushrooms, cactus, cane, vines, kelp, leaves and logs. */
    private static boolean plant(BlockState state)
    {
        var block = state.getBlock();
        return block instanceof VegetationBlock || block instanceof CactusBlock || block instanceof SugarCaneBlock || block instanceof VineBlock || block instanceof GrowingPlantBlock || block instanceof GlowLichenBlock || state.is(BlockTags.LEAVES) || state.is(BlockTags.LOGS);
    }

    @GameTest(maxTicks = 100)
    public void airlessTypesGrowNothingAndEveryTypeGeneratesSomeSignatureOre(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var report = new StringBuilder();
        for (var type : SIGNATURE.keySet())
        {
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse("nullspace:surface_" + type + "_a")));
            ctx.assertTrue(level != null, "The " + type + " template surface exists");
            int plants = 0, alien = 0, signature = 0;
            for (int cx = 0; cx < 4; cx++)
                for (int cz = 0; cz < 4; cz++)
                    level.getChunk(cx, cz);
            for (int x = 0; x < 64; x++)
                for (int z = 0; z < 64; z++)
                {
                    int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                    for (int y = level.getMinY(); y <= top; y++)
                    {
                        var state = level.getBlockState(new BlockPos(x, y, z));
                        if (state.getBlock() instanceof AlienPlants.Alien)
                            alien++;
                        else if (plant(state))
                            plants++;
                        else if (SIGNATURE.get(type).contains(state.getBlock()))
                            signature++;
                    }
                }
            report.append(type).append(": plants ").append(plants).append(", alien plants ").append(alien).append(", signature ore blocks ").append(signature).append("; ");
            if (BREATHABLE.contains(type))
                ctx.assertTrue(plants > 0, type + " has air and keeps its plants: " + report);
            else
                ctx.assertTrue(plants == 0 && alien > 0, type + " has no air and grows none of vanilla's plants, only its own alien plants: " + report);
            ctx.assertTrue(signature > 0, type + " has its signature ores: " + report);
        }
        NullSpace.LOGGER.info("Planet types: {}", report);
        ctx.succeed();
    }

    @GameTest(maxTicks = 200)
    public void everySignatureOreFamilyPlacesItsOwnBlocksInAControlledHost(GameTestHelper ctx)
    {
        // Natural samples can miss rare ores or an entire mountain biome. Exercise each
        // registered feature separately, then inspect actual output rather than place()'s flag.
        var families = Map.of("ore_gold", List.of(Blocks.GOLD_ORE, Blocks.DEEPSLATE_GOLD_ORE), "ore_copper_small", List.of(Blocks.COPPER_ORE, Blocks.DEEPSLATE_COPPER_ORE), "ore_diamond_small", List.of(Blocks.DIAMOND_ORE, Blocks.DEEPSLATE_DIAMOND_ORE), "ore_lapis", List.of(Blocks.LAPIS_ORE, Blocks.DEEPSLATE_LAPIS_ORE), "ore_ancient_debris_large", List.of(Blocks.ANCIENT_DEBRIS), "ore_quartz", List.of(Blocks.NETHER_QUARTZ_ORE), "ore_nether_gold", List.of(Blocks.NETHER_GOLD_ORE), "ore_redstone", List.of(Blocks.REDSTONE_ORE, Blocks.DEEPSLATE_REDSTONE_ORE), "ore_emerald", List.of(Blocks.EMERALD_ORE, Blocks.DEEPSLATE_EMERALD_ORE), "ore_iron", List.of(Blocks.IRON_ORE, Blocks.DEEPSLATE_IRON_ORE));
        var level = ctx.getLevel();
        var center = ctx.absolutePos(new BlockPos(32, 80, 32));
        var min = center.offset(-12, -12, -12);
        var max = center.offset(12, 12, 12);
        for (var family : families.entrySet())
        {
            boolean nether = family.getValue().contains(Blocks.ANCIENT_DEBRIS) || family.getValue().contains(Blocks.NETHER_QUARTZ_ORE) || family.getValue().contains(Blocks.NETHER_GOLD_ORE);
            var host = (nether ? Blocks.NETHERRACK : Blocks.STONE).defaultBlockState();
            for (var at : BlockPos.betweenClosed(min, max))
                level.setBlock(at, host, 18);
            var feature = level.registryAccess().lookupOrThrow(Registries.FEATURE).getValue(Identifier.parse("nullspace:signature/" + family.getKey()));
            ctx.assertTrue(feature != null, "Registered signature feature: " + family.getKey());
            for (int seed = 0; seed < 8; seed++)
                feature.place(level, level.getChunkSource().getGenerator(), RandomSource.create(8319 + seed), center);
            long ores = BlockPos.betweenClosedStream(min, max).filter(at -> family.getValue().contains(level.getBlockState(at).getBlock())).count();
            ctx.assertTrue(ores > 0, "The " + family.getKey() + " feature actually places its own ore, not another family's");
        }
        for (var at : BlockPos.betweenClosed(min, max))
            level.setBlock(at, Blocks.AIR.defaultBlockState(), 18);
        ctx.succeed();
    }

}
