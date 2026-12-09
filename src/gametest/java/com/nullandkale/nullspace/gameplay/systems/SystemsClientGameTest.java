package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.NullSpaceClient;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.ShipGallery;
import com.nullandkale.nullspace.dev.SphereLab;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.render.compute.NativeVolumeUniforms;
import com.nullandkale.nullspace.render.scene.MonitorRenderer;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.MachineTestUi;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.MachineScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.screen.ViewportScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.*;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/** Role-specific controller session, real powered camera lease, and an independent GPU capture. */
public final class SystemsClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext context)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(context))
        {
            var base = world.getServer().computeOnServer(server ->
            {
                try
                {
                    return SphereLab.ensure(server, new ShipGallery.Gallery(new BlockPos(0, 80, 0), "Systems fixture")).base();
                }
                catch (java.io.IOException e)
                {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            var engineBacking = world.getServer().computeOnServer(server -> server.overworld().getBlockState(base.offset(13, 6, 21)));
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                com.nullandkale.nullspace.testing.TestBlocks.set(level, base.offset(10, 6, 20), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                com.nullandkale.nullspace.testing.TestBlocks.set(level, base.offset(10, 6, 21), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState());
                for (int x = 14; x <= 19; x++)
                    level.setBlock(base.offset(x, 6, 21), new net.minecraft.world.level.block.Block[]{ModBlocks.GENERATOR, ModBlocks.BATTERY, ModBlocks.AIR_SUPPLY, ModBlocks.LOCAL_SCANNER, ModBlocks.LOCAL_SCANNER, ModBlocks.MONITOR}[x - 14].defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(21, 6, 21), ModBlocks.MONITOR.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(19, 7, 21), ModBlocks.MONITOR.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(16, 7, 21), ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(17, 7, 21), ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(12, 6, 21), ModBlocks.WEAPON.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(13, 6, 21), ModBlocks.ENGINE.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                level.setBlock(base.offset(15, 6, 20), net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 18);
                level.setBlock(SphereLab.controller(base), ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
                FuelSystem.provision(level, base.offset(14, 6, 21), 64);
                var ship = ShipTopology.resolve(level, SphereLab.controller(base));
                SystemsUpgrade.upgrade(level, ship);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, base.getX() + 16.5, base.getY() + 16, base.getZ() + 23.5, java.util.Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            world.getServer().runOnServer(server -> SystemsConsole.action(world.getConnection().getServerPlayer(), SphereLab.controller(base), ComputerTerminal.Action.SYSTEMS));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().contains("Generators can give 16"));
            // The Ship Systems page opens on how long the ship lasts while nothing is wrong, with each room's air.
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.buffer().row(5).contains("at this draw") && t.buffer().row(8).contains("air"));
            context.takeScreenshot("nullspace-systems-endurance");
            // Its Machines and power tab: every machine by kind, with its draw, level and switch.
            context.runOnClient(c -> com.nullandkale.nullspace.testing.ShipControlTestUi.click((TerminalScreen) c.gui.screen(), 51, 3));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && java.util.stream.IntStream.range(5, 18).anyMatch(row -> t.buffer().row(row).contains("Engines: drawing")) && java.util.stream.IntStream.range(5, 18).anyMatch(row -> t.buffer().row(row).contains("[+]")));
            context.takeScreenshot("nullspace-systems-machines");
            world.getServer().runOnServer(server -> SystemsConsole.action(world.getConnection().getServerPlayer(), SphereLab.controller(base), ComputerTerminal.Action.CONFIGURE, "rooms"));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().startsWith("ROOMS"));
            // The next automatic reading must keep the room page.
            int readings = context.computeOnClient(c -> ((TerminalScreen) c.gui.screen()).readings());
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.readings() > readings || !(c.gui.screen() instanceof TerminalScreen t2 && t2.status().startsWith("ROOMS")));
            context.runOnClient(c ->
            {
                if (!(c.gui.screen() instanceof TerminalScreen t) || !t.status().startsWith("ROOMS"))
                    throw new AssertionError("Automatic readings must retain the selected room page");
            });
            context.takeScreenshot("nullspace-room-telemetry");
            world.getServer().runOnServer(server -> SystemsConsole.action(world.getConnection().getServerPlayer(), SphereLab.controller(base), ComputerTerminal.Action.SYSTEMS));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().contains("Generators can give 16"));
            world.getServer().runOnServer(server -> ShipTopology.resolve(server.overworld(), SphereLab.controller(base)).getCompoundOrEmpty("systems").putBoolean("supplyDisabled", true));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().contains("Generators can give 0"));
            world.getServer().runOnServer(server -> ShipTopology.resolve(server.overworld(), SphereLab.controller(base)).getCompoundOrEmpty("systems").putBoolean("supplyDisabled", false));
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof TerminalScreen t && t.status().contains("Generators can give 16"));
            context.takeScreenshot("nullspace-systems-controller");
            context.runOnClient(c -> c.gui.setScreen(null));
            ClientWaits.waitFor(context, c -> c.gui.screen() == null);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var owner = SceneService.observer(p);
                var direct = ShipTopology.resolve(server.overworld(), SphereLab.controller(base));
                var blocks = ShipTopology.discover(server.overworld(), direct);
                if (owner == null || !owner.getStringOr("id", "").equals(direct.getStringOr("id", "")) || !blocks.contains(base.offset(19, 6, 21)))
                    throw new AssertionError("Display membership: player=" + p.position() + " observer=" + (owner == null ? "none" : owner.getStringOr("id", "")) + " owner=" + direct.getStringOr("id", "") + " base=" + WorldStore.pos(direct, "base") + " monitorConnected=" + blocks.contains(base.offset(19, 6, 21)));
            });
            context.runOnClient(c ->
            {
                if (MonitorRenderer.preparedCount() == 0)
                    throw new AssertionError("No installed display: " + MonitorRenderer.status());
            });
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().teleportTo(server.overworld(), base.getX() + 18.5, base.getY() + 6, base.getZ() + 19.5, java.util.Set.of(), 0, 0, true));
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            context.getInput().lookAt(base.offset(19, 6, 21));
            ClientWaits.rendered(context);
            context.takeScreenshot("nullspace-placed-monitor");
            var rangeWindow = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
            world.getServer().runOnServer(server ->
            {
                // A viewing window through the entrance wall makes the range check visible as well.
                for (var at : BlockPos.betweenClosed(base.offset(16, 6, 9), base.offset(18, 8, 9)))
                {
                    rangeWindow.put(at.immutable(), server.overworld().getBlockState(at));
                    server.overworld().setBlock(at, net.minecraft.world.level.block.Blocks.GLASS.defaultBlockState(), 18);
                }
                var p = world.getConnection().getServerPlayer();
                p.getAbilities().mayfly = true;
                p.getAbilities().flying = true;
                p.onUpdateAbilities();
                p.teleportTo(server.overworld(), base.getX() + 16.5, base.getY() + 6, base.getZ() + 3.5, java.util.Set.of(), 0, 0, true);
            });
            ClientWaits.arrived(context, world);
            // The server checks the displays' range on its scene passes and sends the result in the next scene frame: wait for a frame after the arrival.
            long frames = context.computeOnClient(c -> MonitorRenderer.frames());
            ClientWaits.waitFor(context, c -> MonitorRenderer.frames() > frames);
            world.getServer().runOnServer(server ->
            {
                double distance = world.getConnection().getServerPlayer().position().distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(base.offset(19, 6, 21)));
                if (distance <= 12 || distance > 32)
                    throw new AssertionError("Range check must remain beyond twelve blocks and within thirty-two: " + distance);
            });
            context.runOnClient(c ->
            {
                if (MonitorRenderer.preparedCount() != 2)
                    throw new AssertionError("Mounted displays stay active beyond the old twelve-block radius");
            });
            context.getInput().lookAt(base.offset(19, 6, 21));
            context.takeScreenshot("nullspace-placed-monitor-at-distance");
            world.getServer().runOnServer(server ->
            {
                rangeWindow.forEach((at, state) -> server.overworld().setBlock(at, state, 18));
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(server.overworld(), base.getX() + 18.5, base.getY() + 6, base.getZ() + 19.5, java.util.Set.of(), 0, 0, true);
                p.getAbilities().flying = false;
                p.onUpdateAbilities();
            });
            // After a teleport, wait for the arrival and for the walls, not for ticks: ten ticks were not enough on a busy machine.
            ClientWaits.arrived(context, world);
            ClientWaits.waitFor(context, c -> MonitorRenderer.preparedCount() == 2);
            var monitorFrames = new long[2];
            context.runOnClient(c ->
            {
                if (MonitorRenderer.preparedCount() != 2)
                    throw new AssertionError("Two separate monitor walls must remain installed and prepared");
                for (int slot = 0; slot < 2; slot++)
                    monitorFrames[slot] = MonitorRenderer.capturedFrames(slot);
            });
            ClientWaits.waitFor(context, c -> MonitorRenderer.capturedFrames(0) > monitorFrames[0] && MonitorRenderer.capturedFrames(1) > monitorFrames[1]);
            context.runOnClient(c ->
            {
                for (int slot = 0; slot < 2; slot++)
                    if (MonitorRenderer.capturedFrames(slot) <= monitorFrames[slot])
                        throw new AssertionError("Both staggered monitor captures must advance");
                if (MonitorRenderer.lastCaptureCount() > 1)
                    throw new AssertionError("Steady monitor work must stay at one capture per frame");
            });
            context.runOnClient(c -> c.options.bobView().set(true));
            context.getInput().holdKey(com.mojang.blaze3d.platform.InputConstants.KEY_D);
            try
            {
                ClientWaits.waitFor(context, c -> c.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.entityRenderState.bob > 0);
                context.runOnClient(c ->
                {
                    if (c.gameRenderer.gameRenderState().levelRenderState.cameraRenderState.entityRenderState.bob <= 0 || MonitorRenderer.preparedCount() == 0)
                        throw new AssertionError("Moving monitor check needs native view bobbing and an installed display");
                });
                context.takeScreenshot("nullspace-placed-monitor-moving");
            }
            finally
            {
                context.getInput().releaseKey(com.mojang.blaze3d.platform.InputConstants.KEY_D);
            }
            // Exercise native block interaction and the typed menu packets, not direct service calls.
            int[][] devices = {{12, 6}, {13, 6}, {14, 6}, {15, 6}, {16, 6}, {17, 6}, {16, 7}, {19, 6}};
            String[] modes = {"weapon", "engine", "generator", "battery", "air_supply", "door_control", "camera", "monitor"};
            for (int i = 0; i < devices.length; i++)
            {
                var pos = base.offset(devices[i][0], devices[i][1], 21);
                String mode = modes[i];
                world.getServer().runOnServer(server ->
                {
                    var p = world.getConnection().getServerPlayer();
                    p.teleportTo(server.overworld(), pos.getX() + .5, base.getY() + 6, pos.getZ() - 2, java.util.Set.of(), 0, 0, true);
                });
                ClientWaits.arrived(context, world);
                context.getInput().lookAt(pos);
                try
                {
                    ClientWaits.waitFor(context, c -> c.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(pos));
                }
                catch (AssertionError miss)
                {
                    context.takeScreenshot("equipment-missed-" + mode);
                    context.runOnClient(c ->
                    {
                        throw new AssertionError("Cannot target " + mode + " at " + pos + " player=" + c.player.position() + " hit=" + c.hitResult + " rotation=" + c.player.getYRot() + "," + c.player.getXRot(), miss);
                    });
                    throw miss;
                }
                context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT);
                ClientWaits.waitFor(context, c -> mode.equals("door_control") ? c.gui.screen() instanceof TerminalScreen : c.gui.screen() instanceof MachineScreen screen && screen.getMenu().reading.getStringOr("mode", "").equals(mode));
                if (mode.equals("battery"))
                {
                    MachineTestUi.click(context, 40, 24);
                    ClientWaits.waitFor(context, c -> c.gui.screen() instanceof MachineScreen screen && !screen.getMenu().reading.getBooleanOr("enabled", true));
                    MachineTestUi.click(context, 40, 24);
                    ClientWaits.waitFor(context, c -> c.gui.screen() instanceof MachineScreen screen && screen.getMenu().reading.getBooleanOr("enabled", false));
                }
                if (mode.equals("air_supply"))
                    context.takeScreenshot("nullspace-equipment-air");
                // The monitor, last, stays open for the checks after the loop.
                if (!mode.equals("monitor"))
                {
                    context.runOnClient(c -> c.gui.setScreen(null));
                    ClientWaits.waitFor(context, c -> c.gui.screen() == null);
                }
            }
            context.takeScreenshot("nullspace-equipment-monitor");
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof MachineScreen m && m.previewFrames() > 0);
            // A monitor nobody has set shows the camera nearest it, so which feed Next lands on depends on where it started: the server says which it
            // chose, once it has set the monitor's feed, and the fullscreen view must still show that one after the keepalives.
            var feedMonitor = new BlockPos[1];
            context.runOnClient(c -> feedMonitor[0] = ((MachineScreen) c.gui.screen()).getMenu().at);
            MachineTestUi.clickLabel(context, "Next camera");
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof MachineScreen screen && !screen.getMenu().reading.getStringOr("feed", "").isBlank());
            ClientWaits.rendered(context);
            var chosen = new String[1];
            chosen[0] = world.getServer().computeOnServer(server ->
            {
                var ship = com.nullandkale.nullspace.core.save.WorldStore.get(server).at(server.overworld(), feedMonitor[0]);
                var key = Long.toString(feedMonitor[0].subtract(com.nullandkale.nullspace.core.save.WorldStore.pos(ship, "base")).asLong());
                return "feed " + (ship.getCompoundOrEmpty("monitorChannels").getIntOr(key, 0) + 1);
            });
            context.takeScreenshot("nullspace-monitor-centered-feed");
            MachineTestUi.clickLabel(context, "View fullscreen");
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof ViewportScreen);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof ViewportScreen v && v.status().contains(chosen[0]));
            context.runOnClient(c ->
            {
                if (!((ViewportScreen) c.gui.screen()).status().contains(chosen[0]))
                    throw new AssertionError("Keepalive must preserve the selected monitor channel (" + chosen[0] + "): " + ((ViewportScreen) c.gui.screen()).status());
            });
            var counts = new long[2];
            context.runOnClient(c ->
            {
                var screen = (ViewportScreen) c.gui.screen();
                screen.renderFrame();
                var v = screen.viewport();
                counts[0] = v.renderedFrames();
                counts[1] = v.reusedFrames();
                screen.renderFrame();
                if (v.renderedFrames() != counts[0] || v.reusedFrames() <= counts[1])
                    throw new AssertionError("An unchanged camera frame must reuse its GPU target");
            });
            context.runOnClient(c ->
            {
                var v = ((ViewportScreen) c.gui.screen()).viewport();
                counts[0] = v.renderedFrames();
                ((ViewportScreen) c.gui.screen()).keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RIGHT, 0, 0));
            });
            ClientWaits.waitFor(context, c -> ((ViewportScreen) c.gui.screen()).viewport().renderedFrames() > counts[0]);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(server.overworld(), base.getX() + 17.5, base.getY() + 6, base.getZ() + 18, java.util.Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(context, c -> ((ViewportScreen) c.gui.screen()).viewport().playerCount() > 0);
            context.runOnClient(c ->
            {
                var screen = (ViewportScreen) c.gui.screen();
                var view = screen.viewport();
                long originalTick = c.level.getGameTime();
                try
                {
                    // Hold the packet and client thread fixed. Each new actor
                    // tick must draw once; extra calls in that tick must reuse.
                    screen.renderFrame();
                    for (int tick = 1; tick <= 3; tick++)
                    {
                        long drawn = view.renderedFrames();
                        c.level.setTimeFromServer(originalTick + tick);
                        screen.renderFrame();
                        if (view.renderedFrames() != drawn + 1 || view.playerCount() == 0)
                            throw new AssertionError("A populated camera must redraw its player once on a new client tick");
                        long reused = view.reusedFrames();
                        for (int repeat = 0; repeat < 4; repeat++)
                            screen.renderFrame();
                        if (view.renderedFrames() != drawn + 1 || view.reusedFrames() != reused + 4)
                            throw new AssertionError("Player animation must reuse every extra draw in the same client tick");
                    }
                }
                finally
                {
                    c.level.setTimeFromServer(originalTick);
                }
            });
            long framesWithPlayer = context.computeOnClient(c -> ((ViewportScreen) c.gui.screen()).viewport().renderedFrames());
            ClientWaits.waitFor(context, c -> ((ViewportScreen) c.gui.screen()).viewport().renderedFrames() > framesWithPlayer + 1);
            var withPlayer = cameraPixels(context);
            context.runOnClient(c -> c.player.setInvisible(true));
            ClientWaits.waitFor(context, c -> ((ViewportScreen) c.gui.screen()).viewport().playerCount() == 0);
            var withoutPlayer = cameraPixels(context);
            int playerPixels = 0;
            for (int i = 0; i < withPlayer.length; i++)
                if (withPlayer[i] != withoutPlayer[i])
                    playerPixels++;
            context.runOnClient(c -> c.player.setInvisible(false));
            ClientWaits.waitFor(context, c -> ((ViewportScreen) c.gui.screen()).viewport().playerCount() > 0);
            if (playerPixels < 100)
                throw new AssertionError("Native full-body player must change visible camera pixels, got " + playerPixels);
            var variation = new java.util.concurrent.atomic.AtomicInteger(-1);
            context.runOnClient(c -> net.minecraft.client.Screenshot.takeScreenshot(((ViewportScreen) c.gui.screen()).viewport().target, image ->
            {
                try
                {
                    int first = image.getPixel(0, 0), different = 0;
                    for (int y = 0; y < image.getHeight(); y += 3)
                        for (int x = 0; x < image.getWidth(); x += 3)
                            if (image.getPixel(x, y) != first)
                                different++;
                    variation.set(different);
                }
                finally
                {
                    image.close();
                }
            }));
            ClientWaits.waitFor(context, c -> variation.get() >= 0);
            context.runOnClient(c ->
            {
                if (NullSpaceClient.sceneVolumes().reused() == 0 || NullSpaceClient.sceneVolumes().size() > 64 || ((ViewportScreen) c.gui.screen()).viewport().cachedSubjects() > SceneService.MAX_SUBJECTS)
                    throw new AssertionError("Real frame channels must reuse decoded geometry within bounded caches");
            });
            if (variation.get() < 100)
                throw new AssertionError("Camera must render actual source geometry, not an empty GPU target: " + variation.get());
            context.takeScreenshot("nullspace-camera-feed");
            var exported = new java.nio.file.Path[1];
            var existing = new java.util.HashSet<java.nio.file.Path>();
            context.runOnClient(c ->
            {
                exported[0] = c.gameDirectory.toPath().resolve("screenshots");
                try
                {
                    java.nio.file.Files.createDirectories(exported[0]);
                    try (var files = java.nio.file.Files.list(exported[0]))
                    {
                        files.forEach(existing::add);
                    }
                }
                catch (java.io.IOException error)
                {
                    throw new java.io.UncheckedIOException(error);
                }
                ((ViewportScreen) c.gui.screen()).keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_F2, 0, 0));
            });
            ClientWaits.waitFor(context, c ->
            {
                try (var files = java.nio.file.Files.list(exported[0]))
                {
                    return files.anyMatch(path -> !existing.contains(path) && path.getFileName().toString().startsWith("viewport-") && path.toFile().length() > 0);
                }
                catch (java.io.IOException error)
                {
                    throw new java.io.UncheckedIOException(error);
                }
            });

            context.runOnClient(c ->
            {
                var view = (ViewportScreen) c.gui.screen();
                if (view.viewport() == null || view.viewport().target.getColorTexture() == null || view.viewport().target.getDepthTexture() == null)
                    throw new AssertionError("Viewport must own color and depth targets");
                c.gui.setScreen(null);
            });
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                var ship = ShipTopology.resolve(level, SphereLab.controller(base));
                level.setBlock(base.offset(13, 6, 21), engineBacking, 18);
                ShipService.inspect(level, SphereLab.controller(base));
                if (!ship.getStringOr("id", "").equals(ShipTopology.resolve(level, SphereLab.controller(base)).getStringOr("id", "")))
                    throw new AssertionError("Helm and systems console must share ship identity");
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, base.getX() + 16.5, base.getY() + 16, base.getZ() + 23.5, java.util.Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.waitFor(context, c -> c.player != null && c.player.position().distanceTo(new net.minecraft.world.phys.Vec3(base.getX() + 16.5, base.getY() + 16, base.getZ() + 23.5)) < .25);
            context.getInput().lookAt(SphereLab.controller(base));
            ClientWaits.waitFor(context, c -> c.hitResult instanceof net.minecraft.world.phys.BlockHitResult hit && hit.getBlockPos().equals(SphereLab.controller(base)));
            context.getInput().pressMouse(com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.controller(context);
            ShipControlTestUi.action(context, ShipControl.Action.LAUNCH);
            ClientWaits.waitFor(context, c -> c.level != null && c.level.dimension().equals(TravelService.SPACE) && c.gui.screen() == null);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var space = p.level();
                var own = WorldStore.get(server).at(space, p.blockPosition());
                var origin = WorldStore.pos(own, "base");
                var otherBase = com.nullandkale.nullspace.testing.TestPlaces.space(server, 95);
                SphereLab.buildShip(space, otherBase);
                var other = new net.minecraft.nbt.CompoundTag();
                other.putString("id", java.util.UUID.randomUUID().toString());
                other.putString("dimension", TravelService.SPACE.identifier().toString());
                other.putLong("base", otherBase.above().asLong());
                other.putLong("controller", SphereLab.controller(otherBase).asLong());
                com.nullandkale.nullspace.testing.TestPlaces.sceneXZ(other, 80, 180);
                other.putDouble("simYaw", 30);
                other.put("crew", new net.minecraft.nbt.ListTag());
                com.nullandkale.nullspace.testing.TestVessels.add(server, other);
                p.setGameMode(net.minecraft.world.level.GameType.SPECTATOR);
                p.teleportTo(space, origin.getX() + 16.5, origin.getY() + 18, origin.getZ() + 42.5, java.util.Set.of(), -15, 18, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(context, c -> SpaceSceneRenderer.viewport() != null);
            ClientWaits.settled(context, c -> SpaceSceneRenderer.viewport());
            variation.set(-1);
            context.runOnClient(c -> net.minecraft.client.Screenshot.takeScreenshot(SpaceSceneRenderer.viewport().target, image ->
            {
                try
                {
                    int first = image.getPixel(0, 0), different = 0;
                    for (int y = 0; y < image.getHeight(); y += 3)
                        for (int x = 0; x < image.getWidth(); x += 3)
                            if (image.getPixel(x, y) != first)
                                different++;
                    variation.set(different);
                }
                finally
                {
                    image.close();
                }
            }));
            ClientWaits.waitFor(context, c -> variation.get() >= 0);
            if (variation.get() < 100)
                throw new AssertionError("EVA space scene must contain real remote geometry and celestial bodies");
            context.takeScreenshot("nullspace-space-scene");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                for (int x = -3; x <= 3; x++)
                    for (int y = -2; y <= 3; y++)
                        p.level().setBlock(p.blockPosition().offset(x, y, 6), net.minecraft.world.level.block.Blocks.STAINED_GLASS.cyan().defaultBlockState(), 18);
            });
            ClientWaits.chunksRendered(world.getConnection());
            var originalSize = new int[2];
            context.runOnClient(c ->
            {
                originalSize[0] = c.getWindow().getScreenWidth();
                originalSize[1] = c.getWindow().getScreenHeight();
            });
            try
            {
                for (int[] size : new int[][]{{641, 361}, {713, 413}})
                {
                    var previousWidth = new int[1];
                    context.runOnClient(c ->
                    {
                        previousWidth[0] = c.getWindow().getWidth();
                        c.getWindow().setWindowed(size[0], size[1]);
                    });
                    ClientWaits.waitFor(context, c -> c.gameRenderer.mainRenderTarget().width != previousWidth[0] && SpaceSceneRenderer.computeReady() && SpaceSceneRenderer.viewport().compute().depth().texture().getWidth(0) == c.gameRenderer.mainRenderTarget().width);
                    context.runOnClient(c ->
                    {
                        if (org.lwjgl.opengl.GL43C.glGetError() != org.lwjgl.opengl.GL43C.GL_NO_ERROR)
                            throw new AssertionError("Native world resize left an OpenGL error");
                    });
                }
            }
            finally
            {
                context.runOnClient(c -> c.getWindow().setWindowed(originalSize[0], originalSize[1]));
            }
            ClientWaits.waitFor(context, c -> c.getWindow().getScreenWidth() == originalSize[0] && c.getWindow().getScreenHeight() == originalSize[1] && c.gameRenderer.mainRenderTarget().width == c.getWindow().getWidth());
            var originalTransparency = new boolean[1];
            context.runOnClient(c -> originalTransparency[0] = c.options.improvedTransparency().get());
            try
            {
                for (boolean oit : new boolean[]{false, true})
                {
                    var before = new long[1];
                    context.runOnClient(c ->
                    {
                        before[0] = NativeVolumeUniforms.binds();
                        c.options.improvedTransparency().set(oit);
                    });
                    ClientWaits.chunksRendered(world.getConnection());
                    ClientWaits.waitFor(context, c -> NativeVolumeUniforms.binds() > before[0]);
                    context.runOnClient(c ->
                    {
                        if (NativeVolumeUniforms.binds() <= before[0])
                            throw new AssertionError("Native volume shader was not used for transparency mode " + oit);
                        if (org.lwjgl.opengl.GL43C.glGetError() != org.lwjgl.opengl.GL43C.GL_NO_ERROR)
                            throw new AssertionError("Native transparency left an OpenGL error");
                    });
                    context.takeScreenshot(oit ? "nullspace-space-oit" : "nullspace-space-classic");
                }
            }
            finally
            {
                context.runOnClient(c -> c.options.improvedTransparency().set(originalTransparency[0]));
            }
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var ship = SceneService.observer(p);
                var monitor = ShipTopology.discover(p.level(), ship).stream().filter(pos -> p.level().getBlockState(pos).is(ModBlocks.MONITOR)).findFirst().orElseThrow();
                p.teleportTo(p.level(), monitor.getX() + .5, monitor.getY(), monitor.getZ() - 2, java.util.Set.of(), 0, 0, true);
                SceneService.open(p, monitor);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(context, c -> c.gui.screen() instanceof ViewportScreen view && view.viewport() != null && view.viewport().compute() != null);
            ClientWaits.rendered(context);
            context.takeScreenshot("nullspace-space-camera-compute");
            var spaceExports = new java.util.HashSet<java.nio.file.Path>();
            context.runOnClient(c ->
            {
                try (var files = java.nio.file.Files.list(exported[0]))
                {
                    files.forEach(spaceExports::add);
                }
                catch (java.io.IOException e)
                {
                    throw new java.io.UncheckedIOException(e);
                }
                ((ViewportScreen) c.gui.screen()).keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_F2, 0, 0));
            });
            ClientWaits.waitFor(context, c ->
            {
                try (var files = java.nio.file.Files.list(exported[0]))
                {
                    return files.anyMatch(path -> !spaceExports.contains(path) && path.getFileName().toString().startsWith("viewport-") && path.toFile().length() > 0);
                }
                catch (java.io.IOException e)
                {
                    throw new java.io.UncheckedIOException(e);
                }
            });
            context.runOnClient(c -> c.gui.setScreen(null));
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                var ship = WorldStore.get(server).at(p.level(), WorldStore.pos(SceneService.observer(p), "controller"));
                var roof = WorldStore.pos(ship, "base").offset(16, 31, 16);
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++)
                        p.level().setBlock(roof.offset(dx, 0, dz), net.minecraft.world.level.block.Blocks.QUARTZ_BLOCK.defaultBlockState(), 18);
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new net.minecraft.world.item.ItemStack(ModBlocks.HELMET));
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new net.minecraft.world.item.ItemStack(ModBlocks.CHEST));
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new net.minecraft.world.item.ItemStack(ModBlocks.LEGS));
                p.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new net.minecraft.world.item.ItemStack(ModBlocks.BOOTS));
                p.setGameMode(net.minecraft.world.level.GameType.SURVIVAL);
                p.teleportTo(p.level(), roof.getX() + .5, roof.getY() + 1, roof.getZ() + .5, java.util.Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(context, c -> c.player.onGround() && c.player.getAbilities().mayfly && !c.player.getAbilities().flying);
            var groundY = new double[1];
            context.runOnClient(c -> groundY[0] = c.player.getY());
            // Life support decides suit flight on its passes: across two of them, standing on the vacuum floor must never switch flight on or lift the player.
            long passes = world.getServer().computeOnServer(server -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "life-support"));
            ClientWaits.until(context, () -> world.getServer().computeOnServer(server -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "life-support")) >= passes + 2, "two passes of life support", () -> context.runOnClient(c ->
            {
                if (c.player.getAbilities().flying || Math.abs(c.player.getY() - groundY[0]) > .01)
                    throw new AssertionError("Standing on a vacuum floor must not oscillate flight/height");
            }));
            context.getInput().holdKey(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE);
            try
            {
                ClientWaits.waitFor(context, c -> c.player.getAbilities().flying && c.player.getY() > groundY[0] + .2);
            }
            finally
            {
                context.getInput().releaseKey(com.mojang.blaze3d.platform.InputConstants.KEY_SPACE);
            }
        }
        ClientTestEvidence.passed(getClass());
    }

    private static int[] cameraPixels(ClientGameTestContext context)
    {
        var result = new java.util.concurrent.atomic.AtomicReference<int[]>();
        context.runOnClient(c -> net.minecraft.client.Screenshot.takeScreenshot(((ViewportScreen) c.gui.screen()).viewport().target, image ->
        {
            try
            {
                var pixels = new int[image.getWidth() * image.getHeight()];
                for (int y = 0; y < image.getHeight(); y++)
                    for (int x = 0; x < image.getWidth(); x++)
                        pixels[y * image.getWidth() + x] = image.getPixel(x, y);
                result.set(pixels);
            }
            finally
            {
                image.close();
            }
        }));
        ClientWaits.waitFor(context, c -> result.get() != null);
        return result.get();
    }
}
