package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.content.machine.MachineMenu;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.crew.LifeSupport;
import com.nullandkale.nullspace.gameplay.docking.Boarding;
import com.nullandkale.nullspace.gameplay.docking.DockingManeuver;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.docking.DockingService;
import com.nullandkale.nullspace.gameplay.docking.StationConstruction;
import com.nullandkale.nullspace.gameplay.navigation.ControllerChecks;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ownership.Claims;
import com.nullandkale.nullspace.gameplay.ownership.ShipTitles;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.TravelPackets;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationLayout;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.*;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

public final class StationGameTest
{
    @GameTest
    public void stationCoreStartsFromSneakBlockOrAirAndConsumesTheUsedHandOnly(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = fixture(ctx, level, true);
        var player = survivalPlayer(ctx);
        var at = boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        player.setItemInHand(net.minecraft.world.InteractionHand.MAIN_HAND, new ItemStack(ModBlocks.STATION_CORE, 2));
        player.setItemInHand(net.minecraft.world.InteractionHand.OFF_HAND, new ItemStack(ModBlocks.STATION_CORE));
        // A station is deployed with a lit warp core: one for each station this test starts.
        player.getInventory().add(new ItemStack(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE, 2));
        var floor = player.blockPosition().below();
        var hit = new net.minecraft.world.phys.BlockHitResult(Vec3.atCenterOf(floor), Direction.UP, floor, false);
        var existing = WorldStore.get(server).ships().stream().map(t -> ((CompoundTag) t).getStringOr("id", "")).collect(java.util.stream.Collectors.toSet());
        try
        {
            ctx.assertTrue(StationDeployment.stationStartTarget(level, floor), "Ordinary hull/floor blocks can start a station");
            ctx.assertTrue(!StationDeployment.stationStartTarget(level, WorldStore.pos(ship, "controller")), "Interactive controllers are excluded");
            var callback = net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker();
            callback.interact(player, level, net.minecraft.world.InteractionHand.OFF_HAND, hit);
            // Count only this player's stations: other tests add ships to the shared store meanwhile.
            String owner = player.getUUID().toString();
            java.util.function.LongSupplier started = () -> WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).filter(t -> !existing.contains(t.getStringOr("id", "")) && t.getStringOr("owner", "").equals(owner)).count();
            ctx.assertTrue(started.getAsLong() == 0, "Ordinary right click does not start a station");
            player.setShiftKeyDown(true);
            callback.interact(player, level, net.minecraft.world.InteractionHand.OFF_HAND, hit);
            ctx.assertTrue(started.getAsLong() == 1, "Shift-right-click on a non-interactive block starts construction");
            ctx.assertTrue(player.getOffhandItem().isEmpty() && player.getMainHandItem().getCount() == 2, "Consume the core in the hand actually used, not another stack");
            player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.BLOCK_INTERACTION_RANGE).setBaseValue(.1);
            player.setXRot(0);
            ctx.assertTrue(player.pick(player.blockInteractionRange(), 0, false).getType() == net.minecraft.world.phys.HitResult.Type.MISS, "Air interaction fixture targets empty space within reach");
            net.fabricmc.fabric.api.event.player.UseItemCallback.EVENT.invoker().interact(player, level, net.minecraft.world.InteractionHand.MAIN_HAND);
            ctx.assertTrue(started.getAsLong() == 2 && player.getMainHandItem().getCount() == 1, "Shift-right-click in empty space starts construction and consumes one core");
            ctx.succeed();
        }
        finally
        {
            server.getPlayerList().remove(player);
            com.nullandkale.nullspace.testing.TestVessels.removeIf(server, t -> !existing.contains(((CompoundTag) t).getStringOr("id", "")) && ((CompoundTag) t).getStringOr("owner", "").equals(player.getUUID().toString()) || t == ship);
        }
    }

    public static net.minecraft.server.level.ServerPlayer survivalPlayer(GameTestHelper ctx)
    {
        // Each its own name: crews go by player name, so two players of one name would share a crew.
        var id = UUID.randomUUID();
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(id, "builder" + id.toString().substring(0, 8)), false);
        var player = new net.minecraft.server.level.ServerPlayer(ctx.getLevel().getServer(), ctx.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        new io.netty.channel.embedded.EmbeddedChannel(connection);
        ctx.getLevel().getServer().getPlayerList().placeNewPlayer(connection, player, cookie);
        player.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        return player;
    }

    public static void cleanup(ServerLevel level, CompoundTag s)
    {
        // A docked ship's boarding collar stands outside both vessels' bounds: take it down first, or it outlives them.
        if (s.contains("dock"))
            com.nullandkale.nullspace.gameplay.docking.DockingTunnel.retract(level.getServer(), s.getCompoundOrEmpty("dock"));
        com.nullandkale.nullspace.testing.TestVessels.removeIf(level.getServer(), t -> ((CompoundTag) t).getStringOr("id", "").equals(s.getStringOr("id", "")));
        for (var pos : BlockPos.betweenClosed(WorldStore.bounds(s).min(), WorldStore.bounds(s).max()))
            if (!level.getBlockState(pos).isAir())
            {
                level.removeBlockEntity(pos);
                level.setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            }
        // What hung or stood in the vessel stays behind when its blocks go: an item frame left in an orbit slot blocks every later
        // ship that wants it ("The destination is occupied"), in whichever test runs next in the same server. A generated ship is wider than the
        // box its record gives it, so the sweep reaches well past it (fixtures are at least 128 blocks apart).
        for (var entity : com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.Entity.class, WorldStore.bounds(s).box().inflate(40)).stream().filter(e -> !(e instanceof net.minecraft.world.entity.player.Player)).toList())
            entity.discard();
    }

    /**
     * A fixture in this test's own lane of the shared space. Every fixture is placed at the same spot of Terra's space (-2800 or -3000, -2800), and tests
     * share the server, so each test's ships and stations lie at a height of their own, taken from where its plot is: otherwise every docking route crossed
     * another test's station. The ship and station of one test keep their usual 200 blocks between them.
     */
    public static CompoundTag fixture(GameTestHelper ctx, ServerLevel level, boolean ship)
    {
        return lane(ctx, fixture(level, ship));
    }

    /**
     * A ship or station where the game puts one: in space, a slot from the game's reservation (TestPlaces.space), the one launches and station builds use;
     * elsewhere a square of ground no other test is given. A test never names where its vessels stand (docs/development/test-hygiene.md).
     */
    public static CompoundTag fixture(ServerLevel level, boolean ship)
    {
        var server = level.getServer();
        var base = level.dimension().equals(TravelService.SPACE) ? com.nullandkale.nullspace.testing.TestPlaces.space(server, 64, 64) : com.nullandkale.nullspace.testing.TestPlaces.ground(server, 96);
        return fixtureAt(level, base, ship);
    }

    /** As {@link #fixture(GameTestHelper, ServerLevel, boolean)}, at a place this test was given (TestPlaces) or on a pad it built. */
    public static CompoundTag fixtureAt(GameTestHelper ctx, ServerLevel level, BlockPos base, boolean ship)
    {
        return lane(ctx, fixtureAt(level, base, ship));
    }

    /** Moves a vessel into this test's lane of the shared space (see {@link #fixture(GameTestHelper, ServerLevel, boolean)}). */
    public static CompoundTag lane(GameTestHelper ctx, CompoundTag vessel)
    {
        // The lane must stay inside the local space's reach (8192 blocks from its centre): docking routes may not leave it, and lanes further out found no
        // approach at all (QueuedServerTests.laneHeight).
        double height = com.nullandkale.nullspace.testing.QueuedServerTests.laneHeight(ctx);
        com.nullandkale.nullspace.testing.TestPlaces.sceneAt(vessel, SceneService.pose(vessel).position().add(0, height, 0));
        com.nullandkale.nullspace.NullSpace.LOGGER.info("Test lane at height {} for {} ({})", height, vessel.getStringOr("home", "vessel"), vessel.getStringOr("id", ""));
        return vessel;
    }

    /** As {@link #fixture(ServerLevel, boolean)}, at a place the test was given (TestPlaces) or on a pad it built. */
    public static CompoundTag fixtureAt(ServerLevel level, BlockPos base, boolean ship)
    {
        StationBlueprint.Plan plan;
        if (ship)
        {
            var preset = ShipBlueprints.get("rivet_bolt");
            plan = new StationBlueprint.Plan(ShipBlueprints.blocks(preset), preset.helm(), List.of());
        }
        else
            plan = StationBlueprint.build(StationLayout.waypoint());
        var s = new CompoundTag();
        s.putString("id", UUID.randomUUID().toString());
        s.putString("dimension", level.dimension().identifier().toString());
        s.putLong("base", base.asLong());
        s.putLong("controller", base.offset(plan.core()).asLong());
        s.putString("home", ship ? "Test ship" : "Test station");
        s.putString("localSpace", "sol_terra");
        s.putString("kind", ship ? "ship" : "station");
        s.putString("access", "public");
        s.put("crew", new ListTag());
        com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(s, ship ? -2800 : -3000, -2800);
        com.nullandkale.nullspace.testing.TestVessels.add(level.getServer(), s);
        for (var e : plan.blocks().entrySet())
            level.setBlock(base.offset(e.getKey()), e.getValue(), 18);
        for (var e : plan.blocks().entrySet())
            if (e.getValue().is(ModBlocks.GENERATOR))
                FuelSystem.provision(level, base.offset(e.getKey()), 64);
        SystemsUpgrade.upgrade(level, s);
        ShipSystems.stepNow(level, s);
        return s;
    }

    public static Vec3 boardingPoint(ServerLevel level, CompoundTag s)
    {
        var helm = WorldStore.pos(s, "controller");
        var at = helm.relative(level.getBlockState(helm).getValue(HorizontalDirectionalBlock.FACING));
        return new Vec3(at.getX() + .5, at.getY(), at.getZ() + .5);
    }

    @GameTest(maxTicks = 60)
    public void unsuitedCrewMayOpenAnyDoorButShipsWithoutSystemsCannotTakeOff(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var ship = fixture(ctx, level, true);
        var player = survivalPlayer(ctx);
        var at = boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            ctx.assertFalse(LifeSupport.suited(player), "The player wears no suit");
            var port = DockingPorts.ports(level, ship).getFirst();
            DockingPorts.useCompactDoor(player, port.outer());
            ctx.assertTrue(ShipDoors.open(level.getBlockState(port.outer())), "Without a suit you can still open an exterior door to vacuum");
            ShipDoors.setOpen(level, port.outer(), false);
            player.teleportTo(ctx.getLevel(), at.x, 120, at.z, Set.of(), 0, 0, true);
            var systems = ship.getCompoundOrEmpty("systems").copy();
            ship.remove("systems");
            ctx.assertTrue(ControllerChecks.reason(player, ship, null, ShipControl.Action.LAUNCH).equals(ControllerChecks.NO_SYSTEMS), "A ship without set-up systems has no air and cannot take off");
            ship.put("systems", systems);
            ctx.assertFalse(ControllerChecks.reason(player, ship, null, ShipControl.Action.LAUNCH).equals(ControllerChecks.NO_SYSTEMS), "Once systems are set up, the systems rule no longer blocks take-off");
            ctx.succeed();
        }
        finally
        {
            server.getPlayerList().remove(player);
            cleanup(level, ship);
        }
    }

    @GameTest(maxTicks = 100)
    public void dockingDistinguishesMissingSystemsLowCabinAirAndOutsideCrew(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var base = com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96);
        var ship = fixtureAt(ctx, level, base, true);
        var player = survivalPlayer(ctx);
        var at = boardingPoint(level, ship);
        player.teleportTo(level, at.x, at.y, at.z, Set.of(), 0, 0, true);
        try
        {
            var systems = ship.getCompoundOrEmpty("systems").copy();
            ship.remove("systems");
            var legacy = DockingManeuver.readiness(player, ship);
            ctx.assertTrue(!legacy.ready() && legacy.message().contains("systems record") && !legacy.message().contains("Recall"), "Missing saved systems does not falsely accuse recalled crew of being outside");
            ship.put("systems", systems);
            var replacement = ship.copy();
            int[] air = replacement.getCompoundOrEmpty("systems").getIntArray("air").orElseThrow();
            var eye = BlockPos.containing(player.getEyePosition()).subtract(base);
            air[Atmosphere.index(eye.getX(), eye.getY(), eye.getZ())] = 100;
            replacement.getCompoundOrEmpty("systems").putIntArray("air", air);
            // Publish a new authoritative record, just as recovery does, so no cached air can mask the
            // check.
            com.nullandkale.nullspace.testing.TestVessels.remove(server, ship);
            com.nullandkale.nullspace.testing.TestVessels.add(server, replacement);
            var low = DockingManeuver.readiness(player, replacement);
            ctx.assertTrue(!low.ready() && low.message().contains("is aboard") && low.message().contains("10%") && low.message().contains(player.getPlainTextName()), "An aboard player gets an exact oxygen diagnostic");
            air[Atmosphere.index(eye.getX(), eye.getY(), eye.getZ())] = Atmosphere.FULL;
            ctx.assertTrue(DockingManeuver.readiness(player, replacement).ready(), "Recalled crew in a breathable cabin can dock");
            player.teleportTo(base.getX() - 3, base.getY() + 1, base.getZ() + 4);
            var outside = DockingManeuver.readiness(player, replacement);
            ctx.assertTrue(!outside.ready() && outside.message().contains("outside a sealed cabin") && outside.message().contains(player.getPlainTextName()), "Actual EVA crew are named and remain blocked");
            ctx.succeed();
        }
        finally
        {
            server.getPlayerList().remove(player);
            cleanup(level, ship);
        }
    }

    @GameTest(maxTicks = 100)
    public void waypointHasPoweredAirlocksAndConnectedDoorGraph(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        var s = fixtureAt(ctx, level, base, false);
        try
        {
            var ports = DockingPorts.ports(level, s);
            ctx.assertTrue(ports.size() == 2, "Completed station has two valid berths");
            for (var port : ports)
            {
                DockingPorts.readPort(level, s, port.controller(), true);
                ctx.assertTrue(ShipAir.breathable(level, s, port.anchors().getFirst().above()), "Docking chamber starts with finite air");
            }
            var graph = StationGraph.inspect(level, s);
            ctx.assertTrue(graph.nodes().size() == 18, "Sixteen ordinary internal doors (four joints, two slots on two stories) and two compact docking doors form graph nodes: " + graph.nodes().size());
            ctx.assertTrue(!graph.route(ports.getFirst().id(), ports.getLast().id()).isEmpty(), "Door graph reaches both docks");
            var saved = s.copy();
            ctx.assertTrue(StationGraph.inspect(level, s).nodes().stream().map(StationGraph.Node::id).toList().equals(graph.nodes().stream().map(StationGraph.Node::id).toList()), "Inspection preserves node identities");
            var broken = ports.getFirst().inner().above(2);
            level.setBlock(broken, Blocks.AIR.defaultBlockState(), 18);
            boolean rejected = false;
            try
            {
                DockingPorts.readPort(level, s, ports.getFirst().controller(), true);
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                rejected = true;
            }
            ctx.assertTrue(rejected, "Broken door frame prevents boarding, irrespective of saved graph");
            ctx.succeed();
        }
        finally
        {
            cleanup(level, s);
        }
    }

    @GameTest(maxTicks = 100)
    public void stationPermissionsAndTerminalActionsAreServerOwned(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 64);
        var s = fixtureAt(ctx, level, base, false);
        var p = ctx.makeMockServerPlayerInLevel();
        var other = ctx.makeMockServerPlayerInLevel();
        try
        {
            claim(level, s, p);
            s.putString("access", "public");
            p.teleportTo(base.getX() + 4.5, base.getY() + 3, base.getZ() + 5.5);
            other.teleportTo(p.getX(), p.getY(), p.getZ());
            ctx.assertTrue(StationAccess.mayEdit(p, base.offset(4, 3, 4)) && !StationAccess.mayEdit(other, base.offset(4, 3, 4)), "Public docking does not grant edit rights");
            var open = ComputerTerminal.issue(p, WorldStore.pos(s, "controller"), "", "systems", "");
            boolean denied = false;
            try
            {
                ComputerTerminal.authorize(other, new TerminalPackets.Request(open.session(), ComputerTerminal.Action.STATION_DESIGN, "rivet", ""));
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                denied = true;
            }
            ctx.assertTrue(denied, "Another player cannot reuse a station terminal session");
            denied = false;
            try
            {
                ComputerTerminal.authorize(p, new TerminalPackets.Request(open.session(), ComputerTerminal.Action.LAUNCH, "", ""));
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                denied = true;
            }
            ctx.assertTrue(denied, "Station terminals never authorize launch");
            var ports = DockingPorts.ports(level, s);
            var port = ports.getFirst();
            ctx.assertTrue(StationAccess.mayUse(other, port.controller()) && StationAccess.mayUse(other, port.outer()), "Public visitors can inspect and operate compact ports");
            var bulkhead = StationGraph.inspect(level, s).nodes().stream().filter(n -> !n.dock()).findFirst().orElseThrow().door();
            ctx.assertTrue(StationAccess.useDoor(other, bulkhead) && ShipDoors.open(level.getBlockState(bulkhead)), "Ordinary station iron doors operate directly without buttons");
            ShipDoors.setOpen(level, bulkhead, false);
            // One empty-handed click arrives once per hand; the door must end open, not toggle twice.
            var click = new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(bulkhead), net.minecraft.core.Direction.UP, bulkhead, false);
            for (var hand : net.minecraft.world.InteractionHand.values())
                net.fabricmc.fabric.api.event.player.UseBlockCallback.EVENT.invoker().interact(other, level, hand, click);
            ctx.assertTrue(ShipDoors.open(level.getBlockState(bulkhead)), "A click that reaches both hands leaves an iron station door open");
            ShipDoors.setOpen(level, bulkhead, false);
            var visitor = new CompoundTag();
            visitor.putString("id", other.getUUID().toString());
            visitor.putString("returnShip", "visitors-home-ship");
            s.getListOrEmpty("crew").add(visitor);
            s.putString("access", "private");
            ctx.assertTrue(!StationAccess.allowed(other, s) && StationAccess.mayUse(other, port.controller()) && StationAccess.mayUse(other, port.outer()), "Revoking public access preserves a visitor's return door");
            DockingPorts.useCompactDoor(other, port.outer());
            ctx.assertTrue(ShipDoors.open(level.getBlockState(port.outer())), "Returning visitors can still open the compact dock door");
            var menu = new MachineMenu(1, other.getInventory(), (MachineBlockEntity) level.getBlockEntity(port.controller()));
            menu.broadcastChanges();
            ctx.assertTrue(!menu.reading.getBooleanOr("canConfigure", true), "Visitor port panels are read-only");
            menu.edit(other, 0, "");
            ctx.assertTrue(ShipSystems.active(s, port.controller()), "Visitors cannot disable station docking equipment");
            ctx.succeed();
        }
        finally
        {
            level.getServer().getPlayerList().remove(p);
            level.getServer().getPlayerList().remove(other);
            cleanup(level, s);
        }
    }

    /** A derelict for claim tests: a waypoint layout recorded as unclaimed salvage. */
    private static CompoundTag derelict(ServerLevel level, BlockPos base)
    {
        var s = fixtureAt(level, base, false);
        s.putBoolean("salvage", true);
        s.putInt("encounterKind", 1);
        s.putString("owner", "");
        return s;
    }

    @GameTest(maxTicks = 2200)
    public void claimingADerelictYourShipIsDockedToThenUndockingSeparatesYourShip(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var origin = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 96);
        var a = new BlockPos(origin.getX(), 96, origin.getZ());
        var b = a.offset(512, 0, 0);
        var ship = fixtureAt(ctx, level, a, true);
        // In the ship's lane, away from the other docking tests, which run at the same time.
        var wreck = lane(ctx, derelict(level, b));
        var wreckBase = WorldStore.pos(wreck, "base");
        var p = ctx.makeMockServerPlayerInLevel();
        var start = boardingPoint(level, ship);
        p.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
        var target = DockingPorts.ports(level, wreck).stream().filter(port -> port.facing() == Direction.EAST).findFirst().orElseThrow();
        DockingManeuver.request(p, ship, wreck.getStringOr("id", ""), target.controller().subtract(b));
        // Claiming is about the derelict, not the join: the hulls stay apart and the player boards through the door.
        ship.getCompoundOrEmpty("dock").putBoolean("join", false);
        TestWaits.on(ctx, DockingManeuver.begin(server, ship).orElseThrow(), () ->
        {
            var own = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
            var found = WorldStore.get(server).repository().find(wreck.getStringOr("id", ""));
            ctx.assertTrue(own.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"), "Your ship is docked to the derelict: " + own.getStringOr("flightStatus", "") + " / " + own.getCompoundOrEmpty("dock").getStringOr("state", "none"));
            var center = WorldStore.bounds(found).box().getCenter();
            p.teleportTo(level, center.x, center.y, center.z, Set.of(), 0, 0, true);
            String claimed = Claims.claim(p, found);
            ctx.assertTrue(claimed.startsWith("You claimed"), "Claim while docked: " + claimed);
            p.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
            DockingService.action(p, own, WorldStore.pos(own, "controller"), "DOCK_UNDOCK");
            TestWaits.on(ctx, DockingManeuver.begin(server, own).orElseThrow(), () ->
            {
                try
                {
                    var after = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
                    var prize = WorldStore.get(server).repository().find(wreck.getStringOr("id", ""));
                    ctx.assertTrue(!after.contains("dock") && prize.getCompoundOrEmpty("dockLinks").isEmpty(), "Undocking releases the berth");
                    ctx.assertTrue(WorldStore.pos(prize, "base").equals(wreckBase) && prize.getStringOr("owner", "").equals(p.getUUID().toString()), "Your own ship backs away; the claimed ship stays where it was, still yours");
                    ctx.succeed();
                }
                finally
                {
                    server.getPlayerList().remove(p);
                    cleanup(level, ship);
                    cleanup(level, wreck);
                }
            });
        });
    }

    @GameTest(maxTicks = 100)
    public void aDerelictWithADestroyedControllerIsClaimedThroughAPlacedShipController(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var wreck = derelict(level, com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96));
        var p = survivalPlayer(ctx);
        try
        {
            var core = WorldStore.pos(wreck, "controller");
            var facing = level.getBlockState(core).getValue(HorizontalDirectionalBlock.FACING);
            level.setBlock(core, Blocks.AIR.defaultBlockState(), 3);
            ctx.assertTrue(Claims.damaged(level, wreck), "Without its core the derelict is damaged");
            var center = Vec3.atBottomCenterOf(core.relative(facing));
            p.teleportTo(level, center.x, center.y, center.z, Set.of(), 0, 0, true);
            ctx.assertTrue(Claims.claim(p, wreck).contains("Place a Ship Controller aboard"), "Claiming a damaged derelict explains how to claim the wreck");
            level.setBlock(core, ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, facing), 3);
            ShipControl.open(p, core, "");
            ctx.assertTrue(wreck.getStringOr("owner", "").equals(p.getUUID().toString()) && wreck.getStringOr("kind", "").equals("ship") && ShipTitles.holds(p, wreck), "Opening a Ship Controller placed aboard claims the wreck");
            ctx.succeed();
        }
        finally
        {
            server.getPlayerList().remove(p);
            cleanup(level, wreck);
        }
    }

    @GameTest(maxTicks = 2200)
    public void automaticDockBoardReturnAndUndock(GameTestHelper ctx)
    {
        automaticDockBoardReturnAndUndock(ctx, false);
    }

    @GameTest(maxTicks = 2200)
    public void unpoweredCargoPodSupportsDockingBoardingReturnAndDeparture(GameTestHelper ctx)
    {
        automaticDockBoardReturnAndUndock(ctx, true);
    }

    private static CompoundTag encounterFixture(GameTestHelper ctx, ServerLevel level, BlockPos base, int kind)
    {
        return lane(ctx, encounterFixture(level, base, kind));
    }

    private static CompoundTag encounterFixture(ServerLevel level, BlockPos base, int kind)
    {
        var plan = com.nullandkale.nullspace.worldgen.encounters.EncounterSites.plan(kind, 77);
        var station = new CompoundTag();
        station.putString("id", UUID.randomUUID().toString());
        station.putString("dimension", level.dimension().identifier().toString());
        station.putLong("base", base.asLong());
        station.putLong("controller", base.offset(plan.core()).asLong());
        station.putString("home", "Encounter fixture");
        station.putString("kind", "station");
        station.putString("localSpace", "sol_terra");
        station.putString("access", "public");
        station.putBoolean("worldGenerated", true);
        station.putBoolean("salvage", true);
        com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(station, -3000, -2800);
        com.nullandkale.nullspace.testing.TestVessels.add(level.getServer(), station);
        for (var entry : plan.blocks().entrySet())
            level.setBlock(base.offset(entry.getKey()), entry.getValue(), 18);
        SystemsUpgrade.upgrade(level, station);
        ShipSystems.stepNow(level, station);
        return station;
    }

    @GameTest
    public void everyGeneratedEncounterHasAClearWalkableDock(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        for (int kind = 0; kind < 4; kind++)
        {
            var station = encounterFixture(ctx, level, com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96), kind);
            try
            {
                var ports = DockingPorts.ports(level, station);
                ctx.assertTrue(!ports.isEmpty(), "Every encounter has a usable berth: kind " + kind);
                for (var port : ports)
                    ctx.assertTrue(StationConstruction.doorwayObstruction(level, station, port).isEmpty(), "The generated docking passage is clear: kind " + kind);
            }
            finally
            {
                cleanup(level, station);
            }
        }
        ctx.succeed();
    }

    private void automaticDockBoardReturnAndUndock(GameTestHelper ctx, boolean passive)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var origin = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 96);
        var a = new BlockPos(origin.getX(), 96, origin.getZ());
        var b = a.offset(512, 0, 0);
        var ship = fixtureAt(ctx, level, a, true);
        var station = passive ? encounterFixture(ctx, level, b, 3) : fixtureAt(ctx, level, b, false);
        var p = ctx.makeMockServerPlayerInLevel();
        var start = boardingPoint(level, ship);
        p.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
        p.getInventory().add(new ItemStack(Items.DIAMOND, 7));
        var source = DockingPorts.firstPort(level, ship);
        var target = DockingPorts.ports(level, station).stream().filter(port -> passive || port.facing() == Direction.EAST).findFirst().orElseThrow();
        if (passive)
        {
            ctx.assertTrue(ShipSystems.power(level, station, PowerBus.System.CONTROLS) == 0, "The drifting pod really has no controller power");
            station.putString("owner", UUID.randomUUID().toString());
            boolean rejected = false;
            try
            {
                DockingPorts.readPort(level, station, target.controller(), true);
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                rejected = true;
            }
            station.remove("owner");
            ctx.assertTrue(rejected, "Claimed ships still require power at their docking hardware");
        }
        DockingManeuver.request(p, ship, station.getStringOr("id", ""), target.controller().subtract(b));
        // Boarding through the door, kept for older docks and hulls that could not be joined.
        ship.getCompoundOrEmpty("dock").putBoolean("join", false);
        ctx.assertTrue(DockingService.motionLocked(ship), "Autopilot immediately owns all movement");
        TestWaits.on(ctx, DockingManeuver.begin(server, ship).orElseThrow(), () ->
        {
            var current = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
            ctx.assertTrue(current != null && current.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"), "Autopilot must capture without any manual input: " + (current == null ? "record missing" : current.getStringOr("flightStatus", "") + " " + current.getCompoundOrEmpty("dock").getStringOr("state", "") + " pose " + current.getDoubleOr("simX", 0)));
            var anchor = source.anchors().getFirst();
            p.teleportTo(anchor.getX() + .5, anchor.getY(), anchor.getZ() + .5);
            p.setYRot(source.facing().toYRot() + 17);
            p.setXRot(-23);
            var outboundLook = FlightDynamics.rotate(SceneService.pose(current).orientation(), p.getLookAngle());
            DockingService.action(p, current, source.controller(), "DOCK_BOARD");
            var intent = (CompoundTag) WorldStore.get(server).list("stationBoarding").stream().filter(t -> ((CompoundTag) t).getStringOr("player", "").equals(p.getUUID().toString())).findFirst().orElseThrow();
            Boarding.ready(p, new TravelPackets.Ready(UUID.fromString(intent.getStringOr("token", "")), false));
            TestWaits.onPhase(ctx, com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID()).orElseThrow(), "COMMITTED", () ->
            {
                ctx.assertTrue(WorldStore.bounds(station).contains(p.blockPosition()), "Passenger boards actual station blocks");
                ctx.assertTrue(FlightDynamics.rotate(SceneService.pose(station).orientation(), p.getLookAngle()).distanceTo(outboundLook) < 3e-4, "Boarding keeps the passenger looking through the dock, including their head" + " tilt");
                Boarding.ready(p, new TravelPackets.Ready(UUID.fromString(intent.getStringOr("token", "")), true));
                TestWaits.after(ctx, java.util.List.of(() -> com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID())), () ->
                {
                    ctx.assertTrue(p.getInventory().countItem(Items.DIAMOND) == 7, "Boarding preserves inventory exactly once");
                    var dest = target.anchors().getFirst();
                    p.teleportTo(dest.getX() + .5, dest.getY(), dest.getZ() + .5);
                    p.setYRot(target.facing().toYRot() - 11);
                    p.setXRot(18);
                    var returnLook = FlightDynamics.rotate(SceneService.pose(station).orientation(), p.getLookAngle());
                    DockingService.action(p, WorldStore.get(server).repository().find(station.getStringOr("id", "")), target.controller(), "DOCK_BOARD");
                    var back = (CompoundTag) WorldStore.get(server).list("stationBoarding").stream().filter(t -> ((CompoundTag) t).getStringOr("player", "").equals(p.getUUID().toString())).findFirst().orElseThrow();
                    Boarding.ready(p, new TravelPackets.Ready(UUID.fromString(back.getStringOr("token", "")), false));
                    TestWaits.onPhase(ctx, com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID()).orElseThrow(), "COMMITTED", () ->
                    {
                        ctx.assertTrue(WorldStore.bounds(ship).contains(p.blockPosition()), "Return boards the original ship");
                        ctx.assertTrue(FlightDynamics.rotate(SceneService.pose(current).orientation(), p.getLookAngle()).distanceTo(returnLook) < 3e-4, "Returning preserves the view in the original ship's frame too");
                        Boarding.ready(p, new TravelPackets.Ready(UUID.fromString(back.getStringOr("token", "")), true));
                        TestWaits.after(ctx, java.util.List.of(() -> com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID())), () ->
                        {
                            var unpoweredTarget = WorldStore.get(server).repository().find(station.getStringOr("id", ""));
                            com.nullandkale.nullspace.testing.TestPower.blackout(unpoweredTarget);
                            ShipSystems.stepNow(level, unpoweredTarget);
                            ctx.assertTrue(ShipSystems.power(level, unpoweredTarget, PowerBus.System.CONTROLS) == 0, "The target is unpowered before departure");
                            DockingService.action(p, WorldStore.get(server).repository().find(ship.getStringOr("id", "")), WorldStore.pos(ship, "controller"), "DOCK_UNDOCK");
                            TestWaits.on(ctx, DockingManeuver.begin(server, WorldStore.get(server).repository().find(ship.getStringOr("id", ""))).orElseThrow(), () ->
                            {
                                try
                                {
                                    ctx.assertTrue(!WorldStore.get(server).repository().find(ship.getStringOr("id", "")).contains("dock") && WorldStore.get(server).repository().find(station.getStringOr("id", "")).getCompoundOrEmpty("dockLinks").isEmpty(), "Automatic undocking releases the berth after backing" + " away");
                                    ctx.assertTrue(p.getInventory().countItem(Items.DIAMOND) == 7, "Return never clones cargo");
                                    ctx.succeed();
                                }
                                finally
                                {
                                    server.getPlayerList().remove(p);
                                    cleanup(level, ship);
                                    cleanup(level, station);
                                }
                            });
                        });
                    });
                });
            });
        });
    }

    @GameTest(maxTicks = 900)
    public void stationDeploymentIsBoundedIdempotentAndPreservesEdits(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        String id = UUID.randomUUID().toString();
        var plan = StationBlueprint.build(StationLayout.waypoint());
        var station = StationBuilds.queue(server, id, "Saved station", "sol_luna", new Vec3(-2000, 0, -2000), "", plan, false);
        ctx.assertTrue(StationBuilds.queue(server, id, "Saved station", "sol_luna", new Vec3(0, 0, 0), "", plan, false) == station, "A repeated deployment reuses its reserved identity and section");
        // A finished build keeps its area locked against edits until its journal is released at a save, which a busy run reaches later: wait for both.
        Runnable[] poll = {null};
        poll[0] = () ->
        {
            if (!StationAccess.ready(station) || com.nullandkale.nullspace.gameplay.travel.BuildJournal.pending(server, id))
            {
                TestWaits.after(ctx, () -> poll[0].run(), () -> StationBuilds.begin(server, station), () -> com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, id));
                return;
            }
            try
            {
                ctx.assertTrue(StationAccess.ready(station), "Bounded placement publishes a completed station");
                var level = server.getLevel(TravelService.SPACE);
                var base = WorldStore.pos(station, "base");
                ctx.assertTrue(DockingPorts.ports(level, station).size() == 2, "Saved deployment commissions both ports");
                var edited = base.offset(1, 7, 1);
                level.setBlock(edited, Blocks.DIAMOND_BLOCK.defaultBlockState(), 18);
                StationBuilds.queue(server, id, "Saved station", "sol_luna", Vec3.ZERO, "", plan, false);
                ctx.assertTrue(level.getBlockState(edited).is(Blocks.DIAMOND_BLOCK), "Revisiting never repairs over station edits");
                ctx.succeed();
            }
            finally
            {
                cleanup(server.getLevel(TravelService.SPACE), station);
            }
        };
        TestWaits.after(ctx, () -> poll[0].run(), () -> StationBuilds.begin(server, station));
    }

    @GameTest(maxTicks = 1800)
    public void cancelledFinalApproachCanAutomaticallyRetry(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var base = com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96);
        var ship = fixtureAt(ctx, level, base, true);
        var station = fixtureAt(ctx, level, base.offset(512, 0, 0), false);
        var p = ctx.makeMockServerPlayerInLevel();
        var point = boardingPoint(level, ship);
        p.teleportTo(level, point.x, point.y, point.z, Set.of(), 0, 0, true);
        var target = DockingPorts.ports(level, station).stream().filter(port -> port.facing() == Direction.EAST).findFirst().orElseThrow();
        var port = target.controller().subtract(WorldStore.pos(station, "base"));
        DockingManeuver.request(p, ship, station.getStringOr("id", ""), port);
        var first = DockingManeuver.begin(server, ship).orElseThrow();
        java.util.function.DoubleSupplier distance = () -> SceneService.pose(ship).toUniverse(new Vec3(16, 16, 16)).distanceTo(SceneService.pose(station).toUniverse(new Vec3(16, 16, 16)));
        // Cancelled on its final approach, close in, and asked for again at once: the new maneuver clamps. Nothing here counts ticks.
        TestWaits.until(ctx, () -> first.finished() || ship.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CONNECTING") && distance.getAsDouble() < 50, () ->
        {
            ctx.assertTrue(!first.finished(), "The first approach ended before its final approach: " + first);
            DockingService.action(p, ship, WorldStore.pos(ship, "controller"), "DOCK_CANCEL");
            DockingManeuver.request(p, ship, station.getStringOr("id", ""), port);
            var retry = DockingManeuver.begin(server, ship).orElseThrow();
            ctx.assertTrue(retry != first && first.finished(), "The cancel ends the first maneuver and the request starts another: " + first + " / " + retry);
            TestWaits.onPhase(ctx, retry, "CLAMPED", () ->
            {
                server.getPlayerList().remove(p);
                cleanup(level, ship);
                cleanup(level, station);
                ctx.succeed();
            });
        });
    }

    @GameTest(maxTicks = 120)
    public void mobileShipDockingRequiresConsentAndRejectsReservationRaces(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var base = com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96);
        var a = fixtureAt(ctx, level, base, true);
        var b = fixtureAt(ctx, level, base.offset(512, 0, 0), true);
        var c = fixtureAt(ctx, level, base.offset(1024, 0, 0), true);
        com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(b, -3000, SceneService.pose(b).position().z);
        com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(c, -2600, SceneService.pose(c).position().z);
        var pa = ctx.makeMockServerPlayerInLevel();
        var pb = ctx.makeMockServerPlayerInLevel();
        var pc = ctx.makeMockServerPlayerInLevel();
        var players = List.of(pa, pb, pc);
        var ships = List.of(a, b, c);
        try
        {
            for (int i = 0; i < 3; i++)
            {
                var point = boardingPoint(level, ships.get(i));
                players.get(i).teleportTo(level, point.x, point.y, point.z, Set.of(), 0, 0, true);
            }
            var port = DockingPorts.firstPort(level, b).controller().subtract(WorldStore.pos(b, "base"));
            DockingManeuver.request(pa, a, b.getStringOr("id", ""), port);
            ctx.assertTrue(a.getCompoundOrEmpty("dock").getStringOr("state", "").equals("WAITING_CONSENT"), "Approach never starts before another vessel accepts");
            boolean rejected = false;
            try
            {
                DockingManeuver.request(pc, c, b.getStringOr("id", ""), port);
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                rejected = true;
            }
            ctx.assertTrue(rejected, "One berth cannot be reserved by two vessels");
            var helm = WorldStore.pos(b, "controller");
            var session = ComputerTerminal.issue(pb, helm, "Incoming request", "docks", "0");
            ComputerTerminal.authorize(pb, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.DOCK_ACCEPT, "", ""));
            DockingService.action(pb, b, helm, "DOCK_ACCEPT");
            ctx.assertTrue(a.getCompoundOrEmpty("dock").getStringOr("state", "").equals("APPROACHING"), "Target crew can accept from the helm without entering the locked airlock");
            DockingService.action(pa, a, WorldStore.pos(a, "controller"), "DOCK_CANCEL");
            ctx.assertTrue(!a.contains("dock") && !b.contains("dock") && b.getCompoundOrEmpty("dockLinks").isEmpty(), "Cancellation releases both movement and berth reservations");
            ctx.succeed();
        }
        finally
        {
            players.forEach(server.getPlayerList()::remove);
            ships.forEach(s -> cleanup(level, s));
        }
    }

    /**
     * Claims a test's station for a player as deploying does: a lit warp core is its heart. The core stands in the station's top corner, out in the vacuum,
     * so its beam holds no air and nothing comes through it.
     */
    public static void claim(ServerLevel level, CompoundTag s, net.minecraft.server.level.ServerPlayer p)
    {
        var core = WorldStore.pos(s, "base").offset(0, s.getIntOr("height", 32) - 2, 0);
        level.setBlock(core, com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE.defaultBlockState(), 18);
        com.nullandkale.nullspace.gameplay.claims.StationClaims.hold(level.getServer(), s, p, core);
    }

    /** Whether a local position stands over a planned room's floor plan. */
    private static boolean over(com.nullandkale.nullspace.worldgen.stations.StationPlan.Room room, BlockPos local)
    {
        var o = room.outer();
        return local.getX() >= o.x0() && local.getX() <= o.x1() && local.getZ() >= o.z0() && local.getZ() <= o.z1();
    }

    @GameTest(maxTicks = 2400)
    public void survivalConstructionDeploysWithAWarpCoreAndBuildsPlannedRooms(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var base = com.nullandkale.nullspace.testing.TestPlaces.space(ctx.getLevel().getServer(), 96);
        var ship = fixtureAt(ctx, level, base, true);
        var p = survivalPlayer(ctx);
        var start = boardingPoint(level, ship);
        p.teleportTo(level, start.x, start.y, start.z, Set.of(), 0, 0, true);
        p.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
        p.getInventory().add(new ItemStack(ModBlocks.STATION_CORE));
        p.getInventory().add(new ItemStack(ModBlocks.STATION_MODULE, 8));
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(ModBlocks.CHEST));
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(ModBlocks.LEGS));
        p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(ModBlocks.BOOTS));
        boolean refused = false;
        try
        {
            StationDeployment.start(p, ship);
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            refused = expected.getMessage().contains("Warp Core");
        }
        ctx.assertTrue(refused && p.getInventory().countItem(ModBlocks.STATION_CORE.asItem()) == 1, "A station is not deployed without a lit warp core, and its Station Core is kept");
        p.getInventory().add(new ItemStack(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE));
        var station = StationDeployment.start(p, ship);
        ctx.assertTrue(p.getInventory().countItem(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE.asItem()) == 0 && station.getStringOr("owner", "").equals(p.getUUID().toString()) && station.contains("heart"), "Deploying takes the lit warp core, and the station is the deployer's from its first block");
        var source = DockingPorts.firstPort(level, ship);
        // The foundation is built first; the ship's construction dock is made when it is done, and then flown.
        TestWaits.after(ctx, java.util.List.of(() -> StationBuilds.begin(server, station), () -> DockingManeuver.begin(server, ship)), () ->
        {
            ctx.assertTrue(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.lit(level.getBlockState(WorldStore.pos(station, "heart"))) && com.nullandkale.nullspace.gameplay.claims.ShipClaims.claimed(server, station), "The platform carries the lit warp core, the heart of the deployer's claim");
            ctx.assertTrue(ship.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"), "Construction berth captures automatically: " + ship.getStringOr("flightStatus", ""));
            var anchor = source.anchors().getFirst();
            p.teleportTo(anchor.getX() + .5, anchor.getY(), anchor.getZ() + .5);
            DockingService.action(p, ship, source.controller(), "DOCK_CONSTRUCTION");
            var intent = (CompoundTag) WorldStore.get(server).list("stationBoarding").stream().filter(t -> ((CompoundTag) t).getStringOr("player", "").equals(p.getUUID().toString())).findFirst().orElseThrow();
            var token = UUID.fromString(intent.getStringOr("token", ""));
            Boarding.ready(p, new TravelPackets.Ready(token, false));
            TestWaits.onPhase(ctx, com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID()).orElseThrow(), "COMMITTED", () ->
            {
                ctx.assertTrue(WorldStore.bounds(station).contains(p.blockPosition()) && StationConstruction.constructionAir(p, station), "Suited builder reaches the real platform with finite ship oxygen");
                Boarding.ready(p, new TravelPackets.Ready(token, true));
                TestWaits.after(ctx, java.util.List.of(() -> com.nullandkale.nullspace.gameplay.docking.Boarding.boardingOf(server, p.getUUID())), () ->
                {
                    StationPlans.choose(p, station, "rivet");
                    TestWaits.after(ctx, () ->
                    {
                        var planned = StationPlans.planned(server, station);
                        ctx.assertTrue(station.getIntOr("width", 0) == planned.plan().width() && station.getIntOr("depth", 0) == planned.plan().depth(), "The plan grows the station's area to its own size, so its berths stand on the edge");
                        var first = StationPlans.next(station, planned);
                        ctx.assertTrue(first.size() == 1 && first.getFirst().id().equals(planned.plan().arrival()), "The arrival hall is the only room to build first");
                        StationPlans.build(p, station, first.getFirst().id());
                        whenIdle(ctx, server, station, () ->
                        {
                            var hall = first.getFirst();
                            var stationBase = WorldStore.pos(station, "base");
                            ctx.assertTrue(level.getBlockState(WorldStore.pos(station, "controller")).is(ModBlocks.STATION_CORE) && WorldStore.pos(station, "controller").equals(stationBase.offset(planned.blocks().core())), "The Station Core moves into the arrival hall");
                            ctx.assertTrue(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.lit(level.getBlockState(WorldStore.pos(station, "heart"))) && over(hall, WorldStore.pos(station, "heart").subtract(stationBase)), "The warp core moves into the arrival hall and stays the claim's heart");
                            ctx.assertTrue(level.getBlockState(stationBase.offset(StationBlueprint.DEPLOYED_CORE)).isAir() && level.getBlockState(stationBase.offset(6, com.nullandkale.nullspace.worldgen.shipgen.StationGenerator.BASE, 6)).isAir(), "The platform is taken away");
                            ctx.assertTrue(over(hall, p.blockPosition().subtract(stationBase)), "Whoever stood on the platform is brought into the hall");
                            var next = StationPlans.next(station, planned);
                            ctx.assertTrue(!next.isEmpty(), "Rooms that join the hall can be built next");
                            var room = next.getFirst();
                            int kits = p.getInventory().countItem(ModBlocks.STATION_MODULE);
                            StationPlans.build(p, station, room.id());
                            whenIdle(ctx, server, station, () ->
                            {
                                try
                                {
                                    ctx.assertTrue(p.getInventory().countItem(ModBlocks.STATION_MODULE) == kits - StationPlans.cost(room), "A room takes its kits exactly once");
                                    ctx.assertTrue(station.getCompoundOrEmpty("builtRooms").size() == 2, "Two planned rooms are built");
                                    ctx.assertTrue(ShipSystems.power(level, station, PowerBus.System.CONTROLS) > 0, "Station systems run on the warp core without a helm or engines");
                                    ctx.assertTrue(p.getInventory().countItem(ModBlocks.STATION_CORE.asItem()) == 0, "The Station Core is consumed exactly once");
                                    ctx.assertTrue(StationGraph.inspect(level, station).nodes().size() >= 1, "Planned rooms have real doorway nodes");
                                    ctx.succeed();
                                }
                                finally
                                {
                                    server.getPlayerList().remove(p);
                                    cleanup(level, ship);
                                    cleanup(level, station);
                                }
                            });
                        });
                    }, () -> StationPlans.planning(server, station));
                });
            });
        });
    }

    /**
     * Runs {@code then} once the station takes another module: ready, with no dock record of its own and nothing holding it. A module's build retracts the
     * docked ship's tunnel; the build's operation and the save that releases it are waited for by name, and the tunnel is put back by the docked ship's
     * maneuver on the docking system's pass, after which its own build and save are waited for the same way.
     */
    private static void whenIdle(GameTestHelper ctx, net.minecraft.server.MinecraftServer server, CompoundTag station, Runnable then)
    {
        String id = station.getStringOr("id", "");
        if (StationAccess.ready(station) && !station.contains("dock") && !com.nullandkale.nullspace.gameplay.travel.TransferLocks.busy(server, station))
        {
            then.run();
            return;
        }
        TestWaits.describing(ctx, () -> "the station taking another module: ready " + StationAccess.ready(station) + ", dock " + station.contains("dock") + ", busy " + com.nullandkale.nullspace.gameplay.travel.TransferLocks.busy(server, station));
        var build = StationBuilds.begin(server, station);
        var saving = com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, id);
        if (build.isPresent() || saving.isPresent())
            TestWaits.after(ctx, () -> whenIdle(ctx, server, station, then), () -> build, () -> com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, id));
        else
            TestWaits.nextPass(ctx, "docking", () -> whenIdle(ctx, server, station, then));
    }
}
