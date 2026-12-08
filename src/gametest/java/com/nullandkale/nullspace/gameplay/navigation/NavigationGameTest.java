package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.TestZones;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;

public final class NavigationGameTest
{
    @GameTest
    public void arrivalPlacementAvoidsShipsButReusesCoordinatesAcrossRegions(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var store = WorldStore.get(server);
        var own = new CompoundTag();
        own.putString("id", UUID.randomUUID().toString());
        own.putString("dimension", TravelService.SPACE.identifier().toString());
        own.putLong("base", new BlockPos(0, 96, 0).asLong());
        own.putString("localSpace", TestZones.otherSystem(server));
        var first = Jumps.arrivalOrigin(server, own);
        var neighbor = own.copy();
        neighbor.putString("id", UUID.randomUUID().toString());
        com.nullandkale.nullspace.testing.TestPlaces.sceneAt(neighbor, new net.minecraft.world.phys.Vec3(first.x, first.y, first.z));
        com.nullandkale.nullspace.testing.TestVessels.add(store, neighbor);
        try
        {
            var second = Jumps.arrivalOrigin(server, own);
            ctx.assertTrue(first.distanceTo(second) >= 160, "Arrival cannot overlap a ship already in that region");
            neighbor.putString("localSpace", "sol_luna");
            ctx.assertTrue(Jumps.arrivalOrigin(server, own).equals(first), "Independent regions can reuse simulated coordinates");
            ctx.assertTrue(second.add(16, 16, 16).length() < FlightDynamics.LOCAL_RADIUS, "Arrival remains inside the local-flight boundary");
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(store, neighbor);
        }
        ctx.succeed();
    }

    @GameTest(maxTicks = 300)
    public void pilotLeaseRejectsStolenReplayAndUnknownInputsAndPreservesMomentumOnRelease(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var anchor = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 96);
        var base = new BlockPos(anchor.getX(), 96, anchor.getZ());
        var helm = ShipTestFixture.build(level, base);
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", TravelService.SPACE.identifier().toString());
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        com.nullandkale.nullspace.testing.TestPlaces.scene(ctx, ship, -2500, 0, -2500);
        com.nullandkale.nullspace.testing.TestVessels.add(server, ship);
        var p = ctx.makeMockServerPlayerInLevel();
        p.teleportTo(level, base.getX() + 4.5, base.getY() + 3, base.getZ() + 3.5, Set.of(), 0, 0, true);
        var stranger = ctx.makeMockServerPlayerInLevel();
        stranger.teleportTo(level, base.getX() + 4.5, base.getY() + 3, base.getZ() + 4.5, Set.of(), 0, 0, true);
        var lease = NavigationService.open(p, helm, true);
        boolean denied = false;
        try
        {
            NavigationService.open(stranger, helm, true);
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            denied = true;
        }
        ctx.assertTrue(denied && !Piloting.input(stranger, new Piloting.Input(lease, 0, 1, false)), "Another player cannot take over or spoof this lease");
        ctx.assertTrue(Piloting.input(p, new Piloting.Input(lease, 5, FlightDynamics.FORWARD, false)), "Owner's fresh input must be accepted");
        ctx.assertTrue(!Piloting.input(p, new Piloting.Input(lease, 5, 0, false)) && !Piloting.input(p, new Piloting.Input(lease, 6, 8192, false)), "Replays and unknown controls cannot change flight");
        var original = p.position();
        // A ship has mass now: a heavy fixture builds speed over seconds, not in a tick. Server ticks apply valid thrust: wait for it to have moved.
        TestWaits.describing(ctx, () -> "the heavy ship moving under thrust: simX " + WorldStore.get(server).at(level, p.blockPosition()).getDoubleOr("simX", -2500));
        TestWaits.until(ctx, () -> Math.abs(WorldStore.get(server).at(level, p.blockPosition()).getDoubleOr("simX", -2500) + 2500) > .1, () ->
        {
            try
            {
                ctx.assertTrue(p.position().distanceToSqr(original) < .01, "Crew remains stationary in physical storage");
                ctx.assertTrue(Piloting.input(p, new Piloting.Input(lease, 7, 0, true)), "Owner can release controls");
                var current = WorldStore.get(server).at(level, p.blockPosition());
                ctx.assertTrue(Math.abs(current.getDoubleOr("simVX", 0)) + Math.abs(current.getDoubleOr("simVZ", 0)) > 0, "Releasing the controls leaves the ship moving: it keeps its momentum");
                ctx.succeed();
            }
            finally
            {
                NavigationService.closeShip(server, ship.getStringOr("id", ""));
                server.getPlayerList().remove(p);
                server.getPlayerList().remove(stranger);
                com.nullandkale.nullspace.testing.TestVessels.removeIf(server, t -> ((CompoundTag) t).getStringOr("id", "").equals(ship.getStringOr("id", "")));
            }
        });
    }

    @GameTest
    public void regionsHaveStableDefinitionsAndLegacyShipsShareTerra(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var legacy = new CompoundTag();
        var other = new CompoundTag();
        ctx.assertTrue(LocalSpaces.together(legacy, other), "Existing saves default to Terra");
        other.putString("localSpace", "sol_luna");
        ctx.assertTrue(!LocalSpaces.together(legacy, other), "Separate orbital regions cannot share visibility");
        var ids = new HashSet<String>();
        for (var destination : LocalSpaces.DESTINATIONS)
        {
            var encoded = SceneCatalog.region(server, destination.id());
            var decoded = SpaceDefinitionCodec.decode(encoded);
            ctx.assertTrue(ids.add(decoded.id()) && !decoded.bodies().isEmpty(), "Every route must have its own valid celestial definition");
            ctx.assertTrue(SceneCatalog.region(server, destination.id()) == encoded, "Reading a region reuses its persisted definition");
        }
        ctx.succeed();
    }

    @GameTest
    public void navigationSessionsRejectForgedRoutesAndCrossControllerActions(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        var helm = ShipTestFixture.build(level, base);
        var p = ctx.makeMockServerPlayerInLevel();
        p.teleportTo(base.getX() + 4.5, base.getY() + 3, base.getZ() + 3.5);
        var open = ComputerTerminal.issue(p, helm, "Ready", "navigation", LocalSpaces.HOME);
        ctx.assertTrue(open.destinations().size() == LocalSpaces.destinations(level.getServer()).size(), "Navigation exposes the finite server route catalog");
        for (var request : List.of(new TerminalPackets.Request(open.session(), ComputerTerminal.Action.FAST_TRAVEL, "fake_route", ""), new TerminalPackets.Request(open.session(), ComputerTerminal.Action.LAUNCH, "", "")))
        {
            boolean rejected = false;
            try
            {
                ComputerTerminal.authorize(p, request);
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                rejected = true;
            }
            ctx.assertTrue(rejected, "Only this controller's issued route/action may be used");
        }
        ctx.assertTrue(ComputerTerminal.authorize(p, new TerminalPackets.Request(open.session(), ComputerTerminal.Action.FAST_TRAVEL, "sol_luna", "")).argument().equals("sol_luna"), "Valid route retains stable address");
        level.getServer().getPlayerList().remove(p);
        ctx.succeed();
    }
}
