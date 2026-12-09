package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.content.machine.MachineMenu;
import com.nullandkale.nullspace.content.machine.MachineMenus;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.CourseService;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.MachineTestUi;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.MachineScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;

import com.mojang.blaze3d.platform.InputConstants;

/** Real terminal packets and loading-screen acknowledgments, without synthetic readiness. */
public final class StationClientGameTest implements FabricClientGameTest
{
    /** A docked visitor and its berth as they stand once their hulls have joined: their ids and the Docking Bases under their two doors. */
    public record Docked(String visitor, String host, BlockPos visitorDoor, BlockPos hostDoor)
    {}

    private static CompoundTag vessel(net.minecraft.server.MinecraftServer server, String id)
    {
        return WorldStore.get(server).repository().find(id);
    }

    /**
     * Waits for {@code visitor} to clamp and join its berth (its hull moved beside the berth, with the crew, behind the fade) and for the fade to clear, and
     * returns where the two doors now are. Joining replaces the saved records, so read them again by id afterwards.
     */
    public static Docked docked(ClientGameTestContext c, TestSingleplayerContext world, String visitor)
    {
        // The course flies to the berth and hands over to the docking operation: wait for that operation to have begun (or, already over, left the ship
        // joined), then for its end. Docking is done once its berth is secured (the arm built and saved, nothing holding either vessel): until then its
        // doors refuse a click.
        ClientWaits.waitFor(world.getServer(), server ->
        {
            var v = vessel(server, visitor);
            var d = v == null ? new CompoundTag() : v.getCompoundOrEmpty("dock");
            return com.nullandkale.nullspace.core.operations.Operations.current(server, com.nullandkale.nullspace.gameplay.docking.DockingManeuver.DOCKING, visitor).isPresent() || d.getStringOr("state", "").equals("CLAMPED") && d.getBooleanOr("joined", false);
        });
        ClientWaits.operation(world.getServer(), server -> com.nullandkale.nullspace.core.operations.Operations.current(server, com.nullandkale.nullspace.gameplay.docking.DockingManeuver.DOCKING, visitor));
        // The course that flew there ends on its own pass once the ship is clamped, and the join's move of the hull is a transfer: wait for both.
        ClientWaits.operation(world.getServer(), server -> com.nullandkale.nullspace.core.operations.Operations.current(server, CourseService.COURSE, visitor));
        ClientWaits.operation(world.getServer(), server -> com.nullandkale.nullspace.gameplay.travel.TravelService.transferOf(server, visitor));
        ClientWaits.waitFor(world.getServer(), server ->
        {
            var v = vessel(server, visitor);
            var d = v == null ? new CompoundTag() : v.getCompoundOrEmpty("dock");
            return d.getStringOr("state", "").equals("CLAMPED") && d.getBooleanOr("joined", false) && !TransferLocks.inTransit(server, v) && !CourseService.active(v);
        });
        ClientWaits.waitFor(c, mc -> !(mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.TravelScreen));
        // The clamp is heard beside the berth, where the crew now are, after the loading screen.
        ClientWaits.waitFor(c, mc -> com.nullandkale.nullspace.render.sound.ClientSounds.heard("dock.clamp") > .3 && com.nullandkale.nullspace.render.sound.ClientSounds.heardHere("dock.clamp") > 0);
        return world.getServer().computeOnServer(server ->
        {
            var v = vessel(server, visitor);
            var d = v.getCompoundOrEmpty("dock");
            var h = vessel(server, d.getStringOr("target", ""));
            return new Docked(visitor, h.getStringOr("id", ""), WorldStore.pos(v, "base").offset(WorldStore.pos(d, "sourcePort")), WorldStore.pos(h, "base").offset(WorldStore.pos(d, "targetPort")));
        });
    }

