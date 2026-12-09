package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.docking.DockingService;
import com.nullandkale.nullspace.gameplay.docking.DockingTargets;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.ConcurrentShipActionsGameTest;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.TestZones;
import com.nullandkale.nullspace.worldgen.encounters.SpacePopulation;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;

public final class ShipControlGameTest
{
    @GameTest(maxTicks = 300)
    public void movingDestinationAndDisconnectedPilotPauseBeforeStartingMovement(GameTestHelper ctx) throws Exception
    {
        var client = ConcurrentShipActionsGameTest.client(ctx, 47);
        client.board();
        var server = ctx.getLevel().getServer();
        var target = StationGameTest.fixture(ctx, client.player().level(), false);
        String ownId = client.fixture().id;
        var destination = ShipDestination.navigationCatalog(client.player(), client.fixture().ship()).stream().filter(d -> d.kind() == ShipDestination.Kind.VESSEL && d.reference().equals(target.getStringOr("id", ""))).findFirst().orElseThrow();
        ctx.assertTrue(CourseService.engage(client.player(), client.fixture().ship(), destination).startsWith("Course engaged"), "Course accepted before the target moves");
        target.putString("localSpace", "sol_luna");
        // The course pauses when its destination moves to another region, on its own step: wait for that.
        TestWaits.describing(ctx, () -> "the course pausing for the moved destination: " + CourseService.summary(WorldStore.get(server).repository().find(ownId)));
        TestWaits.until(ctx, () -> !CourseService.active(WorldStore.get(server).repository().find(ownId)), () ->
        {
            var ship = WorldStore.get(server).repository().find(ownId);
            ctx.assertTrue(CourseService.summary(ship).contains("Destination moved"), "Moved destination pauses rather than silently following another region: " + CourseService.summary(ship));
            ctx.assertTrue(!ship.contains("dock") && !NavigationService.pending(server, ownId), "No docking or jump started");
            target.putString("localSpace", "sol_terra");
            ctx.assertTrue(CourseService.engage(client.player(), ship, destination).startsWith("Course engaged"), "A reviewed course can be engaged again");
            client.close();
            // With its pilot gone, the course stops on its next step.
            TestWaits.describing(ctx, () -> "the course stopping for the disconnected pilot: " + CourseService.summary(WorldStore.get(server).repository().find(ownId)));
            TestWaits.until(ctx, () -> !CourseService.active(WorldStore.get(server).repository().find(ownId)), () ->
            {
                try
                {
                    var stopped = WorldStore.get(server).repository().find(ownId);
                    ctx.assertTrue(CourseService.summary(stopped).contains("pilot disconnected"), "No unattended course continues after its pilot disconnects: " + CourseService.summary(stopped));
                    ctx.succeed();
                }
                finally
                {
                    com.nullandkale.nullspace.testing.TestVessels.removeIf(server, t -> ((CompoundTag) t).getStringOr("id", "").equals(ownId) || ((CompoundTag) t).getStringOr("id", "").equals(target.getStringOr("id", "")));
                }
            });
        });
    }

