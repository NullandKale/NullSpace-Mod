package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.SphereLab;
import com.nullandkale.nullspace.dev.SystemsLab;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;

public final class ShipSystemsGameTest
{
    @GameTest
    public void closedDoorOccupantsBreatheTheRoomWithoutOpeningTheSeal(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        var helm = ShipTestFixture.build(level, base);
        var ship = new net.minecraft.nbt.CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("depth", 8);
        var store = WorldStore.get(level.getServer());
        com.nullandkale.nullspace.testing.TestVessels.add(store, ship);
        try
        {
            SystemsUpgrade.upgrade(level, ship);
            var door = base.offset(3, 3, 0);
            long quantity = ShipAir.rooms(level, ship).stream().mapToLong(ShipAir.RoomReading::quantity).sum();
            for (var at : List.of(door, door.above()))
                ctx.assertTrue(ShipAir.oxygen(level, ship, at) > 0 && ShipAir.breathable(level, ship, at), "Both halves of a closed door inherit breathable room air");
            ctx.assertTrue(!ShipAir.breathable(level, ship, base.offset(0, 4, 4)), "Solid hull blocks do not become breathable");
            ctx.assertTrue(ShipAir.rooms(level, ship).stream().allMatch(r -> r.leaks() == 0) && ShipAir.rooms(level, ship).stream().mapToLong(ShipAir.RoomReading::quantity).sum() == quantity, "Door occupancy neither opens the seal nor creates gas");
            ctx.succeed();
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(store, ship);
        }
    }

