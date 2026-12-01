package com.nullandkale.nullspace.gameplay.scene;

import com.nullandkale.nullspace.NullSpaceClientGameTest;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.computer.ComputerService;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.systems.AirEffects;
import com.nullandkale.nullspace.render.effects.AirFlowParticles;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.render.scene.TerrainClient;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.ui.screen.SpaceSettingsScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.screen.ViewportScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.minecraft.client.input.*;
import net.minecraft.core.*;
import net.minecraft.world.level.block.*;

import com.mojang.blaze3d.platform.InputConstants;

public final class ExpansionClientGameTest implements FabricClientGameTest
{
    private static void type(ClientGameTestContext c, String text)
    {
        c.runOnClient(mc ->
        {
            var s = (TerminalScreen) mc.gui.screen();
            for (char ch : text.toCharArray())
            {
                if (ch == '\r')
                    s.keyPressed(new KeyEvent(InputConstants.KEY_RETURN, 0, 0));
                else
                    s.charTyped(new CharacterEvent(ch));
            }
        });
    }

    private static boolean contains(TerminalScreen t, String text)
    {
        for (int row = 0; row < 25; row++)
            if (t.buffer().row(row).contains(text))
                return true;
        return false;
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[]{1057, 1, 0, 0, 300, 0}));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() > 0, 80);
            c.runOnClient(mc ->
            {
                var p = mc.particleEngine.createParticle(net.minecraft.core.particles.ParticleTypes.CLOUD, 0, -58, 0, 0, 0, 0);
                if (p != null)
                    p.setLifetime(100);
            });
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[0]));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() == 0, 80);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[]{1057, 1, 0, 0, 300, 0}));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() > 0, 80);
            // Air effects expire by themselves once updates stop (a flow's wisps live 12 ticks).
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() == 0, 40);

            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(net.minecraft.world.level.GameType.CREATIVE);
                var at = new BlockPos(8, -59, 8);
                p.level().setBlock(at, ModBlocks.TERMINAL.defaultBlockState(), 18);
                p.teleportTo(p.level(), 8.5, -59, 6.5, Set.of(), 0, 0, true);
                ComputerService.open(p, at);
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && contains(t, "NullOS"), 200);
            type(c, "echo original > log\r");
            type(c, "cat log\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && contains(t, "original"), 100);
            type(c, "edit test.py\r");
            type(c, "x = 2\rfor i in range(3):\r    x = x + i\rprint(x)\r.\r");
            type(c, "python test.py\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && java.util.stream.IntStream.range(0, 25).anyMatch(row -> t.buffer().row(row).strip().equals("5")), 100);
            c.takeScreenshot("nullspace-computer-python");
            type(c, "edit test.sh\r");
            type(c, "i=0\rwhile [ \"$i\" -lt 3 ]; do\recho \"$i\"\ri=$((i+1))\rdone\r.\r");
            type(c, "bash test.sh\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && java.util.stream.IntStream.range(0, 25).anyMatch(row -> t.buffer().row(row).strip().equals("2")), 100);
            c.takeScreenshot("nullspace-computer-bash");
            NullSpaceClientGameTest.shiftEscape(c, 1);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() == null, 100);
            // The close travels to the server as a packet, which a busy machine can take longer than two ticks to deliver: wait for it, up to ten seconds.
            var closed = new boolean[1];
            for (int waited = 0; waited < 200 && !closed[0]; waited += 2)
            {
                world.getServer().runOnServer(server -> closed[0] = ComputerService.session(world.getConnection().getServerPlayer()).equals(ComputerTerminal.NONE));
                if (!closed[0])
                    closed[0] = ClientWaits.waitFor(world.getServer(), server -> ComputerService.session(world.getConnection().getServerPlayer()).equals(ComputerTerminal.NONE), 200) >= 0;
            }
            if (!closed[0])
                throw new AssertionError("Shift+Escape must close the actual server computer session");
            world.getServer().runOnServer(server ->
            {
                PlanetSurfaces.ensureLanding(server, "sol_luna");
                var level = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
                // P9: Luna is real terrain now; level a flat test area at the old Y64 ground.
                for (int x = -4; x <= 36; x++)
                    for (int z = -8; z <= 42; z++)
                    {
                        level.setBlock(new BlockPos(x, 64, z), Blocks.STONE.defaultBlockState(), 18);
                        for (int y = 65; y <= 100; y++)
                            if (!level.getBlockState(new BlockPos(x, y, z)).isAir())
                                level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), 18);
                    }
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, 16.5, 65, -2.5, Set.of(), 0, 0, true);
                level.setBlock(new BlockPos(16, 67, 0), ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.SOUTH), 18);
                for (int x = 10; x <= 22; x++)
                    for (int y = 65; y <= 77; y++)
                        level.setBlock(new BlockPos(x, y, 36), Blocks.GOLD_BLOCK.defaultBlockState(), 18);
                level.setBlock(new BlockPos(14, 65, 8), Blocks.CHEST.defaultBlockState(), 18);
                for (int x = 17; x <= 20; x++)
                    for (int z = 7; z <= 10; z++)
                        level.setBlock(new BlockPos(x, 65, z), Blocks.WATER.defaultBlockState(), 18);
                var sheep = net.minecraft.world.entity.EntityTypes.SHEEP.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                sheep.setPos(18.5, 65, 12.5);
                level.addFreshEntity(sheep);
                SceneService.open(p, new BlockPos(16, 67, 0));
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && v.viewport().cachedTerrain() > 4, 600);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport().blockEntityCount() > 0 && v.viewport().entityCount() > 0, 300);
            c.runOnClient(mc ->
            {
                var v = (ViewportScreen) mc.gui.screen();
                if (v.viewport().compute() == null || TerrainClient.size() > 192)
                    throw new AssertionError("Planet terrain feeds must share the space renderer and bounded section cache");
            });
            c.takeScreenshot("nullspace-planet-terrain-camera");
            c.runOnClient(mc ->
            {
                if (TerrainClient.state("nullspace:sol_luna", new BlockPos(16, 67, 36)) != Block.getId(Blocks.GOLD_BLOCK.defaultBlockState()))
                    throw new AssertionError("Camera must capture terrain beyond the former ship cube");
                mc.gui.setScreen(null);
            });
            ClientWaits.forTime(c, 85, "the closed camera's scene lease running out");
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
                level.setBlock(new BlockPos(16, 67, 36), Blocks.AIR.defaultBlockState(), 18);
                SceneService.open(world.getConnection().getServerPlayer(), new BlockPos(16, 67, 0));
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen && TerrainClient.state("nullspace:sol_luna", new BlockPos(16, 67, 36)) == Block.getId(Blocks.AIR.defaultBlockState()), 600);
            c.runOnClient(mc -> mc.gui.setScreen(null));
            ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.planetSkyReady(), 200);
            c.takeScreenshot("nullspace-luna-surface-sky");
            c.runOnClient(mc -> mc.gui.setScreen(new net.minecraft.client.gui.screens.options.VideoSettingsScreen(null, mc, mc.options)));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof net.minecraft.client.gui.screens.options.VideoSettingsScreen);
            c.runOnClient(mc ->
            {
                mc.gui.setScreen(new SpaceSettingsScreen(mc.gui.screen()));
            });
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-space-graphics-settings");
            c.runOnClient(mc -> mc.gui.setScreen(null));
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(com.nullandkale.nullspace.gameplay.travel.TravelService.SPACE);
                var ownBase = new BlockPos(4_000_000, 96, 0);
                var otherBase = ownBase.offset(4096, 0, 0);
                addCameraShip(level, ownBase, 0);
                addCameraShip(level, otherBase, 14);
                // Outside entity tracking range: the scene frame must provide this actor.
                for (var at : BlockPos.betweenClosed(otherBase.offset(0, 3, 1), otherBase.offset(0, 5, 5)))
                    level.setBlock(at, Blocks.GLASS.defaultBlockState(), 18);
                var skeleton = net.minecraft.world.entity.EntityTypes.SKELETON.create(level, net.minecraft.world.entity.EntitySpawnReason.COMMAND);
                skeleton.setNoAi(true);
                skeleton.setPos(otherBase.getX() + 2.5, otherBase.getY() + 3, otherBase.getZ() + 3.5);
                skeleton.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(ModBlocks.HELMET));
                level.addFreshEntity(skeleton);
                var camera = ownBase.offset(6, 4, 3);
                level.setBlock(camera, ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST), 18);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, ownBase.getX() + 5.5, ownBase.getY() + 3, ownBase.getZ() + 3.5, Set.of(), -90, 0, true);
                SceneService.open(p, camera);
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && v.viewport().entityCount() > 0, 600);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-remote-vessel-enemies");
            c.runOnClient(mc -> mc.gui.setScreen(null));
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void addCameraShip(net.minecraft.server.level.ServerLevel level, BlockPos base, double x)
    {
        var helm = com.nullandkale.nullspace.testing.ShipTestFixture.build(level, base);
        var ship = new net.minecraft.nbt.CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("kind", "ship");
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putString("localSpace", com.nullandkale.nullspace.model.galaxy.LocalSpaces.HOME);
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("height", 10);
        ship.putInt("depth", 8);
        ship.putDouble("simX", x);
        com.nullandkale.nullspace.core.save.WorldStore.get(level.getServer()).ships().add(ship);
        for (int cx = (base.getX() - 1) >> 4; cx <= (base.getX() + 8) >> 4; cx++)
            for (int cz = (base.getZ() - 1) >> 4; cz <= (base.getZ() + 8) >> 4; cz++)
                level.getChunkSource().addTicketWithRadius(SceneSnapshots.CAMERA_TICKET, new net.minecraft.world.level.ChunkPos(cx, cz), 0);
    }
}
