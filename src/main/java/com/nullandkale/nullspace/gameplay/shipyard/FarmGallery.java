package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.dev.ShipGallery;
import com.nullandkale.nullspace.gameplay.farms.Drone;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmMachines;
import com.nullandkale.nullspace.gameplay.farms.MiningLaserBlockEntity;
import com.nullandkale.nullspace.gameplay.farms.TreeFarmBlockEntity;
import com.nullandkale.nullspace.gameplay.farms.TreeGrid;
import com.nullandkale.nullspace.gameplay.pads.PadPackages;
import com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;

import java.util.Set;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * The farm machines of 0.10.0 at work, outdoors on a grass field for review. {@code /nullspace shipyard farms} builds it, going east: a Tree Farm on its
 * cobblestone ring with a giant jungle tree, a birch, a spruce and an oak sapling, four drones out felling them, a chest of saplings and a generator; a
 * Mining Laser on a mound of stone and ore, firing TNT down its shaft into the chest on top; and a Drone Bay between two double chests with drones in
 * its slot (it works only aboard a ship in a field of rocks), a stack of charcoal blocks, and every new item hung in a frame on the wall behind. Both
 * farm machines belong to the player who built the gallery and are started. It is rebuilt in the same place each visit.
 */
public final class FarmGallery
{
    /** The Tree Farm's floor inside its ring is this square. */
    public static final int SIZE = 13;
    public static final int WIDTH = 76, DEPTH = 40, CLEAR = 44;

    /** Where the gallery's machines are, for the review test that photographs them. */
    public record Built(BlockPos origin, BlockPos farm, BlockPos laser, BlockPos scoop)
    {}

