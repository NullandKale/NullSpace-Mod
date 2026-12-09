package com.nullandkale.nullspace.gameplay.travel;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingManeuver;
import com.nullandkale.nullspace.gameplay.navigation.JourneyService;
import com.nullandkale.nullspace.gameplay.navigation.Jumps;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorage;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationBuilds;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationLayout;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

import io.netty.channel.embedded.EmbeddedChannel;

/** Real handshake tokens, world transfers and independent release of per-vessel reservations. */
public final class ConcurrentShipActionsGameTest
{
    public record Client(ShipStorageGameTest.Fixture fixture, Connection connection, EmbeddedChannel channel)
    {
        public ServerPlayer player()
        {
            return fixture.player;
        }

        public void board()
        {
            var at = StationGameTest.boardingPoint(fixture.space, fixture.ship());
            player().teleportTo(fixture.space, at.x, at.y, at.z, Set.of(), 0, 0, true);
        }

        UUID land(String pad)
        {
            var controller = WorldStore.pos(fixture.ship(), "controller");
            return request(controller, "id:" + pad);
        }

        UUID request(BlockPos controller, String destination)
        {
            TravelService.request(player(), controller, destination, ShipService.preflight(player().level(), controller));
            connection.flushChannel();
            channel.runPendingTasks();
            TravelPackets.Progress latest = null;
            Object packet;
            while ((packet = channel.readOutbound()) != null)
            {
                if (packet instanceof ClientboundCustomPayloadPacket custom && custom.payload() instanceof TravelPackets.Progress progress && !progress.done())
                    latest = progress;
                io.netty.util.ReferenceCountUtil.release(packet);
            }
            if (latest == null)
                throw new AssertionError("Preparation did not issue an acknowledgement token");
            return latest.id();
        }

        String pad()
        {
            return PadRepository.get(fixture.surface.getServer()).dimension(fixture.surface.dimension().identifier().toString()).stream().filter(p -> p.computer().equals(fixture.computer)).findFirst().orElseThrow().id();
        }

        public void ready(UUID token, boolean arrived)
        {
            TravelService.ready(player(), new TravelPackets.Ready(token, arrived));
        }

        public void close()
        {
            fixture.close();
            channel.finishAndReleaseAll();
        }
    }

