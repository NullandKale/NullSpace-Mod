package com.nullandkale.nullspace.worldgen.ships;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.SpaceMaterials;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.shipyard.TestbedStock;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** The endgame testbed ship: one deck, its farm, pen, lava farm and vault, and the chests the shipyard stocks. */
public final class EndgameTestbedGameTest
{
    private static long count(ShipBlueprints.Preset preset, Predicate<BlockState> what)
    {
        return ShipBlueprints.blocks(preset).values().stream().filter(what).count();
    }

    @GameTest(maxTicks = 100)
    public void theTestbedIsOneDeckWithAFarmAPenALavaFarmAndAVaultAndItsAnimalsAndChestsAreMarked(GameTestHelper ctx)
    {
        var preset = ShipBlueprints.get("endgame_testbed");
        ctx.assertTrue(preset.decks() == 1 && preset.width() <= 32 && preset.height() <= 32 && preset.depth() <= 32, "One deck inside the ship envelope: " + preset.size());
        ctx.assertTrue(preset.planned(), "The testbed is a planned ship, so its rooms' entities and stock are placed");
        ctx.assertTrue(count(preset, s -> s.is(Blocks.WHEAT)) >= 6 && count(preset, s -> s.is(Blocks.CARROTS)) >= 6, "Wheat and carrots grow");
        ctx.assertTrue(count(preset, s -> s.is(Blocks.COCOA)) >= 8, "Cocoa pods grow on jungle logs: " + count(preset, s -> s.is(Blocks.COCOA)));
        ctx.assertTrue(count(preset, s -> s.is(Blocks.SUGAR_CANE)) >= 6, "Sugar cane grows");
        ctx.assertTrue(count(preset, s -> s.is(Blocks.LAVA)) >= 3 && count(preset, s -> s.is(Blocks.POINTED_DRIPSTONE)) >= 3 && count(preset, s -> s.is(Blocks.LAVA_CAULDRON)) >= 3, "A lava farm: lava over dripstone over a cauldron, three times");
        ctx.assertTrue(count(preset, s -> s.is(Blocks.ENCHANTING_TABLE)) == 1 && count(preset, s -> s.is(Blocks.BOOKSHELF)) >= 15, "An enchanting table with fifteen bookshelves: " + count(preset, s -> s.is(Blocks.BOOKSHELF)));
        ctx.assertTrue(count(preset, s -> s.is(Blocks.BREWING_STAND)) >= 2 && count(preset, s -> s.is(Blocks.ANVIL)) >= 1 && count(preset, s -> s.is(Blocks.SMITHING_TABLE)) == 1, "Brewing, an anvil and a smithing table");
        ctx.assertTrue(count(preset, s -> s.is(ModBlocks.GENERATOR)) >= 1 && count(preset, s -> s.is(ModBlocks.AIR_SUPPLY)) >= 4 && count(preset, s -> s.is(ModBlocks.COMPUTER)) == 1, "Power, air and a helm");
        var points = ShipBlueprints.points(preset);
        long chickens = points.stream().filter(p -> p.name().equals("animal") && p.argument().equals("chicken")).count();
        long others = points.stream().filter(p -> p.name().equals("animal") && !p.argument().equals("chicken")).count();
        ctx.assertTrue(chickens >= 6 && others >= 6, "Chickens and the other animals are marked: " + chickens + " and " + others);
        for (var kind : TestbedStock.KINDS)
            ctx.assertTrue(points.stream().anyMatch(p -> p.name().equals("stock") && p.argument().equals(kind)), "A chest of " + kind + " is marked");
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void everyKindOfStockFitsAChestAndFillsOne(GameTestHelper ctx)
    {
        for (var kind : TestbedStock.KINDS)
            if (!kind.equals("treasure"))
                ctx.assertTrue(!TestbedStock.items(kind).isEmpty() && TestbedStock.items(kind).size() <= 27, kind + " is between one and 27 stacks: " + TestbedStock.items(kind).size());
        var level = ctx.getLevel();
        var at = new BlockPos(1, 2, 1);
        ctx.setBlock(at, Blocks.CHEST);
        var abs = ctx.absolutePos(at);
        ctx.assertTrue(TestbedStock.fill(level, abs, "gear") && contains((Container) level.getBlockEntity(abs), Items.NETHERITE_SWORD) && contains((Container) level.getBlockEntity(abs), Items.ELYTRA) && contains((Container) level.getBlockEntity(abs), Items.TOTEM_OF_UNDYING), "The gear chest holds netherite, an elytra and totems");
        boolean gems = false;
        for (int page = 1; page <= TestbedStock.SPACE_CHESTS; page++)
        {
            ctx.assertTrue(TestbedStock.fill(level, abs, "space" + page), "Space chest " + page + " is filled");
            gems |= contains((Container) level.getBlockEntity(abs), SpaceMaterials.GREEN_GEM);
        }
        ctx.assertTrue(gems, "A space chest holds green gems");
        ctx.assertTrue(TestbedStock.fill(level, abs, "fuel") && contains((Container) level.getBlockEntity(abs), Items.LAVA_BUCKET) && contains((Container) level.getBlockEntity(abs), Items.COAL_BLOCK) && contains((Container) level.getBlockEntity(abs), FarmBlocks.CHARCOAL_BLOCK.asItem()), "The fuel chest holds lava, coal and charcoal blocks for the Tree Farm");
        ctx.assertTrue(TestbedStock.fill(level, abs, "materials") && contains((Container) level.getBlockEntity(abs), Items.TNT), "The materials chest holds TNT for the Mining Laser");
        ctx.assertTrue(TestbedStock.fill(level, abs, "seeds") && contains((Container) level.getBlockEntity(abs), Items.JUNGLE_SAPLING) && contains((Container) level.getBlockEntity(abs), Items.OAK_SAPLING), "The seeds chest holds saplings for the Tree Farm");
        ctx.assertTrue(TestbedStock.fill(level, abs, "treasure"), "The treasure chest takes the vessel treasure table");
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theSpaceChestsHoldEveryItemOfThisMod(GameTestHelper ctx)
    {
        var all = TestbedStock.everything();
        ctx.assertTrue(all.size() <= 27 * TestbedStock.SPACE_CHESTS, "Every item of this mod fits the space chests: " + all.size() + " items for " + 27 * TestbedStock.SPACE_CHESTS + " slots");
        var held = new HashSet<Item>();
        for (int page = 1; page <= TestbedStock.SPACE_CHESTS; page++)
            TestbedStock.items("space" + page).forEach(stack -> held.add(stack.getItem()));
        for (var item : BuiltInRegistries.ITEM)
            if (BuiltInRegistries.ITEM.getKey(item).getNamespace().equals("nullspace"))
                ctx.assertTrue(held.contains(item), "The space chests hold " + BuiltInRegistries.ITEM.getKey(item));
        ctx.assertTrue(held.contains(FarmBlocks.DRONE_BAY.asItem()) && held.contains(FarmBlocks.TREE_FARM.asItem()) && held.contains(FarmBlocks.MINING_LASER.asItem()) && held.contains(FarmBlocks.DRONE_ITEM), "The farm machines and drones are among them");
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void theVaultHasTheDroneBayInTheHullWithDronesAndAChest(GameTestHelper ctx)
    {
        var preset = ShipBlueprints.get("endgame_testbed");
        var blocks = ShipBlueprints.blocks(preset);
        var bays = blocks.entrySet().stream().filter(e -> e.getValue().is(FarmBlocks.DRONE_BAY)).map(Map.Entry::getKey).toList();
        ctx.assertTrue(bays.size() == 1, "One Drone Bay: " + bays.size());
        var bay = bays.getFirst();
        long chests = Arrays.stream(Direction.values()).filter(side -> blocks.getOrDefault(bay.relative(side), Blocks.AIR.defaultBlockState()).is(Blocks.CHEST)).count();
        ctx.assertTrue(chests >= 1, "A chest touches the bay to take what its drones bring: " + chests);
        // Set into the hull: on one side nothing stands between it and the edge of the ship, so its drones launch into space.
        int minX = blocks.keySet().stream().mapToInt(BlockPos::getX).min().orElseThrow(), maxX = blocks.keySet().stream().mapToInt(BlockPos::getX).max().orElseThrow();
        int minY = blocks.keySet().stream().mapToInt(BlockPos::getY).min().orElseThrow(), maxY = blocks.keySet().stream().mapToInt(BlockPos::getY).max().orElseThrow();
        int minZ = blocks.keySet().stream().mapToInt(BlockPos::getZ).min().orElseThrow(), maxZ = blocks.keySet().stream().mapToInt(BlockPos::getZ).max().orElseThrow();
        boolean open = false;
        for (var side : Direction.values())
        {
            boolean clear = true;
            for (var at = bay.relative(side); clear && at.getX() >= minX && at.getX() <= maxX && at.getY() >= minY && at.getY() <= maxY && at.getZ() >= minZ && at.getZ() <= maxZ; at = at.relative(side))
                clear = blocks.getOrDefault(at, Blocks.AIR.defaultBlockState()).isAir();
            open |= clear;
        }
        ctx.assertTrue(open, "The bay at " + bay + " opens onto space on one side");
        var points = ShipBlueprints.points(preset);
        ctx.assertTrue(points.stream().anyMatch(p -> p.name().equals("drones") && p.pos().equals(bay)), "The bay's drones are marked on it");
        ctx.succeed();
    }

    private static boolean contains(Container chest, Item item)
    {
        for (int slot = 0; slot < chest.getContainerSize(); slot++)
            if (chest.getItem(slot).is(item))
                return true;
        return false;
    }
}
