package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Pictures of the farms for the owner's review (docs/development/0.10.0-build-plan.md#commit-2-drones-and-the-tree-farm): a Tree Farm's ring with a giant
 * jungle tree, a birch and a spruce, its drones out felling them, a drone close up, the farm's screen; a Mining Laser's beam down its shaft and its screen.
 * Single player, so both machines are kept loaded as the host's.
 */
public final class FarmGalleryClientGameTest implements FabricClientGameTest
{
    /** The ring's floor is this square; the farm stands on its west side. */
    private static final int SIZE = 13;

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            var corner = new BlockPos[1];
            var laser = new BlockPos[1];
            world.getServer().runOnServer(server ->
            {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                var level = (ServerLevel) p.level();
                var ground = level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, p.blockPosition().offset(12, 0, -6)).below();
                corner[0] = ground;
                laser[0] = treeFarm(level, ground, p);
            });
            // Read on the server's thread: the level the player is in.
            var level = (java.util.function.Supplier<ServerLevel>) () -> (ServerLevel) world.getConnection().getServerPlayer().level();
            var farmAt = new BlockPos(corner[0].getX(), corner[0].getY() + 1, corner[0].getZ() + 1 + SIZE / 2);
            // The drones out and up in the trees: the farm at work from the south-west, above the ring.
            boolean[] up = {false};
            String[] seen = {""};
            ClientWaits.until(c, () -> up[0], "two drones up in the trees", () -> up[0] = world.getServer().computeOnServer(server ->
            {
                var entity = farm(level.get(), farmAt);
                String state = entity.status() + ", " + entity.out() + " out, felled " + entity.felled() + ", running " + FarmMachines.running(level.get(), farmAt).isPresent();
                if (!state.equals(seen[0]))
                    com.nullandkale.nullspace.NullSpace.LOGGER.info("Farm gallery: the farm is {}", seen[0] = state);
                if (FarmMachines.running(level.get(), farmAt).isEmpty() && entity.status().stops())
                    throw new AssertionError("The gallery's farm stopped: " + state + "; its ring: " + entity.ringReport());
                return entity.drones().stream().filter(d -> d.getY() > farmAt.getY() + 4).count() >= 2;
            }));
            // From the north-west, above the ring, away from the laser's mound to the south.
            shoot(c, world, corner[0].getX() - 7.5, corner[0].getY() + 16, corner[0].getZ() - 7.5, -45, 30, "nullspace-tree-farm-drones-at-work");
            world.getServer().runOnServer(server ->
            {
                // The camera outside the drone, away from the middle of the ring where the trees are, looking at it.
                var drone = farm(level.get(), farmAt).drones().getFirst();
                double dx = drone.getX() - (corner[0].getX() + (SIZE + 2) / 2.0), dz = drone.getZ() - (corner[0].getZ() + (SIZE + 2) / 2.0), length = Math.max(1.0E-3, Math.sqrt(dx * dx + dz * dz));
                double x = drone.getX() + dx / length * 3, z = drone.getZ() + dz / length * 3;
                float yaw = (float) (Math.atan2(drone.getZ() - z, drone.getX() - x) * 180 / Math.PI) - 90;
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level.get(), x, drone.getY() - 1.2, z, Set.of(), yaw, 10, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-tree-farm-drone-close-up");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().openMenu(farm(level.get(), farmAt)));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.FarmScreen);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-tree-farm-screen");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().closeContainer());
            // The laser: wait for a shot, then look down its shaft while the beam is drawn.
            boolean[] fired = {false};
            ClientWaits.until(c, () -> fired[0], "a fresh shot of the laser", () -> fired[0] = world.getServer().computeOnServer(server -> laser(level.get(), laser[0]).shots() >= 3 && level.get().getGameTime() - laser(level.get(), laser[0]).firedAt() < 4));
            shoot(c, world, laser[0].getX() + 2.5, laser[0].getY() + 4, laser[0].getZ() + 3.5, 145, 62, "nullspace-mining-laser-beam");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().openMenu(laser(level.get(), laser[0])));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.FarmScreen);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-mining-laser-screen");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().closeContainer());
        }
        ClientTestEvidence.passed(getClass());
    }

    private static TreeFarmBlockEntity farm(ServerLevel level, BlockPos at)
    {
        return (TreeFarmBlockEntity) level.getBlockEntity(at);
    }

    private static MiningLaserBlockEntity laser(ServerLevel level, BlockPos at)
    {
        return (MiningLaserBlockEntity) level.getBlockEntity(at);
    }

    /** Builds the ring, its trees and its farm with four drones, and a laser on a mound of stone beside it; starts both; returns the laser's place. */
    private static BlockPos treeFarm(ServerLevel level, BlockPos corner, net.minecraft.server.level.ServerPlayer player)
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
        // A giant jungle tree from four saplings, a birch, a spruce, and a sapling still growing.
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
        ((net.minecraft.world.Container) level.getBlockEntity(farm.west())).setItem(0, new ItemStack(Items.OAK_SAPLING, 8));
        farm(level, farm).setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, 4));
        FarmMachines.placed(level, farm, player.getUUID(), player.getPlainTextName());
        FarmMachines.start(level, farm);

        // The laser on a mound of stone with ore in it, south of the ring, so its shaft goes down through the mound.
        var laser = corner.offset(SIZE / 2 + 1, 16, SIZE + 10);
        for (int x = -8; x <= 8; x++)
            for (int z = -8; z <= 8; z++)
                for (int up = 1; up <= 15; up++)
                    level.setBlock(corner.offset(SIZE / 2 + 1 + x, up, SIZE + 10 + z), (Math.floorMod(x * 7 + z * 13 + up * 5, 23) == 0 ? Blocks.IRON_ORE : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(laser, FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(laser.above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(laser.east(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        ((MachineBlockEntity) level.getBlockEntity(laser.east())).setItem(3, new ItemStack(Items.COAL, 16));
        laser(level, laser).setItem(0, new ItemStack(Items.TNT, 16));
        FarmMachines.placed(level, laser, player.getUUID(), player.getPlainTextName());
        FarmMachines.start(level, laser);
        return laser;
    }

    /** Puts the player at a spot, looking the given way, lets the picture settle, and takes it. */
    private static void shoot(ClientGameTestContext c, TestSingleplayerContext world, double x, double y, double z, float yaw, float pitch, String name)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            p.teleportTo((ServerLevel) p.level(), x, y, z, Set.of(), yaw, pitch, true);
        });
        ClientWaits.arrived(c, world);
        ClientWaits.rendered(c);
        c.takeScreenshot(name);
    }
}
