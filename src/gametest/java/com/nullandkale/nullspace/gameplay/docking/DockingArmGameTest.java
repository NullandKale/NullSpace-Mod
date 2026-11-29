package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.space.ScenePose;

import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;

import org.joml.Vector3d;

public final class DockingArmGameTest
{
    /**
     * Hulls joined flush at a berth need an arm of no blocks. It must still be recorded, or the dock never reads as connected and
     * everything waiting on the arm waits for ever (the navigation test hung that way at the Abandoned station), and it must retract.
     */
    @GameTest(environment = "nullspace:docking_presets")
    public void aFlushBerthRecordsItsEmptyArmAndRetractsIt(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(level, new BlockPos(2217000, 96, 2200000), true);
        var station = StationGameTest.fixture(level, new BlockPos(2218000, 96, 2200000), false);
        var player = ctx.makeMockServerPlayerInLevel();
        try
        {
            var source = DockingPorts.firstPort(level, ship);
            var target = DockingPorts.ports(level, station).getFirst();
            var at = source.anchors().getFirst();
            player.teleportTo(level, at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), 0, 0, true);
            DockingManeuver.request(player, ship, station.getStringOr("id", ""), target.controller().subtract(WorldStore.pos(station, "base")));
            var dock = ship.getCompoundOrEmpty("dock");
            dock.putBoolean("join", true);
            dock.putBoolean("joined", true);
            dock.putDouble("gap", 0);
            com.nullandkale.nullspace.gameplay.scene.SceneService.setPose(ship, DockingManeuver.matingPose(ship, source, station, target, 0));
            dock.putString("state", "CLAMPED");
            DockingManeuver.tickMotion(server, ship);
            ctx.assertTrue(dock.contains("tunnel"), "A flush berth records its arm: " + dock);
            ctx.assertTrue(dock.getCompoundOrEmpty("tunnel").getCompoundOrEmpty("target").getListOrEmpty("blocks").isEmpty(), "The arm of a flush berth has no blocks");
            DockingTunnel.retract(server, dock);
            ctx.assertTrue(dock.getBooleanOr("tunnelRetracted", false), "An arm with no blocks still retracts");
        }
        finally
        {
            server.getPlayerList().remove(player);
            WorldStore.get(server).ships().remove(ship);
            WorldStore.get(server).ships().remove(station);
        }
        ctx.succeed();
    }

    /**
     * The camera over a docking door stands in the arm's roof. The arm closes the camera's open sides in glass, so it is sealed round it,
     * and its blocks in front of the lens are glass, not the roof lanterns that blinded the camera; undocking takes them away again.
     */
    @GameTest(environment = "nullspace:docking_presets")
    public void anArmSealsRoundTheCameraOverTheDoorAndLetsItSee(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(level, new BlockPos(2219000, 96, 2200000), true);
        var station = StationGameTest.fixture(level, new BlockPos(2220000, 96, 2200000), false);
        var player = ctx.makeMockServerPlayerInLevel();
        try
        {
            var source = DockingPorts.firstPort(level, ship);
            var target = DockingPorts.ports(level, station).getFirst();
            var cameras = new java.util.ArrayList<BlockPos>();
            for (var port : java.util.List.of(source, target))
            {
                var camera = port.outer().relative(port.facing()).above(2);
                level.setBlock(camera, com.nullandkale.nullspace.content.ModBlocks.CAMERA.defaultBlockState().setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, port.facing()), 18);
                cameras.add(camera);
            }
            var at = source.anchors().getFirst();
            player.teleportTo(level, at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), 0, 0, true);
            DockingManeuver.request(player, ship, station.getStringOr("id", ""), target.controller().subtract(WorldStore.pos(station, "base")));
            var dock = ship.getCompoundOrEmpty("dock");
            // Each hull's own collar, three blocks long, so each camera has arm in front of it.
            dock.putBoolean("join", false);
            dock.putDouble("gap", 4.05);
            com.nullandkale.nullspace.gameplay.scene.SceneService.setPose(ship, DockingManeuver.matingPose(ship, source, station, target, 4.05));
            dock.putString("state", "CLAMPED");
            DockingManeuver.tickMotion(server, ship);
            com.nullandkale.nullspace.gameplay.travel.BuildJournal.flushPending(server);
            for (int i = 0; i < 2; i++)
            {
                var camera = cameras.get(i);
                var facing = (i == 0 ? source : target).facing();
                ctx.assertTrue(level.getBlockState(camera).is(com.nullandkale.nullspace.content.ModBlocks.CAMERA), "The camera stays where it was");
                ctx.assertTrue(level.getBlockState(camera.above()).is(net.minecraft.world.level.block.Blocks.GLASS), "The arm closes the top of the camera's space: " + level.getBlockState(camera.above()));
                ctx.assertTrue(level.getBlockState(camera.relative(facing)).is(net.minecraft.world.level.block.Blocks.GLASS), "The arm in front of the lens is glass: " + level.getBlockState(camera.relative(facing)));
            }
            DockingTunnel.retract(server, dock);
            com.nullandkale.nullspace.gameplay.travel.BuildJournal.flushPending(server);
            for (var camera : cameras)
                ctx.assertTrue(level.getBlockState(camera.above()).isAir() && level.getBlockState(camera).is(com.nullandkale.nullspace.content.ModBlocks.CAMERA), "Undocking takes the seal away and leaves the camera");
        }
        finally
        {
            server.getPlayerList().remove(player);
            WorldStore.get(server).ships().remove(ship);
            WorldStore.get(server).ships().remove(station);
        }
        ctx.succeed();
    }

}