    public static Client client(GameTestHelper ctx, int index) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, index);
        var id = f.player.getUUID();
        f.close();
        var cookie = CommonListenerCookie.createInitial(com.nullandkale.nullspace.testing.TestPlayers.profile(id, "parallel-" + index), false);
        f.player = new ServerPlayer(ctx.getLevel().getServer(), ctx.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        ctx.getLevel().getServer().getPlayerList().placeNewPlayer(connection, f.player, cookie);
        f.player.setGameMode(GameType.SURVIVAL);
        f.home();
        var client = new Client(f, connection, channel);
        TestWaits.onFinish(ctx, client::close);
        return client;
    }

    private static net.minecraft.nbt.CompoundTag ground(Client client)
    {
        var f = client.fixture;
        var preset = ShipBlueprints.get("rivet_bolt");
        var origin = f.padBase.above();
        for (var e : ShipBlueprints.blocks(preset).entrySet())
        {
            f.surface.setBlock(origin.offset(e.getKey()), e.getValue(), 18);
            if (e.getValue().is(ModBlocks.GENERATOR))
                FuelSystem.provision(f.surface, origin.offset(e.getKey()), 64);
        }
        var controller = origin.offset(preset.helm());
        var ship = ShipTopology.resolve(f.surface, controller);
        SystemsUpgrade.upgrade(f.surface, ship);
        ShipSystems.stepNow(f.surface, ship);
        var at = StationGameTest.boardingPoint(f.surface, ship);
        client.player().teleportTo(f.surface, at.x, at.y, at.z, Set.of(), 0, 0, true);
        return ship;
    }

    @GameTest(maxTicks = 900)
    public void simultaneousLaunchesReserveDistinctSpaceSlotsBeforeEitherShipMoves(GameTestHelper ctx) throws Exception
    {
        var a = client(ctx, 30);
        var b = client(ctx, 31);
        var server = ctx.getLevel().getServer();
        var groundA = ground(a);
        var groundB = ground(b);
        var controllerA = WorldStore.pos(groundA, "controller");
        var controllerB = WorldStore.pos(groundB, "controller");
        TestWaits.loaded(ctx, () ->
        {
            var free = new ArrayList<Integer>();
            for (int slot = 0; slot <= 7000 && free.size() < 2; slot++)
                if (TransferLocks.spaceSlotFree(server, slot))
                    free.add(slot);
            ctx.assertTrue(free.size() == 2, "Two physical regions are available");
            var tokenA = a.request(controllerA, "");
            var tokenB = b.request(controllerB, "");
            ctx.assertTrue(!TransferLocks.spaceSlotFree(server, free.get(0)) && !TransferLocks.spaceSlotFree(server, free.get(1)), "Queued launches reserve separate destinations before either client acknowledges");
            boolean refused = false;
            try
            {
                a.request(controllerA, "");
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException alreadyTravelling)
            {
                refused = alreadyTravelling.getMessage().contains("already");
            }
            ctx.assertTrue(refused, "The same ship cannot queue another transfer");
            a.ready(tokenA, false);
            b.ready(tokenB, false);
            // The space region is loaded as the launch begins, which takes as long as the machine takes: wait for both ships to arrive, each commit
            // putting its player in space.
            TestWaits.until(ctx, () -> a.player().level() == a.fixture.space && b.player().level() == b.fixture.space, () ->
            {
                var store = WorldStore.get(server);
                var movedA = store.at(a.player().level(), a.player().blockPosition());
                var movedB = store.at(b.player().level(), b.player().blockPosition());
                ctx.assertTrue(WorldStore.pos(movedA, "base").getX() == free.get(0) * TravelService.SPACE_SPACING && WorldStore.pos(movedB, "base").getX() == free.get(1) * TravelService.SPACE_SPACING, "Each commit uses its own original reservation");
                ctx.assertTrue(!a.fixture.surface.getBlockState(controllerA).is(ModBlocks.COMPUTER) && !b.fixture.surface.getBlockState(controllerB).is(ModBlocks.COMPUTER), "Both authoritative source copies are removed");
                a.ready(tokenA, true);
                b.ready(tokenB, true);
                TestWaits.after(ctx, java.util.List.of(() -> TravelService.transferOf(server, a.fixture.id), () -> TravelService.transferOf(server, b.fixture.id)), () ->
                {
                    a.close();
                    b.close();
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 320)
    public void recoveryOfALaterTransferKeepsAnEarlierShipCommit(GameTestHelper ctx) throws Exception
    {
        var a = client(ctx, 34);
        var b = client(ctx, 35);
        TestWaits.loaded(ctx, () ->
        {
            var first = ShipStorage.move(a.player(), a.fixture.computer, a.fixture.ship());
            ctx.assertTrue(first.outcome() == TravelService.Outcome.COMPLETED, first.message());
            var firstBase = WorldStore.pos(a.fixture.ship(), "base");
            TravelService.failureInjector = stage ->
            {
                if (stage.equals("SOURCE_CLEARED"))
                    throw new TravelService.SimulatedCrash();
            };
            boolean crashed = false;
            try
            {
                ShipStorage.move(b.player(), b.fixture.computer, b.fixture.ship());
            }
            catch (TravelService.SimulatedCrash expected)
            {
                crashed = true;
            }
            finally
            {
                TravelService.failureInjector = stage ->
                {};
            }
            ctx.assertTrue(crashed, "The second transfer reaches its physical mutation checkpoint");
            TransferRecovery.recover(ctx.getLevel().getServer());
            ctx.assertTrue(a.fixture.ship().getStringOr("dimension", "").equals("minecraft:overworld") && WorldStore.pos(a.fixture.ship(), "base").equals(firstBase), "Rollback preserves the earlier committed ship metadata");
            ctx.assertTrue(b.fixture.ship().getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) && b.fixture.space.getBlockState(WorldStore.pos(b.fixture.ship(), "controller")).is(ModBlocks.COMPUTER), "Only the failed ship returns to its original authoritative source");
            a.close();
            b.close();
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 400)
    public void separateLandingsKeepTheirTokensLocksAndMetadataWhileSharingNoServerBarrier(GameTestHelper ctx) throws Exception
    {
        var a = client(ctx, 20);
        var b = client(ctx, 21);
        var c = client(ctx, 22);
        a.board();
        b.board();
        c.board();
        var server = ctx.getLevel().getServer();
        TestWaits.loaded(ctx, () ->
        {
            var tokenA = a.land(a.pad());
            boolean denied = false;
            try
            {
                b.land(a.pad());
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException conflict)
            {
                denied = conflict.getMessage().contains("pad");
            }
            ctx.assertTrue(denied && !TransferLocks.physicalBusy(b.player()), "Only the shared destination pad is rejected; no second request is left behind");
            var station = StationBuilds.queue(server, UUID.randomUUID().toString(), "Independent construction", LocalSpaces.HOME, new Vec3(8000, 200, 8000), c.player().getUUID().toString(), StationBlueprint.build(StationLayout.waypoint()), false);
            ctx.assertTrue(station != null && station.contains("stationBuild"), "Unrelated station construction can start while a ship prepares to land");
            var tokenB = b.land(b.pad());
            double previousX = c.fixture.ship().getDoubleOr("simX", 0);
            double previousZ = c.fixture.ship().getDoubleOr("simZ", 0);
            com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(c.fixture.ship(), -2800, -2800);
            ctx.assertTrue(DockingManeuver.readiness(c.player(), c.fixture.ship()).ready(), "A third ship's docking controls remain available during two landings and station" + " construction");
            // This is only a local-flight readiness probe. Keep later tests' docking area clear,
            // including when another test explicitly saves and reloads the vessel repository.
            com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(c.fixture.ship(), previousX, previousZ);
            com.nullandkale.nullspace.testing.TestVessels.remove(server, station); // Cancel the unpaid test plan before any blocks are built.
            ctx.assertTrue(!tokenA.equals(tokenB) && TransferLocks.physicalBusy(a.player()) && TransferLocks.physicalBusy(b.player()), "Both ships hold independent preparation jobs");
            ctx.assertTrue(TransferLocks.locked(a.fixture.space, WorldStore.pos(a.fixture.ship(), "controller")) && TransferLocks.locked(b.fixture.surface, b.fixture.padBase.above()), "Source hull and destination pad are reserved throughout preparation");
            a.ready(tokenA, false);
            b.ready(tokenA, false); // Another ship's token cannot acknowledge B.
            TestWaits.onPhase(ctx, TravelService.transferOf(server, a.fixture.id).orElseThrow(), "COMMITTED", () ->
            {
                ctx.assertTrue(a.player().level() == a.fixture.surface && b.player().level() == b.fixture.space, "A completes its physical move while B still awaits its own preparation" + " acknowledgement");
                a.ready(tokenA, true);
                TestWaits.after(ctx, java.util.List.of(() -> TravelService.transferOf(server, a.fixture.id)), () ->
                {
                    ctx.assertTrue(!TransferLocks.physicalBusy(a.player()) && TransferLocks.physicalBusy(b.player()), "Finishing A never clears B's job");
                    b.ready(tokenB, false);
                    TestWaits.onPhase(ctx, TravelService.transferOf(server, b.fixture.id).orElseThrow(), "COMMITTED", () ->
                    {
                        ctx.assertTrue(b.player().level() == b.fixture.surface && a.fixture.ship().getStringOr("dimension", "").equals("minecraft:overworld"), "B's commit preserves A's already committed ship metadata");
                        b.ready(tokenB, true);
                        TestWaits.after(ctx, java.util.List.of(() -> TravelService.transferOf(server, b.fixture.id)), () ->
                        {
                            ctx.assertTrue(!TransferLocks.physicalBusy(b.player()), "B releases its own arrival reservation");
                            a.close();
                            b.close();
                            c.close();
                            ctx.succeed();
                        });
                    });
                });
            });
        });
    }

    @GameTest(maxTicks = 700)
    public void independentJumpsCommitWithoutWaitingForAnyClientWhilePhysicalTravelWaitsForItsOwn(GameTestHelper ctx) throws Exception
    {
        var a = client(ctx, 23);
        var b = client(ctx, 24);
        var c = client(ctx, 25);
        a.board();
        b.board();
        c.board();
        var server = ctx.getLevel().getServer();
        TestWaits.loaded(ctx, () ->
        {
            var jumpA = Jumps.jump(a.player(), WorldStore.pos(a.fixture.ship(), "controller"), "sol_luna");
            var jumpB = Jumps.jump(b.player(), WorldStore.pos(b.fixture.ship(), "controller"), "sol_ares");
            var land = c.land(c.pad());
            ctx.assertTrue(ShipDestination.selected(a.fixture.ship()).region().equals("sol_luna") && ShipDestination.selected(b.fixture.ship()).region().equals("sol_ares"), "Direct jump calls retain the actual paid destination in each controller");
            ctx.assertTrue(!jumpA.equals(jumpB) && NavigationService.pending(server, a.fixture.id) && NavigationService.pending(server, b.fixture.id), "Two ships can start distinct jumps alongside physical travel");
            // A landing moves blocks and players, so it still waits for its client; the jumps move nobody and wait for none.
            c.ready(land, false);
            // Each ship turns to its heading and gathers speed before it jumps (JumpSpool): wait for both jumps, not for a count of ticks.
            TestWaits.after(ctx, java.util.List.of(() -> NavigationService.jumpOf(server, a.fixture.id), () -> NavigationService.jumpOf(server, b.fixture.id)), () -> TestWaits.until(ctx, () -> JourneyService.cruising(a.fixture.ship()) && JourneyService.cruising(b.fixture.ship()), () ->
            {
                ctx.assertTrue(a.fixture.ship().getCompoundOrEmpty("journey").getStringOr("destination", "").equals("sol_luna") && b.fixture.ship().getCompoundOrEmpty("journey").getStringOr("destination", "").equals("sol_ares"), "Both jumps commit, each to its own destination, with no client acknowledging them");
                ctx.assertTrue(!NavigationService.pending(server, a.fixture.id) && !NavigationService.pending(server, b.fixture.id), "No jump is left waiting for a client");
                ctx.assertTrue(c.player().level() == c.fixture.surface, "An unrelated physical transfer proceeds beside both jumps");
                c.ready(land, true);
                TestWaits.after(ctx, java.util.List.of(() -> TravelService.transferOf(server, c.fixture.id)), () ->
                {
                    a.close();
                    b.close();
                    c.close();
                    ctx.succeed();
                });
            }));
        });
    }

    @GameTest(maxTicks = 320)
    public void separateRecallsCanBeCancelledAndCompletedAlongsideAnotherShipsTravel(GameTestHelper ctx) throws Exception
    {
        var a = client(ctx, 26);
        var b = client(ctx, 27);
        var c = client(ctx, 28);
        var server = ctx.getLevel().getServer();
        UUID[] token = {null};
        TestWaits.loaded(ctx, () ->
        {
            var menu = ComputerTerminal.issue(a.player(), a.fixture.computer, "Ready", "recall", "");
            String first = ShipStorage.request(a.player(), a.fixture.computer, a.fixture.selection(), menu.session());
            String second = ShipStorage.request(b.player(), b.fixture.computer, b.fixture.selection(), null);
            ctx.assertTrue(first.startsWith("Recall requested") && second.startsWith("Recall requested"), "Independent recalls are both accepted: " + first + "; " + second);
            ctx.assertTrue(ComputerTerminal.current(a.player(), menu.session()), "Recall controls remain usable so the owner can cancel while waiting");
            ShipStorage.cancel(a.player());
            ctx.assertTrue(!ShipStorage.active(a.player()) && ShipStorage.active(b.player()), "Cancelling one player's recall preserves the other player's recall");
            ctx.assertTrue(ShipStorage.request(a.player(), a.fixture.computer, a.fixture.selection(), null).startsWith("Recall requested"), "Cancelled reservations are immediately reusable");
            c.board();
            token[0] = c.land(c.pad());
            // Both recalls finish (each player's recall is over once it has committed), then the third ship's landing goes on: committed, then finished.
            TestWaits.until(ctx, () -> !ShipStorage.active(a.player()) && !ShipStorage.active(b.player()), () ->
            {
                ctx.assertTrue(a.fixture.ship().getStringOr("dimension", "").equals("minecraft:overworld") && b.fixture.ship().getStringOr("dimension", "").equals("minecraft:overworld"), "Both recalls commit without overwriting each other's metadata");
                ctx.assertTrue(TransferLocks.physicalBusy(c.player()), "Unrelated recall completion never clears the third ship's travel job");
                c.ready(token[0], false);
                TestWaits.onPhase(ctx, TravelService.transferOf(server, c.fixture.id).orElseThrow(), "COMMITTED", () ->
                {
                    c.ready(token[0], true);
                    TestWaits.after(ctx, java.util.List.of(() -> TravelService.transferOf(server, c.fixture.id)), () ->
                    {
                        ctx.assertTrue(!TransferLocks.physicalBusy(c.player()), "The landing releases its job");
                        a.close();
                        b.close();
                        c.close();
                        ctx.succeed();
                    });
                });
            });
        });
    }
}
