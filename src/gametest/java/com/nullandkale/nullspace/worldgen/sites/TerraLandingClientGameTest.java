package com.nullandkale.nullspace.worldgen.sites;

import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.GameType;

import com.mojang.blaze3d.platform.InputConstants;

/** Review the real raised foundation, then walk its complete descent without jumping. */
public final class TerraLandingClientGameTest implements FabricClientGameTest
{
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                TerrainPadFixture.build(level);
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set day");
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
                p.teleportTo(level, TerrainPadFixture.X - 25.5, 96, TerrainPadFixture.Z - 35.5, Set.of(), 0, 0, true);
            });
            ClientWaits.chunksRendered(world.getConnection());
            c.getInput().lookAt(new BlockPos(TerrainPadFixture.X + 12, 73, TerrainPadFixture.Z - 6));
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-raised-pad-grounded-stairs");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SURVIVAL);
                p.teleportTo(server.overworld(), TerrainPadFixture.X + 16.5, TerrainPadFixture.TOP + 1, TerrainPadFixture.Z + 1.5, Set.of(), 180, 0, true);
            });
            ClientWaits.arrived(c, world);
            c.getInput().lookAt(180, 0);
            c.getInput().holdKey(InputConstants.KEY_W);
            try
            {
                ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.getZ() < TerrainPadFixture.Z - 23 && mc.player.getY() <= TerrainPadFixture.GROUND + 1.1, 300);
            }
            finally
            {
                c.getInput().releaseKey(InputConstants.KEY_W);
            }
            ClientWaits.forTime(c, 5, "the player stopping after the key is released");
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