    @GameTest
    public void upgradeDistinguishesMissingDisconnectedAndOutsideEquipment(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        for (int x = 0; x < 8; x++)
            for (int z = 0; z < 8; z++)
            {
                level.setBlock(base.offset(x, 0, z), Blocks.IRON_BLOCK.defaultBlockState(), 18);
                level.setBlock(base.offset(x, 4, z), Blocks.IRON_BLOCK.defaultBlockState(), 18);
            }
        var helm = base.offset(1, 1, 1);
        var battery = base.offset(2, 5, 2);
        var outside = base.offset(8, 1, 2);
        level.setBlock(helm, ModBlocks.COMPUTER.defaultBlockState(), 18);
        level.setBlock(base.offset(2, 1, 1), ModBlocks.BATTERY.defaultBlockState(), 18);
        level.setBlock(battery, ModBlocks.GENERATOR.defaultBlockState(), 18);
        level.setBlock(outside, ModBlocks.AIR_SUPPLY.defaultBlockState(), 18);
        var ship = new net.minecraft.nbt.CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putLong("base", base.asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("depth", 8);
        ship.putInt("height", 8);
        var store = WorldStore.get(level.getServer());
        com.nullandkale.nullspace.testing.TestVessels.add(store, ship);
        var player = ctx.makeMockServerPlayerInLevel();
        player.teleportTo(helm.getX() + .5, helm.getY(), helm.getZ() + .5);
        try
        {
            var check = SystemsUpgrade.upgradeCheck(level, ship, helm);
            ctx.assertTrue(!check.ready() && check.message().contains("Generator: installed at " + battery.toShortString()) && check.message().contains("no block connection") && check.message().contains("Air Supply: nearby at " + outside.toShortString()) && check.message().contains("outside this ship's build area") && check.message().contains("Main controller: " + helm.toShortString()), "One diagnostic distinguishes disconnected upper deck, missing supply and outside" + " equipment: " + check.message());
            SystemsConsole.action(player, helm, ComputerTerminal.Action.UPGRADE);
            ctx.assertTrue(ComputerTerminal.reading(player, helm).contains("Generator: installed at " + battery.toShortString()), "Live refresh retains upgrade diagnostics instead of replacing them with the legacy" + " summary");
            ctx.assertTrue(!ShipSystems.enabled(ship), "A blocked upgrade returns feedback without enabling systems");
            level.setBlock(outside, Blocks.AIR.defaultBlockState(), 18);
            level.setBlock(base.offset(3, 1, 1), ModBlocks.COMPUTER.defaultBlockState(), 18);
            level.setBlock(base.offset(4, 1, 1), ModBlocks.AIR_SUPPLY.defaultBlockState(), 18);
            ctx.assertTrue(!SystemsUpgrade.upgradeCheck(level, ship, helm).ready(), "An upper deck still needs a physical connection");
            for (int y = 1; y < 4; y++)
                level.setBlock(base.offset(0, y, 0), Blocks.IRON_BLOCK.defaultBlockState(), 18);
            ctx.assertTrue(SystemsUpgrade.upgradeCheck(level, ship, helm).ready(), "A pillar between floors connects equipment on both decks");
            ctx.assertTrue(ComputerTerminal.reading(player, helm).contains("Required equipment is connected"), "Live diagnostics notice the repair and prompt for an explicit upgrade");
            SystemsConsole.action(player, helm, ComputerTerminal.Action.UPGRADE);
            ctx.assertTrue(ShipSystems.enabled(ship), "Repairing all reported issues permits the upgrade");
            ctx.succeed();
        }
        finally
        {
            level.getServer().getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.remove(store, ship);
        }
    }

    @GameTest
    public void equipmentDiagnosticsSwitchesAndSessions(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        var helm = ShipTestFixture.build(level, base);
        var store = WorldStore.get(level.getServer());
        var ship = new net.minecraft.nbt.CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("depth", 8);
        com.nullandkale.nullspace.testing.TestVessels.add(store, ship);
        var generator = base.offset(1, 3, 6);
        var battery = base.offset(2, 3, 6);
        level.setBlock(generator, ModBlocks.GENERATOR.defaultBlockState(), 18);
        FuelSystem.provision(level, generator, 64);
        level.setBlock(battery, ModBlocks.BATTERY.defaultBlockState(), 18);
        var player = ctx.makeMockServerPlayerInLevel();
        player.teleportTo(base.getX() + 2.5, base.getY() + 3, base.getZ() + 4.5);
        ctx.assertTrue(EquipmentPanel.equipmentStatus(level, generator).contains("SYSTEMS NOT SET UP"), "Equipment on a ship without systems explains how to set them up");
        SystemsUpgrade.upgrade(level, ship);
        ShipSystems.stepNow(level, ship);
        var system = ship.getCompoundOrEmpty("systems");
        system.putBoolean("supplyDisabled", true);
        ShipSystems.stepNow(level, ship);
        EquipmentPanel.use(player, generator);
        ctx.assertTrue(system.getBooleanOr("supplyDisabled", false), "Inspecting a generator must not silently restart it");
        EquipmentPanel.equipmentAction(player, generator, ComputerTerminal.Action.DEVICE_RESET);
        ShipSystems.stepNow(level, ship);
        ctx.assertTrue(ShipSystems.power(level, ship, PowerBus.System.CONTROLS) > 0, "Explicit manual restart recovers controls");
        var session = ComputerTerminal.issue(player, generator, "", "generator", Integer.toString(ShipSystems.revision(level, ship)));
        boolean wrongAction = false;
        try
        {
            ComputerTerminal.authorize(player, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.FIRE, "", "", ShipSystems.revision(level, ship)));
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            wrongAction = true;
        }
        ctx.assertTrue(wrongAction, "Equipment sessions cannot acquire helm actions");
        var stranger = ctx.makeMockServerPlayerInLevel();
        stranger.teleportTo(player.getX(), player.getY(), player.getZ());
        boolean stolen = false;
        try
        {
            ComputerTerminal.authorize(stranger, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.DEVICE_REFRESH, "", ""));
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            stolen = true;
        }
        ctx.assertTrue(stolen, "Equipment sessions must be player bound");
        int revision = ShipSystems.revision(level, ship);
        EquipmentPanel.equipmentAction(player, generator, ComputerTerminal.Action.DEVICE_DISABLE);
        boolean stale = false;
        try
        {
            ComputerTerminal.authorize(player, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.DEVICE_ENABLE, "", "", revision));
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            stale = true;
        }
        ctx.assertTrue(stale, "Concurrent equipment edits must reject stale revisions");
        ctx.assertTrue(EquipmentPanel.equipmentStatus(level, generator).contains("OFF (disabled)"), "Disabled equipment must explain its condition");
        var localPanel = EquipmentPanel.equipmentStatus(level, generator);
        ctx.assertTrue(!localPanel.contains(generator.toShortString()) && !localPanel.contains(ship.getStringOr("id", "").substring(0, 8)) && !localPanel.toUpperCase(Locale.ROOT).contains("GENERATOR"), "Equipment readings must omit coordinates, UUIDs and the repeated header name");
        boolean wrongHardware = false;
        try
        {
            EquipmentPanel.equipmentAction(player, base.offset(0, 3, 3), ComputerTerminal.Action.DEVICE_RESET);
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            wrongHardware = true;
        }
        ctx.assertTrue(wrongHardware, "Engine cannot invoke a supply reset");
        com.nullandkale.nullspace.testing.TestBlocks.set(level, generator, ModBlocks.AIR_SUPPLY.defaultBlockState());
        boolean replaced = false;
        try
        {
            ComputerTerminal.authorize(player, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.DEVICE_REFRESH, "", ""));
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            replaced = true;
        }
        ctx.assertTrue(replaced, "Replacing equipment closes the old hardware's session");
        var isolated = base.offset(7, 10, 7);
        level.setBlock(isolated, ModBlocks.CAMERA.defaultBlockState(), 18);
        ctx.assertTrue(EquipmentPanel.equipmentStatus(level, isolated).contains("DISCONNECTED"), "Detached equipment must report disconnection");
        var outside = base.offset(64, 0, 64);
        level.setBlock(outside, ModBlocks.MONITOR.defaultBlockState(), 18);
        ctx.assertTrue(EquipmentPanel.equipmentStatus(level, outside).contains("no recognized ship"), "Unregistered equipment must explain setup instead of ignoring the click");
        level.getServer().getPlayerList().remove(player);
        level.getServer().getPlayerList().remove(stranger);
        ctx.succeed();
    }

    @GameTest(maxTicks = 180)
    public void poweredLabIsValidAndDoesNotRegenerate(GameTestHelper ctx) throws java.io.IOException
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var origin = SystemsLab.ensure(server);
        for (int plot = 23; plot <= 24; plot++)
        {
            var base = SystemsLab.base(origin, plot);
            ShipService.inspect(level, SphereLab.controller(base));
            ctx.assertTrue(ShipSystems.enabled(ShipTopology.resolve(level, SphereLab.controller(base))), "Both lab ships must use real powered systems");
        }
        var controller = SphereLab.controller(SystemsLab.base(origin, 23));
        var old = level.getBlockState(controller);
        try
        {
            level.setBlock(controller, Blocks.AIR.defaultBlockState(), 18);
            ctx.assertTrue(SystemsLab.ensure(server).equals(origin) && level.getBlockState(controller).isAir(), "Lab visits must preserve an edited/departed helm");
        }
        finally
        {
            level.setBlock(controller, old, 18);
        }
        ctx.succeed();
    }

    // Recovery tests replace the global repository and deliberately cancel all queued door work.
    // Keep this asynchronous door/transfer sequence outside their concurrent batch.
    @GameTest(maxTicks = 400)
    public void separateControllersPowerDoorsAndJournaledResources(GameTestHelper ctx) throws java.io.IOException
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        String name = "Systems " + UUID.randomUUID().toString().substring(0, 8);
        SphereLab.buildPad(level, base, name);
        com.nullandkale.nullspace.gameplay.travel.MoveTestState.alignNorth(level, name);
        SphereLab.buildShip(level, base);
        var helm = SphereLab.controller(base);
        level.setBlock(helm, ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
        for (int x = 14; x <= 19; x++)
            level.setBlock(base.offset(x, 6, 21), new Block[]{ModBlocks.GENERATOR, ModBlocks.BATTERY, ModBlocks.AIR_SUPPLY, ModBlocks.LOCAL_SCANNER, ModBlocks.LOCAL_SCANNER, ModBlocks.MONITOR}[x - 14].defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
        var console = helm; // The ship controller also runs systems actions.
        com.nullandkale.nullspace.testing.TestBlocks.set(level, base.offset(10, 6, 20), Blocks.AIR.defaultBlockState());
        com.nullandkale.nullspace.testing.TestBlocks.set(level, base.offset(10, 6, 21), Blocks.AIR.defaultBlockState());
        FuelSystem.provision(level, base.offset(14, 6, 21), 64);
        var ship = ShipTopology.resolve(level, console);
        String id = ship.getStringOr("id", "");
        ctx.assertTrue(id.equals(ShipTopology.resolve(level, helm).getStringOr("id", "")), "Helm and systems controller must share identity");
        SystemsUpgrade.upgrade(level, ship);
        var player = ctx.makeMockServerPlayerInLevel();
        // Stand at the ship controller, which runs systems actions.
        player.teleportTo(helm.getX() + .5, helm.getY(), helm.getZ() - .5);
        for (int x = base.getX() >> 4; x <= (base.getX() + 31) >> 4; x++)
            for (int z = base.getZ() >> 4; z <= (base.getZ() + 31) >> 4; z++)
                TestWaits.hold(ctx, level, x, z);
        var space = server.getLevel(TravelService.SPACE);
        TestWaits.launchSlot(ctx, slot ->
        {
            var before = WorldStore.get(server).at(level, helm);
            var systems = before.getCompoundOrEmpty("systems").copy();
            ctx.assertTrue(ShipSystems.power(level, before, PowerBus.System.CONTROLS) == com.nullandkale.nullspace.model.power.MachinePower.Kind.CONTROLS.normal, "Physical supply must power both controller roles: " + ShipSystems.power(level, before, PowerBus.System.CONTROLS));
            var former = new net.minecraft.nbt.CompoundTag();
            String formerId = UUID.randomUUID().toString();
            former.putString("id", formerId);
            former.putString("dimension", level.dimension().identifier().toString());
            former.putLong("base", base.offset(4096, 0, 4096).asLong());
            var oldCrew = new net.minecraft.nbt.ListTag();
            var oldMember = new net.minecraft.nbt.CompoundTag();
            oldMember.putString("id", player.getUUID().toString());
            oldCrew.add(oldMember);
            former.put("crew", oldCrew);
            com.nullandkale.nullspace.testing.TestVessels.add(server, former);
            var departure = TravelService.transfer(player, helm, "", ShipService.preflight(level, helm));
            ctx.assertTrue(departure.outcome() == TravelService.Outcome.COMPLETED, "Systems fixture launches: " + departure.message());
            var previous = WorldStore.get(server).ships().stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(t -> t.getStringOr("id", "").equals(formerId)).findFirst().orElseThrow();
            ctx.assertTrue(previous.getListOrEmpty("crew").isEmpty(), "Boarding a different ship must clear its stale former crew assignment atomically" + " with transfer");
            var moved = WorldStore.get(server).at(space, player.blockPosition());
            TravelService.transfer(player, WorldStore.pos(moved, "controller"), name, ShipService.preflight(space, WorldStore.pos(moved, "controller")));
            var after = WorldStore.get(server).at(level, helm);
            ctx.assertTrue(after.getStringOr("id", "").equals(id) && after.getCompoundOrEmpty("systems").equals(systems), "Round trip must preserve device IDs, energy, allocations and atmosphere exactly");
            var session = ComputerTerminal.issue(player, console, "", "systems", Integer.toString(ShipSystems.revision(level, after)));
            boolean stale = false;
            try
            {
                ComputerTerminal.authorize(player, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.CLOSE_DOORS, "", "", -1));
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException e)
            {
                stale = true;
            }
            ctx.assertTrue(stale, "Stale systems revision must be rejected");
            SystemsConsole.action(player, console, ComputerTerminal.Action.OPEN_DOORS);
            // The door work moves a few doors a step: wait until it has none left queued.
            java.util.function.BooleanSupplier doorsDone = () -> ShipSystems.doorsQueued(level, WorldStore.get(server).at(level, helm)) == 0;
            TestWaits.until(ctx, doorsDone, () ->
            {
                var doors = ShipTopology.discover(level, WorldStore.get(server).at(level, helm)).stream().filter(p -> level.getBlockState(p).getBlock() instanceof DoorBlock && level.getBlockState(p).getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER).toList();
                ctx.assertTrue(doors.size() == 12 && doors.stream().allMatch(p -> level.getBlockState(p).getValue(DoorBlock.OPEN)), "Powered controller must open ten room doors and both airlock doors: " + doors.size() + " doors, closed at " + doors.stream().filter(p -> !level.getBlockState(p).getValue(DoorBlock.OPEN)).map(BlockPos::toShortString).toList());
                SystemsConsole.action(player, console, ComputerTerminal.Action.CLOSE_DOORS);
                TestWaits.until(ctx, doorsDone, () ->
                {
                    ctx.assertTrue(doors.stream().noneMatch(p -> level.getBlockState(p).getValue(DoorBlock.OPEN)), "Close all must close real doors");
                    ctx.assertTrue(HullScan.validDoor(level, doors.getFirst()), "Closed real door must retain pressure seal");
                    var vessel = WorldStore.get(server).at(level, helm);
                    var devices = vessel.getCompoundOrEmpty("systems").getListOrEmpty("devices");
                    var door = (net.minecraft.nbt.CompoundTag) devices.stream().filter(t -> ((net.minecraft.nbt.CompoundTag) t).getStringOr("type", "").endsWith("_door")).findFirst().orElseThrow();
                    var shortId = door.getStringOr("id", "").substring(0, 8);
                    SystemsConsole.action(player, console, ComputerTerminal.Action.CONFIGURE, "group lock add " + shortId);
                    SystemsConsole.action(player, console, ComputerTerminal.Action.CONFIGURE, "doors lock open");
                    TestWaits.until(ctx, doorsDone, () ->
                    {
                        var selected = WorldStore.pos(vessel, "base").offset(BlockPos.of(door.getLongOr("position", 0)));
                        ctx.assertTrue(level.getBlockState(selected).getValue(DoorBlock.OPEN) && doors.stream().filter(p -> level.getBlockState(p).getValue(DoorBlock.OPEN)).count() == 1, "Named group must move only its stable door ID");
                        SystemsConsole.action(player, console, ComputerTerminal.Action.CLOSE_DOORS);
                        var session2 = ComputerTerminal.issue(player, console, "", "systems", Integer.toString(ShipSystems.revision(level, vessel)));
                        ComputerTerminal.close(player, session2.session());
                        // The next pass of the ship systems is the one that would have resumed the cancelled door work.
                        TestWaits.nextPass(ctx, "ship-systems", () ->
                        {
                            ctx.assertTrue(level.getBlockState(selected).getValue(DoorBlock.OPEN), "Closing the terminal cancels queued door work before it can" + " resume");
                            // A blackout: the supply off and the batteries empty, so nothing feeds the helm.
                            SystemsConsole.action(player, console, ComputerTerminal.Action.CONFIGURE, "supply off");
                            vessel.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:battery")).forEach(d -> d.putInt("energy", 0));
                            TestWaits.nextPass(ctx, "ship-systems", () ->
                            {
                                boolean blackout = false;
                                try
                                {
                                    SystemsConsole.action(player, console, ComputerTerminal.Action.OPEN_DOORS);
                                }
                                catch (com.nullandkale.nullspace.core.operations.NotReady loading)
                                {
                                    throw loading;
                                }
                                catch (IllegalArgumentException expected)
                                {
                                    blackout = true;
                                }
                                ctx.assertTrue(blackout, "Unpowered controls must reject actions");
                                var generator = vessel.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:generator")).findFirst().orElseThrow();
                                generator.putBoolean("enabled", false);
                                ShipSystems.stepNow(level, vessel);
                                // Walk to the generator to reset it, then back.
                                player.teleportTo(base.getX() + 18.5, base.getY() + 6, base.getZ() + 19.5);
                                EquipmentPanel.equipmentAction(player, base.offset(14, 6, 21), ComputerTerminal.Action.DEVICE_RESET);
                                player.teleportTo(helm.getX() + .5, helm.getY(), helm.getZ() - .5);
                                TestWaits.nextPass(ctx, "ship-systems", () ->
                                {
                                    ctx.assertTrue(ShipSystems.power(level, vessel, PowerBus.System.CONTROLS) > 0 && SystemsConsole.summary(level, vessel).contains("Generators can give 16"), "Local supply reset must recover an intentionally" + " unpowered console");
                                    level.setBlock(base.offset(15, 6, 22), ModBlocks.BATTERY.defaultBlockState(), 18);
                                    ShipSystems.stepNow(level, vessel);
                                    var system = vessel.getCompoundOrEmpty("systems");
                                    system.putBoolean("supplyDisabled", true);
                                    var batteries = system.getListOrEmpty("devices").stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:battery")).toList();
                                    ctx.assertTrue(batteries.size() == 2, "Fixture must have two physical batteries");
                                    batteries.get(0).putInt("energy", 100);
                                    batteries.get(1).putInt("energy", 0);
                                    vessel.putInt("thrustDemand", 3);
                                    ShipSystems.stepNow(level, vessel);
                                    ctx.assertTrue(ShipSystems.power(level, vessel, PowerBus.System.ENGINES) <= 4 && batteries.get(0).getIntOr("energy", 0) == 96 && batteries.get(1).getIntOr("energy", 0) == 0, "An empty second battery cannot double the other" + " battery's discharge rate");
                                    vessel.putInt("thrustDemand", 0);
                                    system.putBoolean("supplyDisabled", false);
                                    batteries.get(0).putInt("energy", 1200);
                                    batteries.get(1).putInt("energy", 0);
                                    ShipSystems.stepNow(level, vessel);
                                    ctx.assertTrue(batteries.stream().mapToInt(b -> b.getIntOr("energy", 0)).sum() == 1204 && SystemsConsole.summary(level, vessel).contains("batteries 1204 of"), "A full second cell cannot double charging rate" + " or make bus accounting disagree with" + " stored energy");
                                    var helmState = level.getBlockState(helm);
                                    level.setBlock(helm, Blocks.AIR.defaultBlockState(), 18);
                                    ShipSystems.stepNow(level, vessel);
                                    ctx.assertTrue(ShipSystems.power(level, vessel, PowerBus.System.AIR) > 0, "Destroying the helm must not stop surviving" + " connected life support");
                                    level.setBlock(helm, helmState, 18);
                                    var supply = base.offset(14, 6, 21);
                                    var supplyState = level.getBlockState(supply);
                                    com.nullandkale.nullspace.testing.TestBlocks.set(level, supply, Blocks.AIR.defaultBlockState());
                                    ctx.assertTrue(ShipSystems.power(level, vessel, PowerBus.System.ENGINES) > 0 && SystemsConsole.summary(level, vessel).contains("Generators can give 0"), "Generator destruction must recompute against surviving charged batteries immediately: engines " + ShipSystems.power(level, vessel, PowerBus.System.ENGINES) + ", " + SystemsConsole.summary(level, vessel));
                                    for (var cell : batteries)
                                        level.setBlock(WorldStore.pos(vessel, "base").offset(BlockPos.of(cell.getLongOr("position", 0))), Blocks.AIR.defaultBlockState(), 18);
                                    ctx.assertTrue(ShipSystems.power(level, vessel, PowerBus.System.ENGINES) == 0 && ShipSystems.power(level, vessel, PowerBus.System.CONTROLS) == 0, "Destroying all supply hardware must revoke stale" + " grants before the next systems tick");
                                    level.setBlock(supply, supplyState, 18);
                                    server.getPlayerList().remove(player);
                                    ctx.succeed();
                                });
                            });
                        });
                    });
                });
            });
        });
    }
}
