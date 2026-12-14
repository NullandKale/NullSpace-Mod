package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.ShipLab;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.flight.ShipHeading;
import com.nullandkale.nullspace.model.space.ScenePose;
import com.nullandkale.nullspace.render.SpaceSettings;
import com.nullandkale.nullspace.render.scene.SceneViewport;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.ShipPilotScreen;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * Opt-in review (run with {@code -Dnullspace.review.approach=true}; it does nothing otherwise) of a planet with air seen on the way in to land, through
 * the game's own rendering (the live session of November 27: strips of lit and unlit cloud that flickered with the camera still, and the planet going all
 * shadow close up). A ship launched into Terra's space is placed, bow to the planet as an approach leaves it, at heights from far out down to the approach's
 * stand-off, and the pilot's ship camera is photographed twice at each, a few ticks apart, so flicker shows as a difference between the two. Screenshots
 * are named {@code nullspace-approach-<height>-a} and {@code -b}.
 */
public final class PlanetApproachReviewClientGameTest implements FabricClientGameTest
{
    /** Heights above Terra's surface, in blocks, from far out to the stand-off where an approach stops. */
    private static final int[] HEIGHTS = {4000, 500, 176};

    @Override
    public void runTest(ClientGameTestContext c)
    {
        ClientTestEvidence.started(getClass());
        if (System.getProperty("nullspace.local.role") != null || !Boolean.getBoolean("nullspace.review.approach"))
        {
            ClientTestEvidence.passed(getClass());
            return;
        }
        try (var world = ClientWaits.world(c))
        {
            final BlockPos[] helm = new BlockPos[1];
            ClientWaits.chunksRendered(world.getConnection());
            world.getServer().runOnServer(server ->
            {
                try
                {
                    var base = ShipLab.ensure(server);
                    helm[0] = base.offset(6, 3, 3);
                    var p = world.getConnection().getServerPlayer();
                    p.teleportTo(server.overworld(), base.getX() + 4.5, base.getY() + 3, base.getZ() + 3.5, Set.of(), 0, 0, true);
                    ShipService.open(p, helm[0], "Approach review");
                }
                catch (IOException e)
                {
                    throw new UncheckedIOException(e);
                }
            });
            ClientWaits.teleported(world);
            ClientWaits.terminal(c);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.waitFor(world.getServer(), server ->
            {
                try
                {
                    ShipService.preflight(world.getConnection().getServerPlayer().level(), helm[0]);
                    return true;
                }
                catch (NotReady loading)
                {
                    return false;
                }
            });
            ShipControlTestUi.action(c, ShipControl.Action.LAUNCH);
            ClientWaits.waitFor(c, mc -> mc.level != null && mc.level.dimension().equals(TravelService.SPACE) && mc.gui.screen() == null);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                ShipService.open(p, WorldStore.pos(SceneService.observer(p), "controller"), "Ready");
            });
            ClientWaits.terminal(c);
            ShipControlTestUi.action(c, ShipControl.Action.PILOT);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ShipPilotScreen s && s.viewport() != null && s.viewport().compute() != null);
            for (int height : HEIGHTS)
            {
                moved(c, world, height);
                c.takeScreenshot("nullspace-approach-" + height + "-a");
                ClientWaits.forTime(c, 3, "a second frame a few frames after the first, to compare");
                c.takeScreenshot("nullspace-approach-" + height + "-b");
            }
            // At one height, each part of the planet's rendering turned off in turn, to see which one draws what (each put back after).
            moved(c, world, 500);
            // What each pixel of one column hit and how bright it came out, for finding what differs on the lines.
            c.runOnClient(mc ->
            {
                var compute = ((ShipPilotScreen) mc.gui.screen()).viewport().compute();
                float[] hits = compute.inspectHits(), radiance = compute.inspectRadiance();
                int w = compute.width(), h = compute.height(), x = w / 3;
                var out = new StringBuilder("row hitDistance hitId r g b\n");
                for (int y = 0; y < h; y++)
                {
                    int p = (y * w + x) * 4;
                    out.append(y).append(' ').append(hits[p]).append(' ').append(hits[p + 1]).append(' ').append(radiance[p]).append(' ').append(radiance[p + 1]).append(' ').append(radiance[p + 2]).append('\n');
                }
                try
                {
                    Files.writeString(Path.of("approach-column.txt"), out.toString());
                }
                catch (IOException e)
                {
                    throw new UncheckedIOException(e);
                }
            });
            String[] parts = {"clouds", "temporal", "samples", "shadows", "bvh"};
            for (String part : parts)
            {
                c.runOnClient(mc -> toggle(part, false));
                ClientWaits.settled(c, PlanetApproachReviewClientGameTest::pilotView);
                c.takeScreenshot("nullspace-approach-500-no-" + part);
                c.runOnClient(mc -> toggle(part, true));
            }
            c.runOnClient(mc -> mc.gui.screen().onClose());
        }
        ClientTestEvidence.passed(getClass());
    }

    /** Turns one part of the space rendering on or off. */
    private static void toggle(String part, boolean on)
    {
        var settings = SpaceSettings.get();
        switch (part)
        {
            case "clouds" -> settings.clouds = on;
            case "temporal" -> settings.temporal = on;
            case "samples" -> settings.surfaceSamples = on ? 4 : 1;
            case "shadows" -> settings.cloudShadows = on;
            // Off: every ray tests every body instead of walking the bounding-box tree.
            case "bvh" -> System.setProperty("nullspace.compute.bruteForce", Boolean.toString(!on));
            default -> throw new IllegalArgumentException(part);
        }
    }

    /** Puts the player's ship {@code height} blocks above Terra's surface on the side it is on, bow to the planet, still. */
    private static SceneViewport pilotView(Minecraft mc)
    {
        return mc.gui.screen() instanceof ShipPilotScreen s ? s.viewport() : null;
    }

    /**
     * Moves the ship to {@code height} above the planet and waits until the pilot's view shows it there: the move reaches the client as a jump of the
     * camera, which starts the view's history over, and the picture then settles on the new place.
     */
    private static void moved(ClientGameTestContext c, TestSingleplayerContext world, int height)
    {
        long cuts = c.computeOnClient(mc -> pilotView(mc).compute().historyResets());
        world.getServer().runOnServer(server -> place(server, world.getConnection().getServerPlayer(), height));
        ClientWaits.waitFor(c, mc -> pilotView(mc) != null && pilotView(mc).compute().historyResets() > cuts);
        ClientWaits.settled(c, PlanetApproachReviewClientGameTest::pilotView);
    }

    private static void place(MinecraftServer server, ServerPlayer player, int height)
    {
        var ship = SceneService.observer(player);
        var level = server.getLevel(TravelService.SPACE);
        var body = PlanetApproach.planet(server, ship);
        if (body == null)
            throw new AssertionError("The launched ship is not in Terra's space");
        var planet = PlanetApproach.at(server, ship, body);
        var away = PlanetApproach.center(ship).subtract(planet).normalize();
        var center = planet.add(away.scale(body.radius() + height));
        var old = SceneService.pose(ship);
        var bow = FlightDynamics.rotate(old.orientation(), DockingMotion.normal(ShipHeading.forward(level, ship)));
        var toPlanet = away.scale(-1);
        var turned = new Quaterniond().rotationTo(new Vector3d(bow.x, bow.y, bow.z), new Vector3d(toPlanet.x, toPlanet.y, toPlanet.z)).mul(old.orientation());
        var half = new Vec3(ship.getIntOr("width", 32) / 2., ship.getIntOr("height", 32) / 2., ship.getIntOr("depth", 32) / 2.);
        Piloting.stop(ship);
        SceneService.setPose(ship, new ScenePose(center.subtract(FlightDynamics.rotate(turned, half)), turned));
        SceneService.refresh(server);
    }
}