    public static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(Commands.literal("nullspace").then(Commands.literal("shipyard").requires(source -> source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)).then(Commands.literal("farms").executes(ctx ->
        {
            var player = ctx.getSource().getPlayerOrException();
            try
            {
                var server = player.level().getServer();
                var built = build(server, player);
                player.teleportTo(server.overworld(), built.origin().getX() + 2.5, built.origin().getY() + 1, built.origin().getZ() + DEPTH / 2 + .5, Set.of(), -90, 10, true);
                player.sendSystemMessage(Component.literal("Farm gallery, going east: the Tree Farm and its drones, the Mining Laser over its shaft, and the Drone Bay with every new item on the wall behind it. Both farms are yours and running."));
                return 1;
            }
            catch (Exception error)
            {
                com.nullandkale.nullspace.NullSpace.LOGGER.error("The farm gallery failed", error);
                player.sendSystemMessage(Component.literal("Could not build the farm gallery: " + ShipMessages.failure(error)));
                return 0;
            }
        })))));
    }

    /** Builds the field and its machines, replacing any earlier gallery; the farms belong to {@code owner}. */
    public static Built build(MinecraftServer server, ServerPlayer owner)
    {
        var level = server.overworld();
        int x = 1024 + 3200, z = 2048 + 96;
        for (int cx = x >> 4; cx <= (x + WIDTH) >> 4; cx++)
            for (int cz = z >> 4; cz <= (z + DEPTH) >> 4; cz++)
                level.getChunk(cx, cz);
        // The ground as the world generated it, not as it stands: the gallery's own trees and mound would raise each rebuild over the last.
        var chunks = level.getChunkSource();
        int y = level.getMinY();
        for (int dx = 0; dx < WIDTH; dx += 2)
            for (int dz = 0; dz < DEPTH; dz += 2)
                y = Math.max(y, chunks.getGenerator().getBaseHeight(x + dx, z + dz, Heightmap.Types.WORLD_SURFACE_WG, level, chunks.randomState()));
        y += 2;
        if (y + CLEAR + 2 >= level.getMaxY())
            throw new IllegalArgumentException("No room above the terrain for a gallery.");
        var origin = new BlockPos(x, y, z);
        var box = new AABB(x - 2, y - 3, z - 2, x + WIDTH + 2, y + CLEAR + 2, z + DEPTH + 2);
        com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, Drone.class, box).forEach(Drone::discard);
        com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box).forEach(ItemFrame::discard);
        // A rebuild empties the last build's machines and chests first: overwritten, they would spill what they hold over the field.
        for (int cx = (x - 2) >> 4; cx <= (x + WIDTH + 2) >> 4; cx++)
            for (int cz = (z - 2) >> 4; cz <= (z + DEPTH + 2) >> 4; cz++)
                for (var entity : level.getChunk(cx, cz).getBlockEntities().values())
                    if (entity instanceof net.minecraft.world.Container container && box.contains(net.minecraft.world.phys.Vec3.atCenterOf(entity.getBlockPos())))
                        container.clearContent();
        // A field of grass over dirt and stone, with clear sky over it: the trees grow tall.
        for (int dx = 0; dx < WIDTH; dx++)
            for (int dz = 0; dz < DEPTH; dz++)
            {
                var column = origin.offset(dx, 0, dz);
                level.setBlock(column.below(2), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(column.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(column, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int up = 1; up <= CLEAR; up++)
                    level.setBlock(column.above(up), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        var farm = treeFarm(level, origin.offset(4, 0, (DEPTH - SIZE - 2) / 2), owner);
        var laser = laser(level, origin.offset(40, 0, DEPTH / 2), owner);
        var scoop = scoop(level, origin.offset(64, 1, DEPTH / 2));
        ShipGallery.label(level, origin.offset(4 + (SIZE + 2) / 2, 1, (DEPTH - SIZE - 2) / 2 - 2), DyeColor.GREEN, "Tree Farm", "four drones", "on a cobblestone", "ring");
        ShipGallery.label(level, origin.offset(40, 1, DEPTH / 2 - 10), DyeColor.GREEN, "Mining Laser", "TNT down", "its shaft", "into the chest");
        // The last gallery's machines dropped what they held as they were replaced.
        com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemEntity.class, box).forEach(ItemEntity::discard);
        ShipGallery.label(level, origin.offset(64, 1, DEPTH / 2 + 3), DyeColor.GREEN, "Drone Bay", "works aboard", "a ship, one side", "open to space");
        return new Built(origin, farm, laser, scoop);
    }

    /**
     * A cobblestone ring whose floor is {@link #SIZE} square, its north-west corner at {@code corner} (on the floor's level), with a giant jungle tree
     * from four saplings, a birch, a spruce and an oak sapling still growing; the Tree Farm on the west side of the ring with a chest of saplings behind
     * it, a generator of coal beside it and four drones, owned by {@code owner} and started. Clears the air over the ring and round it. Returns the farm's place.
     */
    public static BlockPos treeFarm(ServerLevel level, BlockPos corner, ServerPlayer owner)
    {
        int y = corner.getY();
        for (int x = -8; x <= SIZE + 9; x++)
            for (int z = -8; z <= SIZE + 9; z++)
            {
                var floor = corner.offset(x, 0, z);
                boolean ring = (x == 0 || x == SIZE + 1) && z >= 0 && z <= SIZE + 1 || (z == 0 || z == SIZE + 1) && x >= 0 && x <= SIZE + 1;
                if (ring)
                    level.setBlock(floor, Blocks.COBBLESTONE.defaultBlockState(), Block.UPDATE_ALL);
                for (int up = 1; up < 40; up++)
                    level.setBlock(floor.above(up), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        var pad = new com.nullandkale.nullspace.gameplay.pads.PadScanner.Pad(corner.getX() + 1, corner.getX() + SIZE, y, corner.getZ() + 1, corner.getZ() + SIZE);
        var sites = TreeGrid.sites(pad);
        var giant = sites.getFirst();
        for (var cell : giant.cells(true))
            level.setBlock(cell, Blocks.JUNGLE_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
        TreeGrower.JUNGLE.growTree(level, level.getChunkSource().getGenerator(), giant.at(), level.getBlockState(giant.at()), level.getRandom());
        level.setBlock(sites.get(1).at(), Blocks.BIRCH_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
        TreeGrower.BIRCH.growTree(level, level.getChunkSource().getGenerator(), sites.get(1).at(), level.getBlockState(sites.get(1).at()), level.getRandom());
        level.setBlock(sites.get(2).at(), Blocks.SPRUCE_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
        TreeGrower.SPRUCE.growTree(level, level.getChunkSource().getGenerator(), sites.get(2).at(), level.getBlockState(sites.get(2).at()), level.getRandom());
        level.setBlock(sites.get(3).at(), Blocks.OAK_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
        var farm = new BlockPos(corner.getX(), y + 1, corner.getZ() + 1 + SIZE / 2);
        level.setBlock(farm, FarmBlocks.TREE_FARM.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(farm.west(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(farm.north(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        ((MachineBlockEntity) level.getBlockEntity(farm.north())).setItem(3, new ItemStack(Items.COAL, 32));
        ((Container) level.getBlockEntity(farm.west())).setItem(0, new ItemStack(Items.OAK_SAPLING, 8));
        ((TreeFarmBlockEntity) level.getBlockEntity(farm)).setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, 4));
        FarmMachines.placed(level, farm, owner.getUUID(), owner.getPlainTextName());
        FarmMachines.start(level, farm);
        return farm;
    }

    /**
     * A mound of stone with iron ore through it, 17 square and 15 high, centred on {@code center} (on the floor's level), with the Mining Laser on top,
     * a chest on the laser, a generator of coal beside it and sixteen TNT in its slot, owned by {@code owner} and started. Returns the laser's place.
     */
    public static BlockPos laser(ServerLevel level, BlockPos center, ServerPlayer owner)
    {
        for (int x = -8; x <= 8; x++)
            for (int z = -8; z <= 8; z++)
                for (int up = 1; up <= 15; up++)
                    level.setBlock(center.offset(x, up, z), (Math.floorMod(x * 7 + z * 13 + up * 5, 23) == 0 ? Blocks.IRON_ORE : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
        var laser = center.above(16);
        level.setBlock(laser, FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(laser.above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(laser.east(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        ((MachineBlockEntity) level.getBlockEntity(laser.east())).setItem(3, new ItemStack(Items.COAL, 16));
        ((MiningLaserBlockEntity) level.getBlockEntity(laser)).setItem(0, new ItemStack(Items.TNT, 16));
        FarmMachines.placed(level, laser, owner.getUUID(), owner.getPlainTextName());
        FarmMachines.start(level, laser);
        return laser;
    }

    /**
     * The Drone Bay at {@code at} between two double chests, facing south, with four drones in its slot; a stack of charcoal blocks beside it; and a
     * wall behind with every item new in 0.10.0 in a frame. Returns the scoop's place.
     */
    private static BlockPos scoop(ServerLevel level, BlockPos at)
    {
        for (int x = -6; x <= 6; x++)
            for (int up = 0; up <= 4; up++)
                level.setBlock(at.offset(x, up, -2), Blocks.STONE_BRICKS.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(at, FarmBlocks.CARGO_SCOOP.defaultBlockState(), Block.UPDATE_ALL);
        ((CargoScoopBlockEntity) level.getBlockEntity(at)).setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, 4));
        var chest = Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.SOUTH);
        // A chest facing south joins west when it is a left half, east when it is a right half.
        level.setBlock(at.west(2), chest.setValue(ChestBlock.TYPE, ChestType.RIGHT), Block.UPDATE_ALL);
        level.setBlock(at.west(), chest.setValue(ChestBlock.TYPE, ChestType.LEFT), Block.UPDATE_ALL);
        level.setBlock(at.east(), chest.setValue(ChestBlock.TYPE, ChestType.RIGHT), Block.UPDATE_ALL);
        level.setBlock(at.east(2), chest.setValue(ChestBlock.TYPE, ChestType.LEFT), Block.UPDATE_ALL);
        for (int up = 0; up < 3; up++)
            level.setBlock(at.offset(4, up, 0), FarmBlocks.CHARCOAL_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
        var items = new ItemStack[]{new ItemStack(FarmBlocks.TREE_FARM), new ItemStack(FarmBlocks.MINING_LASER), new ItemStack(FarmBlocks.CARGO_SCOOP), new ItemStack(FarmBlocks.DRONE_ITEM), new ItemStack(FarmBlocks.CHARCOAL_BLOCK), new ItemStack(PadPackages.ITEM)};
        for (int i = 0; i < items.length; i++)
        {
            var frame = new ItemFrame(level, at.offset(-6 + i * 2, 2, -1), Direction.SOUTH);
            frame.setItem(items[i], false);
            level.addFreshEntity(frame);
        }
        return at;
    }

    private FarmGallery()
    {
    }
}
