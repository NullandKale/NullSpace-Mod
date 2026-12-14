package com.nullandkale.nullspace.dev;

import com.nullandkale.nullspace.dev.gallery.ShipGallery;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.BlockHitResult;

import com.mojang.blaze3d.platform.InputConstants;

/** Native movement through the maximum-size ship's airlock and two stair flights to its bridge. */
public final class SphereClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(context))
        {
            var annex = world.getServer().computeOnServer(server ->
            {
                try
                {
                    return SphereLab.ensure(server, ShipGallery.ensure(server));
                }
                catch (IOException error)
                {
                    throw new UncheckedIOException(error);
                }
            });
            var base = annex.base();
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(server.overworld(), base.getX() - 28, base.getY() + 36, base.getZ() - 35, Set.of(), -41.4f, 16.2f, true);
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
                ClientWaits.waitFor(context, c -> c.level.hasChunkAt(base) && c.level.hasChunkAt(base.offset(31, 32, 31)));
                ClientWaits.rendered(context);
                context.takeScreenshot("nullspace-meridian-exterior");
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
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SURVIVAL);
                server.getCommands().performPrefixedCommand(p.createCommandSourceStack(), "nullspace lab sphere");
                var level = server.overworld();
                var door = base.offset(15, 2, 1);
                ((DoorBlock) level.getBlockState(door).getBlock()).setOpen(null, level, level.getBlockState(door), door, true);
            });
            ClientWaits.chunksRendered(world.getConnection());
            walk(context, base, 15.5, 2.5);
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var outer = base.offset(15, 2, 1);
                var inner = base.offset(15, 6, 9);
                ((DoorBlock) level.getBlockState(outer).getBlock()).setOpen(null, level, level.getBlockState(outer), outer, false);
                ((DoorBlock) level.getBlockState(inner).getBlock()).setOpen(null, level, level.getBlockState(inner), inner, true);
            });
            walk(context, base, 15.5, 10.5);
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var door = base.offset(15, 6, 9);
                ((DoorBlock) level.getBlockState(door).getBlock()).setOpen(null, level, level.getBlockState(door), door, false);
            });
            walk(context, base, 12.5, 10.5);
            walk(context, base, 12.5, 17.5);
            walk(context, base, 16.5, 17.5);
            walk(context, base, 16.5, 10.5);
            walk(context, base, 18.5, 10.5);
            walk(context, base, 18.5, 17.5);
            walk(context, base, 16.5, 17.5);
            walk(context, base, 16.5, 23.5);
            // The server has the walk once its copy of the player stands where the client stopped: then it must be up on the bridge deck.
            var stopped = context.computeOnClient(c -> c.player.position());
            ClientWaits.waitFor(world.getServer(), server -> world.getConnection().getServerPlayer().position().distanceToSqr(stopped) < .01);
            world.getServer().runOnServer(server ->
            {
                var player = world.getConnection().getServerPlayer();
                if (Math.abs(player.getY() - (base.getY() + 16)) > .1)
                    throw new AssertionError("Must walk up to the third-deck bridge without flight");
            });
            context.getInput().lookAt(180, 8);
            ClientWaits.rendered(context);
            context.runOnClient(c -> c.gui.hud.toggle());
            try
            {
                context.takeScreenshot("nullspace-meridian-bridge");
            }
            finally
            {
                context.runOnClient(c -> c.gui.hud.toggle());
            }
            context.getInput().lookAt(annex.controller());
            ClientWaits.waitFor(context, c -> c.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(annex.controller()));
            context.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.terminal(context);
            ShipControlTestUi.action(context, ShipControl.Action.INSPECT);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Ship ready"));
            context.takeScreenshot("nullspace-meridian-terminal");
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var cargo = (Container) level.getBlockEntity(base.offset(6, 6, 15));
                cargo.clearContent();
                level.setBlock(annex.controller(), Blocks.AIR.defaultBlockState(), 18);
                try
                {
                    var revisited = SphereLab.ensure(server, ShipGallery.ensure(server));
                    if (!revisited.equals(annex) || !level.getBlockState(annex.controller()).isAir() || !cargo.isEmpty())
                        throw new AssertionError("Repeat visits must preserve the sphere, empty supplies, and departed" + " controller");
                }
                catch (IOException error)
                {
                    throw new UncheckedIOException(error);
                }
            });
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void walk(ClientGameTestContext context, BlockPos base, double x, double z)
    {
        double targetX = base.getX() + x, targetZ = base.getZ() + z;
        float[] yaw = new float[1];
        context.runOnClient(c -> yaw[0] = (float) Math.toDegrees(Math.atan2(-(targetX - c.player.getX()), targetZ - c.player.getZ())));
        context.getInput().lookAt(yaw[0], 0);
        context.getInput().holdKey(InputConstants.KEY_W);
        try
        {
            // The last two blocks are walked sneaking: slow enough not to step past the mark when the client lags (on a loaded machine it walked on past
            // it and off through an opening, the release check of November 28), and a sneaking player does not walk off an edge.
            ClientWaits.waitFor(context, c ->
            {
                double left = Math.hypot(c.player.getX() - targetX, c.player.getZ() - targetZ);
                c.options.keyShift.setDown(left < 2);
                return left < .4;
            });
        }
        finally
        {
            context.getInput().releaseKey(InputConstants.KEY_W);
            context.runOnClient(c -> c.options.keyShift.setDown(false));
        }
        // Stopped: no movement across the floor once the keys are up.
        ClientWaits.waitFor(context, c -> c.player.getDeltaMovement().horizontalDistanceSqr() < 1e-6);
    }
}
