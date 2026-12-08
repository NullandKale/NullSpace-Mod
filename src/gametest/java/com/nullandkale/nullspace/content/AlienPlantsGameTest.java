package com.nullandkale.nullspace.content;

import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.shipyard.PlantGallery;
import com.nullandkale.nullspace.gameplay.systems.PlantAir;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.BodyType;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SaplingBlock;

/**
 * The alien plants (docs/design/planet-resources.md#plants): they grow on a world of their own type, with no air, and nowhere else, not even with air; a
 * sapling grows its tree at home; their logs make their relative's vanilla planks; the gallery shows each world's plants with a grown tree.
 */
public final class AlienPlantsGameTest
{
    private static ServerLevel world(GameTestHelper ctx, String zone)
    {
        var level = ctx.getLevel().getServer().getLevel(PlanetSurfaces.dimension(ctx.getLevel().getServer(), zone));
        ctx.assertTrue(level != null, "The surface of " + zone + " exists");
        return level;
    }

    @GameTest(maxTicks = 200)
    public void alienPlantsGrowOnlyOnAWorldOfTheirOwnTypeWithAirOrWithout(GameTestHelper ctx)
    {
        var luna = world(ctx, "sol_luna");
        var ares = world(ctx, "sol_ares");
        var terra = ctx.getLevel().getServer().overworld();
        ctx.assertTrue(AlienPlants.type(luna) == BodyType.BARREN && AlienPlants.type(ares) == BodyType.DESERT && AlienPlants.type(terra) == BodyType.OCEAN, "Luna is a Barren world, Ares a Desert one, Terra an Ocean one: " + AlienPlants.type(luna) + ", " + AlienPlants.type(ares) + ", " + AlienPlants.type(terra));
        var at = BlockPos.ZERO.above(120);
        for (var kind : AlienPlants.KINDS)
            for (var block : kind.bush() != null ? List.of(kind.sapling(), kind.bush()) : List.of(kind.sapling()))
            {
                ctx.assertTrue(PlantAir.starved(terra, at, block.defaultBlockState()), "No alien plant grows on Terra, air or not: " + block);
                ctx.assertTrue(!PlantAir.starved(kind.home() == BodyType.BARREN ? luna : ares, at, block.defaultBlockState()) == (kind.home() == BodyType.BARREN || kind.home() == BodyType.DESERT), "Of Luna and Ares, a plant grows only on its own: " + block);
            }
        // Terra has air, and vanilla plants grow there; an alien plant does not.
        ctx.assertTrue(PlantAir.canGrow(terra, at) && !AlienPlants.atHome(terra, (AlienPlants.Alien) AlienPlants.GHOSTBIRCH_SAPLING), "Terra has air, and is still no home for a ghostbirch");
        ctx.assertTrue(!PlantAir.starved(luna, at, AlienPlants.GHOSTBIRCH_SAPLING.defaultBlockState()) && !PlantAir.starved(luna, at, AlienPlants.DUSK_BERRY_BUSH.defaultBlockState()), "Barren plants grow on Luna, which has no air");
        ctx.assertTrue(PlantAir.starved(ares, at, AlienPlants.GHOSTBIRCH_SAPLING.defaultBlockState()) && PlantAir.starved(terra, at, AlienPlants.GHOSTBIRCH_SAPLING.defaultBlockState()), "A Barren plant grows on no other world: not on Ares, not on Terra with its air");
        ctx.assertTrue(!PlantAir.starved(ares, at, AlienPlants.RUSTWOOD_SAPLING.defaultBlockState()) && PlantAir.starved(luna, at, AlienPlants.RUSTWOOD_SAPLING.defaultBlockState()), "A Desert plant grows on Ares and not on Luna");
        ctx.assertTrue(PlantAir.starved(luna, at, Blocks.OAK_SAPLING.defaultBlockState()), "A vanilla sapling still needs air on Luna");
        ctx.assertTrue(!PlantAir.starved(luna, at, AlienPlants.GHOSTBIRCH_LEAVES.defaultBlockState()), "Leaves are not growing plants: they decay anywhere, as vanilla's do");
        ctx.succeed();
    }

