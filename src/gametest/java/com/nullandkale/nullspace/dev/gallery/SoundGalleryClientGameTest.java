package com.nullandkale.nullspace.dev.gallery;

import com.nullandkale.nullspace.render.sound.ClientSounds;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.LeverBlock;

/**
 * A gallery lever and button produce audible client samples for the engine loop and docking clamp.
 */
public final class SoundGalleryClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            long[] origin = new long[3];
            world.getServer().runOnServer(server ->
            {
                var at = SoundGallery.build(server);
                origin[0] = at.getX();
                origin[1] = at.getY();
                origin[2] = at.getZ();
            });
            var cues = SoundGallery.cues();
            var northX = SoundGallery.columns(cues);
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                world.getConnection().getServerPlayer().teleportTo(level, origin[0] + northX[8] + .5, origin[1] + 1.8, origin[2] + 7.5, Set.of(), 0, 10, true);
            });
            ClientWaits.arrived(c, world);
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var lever = new BlockPos((int) origin[0] + northX[12], (int) origin[1] + 2, (int) origin[2] + SoundGallery.NORTH_Z);
                var state = level.getBlockState(lever);
                ((LeverBlock) state.getBlock()).pull(state, level, lever, null);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> ClientSounds.heard("engine.hum") > .5);
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var lever = new BlockPos((int) origin[0] + northX[12], (int) origin[1] + 2, (int) origin[2] + SoundGallery.NORTH_Z);
                var state = level.getBlockState(lever);
                ((LeverBlock) state.getBlock()).pull(state, level, lever, null);
                // The clamp's button: thump and hiss.
                var button = new BlockPos((int) origin[0] + northX[13], (int) origin[1] + 2, (int) origin[2] + SoundGallery.NORTH_Z);
                var pressed = level.getBlockState(button);
                ((ButtonBlock) pressed.getBlock()).press(pressed, level, button, null);
            });
            ClientWaits.waitFor(c, mc -> ClientSounds.heard("dock.clamp") > .3);
            ClientTestEvidence.passed(getClass());
        }
    }
}
