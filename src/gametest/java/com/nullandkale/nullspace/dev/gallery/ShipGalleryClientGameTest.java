package com.nullandkale.nullspace.dev.gallery;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.gallery.ShipGallery;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.*;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.BlockHitResult;

import com.mojang.blaze3d.platform.InputConstants;

/** Actual walk from the plaza, then a GUI round trip to a blank pad in the populated gallery. */
public final class ShipGalleryClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(context))
        {
            var gallery = world.getServer().computeOnServer(server ->
            {
                try
                {
                    return ShipGallery.ensure(server);
                }
                catch (IOException error)
                {
                    throw new UncheckedIOException(error);
                }
            });
            var base = gallery.base(1);
            var door = base.offset(5, 2, 3);
            var controller = gallery.controller(1);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SURVIVAL);
                p.teleportTo(server.overworld(), base.getX() + 5.5, base.getY() + 1, base.getZ() + .5, Set.of(), 0, 0, true);
                var level = p.level();
                ((DoorBlock) level.getBlockState(door).getBlock()).setOpen(null, level, level.getBlockState(door), door, true);
            });
            ClientWaits.arrived(context, world);
            context.getInput().lookAt(0, 0);
            context.getInput().holdKey(InputConstants.KEY_W);
            try
            {
                ClientWaits.waitFor(context, c -> c.player != null && c.player.getZ() > base.getZ() + 5);
            }
            finally
            {
                context.getInput().releaseKey(InputConstants.KEY_W);
            }
            // The server has the client's walk once its copy of the player has come as far: then it must be up the entry stairs on the ship floor.
            ClientWaits.waitFor(world.getServer(), server -> world.getConnection().getServerPlayer().getZ() > base.getZ() + 5);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                if (p.getY() < base.getY() + 1.95)
                    throw new AssertionError("Must walk up the entry stairs onto the ship floor");
                var level = p.level();
                ((DoorBlock) level.getBlockState(door).getBlock()).setOpen(null, level, level.getBlockState(door), door, false);
            });
            context.getInput().lookAt(controller);
            ClientWaits.rendered(context);
            context.takeScreenshot("nullspace-gallery-controller-approach");
            ClientWaits.waitFor(context, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(controller));
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.terminal(context);
            ShipControlTestUi.action(context, ShipControl.Action.INSPECT);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Ship ready"));
            context.takeScreenshot("nullspace-gallery-scout-terminal");
            ShipControlTestUi.action(context, ShipControl.Action.LAUNCH);
            ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(TravelService.SPACE) && c.gui.screen() == null);
            var spaceComputer = world.getServer().computeOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                return WorldStore.pos(WorldStore.get(server).at(p.level(), p.blockPosition()), "controller");
            });
            ClientWaits.chunksRendered(world.getConnection());
            context.getInput().lookAt(spaceComputer);
            ClientWaits.waitFor(context, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(spaceComputer));
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.terminal(context);
            ShipControlTestUi.destination(context, gallery.name(ShipGallery.PLOTS.get(12)), "Pads");
            ShipControlTestUi.action(context, ShipControl.Action.LAND);
            ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(Level.OVERWORLD) && c.gui.screen() == null);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var destination = gallery.base(13);
                if (Math.abs(p.getX() - (destination.getX() + 5.5)) > 2)
                    throw new AssertionError("Ship must land on selected blank pad");
                var arrived = WorldStore.get(server).at(p.level(), p.blockPosition());
                if (arrived == null || !server.overworld().getBlockState(WorldStore.pos(arrived, "controller")).is(ModBlocks.COMPUTER))
                    throw new AssertionError("Blank pad must receive the actual ship");
                try
                {
                    ShipGallery.ensure(server);
                }
                catch (IOException error)
                {
                    throw new UncheckedIOException(error);
                }
                if (!server.overworld().getBlockState(controller).isAir())
                    throw new AssertionError("Visiting the gallery must not respawn a departed ship");
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(server.overworld(), gallery.origin().getX() + 43, gallery.origin().getY() + 55, gallery.origin().getZ() - 15, Set.of(), 0, 39, true);
            });
            ClientWaits.teleported(world);
            context.runOnClient(c ->
            {
                c.options.renderDistance().set(12);
                c.options.broadcastOptions();
                if (!c.gui.hud.isHidden())
                    c.gui.hud.toggle();
            });
            try
            {
                // Wait for this gallery, rather than every distant background chunk at view distance 12.
                ClientWaits.waitFor(context, c -> c.level.hasChunkAt(gallery.origin()) && c.level.hasChunkAt(gallery.origin().offset(ShipGallery.WIDTH - 1, 0, ShipGallery.DEPTH - 1)));
                ClientWaits.rendered(context);
                context.takeScreenshot("nullspace-gallery-overview");
            }
            finally
            {
                context.runOnClient(c ->
                {
                    if (c.gui.hud.isHidden())
                        c.gui.hud.toggle();
                });
                context.restoreDefaultGameOptions();
            }
        }
        ClientTestEvidence.passed(getClass());
    }

}
