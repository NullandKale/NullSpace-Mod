package com.nullandkale.nullspace.gameplay.scene;

import com.nullandkale.nullspace.NullSpaceClientGameTest;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.computer.ComputerService;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.systems.AirEffects;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.render.effects.AirFlowParticles;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.render.scene.TerrainClient;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestBlocks;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.ui.screen.SpaceSettingsScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.screen.ViewportScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import java.util.*;
import java.util.stream.IntStream;

import net.fabricmc.fabric.api.client.gametest.v1.*;
import net.fabricmc.fabric.api.client.gametest.v1.context.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.gui.screens.options.VideoSettingsScreen;
import net.minecraft.client.input.*;
import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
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
                ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[]{1057, 1, 0, 0, 300, 0}));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() > 0);
            c.runOnClient(mc ->
            {
                var p = mc.particleEngine.createParticle(ParticleTypes.CLOUD, 0, -58, 0, 0, 0, 0);
                if (p != null)
                    p.setLifetime(100);
            });
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[0]));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() == 0);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                ServerPlayNetworking.send(p, new AirEffects.FlowPacket(p.level().dimension().identifier().toString(), new BlockPos(0, -59, 0), new int[]{1057, 1, 0, 0, 300, 0}));
            });
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() > 0);
            // Air effects expire by themselves once updates stop (a flow's wisps live 12 ticks).
            ClientWaits.waitFor(c, mc -> AirFlowParticles.activeParticles() == 0);

            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                var at = new BlockPos(8, -59, 8);
                p.level().setBlock(at, ModBlocks.TERMINAL.defaultBlockState(), 18);
                p.teleportTo(p.level(), 8.5, -59, 6.5, Set.of(), 0, 0, true);
                ComputerService.open(p, at);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && contains(t, "NullOS"));
            type(c, "echo original > log\r");
            type(c, "cat log\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && contains(t, "original"));
            type(c, "edit test.py\r");
            type(c, "x = 2\rfor i in range(3):\r    x = x + i\rprint(x)\r.\r");
            type(c, "python test.py\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && IntStream.range(0, 25).anyMatch(row -> t.buffer().row(row).strip().equals("5")));
            c.takeScreenshot("nullspace-computer-python");
            type(c, "edit test.sh\r");
            type(c, "i=0\rwhile [ \"$i\" -lt 3 ]; do\recho \"$i\"\ri=$((i+1))\rdone\r.\r");
            type(c, "bash test.sh\r");
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && IntStream.range(0, 25).anyMatch(row -> t.buffer().row(row).strip().equals("2")));
            c.takeScreenshot("nullspace-computer-bash");
            NullSpaceClientGameTest.shiftEscape(c, 1);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
            // The close travels to the server as a packet: wait for the server to have closed the session, however long the packet takes.
            ClientWaits.waitFor(world.getServer(), server -> ComputerService.session(world.getConnection().getServerPlayer()).equals(ComputerTerminal.NONE));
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
                var sheep = EntityTypes.SHEEP.create(level, EntitySpawnReason.COMMAND);
                sheep.setPos(18.5, 65, 12.5);
                level.addFreshEntity(sheep);
                SceneService.open(p, new BlockPos(16, 67, 0));
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && v.viewport().cachedTerrain() > 4);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport().blockEntityCount() > 0 && v.viewport().entityCount() > 0);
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
            // The closed camera's scene lease is dropped (by the view's close, or by its expiry): wait for the server to have let it go.
            ClientWaits.waitFor(world.getServer(), server -> !SceneService.leased(server, world.getConnection().getServerPlayer().getUUID()));
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
                level.setBlock(new BlockPos(16, 67, 36), Blocks.AIR.defaultBlockState(), 18);
                SceneService.open(world.getConnection().getServerPlayer(), new BlockPos(16, 67, 0));
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen && TerrainClient.state("nullspace:sol_luna", new BlockPos(16, 67, 36)) == Block.getId(Blocks.AIR.defaultBlockState()));
            c.runOnClient(mc -> mc.gui.setScreen(null));
            ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.planetSkyReady());
            c.takeScreenshot("nullspace-luna-surface-sky");
            c.runOnClient(mc -> mc.gui.setScreen(new VideoSettingsScreen(null, mc, mc.options)));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof VideoSettingsScreen);
            c.runOnClient(mc ->
            {
                mc.gui.setScreen(new SpaceSettingsScreen(mc.gui.screen()));
            });
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-space-graphics-settings");
            c.runOnClient(mc -> mc.gui.setScreen(null));
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                var ownBase = new BlockPos(4_000_000, 96, 0);
                var otherBase = ownBase.offset(4096, 0, 0);
                addCameraShip(level, ownBase, 0);
                addCameraShip(level, otherBase, 14);
                // Outside entity tracking range: the scene frame must provide this actor.
                for (var at : BlockPos.betweenClosed(otherBase.offset(0, 3, 1), otherBase.offset(0, 5, 5)))
                    TestBlocks.set(level, at, Blocks.GLASS.defaultBlockState());
                var skeleton = EntityTypes.SKELETON.create(level, EntitySpawnReason.COMMAND);
                skeleton.setNoAi(true);
                skeleton.setPos(otherBase.getX() + 2.5, otherBase.getY() + 3, otherBase.getZ() + 3.5);
                skeleton.setItemSlot(EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
                level.addFreshEntity(skeleton);
                var camera = ownBase.offset(6, 4, 3);
                level.setBlock(camera, ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST), 18);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, ownBase.getX() + 5.5, ownBase.getY() + 3, ownBase.getZ() + 3.5, Set.of(), -90, 0, true);
                SceneService.open(p, camera);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && v.viewport().entityCount() > 0);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-remote-vessel-enemies");
            c.runOnClient(mc -> mc.gui.setScreen(null));
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void addCameraShip(ServerLevel level, BlockPos base, double x)
    {
        var helm = ShipTestFixture.build(level, base);
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("kind", "ship");
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putString("localSpace", LocalSpaces.HOME);
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("height", 10);
        ship.putInt("depth", 8);
        TestPlaces.sceneXZ(ship, x, SceneService.pose(ship).position().z);
        TestVessels.add(level.getServer(), ship);
        for (int cx = (base.getX() - 1) >> 4; cx <= (base.getX() + 8) >> 4; cx++)
            for (int cz = (base.getZ() - 1) >> 4; cz <= (base.getZ() + 8) >> 4; cz++)
                level.getChunkSource().addTicketWithRadius(SceneSnapshots.CAMERA_TICKET, new ChunkPos(cx, cz), 0);
    }
}
