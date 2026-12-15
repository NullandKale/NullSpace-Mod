package com.nullandkale.nullspace.worldgen.sites;

import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;

import com.mojang.blaze3d.platform.InputConstants;

/** Review the real raised foundation, then walk its complete descent without jumping. */
public final class TerraLandingClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            var pad = world.getServer().computeOnServer(server ->
            {
                var level = server.overworld();
                var built = TerrainPadFixture.build(level);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set day");
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
                p.teleportTo(level, built.x() - 25.5, 96, built.z() - 35.5, Set.of(), 0, 0, true);
                return built;
            });
            ClientWaits.arrived(c, world);
            c.getInput().lookAt(new BlockPos(pad.x() + 12, 73, pad.z() - 6));
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-raised-pad-grounded-stairs");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SURVIVAL);
                p.teleportTo(server.overworld(), pad.x() + 16.5, TerrainPadFixture.TOP + 1, pad.z() + 1.5, Set.of(), 180, 0, true);
            });
            ClientWaits.arrived(c, world);
            c.getInput().lookAt(180, 0);
            c.getInput().holdKey(InputConstants.KEY_W);
            try
            {
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.getZ() < pad.z() - 23 && mc.player.getY() <= TerrainPadFixture.GROUND + 1.1);
            }
            finally
            {
                c.getInput().releaseKey(InputConstants.KEY_W);
            }
            // The player stopped on the ground, and the server has the place it stopped at.
            ClientWaits.waitFor(c, mc -> mc.player.onGround() && mc.player.getDeltaMovement().horizontalDistanceSqr() < 1e-6);
            var stopped = c.computeOnClient(mc -> mc.player.position());
            ClientWaits.waitFor(world.getServer(), server -> world.getConnection().getServerPlayer().position().distanceToSqr(stopped) < 1e-4);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                if (!p.onGround() || p.getHealth() < 19)
                    throw new AssertionError("The pad descent must be walkable without a fall");
            });
            c.takeScreenshot("nullspace-pad-stairs-walked-to-ground");
            ClientTestEvidence.passed(getClass());
        }
    }
}
