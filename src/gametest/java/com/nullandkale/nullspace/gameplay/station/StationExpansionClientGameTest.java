package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/** Real expansion/build buttons, full-size construction, remote rendering and far-side boarding. */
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
                station[0] = StationBuilds.queue(server, UUID.randomUUID().toString(), "Full-size Harbor", "sol_terra", new Vec3(-3000, 0, -2800), p.getUUID().toString(), StationBlueprint.foundation(), true);
                station[0].putBoolean("buildPaid", true);
                p.getInventory().add(new ItemStack(ModBlocks.STATION_MODULE, 28));
            });
            ClientWaits.waitFor(world.getServer(), server -> StationAccess.ready(station[0]) && !TransferLocks.inTransit(server, station[0]), 600);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var core = WorldStore.pos(station[0], "controller");
                p.teleportTo(server.getLevel(TravelService.SPACE), core.getX() + .5, core.getY(), core.getZ() + 1.5, Set.of(), 180, 0, true);
                StationService.open(p, core, "");
            });
            ClientWaits.terminal(c);
            ClientWaits.actionsReady(c);
            c.runOnClient(mc -> ShipControlTestUi.click((TerminalScreen) mc.gui.screen(), 50, 4));
            ClientWaits.waitFor(world.getServer(), server -> station[0].getIntOr("width", 32) == 128, 200);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(4).contains("1/16"), 200);
            c.takeScreenshot("nullspace-expanded-station-core");
            ClientWaits.actionsReady(c);
            c.runOnClient(mc -> ShipControlTestUi.click((TerminalScreen) mc.gui.screen(), 43, 12));
            ClientWaits.waitFor(world.getServer(), server -> station[0].contains("stationBuild"), 200);
            c.runOnClient(mc -> mc.gui.screen().onClose());
            ClientWaits.serverClosed(c);
            ClientWaits.waitFor(world.getServer(), server -> StationAccess.ready(station[0]) && !TransferLocks.inTransit(server, station[0]), 1600);
            world.getServer().runOnServer(server ->
            {
                if (station[0].getCompoundOrEmpty("roomPieces").size() != 28)
                    throw new AssertionError("All 28 room kits must be recorded");
                var p = world.getConnection().getServerPlayer();
                var base = WorldStore.pos(station[0], "base");
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(p.level(), base.getX() + 64, base.getY() + 92, base.getZ() - 36, Set.of(), 0, 0, true);
            });
            c.runOnClient(mc ->
            {
                mc.options.renderDistance().set(12);
                mc.options.broadcastOptions();
            });
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.isSpectator() && mc.player.distanceToSqr(64, 188, -36) < 1, 200);
            var base = world.getServer().computeOnServer(server -> WorldStore.pos(station[0], "base"));
            // The far-side berth: the easternmost port, whichever tile the generated ring puts it on.
            var far = world.getServer().computeOnServer(server -> DockingPorts.ports(server.getLevel(TravelService.SPACE), station[0]).stream().max(Comparator.comparingInt(port -> port.controller().getX())).orElseThrow().controller().subtract(WorldStore.pos(station[0], "base")));
            c.getInput().lookAt(base.offset(64, 4, 64));

            ClientWaits.waitFor(c, mc -> mc.level != null && java.util.stream.Stream.of(base.offset(8, 4, 8), base.offset(120, 4, 8), base.offset(8, 4, 120), base.offset(120, 4, 120)).allMatch(at ->
            {
                long section = net.minecraft.core.SectionPos.asLong(at.getX() >> 4, at.getY() >> 4, at.getZ() >> 4);
                return mc.levelRenderer.visibleSections().stream().anyMatch(rendered -> rendered.getSectionNode() == section && rendered.getSectionMesh().hasRenderableLayers());
            }), 600);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-full-station-ring");
            ClientWaits.waitFor(world.getServer(), server -> ShipAir.breathable(server.getLevel(TravelService.SPACE), station[0], base.offset(far).offset(-1, 2, 0)), 2400);

            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                ship[0] = StationGameTest.fixture(level, new BlockPos(4096, 96, 0), true);
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                station[0].getListOrEmpty("crew").removeIf(tag -> ((CompoundTag) tag).getStringOr("id", "").equals(p.getUUID().toString()));
                var member = new CompoundTag();
                member.putString("id", p.getUUID().toString());
                ship[0].getListOrEmpty("crew").add(member);
                p.teleportTo(level, 4130, 112, 16, Set.of(), 90, 0, true);
                doors[0] = DockingPorts.firstPort(level, ship[0]).controller();
                doors[1] = DockingPorts.ports(level, station[0]).stream().filter(port -> port.controller().equals(base.offset(far))).findFirst().orElseThrow().controller();
            });
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.distanceToSqr(4130, 112, 16) < 1 && mc.level.hasChunkAt(new BlockPos(4096, 96, 0)), 200);
            c.getInput().lookAt(new BlockPos(3960, 100, 64));
            ClientWaits.forTime(c, 50, "the far station's scene drawn in at its distance");
            c.takeScreenshot("nullspace-full-station-remote");
            ClientWaits.waitFor(world.getServer(), server -> ShipAir.breathable(server.getLevel(TravelService.SPACE), station[0], doors[1].above().west().above()), 2400);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var at = StationGameTest.boardingPoint(p.level(), ship[0]);
                p.setGameMode(GameType.SURVIVAL);
                p.teleportTo(p.level(), at.x, at.y, at.z, Set.of(), 0, 0, true);
            });
            // Aboard a ship in space the client has the hull's own chunks, not the empty ones round it: wait for the player to be where the server put them.
            var boarded = world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().position());
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.position().distanceToSqr(boarded) < 1, 1200);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                ShipService.open(p, WorldStore.pos(ship[0], "controller"), "Choose the far-side station port");
            });
            ClientWaits.controller(c);
            ShipControlTestUi.destination(c, world, far.getX() + "," + far.getY() + "," + far.getZ(), "Ports");
            c.takeScreenshot("nullspace-far-station-port-discovery");
            ShipControlTestUi.action(c, ShipControl.Action.DOCK);
            String shipId = world.getServer().computeOnServer(server -> ship[0].getStringOr("id", ""));
            var docked = StationClientGameTest.docked(c, world, shipId, 1800);
            // Joining moved the ship's blocks beside the far berth and replaced the saved records: read them again.
            world.getServer().runOnServer(server ->
            {
                ship[0] = WorldStore.get(server).repository().find(shipId);
                station[0] = WorldStore.get(server).repository().find(docked.host());
                doors[0] = docked.visitorDoor();
                doors[1] = docked.hostDoor();
            });
            StationClientGameTest.walkThrough(c, world, shipId, doors[0], docked.host(), doors[1]);
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.level != null && mc.player.getX() > base.getX() + 96 && mc.player.getX() < base.getX() + 128 && mc.level.hasChunkAt(base.offset(far).above()), 200);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-full-station-far-berth");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                if (!WorldStore.bounds(station[0]).contains(p.blockPosition()) || p.getX() < base.getX() + 96)
                    throw new AssertionError("Boarded far side of station");
            });
            StationClientGameTest.walkThrough(c, world, docked.host(), doors[1], shipId, doors[0]);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                ShipService.open(p, WorldStore.pos(ship[0], "controller"), "");
            });
            ClientWaits.terminal(c);
            ShipControlTestUi.action(c, ShipControl.Action.UNDOCK);
            ClientWaits.waitFor(world.getServer(), server -> WorldStore.get(server).repository().find(shipId) != null && !WorldStore.get(server).repository().find(shipId).contains("dock"), 1200);
            world.getServer().runOnServer(server -> WorldStore.get(server).save());
            ClientTestEvidence.passed(getClass());
        }
    }
}
