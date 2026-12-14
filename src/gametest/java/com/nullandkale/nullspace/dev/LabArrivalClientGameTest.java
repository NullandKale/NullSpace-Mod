package com.nullandkale.nullspace.dev;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.gallery.ShipGallery;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;

/** Reproduce first-time lab placement of a player whose saved login dimension is space. */
public final class LabArrivalClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        String previous = System.getProperty("nullspace.playtest");
        System.setProperty("nullspace.playtest", "true");
        try
        {
            TestWorldSave save;
            UUID playerId;
            try (var world = ClientWaits.world(context, builder -> builder.adjustSettings(settings -> settings.setName("NullSpace-Lab"))))
            {
                save = world.getWorldSave();
                if (!save.getSaveDirectory().getFileName().toString().equals("NullSpace-Lab"))
                    throw new AssertionError("Regression must use the actual lab login handler");
                playerId = world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().getUUID());
                ClientWaits.waitFor(context, c -> Files.exists(save.getSaveDirectory().resolve("nullspace-lab-boarded-" + playerId)));
                launch(context, world, 1);
                world.getServer().runOnServer(LabArrivalClientGameTest::checkTracking);
            }
            // Only this disposable graphical-test save is eligible for marker removal.
            Path root = save.getSaveDirectory().toAbsolutePath().normalize();
            if (!root.startsWith(Path.of(".").toAbsolutePath().normalize().resolve("saves")))
                throw new AssertionError("Unexpected test save location: " + root);
            Files.delete(root.resolve("nullspace-lab-boarded-" + playerId));
            var joinedInSpace = new AtomicBoolean();
            ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
            {
                if (handler.player.getUUID().equals(playerId))
                    joinedInSpace.set(handler.player.level().dimension().equals(TravelService.SPACE));
            });
            try (var world = save.open())
            {
                ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(Level.OVERWORLD) && Files.exists(root.resolve("nullspace-lab-boarded-" + playerId)));
                world.getServer().runOnServer(server ->
                {
                    var player = world.getConnection().getServerPlayer();
                    if (!player.getUUID().equals(playerId))
                        throw new AssertionError("Must reconnect the same player saved in space");
                    if (!joinedInSpace.get())
                        throw new AssertionError("Regression must enter JOIN in the saved space dimension before the" + " deferred lab teleport");
                    checkTracking(server);
                });
                // Strict passenger validation must succeed after the cross-dimension lab arrival.
                launch(context, world, 2);
                world.getServer().runOnServer(LabArrivalClientGameTest::checkTracking);
            }
        }
        catch (IOException error)
        {
            throw new UncheckedIOException(error);
        }
        finally
        {
            if (previous == null)
                System.clearProperty("nullspace.playtest");
            else
                System.setProperty("nullspace.playtest", previous);
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void launch(ClientGameTestContext context, TestSingleplayerContext world, int plot) throws IOException
    {
        world.getServer().runOnServer(server ->
        {
            var gallery = ShipGallery.ensure(server);
            var base = gallery.base(plot);
            var player = world.getConnection().getServerPlayer();
            player.setGameMode(GameType.CREATIVE);
            player.teleportTo(server.overworld(), base.getX() + 6.5, base.getY() + 2, base.getZ() + 7.5, Set.of(), 0, 0, true);
            ShipService.open(player, gallery.controller(plot), "Inspect lab arrival regression ship");
        });
        ClientWaits.teleported(world);
        ClientWaits.terminal(context);
        // A launch takes the ship's passengers, which load after their chunks: wait for the ship's area to load, as the launch itself would refuse otherwise.
        var controller = world.getServer().computeOnServer(server -> ShipGallery.ensure(server).controller(plot));
        ClientWaits.operation(world.getServer(), server -> Optional.of(HullEntities.load(server.overworld(), WorldStore.bounds(WorldStore.get(server).at(server.overworld(), controller)))));
        send(context, ComputerTerminal.Action.INSPECT);
        ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Ship ready"));
        send(context, ComputerTerminal.Action.LAUNCH);
        ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(TravelService.SPACE) && c.gui.screen() == null);
    }

    private static void send(ClientGameTestContext context, ComputerTerminal.Action action)
    {
        ShipControlTestUi.action(context, ShipControl.Action.valueOf(action.name()));
    }

    private static void checkTracking(MinecraftServer server)
    {
        try
        {
            var field = DistanceManager.class.getDeclaredField("playersPerChunk");
            field.setAccessible(true);
            for (var player : server.getPlayerList().getPlayers())
            {
                int copies = 0;
                for (var world : server.getAllLevels())
                    if (HullEntities.byId(world, player.getUUID()) == player)
                        copies++;
                if (copies != 1)
                    throw new AssertionError("Player must be registered in exactly one native world, got " + copies);
                var manager = player.level().getChunkSource().chunkMap.getDistanceManager();
                var map = (Map<?, ?>) field.get(manager);
                var entry = (Set<?>) map.get(player.getLastSectionPos().chunk().pack());
                if (entry == null || !entry.contains(player))
                    throw new AssertionError("Native distance manager lost the player");
                var pos = player.blockPosition();
                if (HullEntities.inBounds(player.level(), new HullScan.Bounds(pos.offset(-1, -1, -1), pos.offset(1, 2, 1))).stream().noneMatch(entity -> entity == player))
                    throw new AssertionError("Passenger scan must find the player in their actual world");
            }
        }
        catch (ReflectiveOperationException error)
        {
            throw new AssertionError(error);
        }
    }
}
