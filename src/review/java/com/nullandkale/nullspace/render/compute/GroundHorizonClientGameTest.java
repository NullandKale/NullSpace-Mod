package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.render.scene.SceneViewport;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in review (run with {@code -Dnullspace.review.ground=true}; it does nothing otherwise): photographs the ground past the loaded
 * terrain on a real generated Terra from the ground, 150, 200 and the build limit, looking ahead and 30 degrees down, once at sunset,
 * and Terra seen from space coloured by its own biome map beside two planets drawn from noise alone. The one check: from the build
 * limit, the band below the horizon (where the loaded terrain has run out) is lit ground, not the black it used to be.
 */
public final class GroundHorizonClientGameTest implements FabricClientGameTest
{
    private static final int CHUNKS = 8;

    private static double brightness(BufferedImage image, int y0, int y1)
    {
        double sum = 0;
        int n = 0;
        for (int y = y0; y < y1; y++)
            for (int x = image.getWidth() / 8; x < image.getWidth() * 7 / 8; x += 2)
            {
                int p = image.getRGB(x, y);
                sum += ((p >> 16 & 255) + (p >> 8 & 255) + (p & 255)) / 3.0;
                n++;
            }
        return sum / n;
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        ClientTestEvidence.started(getClass());
        if (System.getProperty("nullspace.local.role") != null || !Boolean.getBoolean("nullspace.review.ground"))
        {
            ClientTestEvidence.passed(getClass());
            return;
        }
        long seed = Long.getLong("nullspace.review.seed", 20261123L);
        try (var world = ClientWaits.generatedWorld(c, Long.toString(seed)))
        {
            ClientWaits.chunksRendered(world.getConnection());
            double[] site = new double[3];
            world.getServer().runOnServer(server ->
            {
                var level = server.overworld();
                // The nearest village stands on land, where the colours past the terrain have something to match.
                var at = level.getRespawnData().pos();
                var village = level.findNearestMapStructure(net.minecraft.tags.StructureTags.VILLAGE, at, 100, false);
                if (village != null)
                    at = village;
                level.getChunk(at.getX() >> 4, at.getZ() >> 4);
                site[0] = at.getX() + .5;
                site[1] = level.getHeight(Heightmap.Types.MOTION_BLOCKING, at.getX(), at.getZ());
                site[2] = at.getZ() + .5;
                for (String command : List.of("time set 6000", "gamerule advance_time false", "weather clear"))
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
                server.getPlayerList().setViewDistance(CHUNKS);
                var player = world.getConnection().getServerPlayer();
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
                player.teleportTo(level, site[0], site[1] + 2, site[2], Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            c.runOnClient(mc ->
            {
                mc.options.renderDistance().set(CHUNKS);
                if (!mc.gui.hud.isHidden())
                    mc.gui.hud.toggle();
            });
            // Wait for the terrain to arrive out to the render edge, so the edge photographed is the real one.
            ClientWaits.waitFor(c, mc ->
            {
                int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
                for (int i = 0; i < 16; i++)
                {
                    double angle = i * Math.PI / 8;
                    if (!mc.level.hasChunk(cx + (int) Math.round(Math.cos(angle) * (CHUNKS - 1)), cz + (int) Math.round(Math.sin(angle) * (CHUNKS - 1))))
                        return false;
                }
                return true;
            });
            ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.planetSkyReady() && SpaceSceneRenderer.viewport().compute().atmosphereReady() && GroundTextures.ready(mc.level.dimension().identifier().toString()));
            // The colours past the edge are learned from the terrain the client has: wait until the edge heights are known and the ground is drawn with the
            // newest learned colours.
            ClientWaits.waitFor(c, mc -> com.nullandkale.nullspace.render.compute.GroundPalette.heightsKnown() && GroundTextures.learnedColoursDrawn());
            double band = 0;
            for (double height : new double[]{site[1] + 2, 150, 200, 320})
                for (float pitch : new float[]{0, 30})
                {
                    double y = Math.max(height, site[1] + 2);
                    world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().teleportTo(server.overworld(), site[0], y, site[2], Set.of(), 0, pitch, true));
                    ClientWaits.arrived(c, world);
                    // Higher views need more levels of ground; the server sends them once the player is up there.
                    int levels = com.nullandkale.nullspace.model.space.GroundGrid.levelsNeeded(y - site[1]);
                    ClientWaits.waitFor(c, mc -> GroundTextures.loadedLevels(mc.level.dimension().identifier().toString()) >= levels);
                    ClientWaits.settled(c, mc -> SpaceSceneRenderer.viewport());
                    var path = c.takeScreenshot("nullspace-ground-y" + (int) y + "-pitch" + (int) pitch);
                    if (height == 320 && pitch == 0)
                        try
                        {
                            var image = ImageIO.read(path.toFile());
                            // Looking level from y=320 the loaded terrain stops well below the bottom of the picture's upper part; the
                            // band from 65% to 80% down is ground past it.
                            band = brightness(image, image.getHeight() * 65 / 100, image.getHeight() * 80 / 100);
                        }
                        catch (java.io.IOException failure)
                        {
                            throw new java.io.UncheckedIOException(failure);
                        }
                }
            // The same high views without clouds, to judge the ground itself.
            boolean clouds = c.computeOnClient(mc -> com.nullandkale.nullspace.render.SpaceSettings.get().clouds);
            c.runOnClient(mc -> com.nullandkale.nullspace.render.SpaceSettings.get().clouds = false);
            for (double height : new double[]{200, 320})
                for (float pitch : new float[]{0, 30})
                {
                    world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().teleportTo(server.overworld(), site[0], height, site[2], Set.of(), 0, pitch, true));
                    ClientWaits.arrived(c, world);
                    ClientWaits.settled(c, mc -> SpaceSceneRenderer.viewport());
                    c.takeScreenshot("nullspace-ground-noclouds-y" + (int) height + "-pitch" + (int) pitch);
                }
            c.runOnClient(mc -> com.nullandkale.nullspace.render.SpaceSettings.get().clouds = clouds);
            double setAt = world.getServer().computeOnServer(server ->
            {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set 12600");
                world.getConnection().getServerPlayer().teleportTo(server.overworld(), site[0], 200, site[2], Set.of(), -90, 10, true);
                return server.overworld().getGameTime() / 20.0;
            });
            ClientWaits.arrived(c, world);
            // The sky turns with the scene the server sends: wait for one built after the clock was set, then for the frame history on it.
            ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.sceneTime() > setAt);
            ClientWaits.settled(c, mc -> SpaceSceneRenderer.viewport());
            c.takeScreenshot("nullspace-ground-sunset-y200");
            c.runOnClient(mc -> GroundTextures.request(mc.level.dimension().identifier().toString()));
            ClientWaits.waitFor(c, mc -> GroundTextures.planetColours(mc.level.dimension().identifier().toString()) != null);
            orbit(c);
            System.out.println("GROUND band below the horizon from y=320: " + band);
            if (band < 20)
                throw new AssertionError("The ground past the terrain is still black from the build limit (mean " + band + " of 255)");
        }
        ClientTestEvidence.passed(getClass());
    }

    /** Terra coloured by its biome map, a moon and a bare planet from noise alone, seen from space. */
    private static void orbit(ClientGameTestContext c)
    {
        c.runOnClient(mc ->
        {
            String dimension = mc.level.dimension().identifier().toString();
            System.out.println("GROUND land " + GroundTextures.landStats(dimension));
            GroundTextures.bodyMap("review:terra", dimension);
            // The camera looks down -Z at the side of Terra around its map's centre (world 0, 0 lies on the planet's +Z axis).
            var bodies = List.of(new SpaceDefinition.Body("review:sun", 0, new Vec3(12000, 6000, 18000), Vec3.ZERO, 1800, 0xffffd07a, 6, 0, 1, 0), new SpaceDefinition.Body("review:terra", 1, new Vec3(0, -1200, -8200), Vec3.ZERO, 2200, 0xff2161aa, 0, 0, 2, .04), new SpaceDefinition.Body("review:moon", 2, new Vec3(-4300, 900, -6200), Vec3.ZERO, 600, 0xffaaaaad, 0, 0, 3, 0), new SpaceDefinition.Body("review:rock", 1, new Vec3(5200, 1400, -9800), Vec3.ZERO, 1500, 0xffa07850, 0, 0, 4, 0));
            var definition = new SpaceDefinition("review:orbit", 1, 7, 1, 0, bodies, List.of(), List.of());
            var scene = ComputeSceneClientGameTest.frame(definition, new int[32768]);
            scene.putFloat("cameraYaw", 180);
            var colours = GroundTextures.planetColours(dimension);
            if (colours != null)
            {
                int size = com.nullandkale.nullspace.model.space.GroundGrid.PLANET_SIZE;
                var map = new float[size * size * 4];
                // Stored top row first; save() flips rows like a GL readback, so hand it bottom first.
                for (int y = 0; y < size; y++)
                    for (int x = 0; x < size; x++)
                        for (int k = 0; k < 3; k++)
                        {
                            float a = Math.min(.92f, colours[(y * size + x) * 4 + k]);
                            map[((size - 1 - y) * size + x) * 4 + k] = a / (1 - a);
                        }
                save(mc, map, size, size, "nullspace-ground-planet-map.png");
            }
            int w = 960, h = 540;
            try (var view = new SceneViewport(w, h))
            {
                for (int pass = 0; pass < 3; pass++)
                    view.render(scene.copy(), 0, 0, 70);
                save(mc, view.compute().inspectRadiance(), w, h, "nullspace-ground-orbit.png");
                scene.getListOrEmpty("subjects").getCompound(0).orElseThrow().putDouble("z", -3600);
                for (int pass = 0; pass < 3; pass++)
                    view.render(scene.copy(), 0, 0, 70);
                save(mc, view.compute().inspectRadiance(), w, h, "nullspace-ground-orbit-close.png");
                // Without clouds, to see the biome map itself.
                boolean clouds = com.nullandkale.nullspace.render.SpaceSettings.get().clouds;
                com.nullandkale.nullspace.render.SpaceSettings.get().clouds = false;
                for (int pass = 0; pass < 3; pass++)
                    view.render(scene.copy(), 0, 0, 70);
                save(mc, view.compute().inspectRadiance(), w, h, "nullspace-ground-orbit-close-noclouds.png");
                com.nullandkale.nullspace.render.SpaceSettings.get().clouds = clouds;

            }
        });
    }

    static void save(net.minecraft.client.Minecraft mc, float[] radiance, int w, int h, String name)
    {
        var image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
            {
                int p = ((h - 1 - y) * w + x) * 4, rgb = 0;
                for (int k = 0; k < 3; k++)
                {
                    double v = Math.max(0, radiance[p + k]);
                    rgb = rgb << 8 | (int) Math.round(Math.pow(v / (1 + v), 1 / 2.2) * 255);
                }
                image.setRGB(x, y, rgb);
            }
        try
        {
            var dir = mc.gameDirectory.toPath().resolve("screenshots");
            Files.createDirectories(dir);
            ImageIO.write(image, "png", dir.resolve(name).toFile());
        }
        catch (java.io.IOException failure)
        {
            throw new java.io.UncheckedIOException(failure);
        }
    }
}