    @GameTest
    public void stockScannerUnlocksInterstellarButLocalTravelNeedsNoScannerAndStationsAreGrouped(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var own = StationGameTest.fixture(ctx, level, true);
        var station = StationGameTest.fixture(ctx, level, false);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, own);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var catalog = ShipDestination.navigationCatalog(player, own);
            ctx.assertTrue(catalog.stream().filter(d -> d.kind() == ShipDestination.Kind.VESSEL && d.reference().equals(station.getStringOr("id", ""))).count() == 1, "Two berths appear as one station destination");
            for (var pos : ShipSystems.connected(level, own))
                if (level.getBlockState(pos).is(ModBlocks.LOCAL_SCANNER))
                    ShipSystems.setEnabled(level, own, pos, false);
            ctx.assertTrue(CourseService.scannerReason(player, own, "sol_luna").isEmpty(), "Local travel does not require a Scanner");
            ctx.assertTrue(CourseService.scannerReason(player, own, TestZones.otherSystem(level.getServer())).contains("Scanner"), "Interstellar travel requires a powered Scanner");
            for (var pos : ShipSystems.connected(level, own))
                if (level.getBlockState(pos).is(ModBlocks.LOCAL_SCANNER))
                    ShipSystems.setEnabled(level, own, pos, true);
            ShipSystems.stepNow(level, own);
            ctx.assertTrue(CourseService.scannerReason(player, own, TestZones.otherSystem(level.getServer())).isEmpty(), "A stock Scanner suffices without upgrade items");
            var local = catalog.stream().filter(d -> d.kind() == ShipDestination.Kind.REGION && d.region().equals("sol_luna")).findFirst().orElseThrow();
            ctx.assertTrue(CourseService.engage(player, own, local).startsWith("Course engaged"), "A valid course is saved");
            ctx.assertTrue(CourseService.active(own) && own.getCompoundOrEmpty("course").getCompoundOrEmpty("destination").equals(local.save()), "Saved course retains final destination identity");
            CourseService.investigate(player, own);
            ctx.assertTrue(CourseService.active(own) && own.getCompoundOrEmpty("course").getBooleanOr("awaitingEncounter", false), "Investigate arms docking at the signal instead of requiring another Engage");
            CourseService.disengage(server, own);
            ctx.assertTrue(own.getCompoundOrEmpty("course").getStringOr("state", "").equals("STOPPING"), "The pilot can cancel before arrival");
        }
        finally
        {
            server.getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, own);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
        }
        ctx.succeed();
    }

    @GameTest
    public void theScannerListsAPlacesStationsBeforeAnyoneHasBeenThereAndChoosingOneSetsACourseToItsRegion(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var ledger = WorldStore.get(server).section("spacePopulation");
            var region = LocalSpaces.destinations(server).stream().filter(r -> !ledger.contains(r.id()) && SpacePopulation.unbuilt(server, r.id()).stream().anyMatch(s -> s.role().equals("orbital"))).findFirst().orElseThrow(() -> new AssertionError("Some region nobody has visited has a planned station"));
            var planned = SpacePopulation.unbuilt(server, region.id());
            var catalog = ShipDestination.navigationCatalog(player, ship);
            for (var site : planned)
                ctx.assertTrue(catalog.stream().anyMatch(d -> d.kind() == ShipDestination.Kind.VESSEL && d.region().equals(region.id()) && d.name().equals(site.name()) && d.state().startsWith(site.role().equals("orbital") ? "Station" : "Ship")), "The catalog charts " + site.name() + " in " + region.id() + " before anyone has been there");
            // One of the planned stations: other tests' built stations share the region.
            var station = catalog.stream().filter(d -> d.kind() == ShipDestination.Kind.VESSEL && d.region().equals(region.id()) && d.state().startsWith("Station") && planned.stream().anyMatch(site -> site.name().equals(d.name()))).findFirst().orElseThrow();
            int index = catalog.indexOf(station);
            ctx.assertTrue(index < 512, "A charted station is within the 512 entries a terminal lists and accepts: it is entry " + index + " of " + catalog.size());
            var view = ShipControl.open(player, WorldStore.pos(ship, "controller"), "Ready");
            var result = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, station.id()));
            ctx.assertTrue(result.startsWith("Destination set:"), "A charted station can be chosen: " + result);
            var saved = ShipDestination.selected(WorldStore.get(server).repository().find(ship.getStringOr("id", "")));
            ctx.assertTrue(saved != null && saved.kind() == ShipDestination.Kind.REGION && saved.region().equals(region.id()), "Choosing a station that is not built yet sets a course to its region: " + (saved == null ? "none" : saved.kind() + " " + saved.region()));
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
        }
        ctx.succeed();
    }

    @GameTest(maxTicks = 400)
    public void theScannerChartsLandingPadsNotBuiltYetAndChoosingOneBuildsItAsTheDestination(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var pads = com.nullandkale.nullspace.gameplay.pads.PadRegistry.read(server);
            var surfaces = WorldStore.get(server).section("surfaceSites");
            var region = LocalSpaces.destinations(server).stream().filter(r -> !r.id().equals(LocalSpaces.HOME) && PlanetSurfaces.dimension(server, r.id()) != null && !surfaces.getBooleanOr(r.id(), false) && pads.stream().noneMatch(p -> p.dimension().equals(PlanetSurfaces.dimension(server, r.id()).identifier().toString()))).findFirst().orElseThrow(() -> new AssertionError("Some landable world has no landing pad yet"));
            var catalog = ShipDestination.navigationCatalog(player, ship);
            var charted = catalog.stream().filter(d -> d.kind() == ShipDestination.Kind.PAD && d.region().equals(region.id()) && d.state().equals("Charted")).findFirst().orElseThrow(() -> new AssertionError("The catalog charts the landing pad of " + region.id()));
            boolean harborBuilt = WorldStore.get(server).section("harbor").getBooleanOr("built", false);
            ctx.assertTrue(harborBuilt == catalog.stream().noneMatch(d -> d.kind() == ShipDestination.Kind.PAD && d.name().equals("Terra Harbor") && d.state().equals("Charted")), "The Terra Harbor is charted exactly while it is not built (built " + harborBuilt + ")");
            ctx.assertTrue(catalog.indexOf(charted) < 512, "A charted pad is within the 512 entries a terminal lists and accepts: entry " + catalog.indexOf(charted) + " of " + catalog.size());
            var view = ShipControl.open(player, WorldStore.pos(ship, "controller"), "Ready");
            var result = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, charted.id()));
            ctx.assertTrue(result.startsWith("Destination set:"), "A charted landing pad can be chosen: " + result);
            String surface = PlanetSurfaces.dimension(server, region.id()).identifier().toString();
            var built = com.nullandkale.nullspace.gameplay.pads.PadRegistry.read(server).stream().filter(p -> p.dimension().equals(surface)).findFirst();
            ctx.assertTrue(built.isPresent(), "Choosing the charted pad built the landing pad on " + region.id());
            var saved = ShipDestination.selected(WorldStore.get(server).repository().find(ship.getStringOr("id", "")));
            ctx.assertTrue(saved != null && saved.kind() == ShipDestination.Kind.PAD && saved.reference().equals(built.get().id()) && saved.region().equals(region.id()), "The course is to the pad itself, so it can end by landing: " + (saved == null ? "none" : saved.kind() + " " + saved.reference()));
            ctx.assertTrue(ShipDestination.navigationCatalog(player, ship).stream().noneMatch(d -> d.kind() == ShipDestination.Kind.PAD && d.region().equals(region.id()) && d.state().equals("Charted")), "A built pad is listed as itself, no longer as charted");
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
        }
        ctx.succeed();
    }

    @GameTest
    public void everyControlIsTakenAsItComesWithNoWaitBetween(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var view = ShipControl.open(player, WorldStore.pos(ship, "controller"), "Ready");
            var target = ShipDestination.catalog(player, ship).stream().filter(d -> d.kind() == ShipDestination.Kind.REGION && d.region().equals("sol_luna")).findFirst().orElseThrow();
            var select = new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, target.id());
            ctx.assertTrue(ShipControl.input(player, select).startsWith("Destination set:"), "The destination is saved before travel");
            // No control waits on a clock: the same selection again in the same tick is taken, and so is the next control.
            ctx.assertTrue(ShipControl.input(player, select).startsWith("Destination set:"), "A repeated selection is taken in the same tick");
            var explain = new ControllerPackets.Input(view.session(), ShipControl.Action.EXPLAIN, "JUMP");
            ctx.assertTrue(ShipControl.input(player, explain).startsWith("Jump is ready"), "The next control works in the same server tick as destination selection");
            ctx.assertTrue(ShipControl.input(player, explain).startsWith("Jump is ready"), "A repeated control is taken in the same tick");
            ctx.assertTrue(!NavigationService.pending(server, ship.getStringOr("id", "")), "Explaining readiness starts no travel");
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
        }
        ctx.succeed();
    }

    @GameTest
    public void activeJourneyKeepsItsDestinationAndRemoteEncounterPortsStayOutOfTheChart(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var station = StationGameTest.fixture(ctx, level, false);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        var target = new ShipDestination(ShipDestination.Kind.REGION, "sol_luna", BlockPos.ZERO, "sol_luna", "Luna", "Orbit");
        ShipDestination.select(player, ship, target);
        var j = JourneyService.plan(server, ship, "sol_luna", 2000);
        JourneyService.register(server, j);
        String encounter = j.getStringOr("encounter", "");
        station.putString("localSpace", encounter);
        ship.put("journey", j);
        try
        {
            boolean denied = false;
            try
            {
                ShipDestination.select(player, ship, new ShipDestination(ShipDestination.Kind.REGION, "sol_ares", BlockPos.ZERO, "sol_ares", "Ares", "Orbit"));
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                denied = expected.getMessage().contains("Journey underway");
            }
            ctx.assertTrue(denied && ShipDestination.selected(ship).region().equals("sol_luna"), "Choosing another place cannot silently change a paid journey's destination");
            ctx.assertTrue(ShipDestination.catalog(player, ship).stream().noneMatch(d -> d.reference().equals(station.getStringOr("id", ""))), "Unreachable remote encounter ports are not advertised as ordinary jump destinations");
            ship.putString("localSpace", encounter);
            j.putString("state", "STOPPED");
            ctx.assertTrue(ShipDestination.catalog(player, ship).stream().anyMatch(d -> d.reference().equals(station.getStringOr("id", ""))), "After investigation the ordinary destination picker finds the encounter's real port");
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
        }
        ctx.succeed();
    }

    @GameTest
    public void occupiedDocksRemainDiscoverableAndExplainWhyDockIsDisabled(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var own = StationGameTest.fixture(ctx, level, true);
        var station = StationGameTest.fixture(ctx, level, false);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, own);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        var port = DockingPorts.ports(level, station).getFirst();
        var links = new CompoundTag();
        links.put(port.id(), new CompoundTag());
        station.put("dockLinks", links);
        try
        {
            var ports = ShipDestination.catalog(player, own).stream().filter(d -> d.kind() == ShipDestination.Kind.PORT && d.reference().equals(station.getStringOr("id", ""))).toList();
            ctx.assertTrue(ports.size() == 2, "An occupied berth does not make its station disappear");
            var occupied = ports.stream().filter(d -> d.state().equals("Occupied")).findFirst().orElseThrow();
            ctx.assertTrue(ControllerChecks.reason(player, own, occupied, ShipControl.Action.DOCK).contains("occupied"), "Explain berth occupancy instead of showing an empty list");
            ShipDestination.select(player, own, occupied);
            var view = ShipControl.open(player, WorldStore.pos(own, "controller"), "");
            var before = own.copy();
            var explanation = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.EXPLAIN, "DOCK"));
            ctx.assertTrue(explanation.equals("Dock blocked: Destination port is occupied") && before.equals(own), "A disabled click reports the server's real reason without starting a maneuver");
            view = ShipControl.open(player, WorldStore.pos(own, "controller"), "");
            before = own.copy();
            explanation = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.EXPLAIN, "INSPECT"));
            ctx.assertTrue(explanation.equals("Inspect is ready now. Press it again to start.") && before.equals(own), "An explanation cannot execute a control even when it becomes available");
            view = ShipControl.open(player, WorldStore.pos(own, "controller"), "");
            before = own.copy();
            var refused = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.DOCK, ""));
            ctx.assertTrue(refused.equals("Dock blocked: Destination port is occupied") && before.equals(own), "An actual refused docking request has the same clear diagnostic and changes no ship" + " state");
        }
        finally
        {
            server.getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, own);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
        }
        ctx.succeed();
    }

    @GameTest
    public void listingRegisteredRemotePortsDoesNotLoadTheirTerrain(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var own = new CompoundTag();
        own.putString("id", UUID.randomUUID().toString());
        var station = new CompoundTag();
        station.putString("id", UUID.randomUUID().toString());
        station.putString("dimension", TravelService.SPACE.identifier().toString());
        station.putString("kind", "station");
        station.putString("access", "public");
        station.putString("localSpace", "sol_luna");
        // A record only, at a place whose chunks have never loaded.
        var base = com.nullandkale.nullspace.testing.TestPlaces.coldSpace(ctx.getLevel().getServer(), 96);
        station.putLong("base", base.asLong());
        var systems = new CompoundTag();
        var devices = new net.minecraft.nbt.ListTag();
        var device = new CompoundTag();
        device.putString("type", "nullspace:docking_base");
        device.putLong("position", new BlockPos(4, 5, 6).asLong());
        devices.add(device);
        systems.put("devices", devices);
        station.put("systems", systems);
        com.nullandkale.nullspace.testing.TestVessels.add(server, station);
        var p = ctx.makeMockServerPlayerInLevel();
        try
        {
            var ports = new java.util.ArrayList<DockingTargets.Choice>();
            String loader = com.nullandkale.nullspace.testing.ChunkRequests.whoLoads(base, () -> ports.addAll(DockingTargets.destinations(p, own, true)));
            ctx.assertTrue(loader.isEmpty(), "Listing destinations must not load remote chunks, but this did:\n" + loader);
            ctx.assertTrue(ports.stream().anyMatch(port -> port.vessel().equals(station.getStringOr("id", "")) && port.state().equals("Unverified")), "Registered remote port is selectable before loading");
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
            server.getPlayerList().remove(p);
        }
        ctx.succeed();
    }

    @GameTest
    public void scannerSelectsControllerDestinationAndRejectsStolenSessions(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var helm = WorldStore.pos(ship, "controller");
        var scanner = helm.above();
        level.setBlock(scanner, ModBlocks.LOCAL_SCANNER.defaultBlockState(), 18);
        SystemsUpgrade.upgrade(level, ship);
        ShipSystems.stepNow(level, ship);
        var player = ctx.makeMockServerPlayerInLevel();
        var stranger = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        for (var p : List.of(player, stranger))
            p.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var view = ShipControl.open(player, scanner, "Scanner test");
            ctx.assertTrue(view != null && view.scanner() && !view.entries().isEmpty(), "Powered scanner discovers destinations");
            var target = view.entries().stream().filter(e -> e.region().equals("sol_luna")).findFirst().orElseThrow();
            var stolen = ShipControl.input(stranger, new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, target.id()));
            ctx.assertTrue(stolen.contains("Reopen") && ShipDestination.selected(ship) == null, "Another player cannot use this scanner session");
            var result = ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, target.id()));
            ctx.assertTrue(result.startsWith("Destination set:") && ShipDestination.selected(ship).id().equals(target.id()) && !CourseService.active(ship), "Scanner sets the destination directly without starting movement");
            var controller = ShipControl.open(player, helm, "Controller test");
            ctx.assertTrue(controller.selected().equals(target.id()) && controller.buttons().stream().noneMatch(b -> b.action() == ShipControl.Action.BROWSE_SCANNER), "Controller sees the destination without exposing the Scanner browser");
            ctx.assertTrue(ShipControl.input(player, new ControllerPackets.Input(controller.session(), ShipControl.Action.SELECT, target.id())).startsWith("Destination set"), "Only the controller selects the course");
            controller = ShipControl.open(player, helm, "Controller test");
            var before = ship.copy();
            var forged = ShipControl.input(player, new ControllerPackets.Input(controller.session(), ShipControl.Action.SELECT, UUID.randomUUID().toString()));
            ctx.assertTrue(forged.contains("Choose a destination") && before.equals(ship), "Forged destination changes no ship state or resources");
            var scannerAgain = ShipControl.open(player, scanner, "Scanner test");
            var travel = ShipControl.input(player, new ControllerPackets.Input(scannerAgain.session(), ShipControl.Action.JUMP, ""));
            ctx.assertTrue(travel.contains("Use the ship controller") && !NavigationService.pending(server, ship.getStringOr("id", "")), "A scanner session cannot initiate travel");
            player.teleportTo(at.x + 30, at.y, at.z);
            var distant = ShipControl.input(player, new ControllerPackets.Input(scannerAgain.session(), ShipControl.Action.SELECT, target.id()));
            ctx.assertTrue(distant.contains("out of range"), "Moving away invalidates equipment authority");
        }
        finally
        {
            server.getPlayerList().remove(player);
            server.getPlayerList().remove(stranger);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
        }
        ctx.succeed();
    }

    @GameTest
    public void finalPortRetainsItsRegionAndDoesNotFallBackWhenReserved(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, level, true);
        var station = StationGameTest.fixture(ctx, level, false);
        station.putString("localSpace", "sol_luna");
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var helm = WorldStore.pos(ship, "controller");
            var view = ShipControl.open(player, helm, "Port test");
            var target = ShipDestination.catalog(player, ship).stream().filter(d -> d.kind() == ShipDestination.Kind.PORT && d.reference().equals(station.getStringOr("id", ""))).findFirst().orElseThrow();
            ctx.assertTrue(ControllerChecks.reason(player, ship, target, ShipControl.Action.JUMP).isEmpty(), "Port destination supplies its jump region");
            ctx.assertTrue(ControllerChecks.reason(player, ship, target, ShipControl.Action.DOCK).contains("Jump"), "Dock requires the destination region first");
            ShipControl.input(player, new ControllerPackets.Input(view.session(), ShipControl.Action.SELECT, target.id()));
            DockingTargets.contacts(player, ship);
            ctx.assertTrue(ShipDestination.selected(ship).id().equals(target.id()), "Legacy local contact listing cannot replace the selected remote destination");
            ship.putString("localSpace", "sol_luna");
            ctx.assertTrue(ShipDestination.selected(ship).id().equals(target.id()) && ControllerChecks.reason(player, ship, target, ShipControl.Action.JUMP).contains("Already"), "Changing region preserves the final port");
            DockingService.perform(player, ship, helm, "DOCK_NEXT");
            var cycled = ShipDestination.selected(ship);
            ctx.assertTrue(cycled.kind() == ShipDestination.Kind.PORT && !cycled.id().equals(target.id()) && ShipControl.open(player, helm, "Legacy port selection").selected().equals(cycled.id()), "Legacy airlock controls update the same destination seen at the controller");
            ShipDestination.select(player, ship, target);
            station.put("dock", new CompoundTag());
            var reserved = ShipControl.open(player, helm, "Reserved test");
            ctx.assertTrue(reserved.selected().equals(target.id()) && reserved.destination().equals(target.name()), "Unavailable port stays selected and named");
            var blocked = ShipControl.input(player, new ControllerPackets.Input(reserved.session(), ShipControl.Action.DOCK, ""));
            ctx.assertTrue(blocked.toLowerCase(Locale.ROOT).contains("unavailable") && !ship.contains("dock"), "Reserved port disables docking without choosing a different berth");
            ctx.assertTrue(ControllerChecks.reason(player, ship, new ShipDestination(ShipDestination.Kind.REGION, "sol_luna", BlockPos.ZERO, "sol_luna", "Luna", "Orbit"), ShipControl.Action.LAND).contains("landing pad"), "Region-only destinations cannot land");
        }
        finally
        {
            server.getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
        }
        ctx.succeed();
    }

    /**
     * The helm lists only this place: its pads and the stations and ships here, never another planet's, and its orbit only when docked or landed. The
     * Scanner lists those same rows first, then the rest of the system, then everything farther.
     */
    @GameTest
    public void theHelmListsOnlyThisPlaceAndTheScannerListsTheSameRowsFirst(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var own = StationGameTest.fixture(ctx, level, true);
        var station = StationGameTest.fixture(ctx, level, false);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(level, own);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            String here = LocalSpaces.address(own), system = LocalSpaces.get(server, here).system();
            var helm = new ShipControl.Session(player, WorldStore.pos(own, "controller"), own, "");
            helm.catalog = ControllerScreen.catalog(player, helm, own);
            var helmPlaces = ControllerScreen.places(player, helm, own);
            ctx.assertTrue(!helmPlaces.isEmpty() && helmPlaces.stream().allMatch(e -> e.region().equals(here)), "The helm lists only places here: " + helmPlaces.stream().map(e -> e.name() + "@" + e.region()).toList());
            ctx.assertTrue(helmPlaces.stream().noneMatch(e -> e.kind() == ShipDestination.Kind.PORT), "Berths are not helm rows; a station is one row");
            ctx.assertTrue(helmPlaces.stream().anyMatch(e -> e.kind() == ShipDestination.Kind.VESSEL && e.name().equals(station.getStringOr("home", ""))), "The station here is listed at the helm");
            ctx.assertTrue(helmPlaces.stream().noneMatch(e -> e.kind() == ShipDestination.Kind.REGION), "In orbit already, the orbit is not offered");
            own.put("dock", new CompoundTag());
            var docked = ControllerScreen.places(player, helm, own);
            own.remove("dock");
            ctx.assertTrue(docked.getFirst().kind() == ShipDestination.Kind.REGION && docked.getFirst().name().endsWith(" orbit") && docked.getFirst().state().equals("Undock and stay in orbit"), "Docked, the orbit comes first and says what it does: " + docked.getFirst());
            var scannerPos = ShipSystems.connected(level, own).stream().filter(p -> level.getBlockState(p).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
            var scanner = new ShipControl.Session(player, scannerPos, own, "");
            scanner.catalog = ControllerScreen.catalog(player, scanner, own);
            var all = ControllerScreen.places(player, scanner, own);
            var helmIds = helmPlaces.stream().map(ControllerPackets.Entry::id).toList();
            var scannerLocal = all.stream().filter(e -> e.region().equals(here) && e.kind() != ShipDestination.Kind.PORT).map(ControllerPackets.Entry::id).toList();
            ctx.assertTrue(scannerLocal.equals(helmIds), "The Scanner lists what the helm lists here, in the same order");
            int lastLocal = -1, firstNear = Integer.MAX_VALUE, lastNear = -1, firstFar = Integer.MAX_VALUE;
            for (int i = 0; i < all.size(); i++)
            {
                var e = all.get(i);
                if (e.region().equals(here))
                    lastLocal = i;
                else if (LocalSpaces.get(server, e.region()).system().equals(system))
                {
                    firstNear = Math.min(firstNear, i);
                    lastNear = i;
                }
                else
                    firstFar = Math.min(firstFar, i);
            }
            ctx.assertTrue(lastLocal < firstNear && lastNear < firstFar && lastNear >= 0, "Here first, then this system, then farther");
        }
        finally
        {
            server.getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, own);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station);
        }
        ctx.succeed();
    }
}
