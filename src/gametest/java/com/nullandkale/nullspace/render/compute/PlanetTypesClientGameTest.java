package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.start.StartPlanets;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.optics.AtmosphereProfile;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.render.scene.SceneViewport;
import com.nullandkale.nullspace.render.scene.SpaceSceneRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * Opt-in review (run with {@code -Dnullspace.review.planets=true}; it does nothing otherwise) of every planet type after the planet resources work
 * (docs/design/planet-resources.md): for each type, on a world whose chart has all seven, it photographs the ground on foot and from high up, and
 * renders the planet from space coloured by its own biome map, with Toxic's yellow-green air. Screenshots are named
 * {@code nullspace-planet-<type>-ground}, {@code -high} and {@code -orbit}.
 */
public final class PlanetTypesClientGameTest implements FabricClientGameTest
{
    private static final List<String> TYPES = List.of("desert", "ice", "lava", "ocean", "jungle", "barren", "toxic");

    private static final int CHUNKS = 4;

    /** The first seed whose chart has a landable planet of every type. */
    private static long seedWithEveryType()
    {
        for (long seed = 1; seed < 20000; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            if (TYPES.stream().allMatch(type -> StartPlanets.find(galaxy, type).isPresent()))
                return seed;
        }
        throw new AssertionError("No seed below 20000 has every planet type");
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        ClientTestEvidence.started(getClass());
        if (System.getProperty("nullspace.local.role") != null || !Boolean.getBoolean("nullspace.review.planets"))
        {
            ClientTestEvidence.passed(getClass());
            return;
        }
        long seed = seedWithEveryType();
        var galaxy = GalaxyPlan.generate(seed);
        try (var world = ClientWaits.generatedWorld(c, Long.toString(seed)))
        {
            world.getServer().runOnServer(server ->
            {
                for (String command : List.of("time set 6000", "gamerule advance_time false", "weather clear"))
                    server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), command);
                server.getPlayerList().setViewDistance(CHUNKS);
                var player = world.getConnection().getServerPlayer();
                player.setGameMode(GameType.CREATIVE);
                player.getAbilities().flying = true;
                player.onUpdateAbilities();
            });
            c.runOnClient(mc ->
            {
                mc.options.renderDistance().set(CHUNKS);
                if (!mc.gui.hud.isHidden())
                    mc.gui.hud.toggle();
            });
            var report = new ArrayList<String>();
            for (var type : TYPES)
            {
                var body = StartPlanets.find(galaxy, type).orElseThrow();
                double[] site = new double[3];
                String[] dimension = new String[1];
                world.getServer().runOnServer(server ->
                {
                    var level = server.getLevel(PlanetSurfaces.dimension(server, body.id()));
                    dimension[0] = level.dimension().identifier().toString();
                    level.getChunk(0, 0);
                    site[0] = .5;
                    site[1] = level.getHeight(Heightmap.Types.MOTION_BLOCKING, 0, 0);
                    site[2] = .5;
                    world.getConnection().getServerPlayer().teleportTo(level, site[0], site[1] + 2, site[2], Set.of(), 0, 0, true);
                });
                ClientWaits.waitFor(c, mc -> mc.level != null && mc.level.dimension().identifier().toString().equals(dimension[0]), 1200);
                // A new planet's terrain and ground maps take longer than Fabric's render wait allows: wait for the terrain at the render edge.
                ClientWaits.waitFor(c, mc ->
                {
                    int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
                    for (int i = 0; i < 8; i++)
                    {
                        double angle = i * Math.PI / 4;
                        if (!mc.level.hasChunk(cx + (int) Math.round(Math.cos(angle) * (CHUNKS - 1)), cz + (int) Math.round(Math.sin(angle) * (CHUNKS - 1))))
                            return false;
                    }
                    return true;
                }, 2400);
                ClientWaits.waitFor(c, mc -> SpaceSceneRenderer.planetSkyReady() && GroundTextures.ready(dimension[0]), 2400);
                ClientWaits.forTime(c, 40, "the planet render's frame history settling");
                c.takeScreenshot("nullspace-planet-" + type + "-ground");
                world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().teleportTo(server.getLevel(PlanetSurfaces.dimension(server, body.id())), site[0], 300, site[2], Set.of(), 0, 30, true));
                ClientWaits.forTime(c, 40, "the planet render's frame history settling after the climb");
                c.takeScreenshot("nullspace-planet-" + type + "-high");
                c.runOnClient(mc -> GroundTextures.request(dimension[0]));
                ClientWaits.waitFor(c, mc -> GroundTextures.planetColours(dimension[0]) != null, 2400);
                c.runOnClient(mc -> orbit(mc, type, body, dimension[0]));
                report.add(type + " " + body.id() + " score " + GalaxyPlan.score(galaxy, body.id()));
            }
            System.out.println("PLANET TYPES seed " + seed + ": " + report);
        }
        ClientTestEvidence.passed(getClass());
    }

    /** The planet seen from space, coloured by its biome map, with the atmosphere the chart gives its type. */
    private static void orbit(net.minecraft.client.Minecraft mc, String type, GalaxyPlan.Body body, String dimension)
    {
        String id = "review:" + type;
        GroundTextures.bodyMap(id, dimension);
        boolean toxic = type.equals("toxic"), air = toxic || type.equals("ocean") || type.equals("jungle");
        double radius = 2200;
        var planet = new SpaceDefinition.Body(id, 1, new Vec3(0, -1200, -8200), Vec3.ZERO, radius, body.color(), 0, 0, 2, air ? .04 : 0, new Vec3(0, 1, 0), .0005, toxic ? AtmosphereProfile.toxic(radius, .04) : null);
        var bodies = List.of(new SpaceDefinition.Body("review:sun", 0, new Vec3(12000, 6000, 18000), Vec3.ZERO, 1800, 0xffffd07a, 6, 0, 1, 0), planet);
        var scene = ComputeSceneClientGameTest.frame(new SpaceDefinition("review:planet-" + type, 1, 7, 1, 0, bodies, List.of(), List.of()), new int[32768]);
        scene.putFloat("cameraYaw", 180);
        int w = 960, h = 540;
        try (var view = new SceneViewport(w, h))
        {
            for (int pass = 0; pass < 3; pass++)
                view.render(scene.copy(), 0, 0, 70);
            GroundHorizonClientGameTest.save(mc, view.compute().inspectRadiance(), w, h, "nullspace-planet-" + type + "-orbit.png");
        }
    }
}