    /**
     * Walks from one joined vessel into the other with real input: from the chamber behind {@code fromDoor}, a click opens that door, the player walks the
     * docking arm, a click opens the far door, and they walk on into the other vessel, which makes them its crew.
     */
    public static void walkThrough(ClientGameTestContext c, TestSingleplayerContext world, String from, BlockPos fromDoor, String to, BlockPos toDoor)
    {
        float yaw = world.getServer().computeOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            p.closeContainer();
            var port = DockingPorts.readPort(p.level(), vessel(server, from), fromDoor, false);
            var at = port.anchors().getFirst();
            p.teleportTo(p.level(), at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), port.facing().toYRot(), 0, true);
            return port.facing().toYRot();
        });
        ClientWaits.teleported(world);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
        openDoor(c, world, fromDoor);
        c.getInput().lookAt(yaw, 0);
        // Part of the arm may lie inside the far vessel's area (its hull ahead of its door), so progress is measured from the far door, outward along its facing.
        walk(c, world, () -> outward(world, to, toDoor) < 2.3);
        openDoor(c, world, toDoor);
        c.getInput().lookAt(yaw, 0);
        walk(c, world, () -> outward(world, to, toDoor) < -.7);
        ClientWaits.waitFor(world.getServer(), server -> vessel(server, to).getListOrEmpty("crew").stream().anyMatch(t -> ((CompoundTag) t).getStringOr("id", "").equals(world.getConnection().getServerPlayer().getUUID().toString())));
    }

    /** How far the player stands outside the door over {@code base}, along the door's outward facing: negative once they are through it, in the cabin. */
    private static double outward(TestSingleplayerContext world, String vessel, BlockPos base)
    {
        return world.getServer().computeOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var port = DockingPorts.readPort(p.level(), vessel(server, vessel), base, false);
            return p.position().subtract(net.minecraft.world.phys.Vec3.atBottomCenterOf(port.outer())).dot(com.nullandkale.nullspace.model.docking.DockingMotion.normal(port.facing()));
        });
    }

    private static void openDoor(ClientGameTestContext c, TestSingleplayerContext world, BlockPos base)
    {
        c.getInput().lookAt(base.above());
        boolean open = world.getServer().computeOnServer(server -> ShipDoors.open(world.getConnection().getServerPlayer().level().getBlockState(base.above())));
        if (!open)
        {
            // The click goes to what the crosshair is on: this door, either half, once the turn has reached it (until then it may still be on another door).
            ClientWaits.waitFor(c, mc -> mc.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && (hit.getBlockPos().equals(base.above()) || hit.getBlockPos().equals(base.above(2))));
            c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.waitFor(world.getServer(), server -> ShipDoors.open(world.getConnection().getServerPlayer().level().getBlockState(base.above())));
        }
    }

    private static void walk(ClientGameTestContext c, TestSingleplayerContext world, java.util.function.BooleanSupplier arrived)
    {
        c.getInput().holdKey(InputConstants.KEY_W);
        try
        {
            ClientWaits.until(c, arrived, "the player walking across the docking arm", () ->
            {});
        }
        finally
        {
            c.getInput().releaseKey(InputConstants.KEY_W);
        }
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            var ids = new String[2];
            var doors = new BlockPos[2];
            var hostPort = new BlockPos[1];
            var batteries = new int[2][];
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                var ship = StationGameTest.fixture(level, true);
                ship.putString("home", "Halcyon Courier - abandoned freighter");
                var station = StationGameTest.fixture(level, false);
                var sourcePort = DockingPorts.firstPort(level, ship);
                for (var door : List.of(sourcePort.outer(), sourcePort.outer().above()))
                    level.setBlock(door, level.getBlockState(door).setValue(net.minecraft.world.level.block.DoorBlock.FACING, sourcePort.facing().getOpposite()), 18);
                var p = world.getConnection().getServerPlayer();
                station.putString("owner", p.getUUID().toString());
                var start = StationGameTest.boardingPoint(level, ship);
                p.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
                p.getInventory().add(new ItemStack(Items.DIAMOND, 7));
                ids[0] = ship.getStringOr("id", "");
                ids[1] = station.getStringOr("id", "");
                doors[0] = sourcePort.controller();
                doors[1] = DockingPorts.ports(level, station).getFirst().controller();
                hostPort[0] = doors[1];
                ShipService.open(p, WorldStore.pos(ship, "controller"), "Station docking test");
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.terminal(c);
            // Each phase starts from the state it needs, made by a fixture when the phase before it did not leave it there, so one run shows every broken step.
            var phases = new com.nullandkale.nullspace.testing.ClientPhases(c, getClass());
            phases.run("the Scanner chooses the station", () -> scanner(c, world, ids));
            phases.run("the docking flight joins the berth", () ->
            {
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var ship = vessel(server, ids[0]);
                    var selected = ShipDestination.selected(ship);
                    if (selected == null || !selected.reference().equals(ids[1]))
                        ShipDestination.select(p, ship, ShipDestination.catalog(p, ship).stream().filter(d -> d.reference().equals(ids[1])).findFirst().orElseThrow());
                    var at = StationGameTest.boardingPoint(p.level(), ship);
                    p.teleportTo(at.x, at.y, at.z);
                    ShipService.open(p, WorldStore.pos(ship, "controller"), "Scanner target selected");
                });
                ClientWaits.teleported(world);
                ClientWaits.terminal(c);
                ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(14).contains("Test station"));
                c.takeScreenshot("nullspace-unified-docking");
                ShipControlTestUi.action(c, ShipControl.Action.ENGAGE);
                docked(c, world, ids[0]);
                world.getServer().runOnServer(server ->
                {
                    if (!WorldStore.bounds(vessel(server, ids[0])).contains(world.getConnection().getServerPlayer().blockPosition()))
                        throw new AssertionError("The crew move with the hull to the berth");
                });
            });
            phases.run("the berth's controls and its arm", () ->
            {
                berth(c, world, ids, doors, hostPort[0]);
                c.runOnClient(mc ->
                {
                    if (mc.gui.screen() != null)
                        mc.gui.screen().onClose();
                });
                ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var at = DockingPorts.readPort(p.level(), vessel(server, ids[0]), doors[0], true).anchors().getFirst();
                    p.teleportTo(at.getX() + .5, at.getY(), at.getZ() + .5);
                    MachineMenus.open(p, doors[0]);
                });
                ClientWaits.teleported(world);
                ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof MachineScreen);
                c.takeScreenshot("nullspace-station-dock-controls");
                c.runOnClient(mc -> mc.gui.screen().onClose());
                power(world, ids, batteries, false);
                // The docking arm from the ship's chamber, seen through its open door.
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    var port = DockingPorts.readPort(p.level(), vessel(server, ids[0]), doors[0], false);
                    var at = port.anchors().getFirst();
                    ShipDoors.setOpen(p.level(), doors[0].above(), true);
                    ShipDoors.setOpen(p.level(), doors[1].above(), true);
                    p.teleportTo(p.level(), at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), port.facing().toYRot(), 8, true);
                });
                ClientWaits.teleported(world);
                ClientWaits.chunksRendered(world.getConnection());
                ClientWaits.rendered(c);
                c.takeScreenshot("nullspace-docking-arm");
                world.getServer().runOnServer(server ->
                {
                    ShipDoors.setOpen(world.getConnection().getServerPlayer().level(), doors[0].above(), false);
                    ShipDoors.setOpen(world.getConnection().getServerPlayer().level(), doors[1].above(), false);
                });
                power(world, ids, batteries, true);
            });
            phases.run("boarding the station across the arm in a blackout", () ->
            {
                berth(c, world, ids, doors, hostPort[0]);
                power(world, ids, batteries, false);
                try
                {
                    walkThrough(c, world, ids[0], doors[0], ids[1], doors[1]);
                    c.takeScreenshot("nullspace-docked-blackout-arrival");
                }
                finally
                {
                    power(world, ids, batteries, true);
                }
                ClientWaits.chunksRendered(world.getConnection());
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    // The station's middle room, seen from its doorway: placed from the station's own base.
                    var room = WorldStore.pos(vessel(server, ids[1]), "base");
                    p.teleportTo(p.level(), room.getX() + 8.5, room.getY() + 3, room.getZ() + 8.5, Set.of(), -90, 5, true);
                    ShipDoors.setOpen(p.level(), room.offset(15, 3, 8), true);
                });
                ClientWaits.arrived(c, world);
                ClientWaits.rendered(c);
                c.takeScreenshot("nullspace-waypoint-station-interior");
                world.getServer().runOnServer(server ->
                {
                    if (world.getConnection().getServerPlayer().getInventory().countItem(Items.DIAMOND) != 7)
                        throw new AssertionError("Station boarding changed inventory");
                });
            });
            phases.run("the station core and a visitor's view", () ->
            {
                aboardStation(world, ids);
                stationCore(c, world, ids);
            });
            phases.run("the walk back and the undock", () ->
            {
                berth(c, world, ids, doors, hostPort[0]);
                aboardStation(world, ids);
                power(world, ids, batteries, false);
                try
                {
                    walkThrough(c, world, ids[1], doors[1], ids[0], doors[0]);
                }
                finally
                {
                    power(world, ids, batteries, true);
                }
                undock(c, world, ids);
            });
            phases.run("a derelict's claim", () -> derelictClaim(c, world, ids));
            phases.finish();
            ClientTestEvidence.passed(getClass());
        }
    }

    /** The Scanner block's terminal, opened from its machine screen, picks the station as the destination of the ship's real docking course. */
    private static void scanner(ClientGameTestContext c, TestSingleplayerContext world, String[] ids)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var scanner = ShipSystems.connected(p.level(), vessel(server, ids[0])).stream().filter(pos -> p.level().getBlockState(pos).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
            ((MachineBlockEntity) p.level().getBlockEntity(scanner)).setItem(0, new ItemStack(ModBlocks.SYSTEM_UPGRADE));
            p.teleportTo(scanner.getX() + .5, scanner.getY(), scanner.getZ() + 1.5);
            MachineMenus.open(p, scanner);
        });
        ClientWaits.teleported(world);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof MachineScreen m && m.getMenu().reading.getStringOr("mode", "").equals("local_scanner"));
        c.runOnClient(mc ->
        {
            var screen = (MachineScreen) mc.gui.screen();
            var buttons = screen.children().stream().filter(w -> w instanceof net.minecraft.client.gui.components.Button).map(w -> (net.minecraft.client.gui.components.Button) w).toList();
            if (buttons.stream().anyMatch(b -> Set.of("Nearby", "Destinations", "Set destination").contains(b.getMessage().getString())))
                throw new AssertionError("Equipment upgrades cannot expose the retired destination browser");
            var open = buttons.stream().filter(b -> b.getMessage().getString().equals("Open scanner")).findFirst().orElseThrow();
            screen.mouseClicked(new net.minecraft.client.input.MouseButtonEvent(open.getX() + open.getWidth() / 2.0, open.getY() + open.getHeight() / 2.0, new net.minecraft.client.input.MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
        });
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
        ShipControlTestUi.scannerDestination(c, "Test station", "Stations");
        world.getServer().runOnServer(server ->
        {
            var selected = ShipDestination.selected(vessel(server, ids[0]));
            if (selected == null || !selected.reference().equals(ids[1]))
                throw new AssertionError("The unified Scanner must select this station for the real docking course");
        });
        c.takeScreenshot("nullspace-scanner-destination");
    }

    /**
     * The ship docked at the station's berth with its berth set up: as the docking flight left it, or made now from two blocks out by the docking fixture.
     * Updates the two doors, which the join moved.
     */
    private static void berth(ClientGameTestContext c, TestSingleplayerContext world, String[] ids, BlockPos[] doors, BlockPos hostPort)
    {
        var fixture = world.getServer().computeOnServer(server -> com.nullandkale.nullspace.gameplay.docking.DockingFixtures.atBerth(server, world.getConnection().getServerPlayer(), ids[0], ids[1], hostPort).orElse(null));
        if (fixture != null)
            ClientWaits.operation(world.getServer(), server -> java.util.Optional.of(fixture));
        ClientWaits.waitFor(c, mc -> !(mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.TravelScreen));
        world.getServer().runOnServer(server ->
        {
            var v = vessel(server, ids[0]);
            var d = v.getCompoundOrEmpty("dock");
            doors[0] = WorldStore.pos(v, "base").offset(WorldStore.pos(d, "sourcePort"));
            doors[1] = WorldStore.pos(vessel(server, ids[1]), "base").offset(WorldStore.pos(d, "targetPort"));
        });
    }

    /** The player aboard the station as its crew: as boarding left them, or put there now. */
    private static void aboardStation(TestSingleplayerContext world, String[] ids)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var station = vessel(server, ids[1]);
            boolean crew = station.getListOrEmpty("crew").stream().anyMatch(t -> ((CompoundTag) t).getStringOr("id", "").equals(p.getUUID().toString()));
            var room = WorldStore.pos(station, "base");
            if (!crew || !WorldStore.bounds(station).contains(p.blockPosition()))
                com.nullandkale.nullspace.gameplay.docking.DockingFixtures.aboard(p, vessel(server, ids[0]), station, new net.minecraft.world.phys.Vec3(room.getX() + 8.5, room.getY() + 3, room.getZ() + 8.5));
        });
    }

    /** Switches both vessels' power off (a blackout, keeping what their batteries held) or back on with it. */
    private static void power(TestSingleplayerContext world, String[] ids, int[][] held, boolean on)
    {
        world.getServer().runOnServer(server ->
        {
            var level = server.getLevel(TravelService.SPACE);
            for (int i = 0; i < 2; i++)
            {
                var vessel = vessel(server, ids[i]);
                if (on)
                    com.nullandkale.nullspace.testing.TestPower.restore(vessel, held[i] == null ? new int[0] : held[i]);
                else
                    held[i] = com.nullandkale.nullspace.testing.TestPower.blackout(vessel);
                ShipSystems.stepNow(level, vessel);
                if (!on && ShipSystems.power(level, vessel, PowerBus.System.CONTROLS) != 0)
                    throw new AssertionError("Blackout fixture still has controls power");
            }
        });
    }

    /**
     * The Station Core's Systems page: the Station tab's rename and access and its design choice, a world station's page, and a derelict ship's, which
     * offers its claim and goes on at the ship's controls.
     */
    private static void stationCore(ClientGameTestContext c, TestSingleplayerContext world, String[] ids)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var core = WorldStore.pos(vessel(server, ids[1]), "controller");
            p.teleportTo(core.getX() + .5, core.getY(), core.getZ() + 1.5);
            StationService.open(p, core, "");
        });
        ClientWaits.teleported(world);
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("STATION SYSTEMS"));
        ClientWaits.withoutOverlay(c);
        c.runOnClient(mc ->
        {
            var t = (TerminalScreen) mc.gui.screen();
            if (!ShipControlTestUi.clickLabel(t, "[ Station ]"))
                throw new AssertionError("A station's Systems page has its Station tab");
        });
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && rows(t).contains("[ Rivet: 4 cargo piers ]") && rows(t).contains("[ Rename ]"));
        c.runOnClient(mc ->
        {
            var t = (TerminalScreen) mc.gui.screen();
            ShipControlTestUi.click(t, 12, 5);
            t.keyPressed(new KeyEvent(InputConstants.KEY_A, 0, InputConstants.MOD_CONTROL));
            mc.keyboardHandler.textInput(mc.getWindow().handle(), "Test station updated");
            ShipControlTestUi.clickLabel(t, "[ Rename ]");
        });
        ClientWaits.waitFor(world.getServer(), server -> vessel(server, ids[1]).getStringOr("home", "").equals("Test station updated"));
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && rows(t).contains("Test station updated") && rows(t).contains("[ Crew only ]"));
        c.runOnClient(mc -> ShipControlTestUi.clickLabel((TerminalScreen) mc.gui.screen(), "[ Crew only ]"));
        ClientWaits.waitFor(world.getServer(), server -> vessel(server, ids[1]).getStringOr("access", "").equals("private"));
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && rows(t).contains("[ Let visitors in ]"));
        c.takeScreenshot("nullspace-station-core");
        // The station plays a place the world made for a moment, then is the player's again: later phases dock to it and walk through it.
        var before = world.getServer().computeOnServer(server -> vessel(server, ids[1]).copy());
        try
        {
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var station = vessel(server, ids[1]);
                station.putString("owner", "");
                station.putBoolean("worldGenerated", true);
                station.putInt("encounterKind", 0);
                station.putString("access", "public");
                var core = WorldStore.pos(station, "controller");
                p.teleportTo(p.level(), core.getX() + .5, core.getY(), core.getZ() + 1.5, Set.of(), 0, 0, true);
                StationService.open(p, core, "");
            });
            ClientWaits.teleported(world);
            ClientWaits.terminal(c);
            // A place the world made is not planned by its visitors: its page has no design to choose.
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("STATION SYSTEMS") && rows(t).contains("[ Station ]"));
            c.runOnClient(mc -> ShipControlTestUi.clickLabel((TerminalScreen) mc.gui.screen(), "[ Station ]"));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && rows(t).contains("[ Rename ]") && !rows(t).contains("[ Rivet: 4 cargo piers ]"));
            c.takeScreenshot("nullspace-encounter-station");
            c.runOnClient(mc -> mc.gui.screen().onClose());
            ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
        }
        finally
        {
            world.getServer().runOnServer(server ->
            {
                var station = vessel(server, ids[1]);
                for (var key : java.util.List.of("owner", "worldGenerated", "encounterKind", "access"))
                    if (before.contains(key))
                        station.put(key, before.get(key).copy());
                    else
                        station.remove(key);
            });
        }
    }

    /**
     * A derelict ship offers its claim at its controller, and claiming it makes it a live ship of the player's. Last of the class: the claim turns the
     * test station into a ship for good.
     */
    private static void derelictClaim(ClientGameTestContext c, TestSingleplayerContext world, String[] ids)
    {
        // Back aboard the station first, as its crew: the ship the player left by undocking is where they would otherwise be returned to.
        aboardStation(world, ids);
        ClientWaits.teleported(world);
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var station = vessel(server, ids[1]);
            station.putString("owner", "");
            station.putBoolean("worldGenerated", true);
            station.putBoolean("salvage", true);
            station.putInt("encounterKind", 1);
            var core = WorldStore.pos(station, "controller");
            p.teleportTo(p.level(), core.getX() + .5, core.getY(), core.getZ() + 1.5, Set.of(), 0, 0, true);
            StationService.open(p, core, "");
        });
        ClientWaits.teleported(world);
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("SHIP SYSTEMS") && rows(t).contains("[ Claim ship ]"));
        c.takeScreenshot("nullspace-derelict-claim");
        c.runOnClient(mc ->
        {
            if (!ShipControlTestUi.clickLabel((TerminalScreen) mc.gui.screen(), "[ Claim ship ]"))
                throw new AssertionError("A powered derelict offers its claim");
        });
        ClientWaits.waitFor(world.getServer(), server -> vessel(server, ids[1]).getStringOr("owner", "").equals(world.getConnection().getServerPlayer().getUUID().toString()) && server.getLevel(TravelService.SPACE).getBlockState(WorldStore.pos(vessel(server, ids[1]), "controller")).is(ModBlocks.COMPUTER));
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("SHIP CONTROLLER"));
        ClientWaits.waitFor(world.getServer(), server -> !TransferLocks.busy(world.getConnection().getServerPlayer()));
        c.runOnClient(mc -> mc.gui.screen().onClose());
        ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
    }

    /** Every row of the terminal's screen, as one text. */
    private static String rows(TerminalScreen t)
    {
        var out = new StringBuilder();
        for (int row = 0; row < com.nullandkale.nullspace.ui.terminal.TerminalBuffer.ROWS; row++)
            out.append(t.buffer().row(row)).append(' ');
        return out.toString();
    }

    /** Back aboard the ship: inventory kept, Undock moves the hull to an area of its own with the crew, the release is heard there, and it backs away. */
    private static void undock(ClientGameTestContext c, TestSingleplayerContext world, String[] ids)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            if (p.getInventory().countItem(Items.DIAMOND) != 7)
                throw new AssertionError("Station return changed inventory");
            ShipService.open(p, WorldStore.pos(vessel(server, ids[0]), "controller"), "");
        });
        ClientWaits.terminal(c);
        Object releaseBefore = c.computeOnClient(mc -> com.nullandkale.nullspace.render.sound.ClientSounds.latest("dock.release"));
        String before = world.getServer().computeOnServer(server -> "propulsion " + com.nullandkale.nullspace.gameplay.navigation.NavigationService.propulsion(server.getLevel(TravelService.SPACE), vessel(server, ids[0])) + ", dock " + vessel(server, ids[0]).getCompoundOrEmpty("dock") + ", station crew " + vessel(server, ids[1]).getListOrEmpty("crew"));
        ShipControlTestUi.action(c, ShipControl.Action.UNDOCK);
        String screen = c.computeOnClient(mc ->
        {
            if (!(mc.gui.screen() instanceof TerminalScreen t))
                return String.valueOf(mc.gui.screen());
            var rows = new StringBuilder();
            for (int row = 0; row < 24; row++)
                rows.append(t.buffer().row(row).strip()).append(" | ");
            return rows.toString();
        });
        // The hull first moves to an area of its own (with the player, behind the fade), then backs away: the undocking operation says when it has.
        try
        {
            // The request reaches the server as a packet; once it has, the dock is leaving and its undocking operation runs until it is gone.
            ClientWaits.waitFor(world.getServer(), server -> com.nullandkale.nullspace.core.operations.Operations.current(server, com.nullandkale.nullspace.gameplay.docking.DockingManeuver.UNDOCKING, ids[0]).isPresent() || !vessel(server, ids[0]).contains("dock"));
            ClientWaits.operation(world.getServer(), server -> com.nullandkale.nullspace.core.operations.Operations.current(server, com.nullandkale.nullspace.gameplay.docking.DockingManeuver.UNDOCKING, ids[0]));
            world.getServer().runOnServer(server ->
            {
                if (vessel(server, ids[0]) == null || vessel(server, ids[0]).contains("dock"))
                    throw new AssertionError("The undocking finished with the dock still held");
            });
        }
        catch (AssertionError stuck)
        {
            String after = world.getServer().computeOnServer(server -> vessel(server, ids[0]).getStringOr("flightStatus", "") + " " + vessel(server, ids[0]).getCompoundOrEmpty("dock"));
            throw new AssertionError("Undocking never finished. Before: " + before + ". Terminal: " + screen + ". Now: " + after, stuck);
        }
        // The release is heard where the crew now are, after the loading screen, not left behind at the berth.
        ClientWaits.waitFor(c, mc -> com.nullandkale.nullspace.render.sound.ClientSounds.latest("dock.release") != releaseBefore && com.nullandkale.nullspace.render.sound.ClientSounds.heard("dock.release") > .3 && com.nullandkale.nullspace.render.sound.ClientSounds.heardHere("dock.release") > 0);
        world.getServer().runOnServer(server ->
        {
            if (!WorldStore.bounds(vessel(server, ids[0])).contains(world.getConnection().getServerPlayer().blockPosition()))
                throw new AssertionError("The crew leave with the hull");
        });
        // The undocking operation's end releases the player: nothing may still hold them.
        world.getServer().runOnServer(server ->
        {
            if (TransferLocks.busy(world.getConnection().getServerPlayer()))
                throw new AssertionError("The undock finished with the player still held");
        });
    }
}
