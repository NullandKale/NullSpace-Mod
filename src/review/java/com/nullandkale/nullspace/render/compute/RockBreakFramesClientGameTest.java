package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.NullSpaceClient;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.rocks.Rocks;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.ui.screen.ViewportScreen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

import com.google.gson.*;
import org.lwjgl.opengl.GL11;

/**
 * The client's side of the {@code rocks} measurement (docs/history/0.10.0-build-plan.md#measurements): through a ship's camera in a nebula's rock
 * cluster, frames a second with no rock breaking and then with four rocks breaking a second around the camera, and what each break costs the client: the
 * region's rock list and tree built again for the new revision. Written to rock-break-frames.json in the game directory; opt-in, never pass or fail.
 */
public final class RockBreakFramesClientGameTest implements FabricClientGameTest
{
    private static final List<GalaxyPlan.FeatureType> ROCKY = List.of(GalaxyPlan.FeatureType.NEBULA, GalaxyPlan.FeatureType.ROGUE_PLANET, GalaxyPlan.FeatureType.ASTEROID_FIELD);
    private static final int SECONDS = 15, BREAKS_A_SECOND = 4, REBUILDS = 40;

    /** Frames a second, read once a second for {@link #SECONDS}; while breaking, the server breaks four rocks nearest the camera each second. */
    private static List<Integer> fps(ClientGameTestContext c, Runnable eachSecond)
    {
        var samples = new ArrayList<Integer>();
        for (int second = 0; second < SECONDS; second++)
        {
            eachSecond.run();
            ClientWaits.timeline(c, 20, "one second of frames");
            samples.add(c.computeOnClient(mc -> mc.getFps()));
        }
        return samples;
    }

    private static JsonObject stats(List<? extends Number> values)
    {
        var sorted = values.stream().mapToDouble(Number::doubleValue).sorted().toArray();
        var json = new JsonObject();
        json.addProperty("median", sorted[sorted.length / 2]);
        json.addProperty("min", sorted[0]);
        json.addProperty("max", sorted[sorted.length - 1]);
        return json;
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            String[] zone = {""};
            double[][] camera = {null};
            world.getServer().runOnServer(server ->
            {
                zone[0] = StarSystems.galaxy(server).features().stream().filter(f -> ROCKY.contains(f.type())).min(Comparator.comparingInt(f -> ROCKY.indexOf(f.type()))).orElseThrow().id();
                var rocks = SpaceDefinitionCodec.decode(SceneCatalog.region(server, zone[0])).instances();
                // The camera in the middle of the dense cluster near the arrival point.
                var target = rocks.stream().filter(b -> b.kind() == 3 && b.id().contains(":near:")).findFirst().orElseThrow();
                var level = server.getLevel(TravelService.SPACE);
                var base = new BlockPos(4_300_000, 96, 0);
                var helm = ShipTestFixture.build(level, base);
                var ship = new CompoundTag();
                ship.putString("id", UUID.randomUUID().toString());
                ship.putString("kind", "ship");
                ship.putString("dimension", level.dimension().identifier().toString());
                ship.putString("localSpace", zone[0]);
                ship.putLong("base", base.above().asLong());
                ship.putLong("controller", helm.asLong());
                ship.putInt("width", 8);
                ship.putInt("height", 10);
                ship.putInt("depth", 8);
                var lens = base.offset(6, 4, 3);
                level.setBlock(lens, ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST), 18);
                var at = target.center().subtract(target.radius() + 30, 0, 0);
                camera[0] = new double[]{at.x, at.y, at.z};
                TestPlaces.sceneAt(ship, at.subtract(Vec3.atCenterOf(lens.subtract(base.above()))));
                TestVessels.add(server, ship);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, base.getX() + 5.5, base.getY() + 3, base.getZ() + 3.5, Set.of(), -90, 0, true);
                SceneService.open(p, lens);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && NullSpaceClient.definitions().scene() != null && NullSpaceClient.definitions().scene().id().equals("nullspace:" + zone[0]));
            ClientWaits.rendered(c);
            var still = fps(c, () ->
            {});
            long revision = c.computeOnClient(mc -> NullSpaceClient.definitions().scene().revision());
            var breaking = fps(c, () -> world.getServer().runOnServer(server ->
            {
                var near = new Vec3(camera[0][0], camera[0][1], camera[0][2]);
                for (int i = 0; i < BREAKS_A_SECOND; i++)
                    Rocks.nearest(server, zone[0], near, 400, index -> false).ifPresent(index -> Rocks.breakRock(server, zone[0], index));
            }));
            long revisions = c.computeOnClient(mc -> NullSpaceClient.definitions().scene().revision()) - revision;
            c.runOnClient(mc ->
            {
                // What a revision costs the client: the definition read, the standing rocks listed and their tree built, as the next frame does.
                var encoded = NullSpaceClient.definitions().encoded();
                var rebuilds = new ArrayList<Double>();
                for (int i = 0; i < REBUILDS; i++)
                {
                    var next = encoded.copy();
                    next.putLong("revision", encoded.getLongOr("revision", 0) + 1000 + i);
                    long start = System.nanoTime();
                    PreparedScenes.prepared(next).bvh(i);
                    rebuilds.add((System.nanoTime() - start) / 1e6);
                }
                var report = new JsonObject();
                report.addProperty("zone", zone[0]);
                report.addProperty("seconds", SECONDS);
                report.add("fpsStill", stats(still));
                report.add("fpsBreaking", stats(breaking));
                report.addProperty("breaksAsked", SECONDS * BREAKS_A_SECOND);
                report.addProperty("revisionsReceived", revisions);
                report.addProperty("rocksInDefinition", PreparedScenes.prepared(encoded).bodies.size());
                report.add("rebuildMs", stats(rebuilds.subList(REBUILDS / 4, REBUILDS)));
                report.addProperty("gpu", GL11.glGetString(GL11.GL_RENDERER));
                try
                {
                    Files.writeString(mc.gameDirectory.toPath().resolve("rock-break-frames.json"), new GsonBuilder().setPrettyPrinting().create().toJson(report));
                }
                catch (IOException error)
                {
                    throw new UncheckedIOException(error);
                }
                System.out.println("ROCKFRAMES " + report);
            });
            c.takeScreenshot("nullspace-rock-break-frames");
            c.runOnClient(mc -> mc.gui.setScreen(null));
        }
        ClientTestEvidence.passed(getClass());
    }
}
