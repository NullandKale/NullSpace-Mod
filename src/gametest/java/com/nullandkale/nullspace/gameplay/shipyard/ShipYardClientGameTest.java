package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.computer.ComputerService;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationClientGameTest;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.ShipyardScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import com.mojang.blaze3d.platform.InputConstants;

/** Native block use, typed purchase packets and a purchased ship's complete launch/return. */
public final class ShipYardClientGameTest implements FabricClientGameTest
{
    public static void choose(ClientGameTestContext context, int index)
    {
        if (context.computeOnClient(client -> client.gui.screen() instanceof TerminalScreen t && t.shipController()))
        {
            // Same controls as the other client tests: Manual steps tab, then Launch or Land.
            ShipControlTestUi.action(context, index == 1 ? ShipControl.Action.LAUNCH : ShipControl.Action.LAND);
            return;
        }
        context.runOnClient(client ->
        {
            if (client.gui.screen() instanceof ShipyardScreen yard)
            {
                int x = (yard.width - 360) / 2, y = (yard.height - 220) / 2;
                if (index < ShipBlueprints.PRESETS.size())
                {
                    for (int page = yard.page(); page < index / 6; page++)
                        yard.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(x + 103, y + 178, new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                }
                int bx = index < ShipBlueprints.PRESETS.size() ? x + 40 : x + 180;
                int by = index < ShipBlueprints.PRESETS.size() ? y + 34 + (index % 6) * 23 : y + 193;
                yard.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(bx, by, new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
                return;
            }
            var terminal = (TerminalScreen) client.gui.screen();
            if (terminal.shipController())
            {
                throw new AssertionError("Controller actions are handled before this callback");
            }
            for (int i = 0; i < 10 && terminal.selection() != index; i++)
                terminal.keyPressed(new KeyEvent(InputConstants.KEY_DOWN, 0, 0));
            if (terminal.selection() != index)
                throw new AssertionError("Missing terminal choice " + index);
            terminal.keyPressed(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
        });
    }

    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        String design = System.getProperty("nullspace.test.shipyardDesign", "bastion_pioneer");
        try (var world = ClientWaits.world(context))
        {
            var base = new BlockPos(0, -60, 0);
            var beacon = base.offset(-1, 1, 1);
            var purchased = new CompoundTag[1];
            world.getServer().runOnServer(server ->
            {
                try
                {
                    ShipYard.buildPad(server.overworld(), base, 32, 32, "Beacon Test");
                }
                catch (java.io.IOException failure)
                {
                    throw new RuntimeException(failure);
                }
                server.overworld().setBlock(beacon, ModBlocks.SHIP_BEACON.defaultBlockState(), 18);
                server.overworld().setBlock(base.offset(-3, 0, 1), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 18);
                var player = world.getConnection().getServerPlayer();
                player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                player.teleportTo(server.overworld(), -2.5, base.getY() + 1, 1.5, Set.of(), -90, 25, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.waitFor(context, client -> client.player != null && client.player.distanceToSqr(-2.5, base.getY() + 1, 1.5) < 1);
            context.getInput().lookAt(beacon);
            ClientWaits.waitFor(context, client -> client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(beacon));
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.waitFor(context, client -> client.gui.screen() instanceof ShipyardScreen);
            choose(context, java.util.stream.IntStream.range(0, ShipBlueprints.PRESETS.size()).filter(i -> ShipBlueprints.PRESETS.get(i).id().equals(design)).findFirst().orElseThrow());
            ClientWaits.waitFor(context, client -> client.gui.screen() instanceof ShipyardScreen t && t.selected().equals(design) && t.ready());
            context.takeScreenshot("nullspace-ship-beacon-catalog");
            choose(context, ShipBlueprints.PRESETS.size());
            ClientWaits.waitFor(context, client -> client.gui.screen() instanceof ShipyardScreen t && t.status().contains("DELIVERED"));
            world.getServer().runOnServer(server ->
            {
                purchased[0] = WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).filter(s -> s.getStringOr("blueprint", "").equals(design)).findFirst().orElseThrow();
                if (!WorldStore.get(server).list("shipyardOrders").isEmpty())
                    throw new AssertionError("Delivery order was not committed");
            });
            choose(context, ShipBlueprints.PRESETS.size());
            ClientWaits.waitFor(context, client -> client.gui.screen() instanceof ShipyardScreen t && t.status().contains("Clear the pad"));
            context.runOnClient(client -> client.gui.screen().onClose());
            world.getServer().runOnServer(server ->
            {
                var ship = purchased[0];
                var helm = WorldStore.pos(ship, "controller");
                var player = world.getConnection().getServerPlayer();
                var inspection = ShipService.inspect(player.level(), helm);
                var at = inspection.scan().boarding();
                player.teleportTo(player.level(), at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), -90, 0, true);
                ShipService.open(player, helm, "Purchased ship ready");
            });
            ClientWaits.teleported(world);
            ClientWaits.controller(context);
            choose(context, 1);
            ClientWaits.waitFor(context, client -> client.gui.screen() == null && client.level != null && client.level.dimension().equals(TravelService.SPACE));
            ClientWaits.chunksRendered(world.getConnection());
            context.takeScreenshot("nullspace-purchased-ship-in-space");
            if (ShipBlueprints.get(design).tiny())
                reviewTiny(context, world, purchased[0], design);
            var dockingVessels = new CompoundTag[2];
            var dockingDoors = new BlockPos[2];
            world.getServer().runOnServer(server ->
            {
                var player = world.getConnection().getServerPlayer();
                dockingVessels[0] = WorldStore.get(server).at(player.level(), player.blockPosition());
                if (dockingVessels[0] == null || !dockingVessels[0].getStringOr("id", "").equals(purchased[0].getStringOr("id", "")))
                    throw new AssertionError("Purchase identity did not survive launch");
                ShipService.open(player, WorldStore.pos(dockingVessels[0], "controller"), "Choose a station from the destination picker");
            });
            ClientWaits.controller(context);
            // Sol's home orbit always has a planned orbital station (the old Waypoint is gone); the picker lists it by name.
            var station = new String[2];
            ClientWaits.waitFor(world.getServer(), server ->
            {
                var found = WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).filter(s -> s.getBooleanOr("worldGenerated", false) && s.getStringOr("populationRole", "").equals("orbital") && StationAccess.ready(s)).findFirst();
                found.ifPresent(s ->
                {
                    station[0] = s.getStringOr("home", "");
                    station[1] = s.getStringOr("id", "");
                });
                return found.isPresent();
            });
            String shipId = world.getServer().computeOnServer(server -> dockingVessels[0].getStringOr("id", ""));
            // Each phase starts from the state it needs, made by a fixture when the phase before it did not leave it there, so one run shows every broken step.
            var phases = new com.nullandkale.nullspace.testing.ClientPhases(context, getClass());
            phases.run("the orbital station chosen at the Scanner and docked", () ->
            {
                // No generator call or Find button: entering the region creates its persistent places.
                // Stations are chosen at the ship's Scanner block; the controller then shows the course.
                ShipControlTestUi.ensureScanner(world);
                ShipControlTestUi.destination(context, world, station[0], "Stations");
                context.takeScreenshot("nullspace-discovered-waypoint-ports");
                // Engage carries out the whole trip; the berth is assigned on final approach.
                ShipControlTestUi.action(context, ShipControl.Action.ENGAGE);
                // The orbital station sits 900 blocks out (the old Waypoint was 640), so the autopilot needs about twice as long to arrive.
                StationClientGameTest.docked(context, world, shipId);
            });
            phases.run("the station visited across the docking arm", () ->
            {
                stationBerth(context, world, shipId, station[1], dockingVessels, dockingDoors);
                StationClientGameTest.walkThrough(context, world, shipId, dockingDoors[0], station[1], dockingDoors[1]);
                ClientWaits.rendered(context);
                context.takeScreenshot("nullspace-purchased-ship-station-visit");
                StationClientGameTest.walkThrough(context, world, station[1], dockingDoors[1], shipId, dockingDoors[0]);
            });
            phases.run("undocked and flown home to the beacon's pad", () ->
            {
                stationBerth(context, world, shipId, station[1], dockingVessels, dockingDoors);
                world.getServer().runOnServer(server ->
                {
                    var player = world.getConnection().getServerPlayer();
                    var helm = WorldStore.pos(dockingVessels[0], "controller");
                    var front = ShipService.inspect(player.level(), helm).scan().boarding();
                    player.teleportTo(player.level(), front.getX() + .5, front.getY(), front.getZ() + .5, Set.of(), -90, 0, true);
                    ShipService.open(player, helm, "Return from the station");
                });
                ClientWaits.teleported(world);
                ClientWaits.controller(context);
                ShipControlTestUi.action(context, ShipControl.Action.UNDOCK);
                // Once the request has reached the server the dock is leaving, and its undocking operation runs until it is gone.
                ClientWaits.waitFor(world.getServer(), server -> !WorldStore.get(server).repository().find(shipId).getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"));
                ClientWaits.operation(world.getServer(), server -> com.nullandkale.nullspace.core.operations.Operations.current(server, com.nullandkale.nullspace.gameplay.docking.DockingManeuver.UNDOCKING, shipId));
                ClientWaits.waitFor(world.getServer(), server -> !WorldStore.get(server).repository().find(shipId).contains("dock"));
                context.runOnClient(client ->
                {
                    if (client.gui.screen() != null)
                        client.gui.screen().onClose();
                });
                world.getServer().runOnServer(server ->
                {
                    var player = world.getConnection().getServerPlayer();
                    var ship = WorldStore.get(server).at(player.level(), player.blockPosition());
                    if (ship == null || !ship.getStringOr("id", "").equals(purchased[0].getStringOr("id", "")))
                        throw new AssertionError("Purchase identity did not survive launch");
                    ShipService.open(player, WorldStore.pos(ship, "controller"), "Return to delivery pad");
                });
                ClientWaits.terminal(context);
                ShipControlTestUi.destination(context, "Beacon Test", "Pads");
                choose(context, 3);
                ClientWaits.waitFor(context, client -> client.gui.screen() == null && client.level != null && client.level.dimension().equals(net.minecraft.world.level.Level.OVERWORLD));
                world.getServer().runOnServer(server ->
                {
                    var player = world.getConnection().getServerPlayer();
                    var ship = WorldStore.get(server).at(player.level(), player.blockPosition());
                    if (ship == null || !ship.getStringOr("blueprint", "").equals(design))
                        throw new AssertionError("Purchased ship did not return to its home pad");
                });
            });
            phases.run("the shipyard showroom", () ->
            {
                var showroom = new ShipYard.Yard[1];
                world.getServer().runOnServer(server ->
                {
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 6000");
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "weather clear");
                    try
                    {
                        var yard = ShipYard.ensure(server);
                        showroom[0] = yard;
                        var at = yard.origin().offset(59, 65, 50);
                        var player = world.getConnection().getServerPlayer();
                        player.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                        player.teleportTo(server.overworld(), at.getX(), at.getY(), at.getZ(), Set.of(), 0, 35, true);
                    }
                    catch (java.io.IOException failure)
                    {
                        throw new RuntimeException(failure);
                    }
                });
                ClientWaits.teleported(world);
                int[] oldDistance = new int[1];
                context.runOnClient(client -> oldDistance[0] = client.options.renderDistance().get());
                try
                {
                    context.runOnClient(client ->
                    {
                        client.options.renderDistance().set(12);
                        client.options.broadcastOptions();
                    });
                    ClientWaits.waitFor(context, client -> client.level != null && client.level.hasChunkAt(showroom[0].origin()) && client.level.hasChunkAt(showroom[0].origin().offset(ShipYard.WIDTH - 1, 0, ShipYard.DEPTH - 1)));
                    ClientWaits.waitFor(context, client -> client.player != null && client.player.distanceToSqr(showroom[0].origin().getX() + 59, showroom[0].origin().getY() + 65, showroom[0].origin().getZ() + 50) < 1);
                    context.getInput().lookAt(showroom[0].origin().offset(59, 0, ShipYard.DEPTH / 2));
                    // Wait for the showroom's meshes, not every background section at distance 12.
                    ClientWaits.waitFor(context, client -> java.util.stream.IntStream.of(1, 4).allMatch(index ->
                    {
                        var at = showroom[0].pad(index).offset(15, 3, 16);
                        long section = net.minecraft.core.SectionPos.asLong(at.getX() >> 4, at.getY() >> 4, at.getZ() >> 4);
                        return client.levelRenderer.visibleSections().stream().anyMatch(rendered -> rendered.getSectionNode() == section && rendered.getSectionMesh().hasRenderableLayers());
                    }));
                    ClientWaits.rendered(context);
                    context.runOnClient(client ->
                    {
                        if (!client.gui.hud.isHidden())
                            client.gui.hud.toggle();
                    });
                    context.takeScreenshot("nullspace-shipyard-showroom");
                    context.runOnClient(client ->
                    {
                        if (client.gui.hud.isHidden())
                            client.gui.hud.toggle();
                    });
                }
                finally
                {
                    context.runOnClient(client -> client.options.renderDistance().set(oldDistance[0]));
                }
                if (ShipBlueprints.get(design).tiny())
                    for (int index = 9; index < ShipBlueprints.PRESETS.size(); index++)
                    {
                        var pad = showroom[0].pad(index);
                        var preset = ShipBlueprints.PRESETS.get(index);
                        var origin = pad.offset((32 - preset.width()) / 2, 1, (32 - preset.depth()) / 2);
                        world.getServer().runOnServer(server ->
                        {
                            var player = world.getConnection().getServerPlayer();
                            player.teleportTo(server.overworld(), origin.getX() - 5, origin.getY() + 8, origin.getZ() - 8, Set.of(), 0, 25, true);
                        });
                        ClientWaits.teleported(world);
                        ClientWaits.waitFor(context, client -> client.player.distanceToSqr(origin.getX() - 5, origin.getY() + 8, origin.getZ() - 8) < 1);
                        context.getInput().lookAt(origin.offset(4, 2, 6));
                        ClientWaits.rendered(context);
                        context.takeScreenshot("nullspace-tiny-" + preset.id() + "-exterior");
                    }
            });
            world.getServer().runOnServer(server ->
            {
                ComputerService.flush(server);
                WorldStore.get(server).save();
            });
            phases.finish();
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void reviewTiny(ClientGameTestContext context, TestSingleplayerContext world, CompoundTag ship, String design)
    {
        var preset = ShipBlueprints.get(design);
        var origin = world.getServer().computeOnServer(server -> WorldStore.pos(WorldStore.get(server).repository().find(ship.getStringOr("id", "")), "controller").subtract(preset.helm()));
        world.getServer().runOnServer(server ->
        {
            var player = world.getConnection().getServerPlayer();
            player.teleportTo(player.level(), origin.getX() + 4.5, origin.getY() + 1, origin.getZ() + 5.5, Set.of(), 180, 0, true);
        });
        ClientWaits.teleported(world);
        ClientWaits.waitFor(context, client -> client.player != null && client.player.distanceToSqr(origin.getX() + 4.5, origin.getY() + 1, origin.getZ() + 5.5) < 1);
        context.getInput().lookAt(origin.offset(5, 2, 2));
        ClientWaits.rendered(context);
        context.takeScreenshot("nullspace-tiny-bridge");
        var door = origin.offset(4, 1, 8);
        context.getInput().lookAt(door);
        ClientWaits.waitFor(context, client -> client.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(door));
        context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        ClientWaits.waitFor(context, client -> client.level.getBlockState(door).getValue(net.minecraft.world.level.block.DoorBlock.OPEN));
        context.getInput().lookAt(0, 0);
        context.getInput().holdKey(InputConstants.KEY_W);
        try
        {
            ClientWaits.waitFor(context, client -> client.player.getZ() > origin.getZ() + 10);
        }
        finally
        {
            context.getInput().releaseKey(InputConstants.KEY_W);
        }
        context.getInput().lookAt(origin.offset(2, 2, 13));
        ClientWaits.rendered(context);
        context.takeScreenshot("nullspace-tiny-engineering-walked");
    }

    /** The ship docked at the orbital station, as its flight left it or made now from two blocks out by the docking fixture; reads the joined records and doors again. */
    private static void stationBerth(ClientGameTestContext context, TestSingleplayerContext world, String shipId, String stationId, CompoundTag[] vessels, BlockPos[] doors)
    {
        var fixture = world.getServer().computeOnServer(server ->
        {
            var host = WorldStore.get(server).repository().find(stationId);
            var port = DockingPorts.ports(server.getLevel(TravelService.SPACE), host).getFirst().controller();
            return com.nullandkale.nullspace.gameplay.docking.DockingFixtures.atBerth(server, world.getConnection().getServerPlayer(), shipId, stationId, port).orElse(null);
        });
        if (fixture != null)
            ClientWaits.operation(world.getServer(), server -> java.util.Optional.of(fixture));
        ClientWaits.waitFor(context, mc -> !(mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.TravelScreen));
        // Joining moved the ship's blocks beside the berth and replaced the saved records: read them again.
        world.getServer().runOnServer(server ->
        {
            vessels[0] = WorldStore.get(server).repository().find(shipId);
            vessels[1] = WorldStore.get(server).repository().find(stationId);
            var d = vessels[0].getCompoundOrEmpty("dock");
            doors[0] = WorldStore.pos(vessels[0], "base").offset(WorldStore.pos(d, "sourcePort"));
            doors[1] = WorldStore.pos(vessels[1], "base").offset(WorldStore.pos(d, "targetPort"));
        });
        context.runOnClient(client ->
        {
            if (client.gui.screen() != null)
                client.gui.screen().onClose();
        });
    }
}
