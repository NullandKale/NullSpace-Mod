package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.StationClaims;
import com.nullandkale.nullspace.gameplay.docking.DockingFixtures;
import com.nullandkale.nullspace.gameplay.docking.DockingManeuver;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.testing.ClientPhases;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.screen.TravelScreen;
import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;

import java.util.*;
import java.util.stream.IntStream;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** The real design and build buttons, a whole Halcyon harbor built room by room, remote rendering and far-side boarding. */
public final class StationExpansionClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            var station = new CompoundTag[1];
            var ship = new CompoundTag[1];
            var doors = new BlockPos[2];
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                station[0] = StationBuilds.queue(server, UUID.randomUUID().toString(), "Full-size Harbor", "sol_terra", new Vec3(-3000, 0, -2800), p.getUUID().toString(), StationBlueprint.deployment(), true);
                station[0].putBoolean("buildPaid", true);
                StationClaims.hold(server, station[0], p, WorldStore.pos(station[0], "base").offset(StationBlueprint.DEPLOYED_CORE));
                p.getInventory().add(new ItemStack(ModBlocks.STATION_MODULE, 64));
            });
            built(world, station);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var core = WorldStore.pos(station[0], "controller");
                p.teleportTo(server.getLevel(TravelService.SPACE), core.getX() + .5, core.getY(), core.getZ() + 1.5, Set.of(), 180, 0, true);
                StationService.open(p, core, "");
            });
            ClientWaits.teleported(world);
            ClientWaits.terminal(c);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("STATION SYSTEMS"));
            c.runOnClient(mc -> ShipControlTestUi.clickLabel((TerminalScreen) mc.gui.screen(), "[ Station ]"));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && ShipControlTestUi.clickLabel(t, "[ Halcyon: ring of 8 ]"));
            // The plan is made in the background; the area then grows to the plan's size, so every berth stands on its edge.
            ClientWaits.waitFor(world.getServer(), server -> station[0].contains("planAttempt") && StationPlans.planned(server, station[0]) != null);
            world.getServer().runOnServer(server ->
            {
                var plan = StationPlans.planned(server, station[0]).plan();
                if (station[0].getIntOr("width", 32) != plan.width() || station[0].getIntOr("depth", 32) != plan.depth())
                    throw new AssertionError("The station's area is its plan's size: " + station[0].getIntOr("width", 32) + " x " + station[0].getIntOr("depth", 32) + " for a plan of " + plan.width() + " x " + plan.depth());
            });
            ClientWaits.operation(world.getServer(), server -> StationPlans.planning(server, station[0]));
            // The page lists the arrival hall to build first, for its kits.
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && IntStream.range(0, TerminalBuffer.ROWS).anyMatch(row -> t.buffer().row(row).contains("[ Build ]")));
            c.takeScreenshot("nullspace-station-design-planned");
            c.runOnClient(mc -> ShipControlTestUi.clickLabel((TerminalScreen) mc.gui.screen(), "[ Build ]"));
            ClientWaits.waitFor(world.getServer(), server -> station[0].contains("stationBuild"));
            // The page the server sends back with the build's status comes first: closed before it, the reply would open it again over the views below.
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Building the arrival"));
            c.runOnClient(mc -> mc.gui.screen().onClose());
            ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
            built(world, station);
            // The rest of the harbor, a room at a time as its builders would, each joining what is built.
            while (world.getServer().computeOnServer(server -> !StationPlans.next(station[0], StationPlans.planned(server, station[0])).isEmpty()))
            {
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    StationPlans.build(p, station[0], StationPlans.next(station[0], StationPlans.planned(server, station[0])).getFirst().id());
                });
                built(world, station);
            }
            world.getServer().runOnServer(server ->
            {
                var planned = StationPlans.planned(server, station[0]);
                if (station[0].getCompoundOrEmpty("builtRooms").size() != planned.plan().rooms().size() || DockingPorts.ports(server.getLevel(TravelService.SPACE), station[0]).size() < 8)
                    throw new AssertionError("The whole Halcyon harbor is built, with its eight berths: " + station[0].getCompoundOrEmpty("builtRooms").size() + " of " + planned.plan().rooms().size() + " rooms");
            });
            var base = world.getServer().computeOnServer(server -> WorldStore.pos(station[0], "base"));
            // The far-side berth: the easternmost port, whichever tile the generated ring puts it on.
            var far = world.getServer().computeOnServer(server -> DockingPorts.ports(server.getLevel(TravelService.SPACE), station[0]).stream().max(Comparator.comparingInt(port -> port.controller().getX())).orElseThrow().controller().subtract(WorldStore.pos(station[0], "base")));
            String stationId = world.getServer().computeOnServer(server -> station[0].getStringOr("id", ""));
            // The far berth's air fills while the player is still at the station: a station nobody is near is not simulated, and its air never fills.
            ClientWaits.waitFor(world.getServer(), server -> ShipAir.breathable(server.getLevel(TravelService.SPACE), station[0], base.offset(far).offset(-1, 2, 0)));
            String shipId = world.getServer().computeOnServer(server ->
            {
                ship[0] = StationGameTest.fixture(server.getLevel(TravelService.SPACE), true);
                return ship[0].getStringOr("id", "");
            });
            var shipBase = world.getServer().computeOnServer(server -> WorldStore.pos(ship[0], "base"));
            // Each phase starts from the state it needs, made by a fixture when the phase before it did not leave it there, so one run shows every broken step.
            var phases = new ClientPhases(c, getClass());
            // The harbor's outermost berths, which the view from above must show.
            var corners = world.getServer().computeOnServer(server ->
            {
                var ports = DockingPorts.ports(server.getLevel(TravelService.SPACE), station[0]).stream().map(DockingPorts.Port::controller).toList();
                return List.of(ports.stream().min(Comparator.comparingInt(BlockPos::getX)).orElseThrow(), ports.stream().max(Comparator.comparingInt(BlockPos::getX)).orElseThrow(), ports.stream().min(Comparator.comparingInt(BlockPos::getZ)).orElseThrow(), ports.stream().max(Comparator.comparingInt(BlockPos::getZ)).orElseThrow());
            });
            phases.run("the whole ring seen from above", () ->
            {
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    p.setGameMode(GameType.SPECTATOR);
                    p.teleportTo(p.level(), base.getX() + 64, base.getY() + 92, base.getZ() - 36, Set.of(), 0, 0, true);
                });
                ClientWaits.teleported(world);
                c.runOnClient(mc ->
                {
                    mc.options.renderDistance().set(12);
                    mc.options.broadcastOptions();
                });
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.isSpectator() && mc.player.distanceToSqr(64, 188, -36) < 1);
                c.getInput().lookAt(base.offset(64, 4, 64));
                ClientWaits.waitFor(c, mc -> mc.level != null && corners.stream().allMatch(at ->
                {
                    long section = SectionPos.asLong(at.getX() >> 4, at.getY() >> 4, at.getZ() >> 4);
                    return mc.levelRenderer.visibleSections().stream().anyMatch(rendered -> rendered.getSectionNode() == section && rendered.getSectionMesh().hasRenderableLayers());
                }));
                ClientWaits.rendered(c);
                c.takeScreenshot("nullspace-full-station-ring");
            });
            phases.run("the far station seen from a ship and its far port docked", () ->
            {
                world.getServer().runOnServer(server ->
                {
                    var level = server.getLevel(TravelService.SPACE);
                    var p = world.getConnection().getServerPlayer();
                    p.setGameMode(GameType.CREATIVE);
                    station[0].getListOrEmpty("crew").removeIf(tag -> ((CompoundTag) tag).getStringOr("id", "").equals(p.getUUID().toString()));
                    var member = new CompoundTag();
                    member.putString("id", p.getUUID().toString());
                    ship[0].getListOrEmpty("crew").add(member);
                    var beside = shipBase.offset(34, 16, 16);
                    p.teleportTo(level, beside.getX(), beside.getY(), beside.getZ(), Set.of(), 90, 0, true);
                });
                ClientWaits.teleported(world);
                var beside = shipBase.offset(34, 16, 16);
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.distanceToSqr(beside.getX(), beside.getY(), beside.getZ()) < 1 && mc.level.hasChunkAt(shipBase));
                c.getInput().lookAt(shipBase.offset(-136, 4, 64));
                // The far station is drawn from the scene the server sends: wait for the space view to have its mesh, then for the frame.
                ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.viewport() != null && SpaceSceneRenderer.viewport().meshed(stationId));
                ClientWaits.rendered(c);
                c.takeScreenshot("nullspace-full-station-remote");
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var at = StationGameTest.boardingPoint(p.level(), ship[0]);
                    p.setGameMode(GameType.SURVIVAL);
                    p.teleportTo(p.level(), at.x, at.y, at.z, Set.of(), 0, 0, true);
                });
                ClientWaits.teleported(world);
                // Aboard a ship in space the client has the hull's own chunks, not the empty ones round it: wait for the player to be where the server put them.
                var boarded = world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().position());
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.position().distanceToSqr(boarded) < 1);
                world.getServer().runOnServer(server -> ShipService.open(world.getConnection().getServerPlayer(), WorldStore.pos(ship[0], "controller"), "Choose the far-side station port"));
                ClientWaits.controller(c);
                ShipControlTestUi.destination(c, world, far.getX() + "," + far.getY() + "," + far.getZ(), "Ports");
                c.takeScreenshot("nullspace-far-station-port-discovery");
                ShipControlTestUi.action(c, ShipControl.Action.DOCK);
                StationClientGameTest.docked(c, world, shipId);
            });
            phases.run("the far side of the station boarded", () ->
            {
                farBerth(c, world, shipId, stationId, base.offset(far), doors);
                StationClientGameTest.walkThrough(c, world, shipId, doors[0], stationId, doors[1]);
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.level != null && mc.player.getX() > base.getX() + far.getX() - 24 && mc.player.getX() < base.getX() + 128 && mc.level.hasChunkAt(base.offset(far).above()));
                ClientWaits.rendered(c);
                c.takeScreenshot("nullspace-full-station-far-berth");
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    if (!WorldStore.bounds(WorldStore.get(server).repository().find(stationId)).contains(p.blockPosition()) || p.getX() < base.getX() + far.getX() - 24)
                        throw new AssertionError("Boarded far side of station");
                });
            });
            phases.run("the walk back and the undock", () ->
            {
                farBerth(c, world, shipId, stationId, base.offset(far), doors);
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var host = WorldStore.get(server).repository().find(stationId);
                    if (!WorldStore.bounds(host).contains(p.blockPosition()))
                    {
                        var at = DockingPorts.readPort(p.level(), host, doors[1], false).anchors().getFirst();
                        DockingFixtures.aboard(p, WorldStore.get(server).repository().find(shipId), host, Vec3.atBottomCenterOf(at));
                    }
                });
                StationClientGameTest.walkThrough(c, world, stationId, doors[1], shipId, doors[0]);
                world.getServer().runOnServer(server -> ShipService.open(world.getConnection().getServerPlayer(), WorldStore.pos(WorldStore.get(server).repository().find(shipId), "controller"), ""));
                ClientWaits.terminal(c);
                ShipControlTestUi.action(c, ShipControl.Action.UNDOCK);
                ClientWaits.waitFor(world.getServer(), server -> Operations.current(server, DockingManeuver.UNDOCKING, shipId).isPresent() || !WorldStore.get(server).repository().find(shipId).contains("dock"));
                ClientWaits.operation(world.getServer(), server -> Operations.current(server, DockingManeuver.UNDOCKING, shipId));
                world.getServer().runOnServer(server ->
                {
                    if (WorldStore.get(server).repository().find(shipId).contains("dock"))
                        throw new AssertionError("The undocking finished with the dock still held");
                });
            });
            world.getServer().runOnServer(server -> WorldStore.get(server).save());
            phases.finish();
            ClientTestEvidence.passed(getClass());
        }
    }

    /**
     * Waits for the station's build operation (begun here if it is only queued: a queued build has no operation until something begins it), then for the save
     * that releases its area, then for the station ready with nothing moving it.
     */
    private static void built(TestSingleplayerContext world, CompoundTag[] station)
    {
        String id = world.getServer().computeOnServer(server -> station[0].getStringOr("id", ""));
        ClientWaits.operation(world.getServer(), server -> StationBuilds.begin(server, station[0]));
        ClientWaits.operation(world.getServer(), server -> BuildJournal.savingOf(server, id));
        ClientWaits.waitFor(world.getServer(), server -> StationAccess.ready(station[0]) && !TransferLocks.inTransit(server, station[0]));
    }

    /** The ship docked at the station's far berth, as the docking left it or made now from two blocks out by the docking fixture; updates the doors. */
    private static void farBerth(ClientGameTestContext c, TestSingleplayerContext world, String shipId, String stationId, BlockPos farPort, BlockPos[] doors)
    {
        var fixture = world.getServer().computeOnServer(server -> DockingFixtures.atBerth(server, world.getConnection().getServerPlayer(), shipId, stationId, farPort).orElse(null));
        if (fixture != null)
            ClientWaits.operation(world.getServer(), server -> Optional.of(fixture));
        ClientWaits.waitFor(c, mc -> !(mc.gui.screen() instanceof TravelScreen));
        world.getServer().runOnServer(server ->
        {
            var v = WorldStore.get(server).repository().find(shipId);
            var d = v.getCompoundOrEmpty("dock");
            doors[0] = WorldStore.pos(v, "base").offset(WorldStore.pos(d, "sourcePort"));
            doors[1] = WorldStore.pos(WorldStore.get(server).repository().find(stationId), "base").offset(WorldStore.pos(d, "targetPort"));
        });
        c.runOnClient(mc ->
        {
            if (mc.gui.screen() != null)
                mc.gui.screen().onClose();
        });
    }
}
