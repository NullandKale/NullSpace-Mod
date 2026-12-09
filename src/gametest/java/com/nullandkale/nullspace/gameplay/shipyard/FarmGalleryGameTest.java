package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.gameplay.farms.Drone;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmMachines;
import com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.phys.AABB;

public final class FarmGalleryGameTest
{
    @GameTest(maxTicks = 600)
    public void theFarmGalleryRunsTheTreeFarmAndTheLaserAndShowsTheDroneBayAndEveryNewItem(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var owner = ctx.makeMockServerPlayerInLevel();
        FarmGallery.Built built = null;
        try
        {
            built = FarmGallery.build(server, owner);
            ctx.assertTrue(level.getBlockState(built.farm()).is(FarmBlocks.TREE_FARM) && FarmMachines.running(level, built.farm()).isPresent(), "The Tree Farm is placed and working");
            ctx.assertTrue(level.getBlockState(built.laser()).is(FarmBlocks.MINING_LASER) && FarmMachines.running(level, built.laser()).isPresent(), "The Mining Laser is placed and working");
            ctx.assertTrue(level.getBlockState(built.scoop()).is(FarmBlocks.CARGO_SCOOP) && level.getBlockEntity(built.scoop()) instanceof CargoScoopBlockEntity scoop && scoop.getItem(0).is(FarmBlocks.DRONE_ITEM) && scoop.getItem(0).getCount() == 4, "The Drone Bay has four drones in its slot");
            for (var side : new BlockPos[]{built.scoop().west(), built.scoop().east()})
            {
                var chest = HopperBlockEntity.getContainerAt(level, side);
                ctx.assertTrue(chest != null && chest.getContainerSize() == 54, "A double chest touches the Drone Bay at " + side + ": " + (chest == null ? "none" : chest.getContainerSize() + " slots"));
            }
            var box = new AABB(built.origin().getX(), built.origin().getY() - 3, built.origin().getZ(), built.origin().getX() + FarmGallery.WIDTH, built.origin().getY() + FarmGallery.CLEAR, built.origin().getZ() + FarmGallery.DEPTH);
            var frames = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box);
            ctx.assertTrue(frames.size() == 6 && frames.stream().anyMatch(f -> f.getItem().is(FarmBlocks.CARGO_SCOOP.asItem())), "Six new items hang on the wall: " + frames.size());
            var again = FarmGallery.build(server, owner);
            ctx.assertTrue(again.equals(built) && com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box).size() == 6 && FarmMachines.running(level, again.farm()).isPresent(), "A second build replaces the first: " + com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box).size() + " frames");
            ctx.succeed();
        }
        finally
        {
            // The review is live; the test's machines stop with it, so nothing works on in the shared world.
            if (built != null)
            {
                for (var machine : new BlockPos[]{built.farm(), built.laser(), built.scoop()})
                    com.nullandkale.nullspace.testing.TestBlocks.set(level, machine, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                var box = new AABB(built.origin()).inflate(FarmGallery.WIDTH + FarmGallery.CLEAR);
                com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, Drone.class, box).forEach(Drone::discard);
                com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemEntity.class, box).forEach(ItemEntity::discard);
            }
            server.getPlayerList().remove(owner);
        }
    }
}