    @GameTest(maxTicks = 400)
    public void aSaplingTakesBoneMealAndGrowsItsTreeOnlyAtHome(GameTestHelper ctx)
    {
        var luna = world(ctx, "sol_luna");
        var ares = world(ctx, "sol_ares");
        // A gravel shelf high over each world's ground, where the test owns the sky.
        var pos = new BlockPos(1_976_008, 240, 1_976_008);
        for (var level : List.of(luna, ares))
        {
            level.getChunk(pos.getX() >> 4, pos.getZ() >> 4);
            for (var at : BlockPos.betweenClosed(pos.offset(-4, 0, -4), pos.offset(4, 12, 4)))
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
            level.setBlock(pos.below(), Blocks.GRAVEL.defaultBlockState(), 2);
            level.setBlock(pos, AlienPlants.GHOSTBIRCH_SAPLING.defaultBlockState(), 2);
        }
        var meal = new ItemStack(Items.BONE_MEAL, 4);
        ctx.assertTrue(!BoneMealItem.growCrop(meal, ares, pos) && meal.getCount() == 4 && ares.getBlockState(pos).is(AlienPlants.GHOSTBIRCH_SAPLING), "Bone meal does nothing to a ghostbirch on Ares, and is kept");
        ctx.assertTrue(BoneMealItem.growCrop(meal, luna, pos) && meal.getCount() == 3, "Bone meal takes on a ghostbirch on Luna, its home with no air");
        var sapling = (SaplingBlock) AlienPlants.GHOSTBIRCH_SAPLING;
        if (luna.getBlockState(pos).is(AlienPlants.GHOSTBIRCH_SAPLING))
            sapling.advanceTree(luna, pos, luna.getBlockState(pos).setValue(SaplingBlock.STAGE, 1), RandomSource.create(7));
        ctx.assertTrue(luna.getBlockState(pos).is(AlienPlants.GHOSTBIRCH_LOG) && luna.getBlockState(pos.above(3)).is(AlienPlants.GHOSTBIRCH_LOG), "The sapling grew a ghostbirch of its own logs: " + luna.getBlockState(pos) + ", " + luna.getBlockState(pos.above(3)));
        int leaves = 0;
        for (var at : BlockPos.betweenClosed(pos.offset(-3, 0, -3), pos.offset(3, 10, 3)))
            leaves += luna.getBlockState(at).is(AlienPlants.GHOSTBIRCH_LEAVES) ? 1 : 0;
        ctx.assertTrue(leaves > 10 && luna.getBlockState(pos.below()).is(Blocks.GRAVEL), "It has its own leaves and left the ground under it as it was: " + leaves + " leaves on " + luna.getBlockState(pos.below()));
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theLogsAreLogsAndMakeTheirRelativesPlanks(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var logs = List.of(new Object[]{AlienPlants.RUSTWOOD_LOG, Items.ACACIA_PLANKS}, new Object[]{AlienPlants.FROSTPINE_LOG, Items.SPRUCE_PLANKS}, new Object[]{AlienPlants.CINDER_STEM, Items.CRIMSON_PLANKS}, new Object[]{AlienPlants.GHOSTBIRCH_LOG, Items.BIRCH_PLANKS}, new Object[]{AlienPlants.BLIGHTWOOD_LOG, Items.OAK_PLANKS});
        for (var pair : logs)
        {
            var log = (net.minecraft.world.level.block.Block) pair[0];
            ctx.assertTrue(log.defaultBlockState().is(BlockTags.LOGS) && new ItemStack(log).is(ItemTags.LOGS), log + " is a log");
            var input = CraftingInput.of(1, 1, List.of(new ItemStack(log)));
            var recipe = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level);
            ctx.assertTrue(recipe.isPresent() && recipe.get().value().assemble(input).is((net.minecraft.world.item.Item) pair[1]) && recipe.get().value().assemble(input).getCount() == 4, log + " makes four " + pair[1] + ": " + recipe.map(r -> r.value().assemble(input).toString()).orElse("no recipe"));
        }
        for (var kind : AlienPlants.KINDS)
            if (kind.home() != BodyType.LAVA)
                ctx.assertTrue(kind.crown().defaultBlockState().is(BlockTags.LEAVES) && kind.sapling().defaultBlockState().is(BlockTags.SAPLINGS), kind.name() + " has leaves and a sapling in vanilla's tags");
        ctx.assertTrue(AlienPlants.CINDER_WART_BLOCK.defaultBlockState().is(BlockTags.WART_BLOCKS) && AlienPlants.CINDER_WART_BLOCK.defaultBlockState().is(BlockTags.MINEABLE_WITH_HOE), "The cinder wart is a wart block, taken with a hoe");
        ctx.succeed();
    }

    @GameTest(maxTicks = 600)
    public void thePlantGalleryShowsEveryWorldsPlantsWithItsTreeGrown(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var built = PlantGallery.build(server);
        ctx.assertTrue(built.trees().size() == AlienPlants.KINDS.size(), "A plot for each airless world: " + built.trees().size());
        for (int i = 0; i < AlienPlants.KINDS.size(); i++)
        {
            var kind = AlienPlants.KINDS.get(i);
            var base = built.trees().get(i);
            int logs = 0, crown = 0;
            for (var at : BlockPos.betweenClosed(base.offset(-5, 0, -5), base.offset(5, 16, 5)))
            {
                logs += level.getBlockState(at).is(kind.log()) ? 1 : 0;
                crown += level.getBlockState(at).is(kind.crown()) ? 1 : 0;
            }
            ctx.assertTrue(level.getBlockState(base).is(kind.log()) && logs >= 4, kind.name() + "'s tree grew from its own stem or logs: " + level.getBlockState(base) + ", " + logs + " in all");
            ctx.assertTrue(crown > 5, kind.name() + "'s tree has its own leaves or wart: " + crown);
        }
        int shown = 0;
        for (var kind : AlienPlants.KINDS)
            shown += kind.blocks().size() + (kind.bush() != null ? 1 : 0);
        ctx.assertTrue(built.shown().size() == shown && built.shown().stream().allMatch(at -> level.getBlockState(at).getBlock() instanceof AlienPlants.Alien), "Every alien block stands in a front row, the bushes young and ripe: " + built.shown().size() + " of " + shown);
        var again = PlantGallery.build(server);
        ctx.assertTrue(again.origin().equals(built.origin()) && level.getBlockState(again.trees().getFirst()).is(AlienPlants.KINDS.getFirst().log()), "A second build replaces the first in the same place");
        ctx.succeed();
    }
}
