package com.nullandkale.nullspace.render.effects;

import com.nullandkale.nullspace.gameplay.rocks.DroneTrips;
import com.nullandkale.nullspace.ui.screen.SceneScreen;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Draws Drone Bay drones from their trips ({@link DroneTrips}): each drone is a small lit body with a glowing point that stays visible far out, leaving
 * through its bay's open side, flying in a straight line to its rock, holding there with a mining beam (a pickup glow for a fetch), and flying home. Its
 * place is worked out each frame from the trip's times and the level's clock, so nothing is sent while it flies.
 */
public final class DroneTripRenderer
{
    private record Bay(String dimension, BlockPos at, Vec3 launch, List<DroneTrips.Flight> flights)
    {}

    private static final Map<BlockPos, Bay> BAYS = new HashMap<>();

    /** The drone's body, its glow, and its beam. */
    static final int BODY = 0xffd8e2ea, GLOW = 0xff8fe8ff, BEAM = 0xc0ffd060, FETCH = 0xc080ffb0;

    public static void initialize()
    {
        ClientPlayNetworking.registerGlobalReceiver(DroneTrips.Update.TYPE, (packet, context) -> context.client().execute(() -> accept(packet)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(BAYS::clear));
    }

    static void accept(DroneTrips.Update update)
    {
        var mc = Minecraft.getInstance();
        if (mc.level == null)
            return;
        if (update.flights().isEmpty())
        {
            BAYS.remove(update.bay());
            return;
        }
        var launch = Vec3.atCenterOf(update.bay().relative(update.side()));
        BAYS.put(update.bay(), new Bay(mc.level.dimension().identifier().toString(), update.bay(), launch, update.flights()));
    }

    /** How far off the rock's surface a drone holds while it mines, its beam spanning the gap. */
    static final double STANDOFF = 2;

    /** Where a drone holds at its rock: just off the surface point, on the side it came from. */
    static Vec3 station(Vec3 launch, DroneTrips.Flight f)
    {
        var surface = new Vec3(f.x(), f.y(), f.z());
        var back = launch.subtract(surface);
        return back.lengthSqr() < STANDOFF * STANDOFF ? surface : surface.add(back.normalize().scale(STANDOFF));
    }

    /** Where a drone is at {@code time} (game ticks with the frame's fraction), or null once it is home. */
    static Vec3 at(Vec3 launch, DroneTrips.Flight f, double time)
    {
        var rock = station(launch, f);
        double t = time - f.start();
        if (t < 0)
            return launch;
        if (t < f.out())
            return launch.lerp(rock, smooth(t / f.out()));
        if (t < f.out() + f.work())
            return rock;
        if (t < 2.0 * f.out() + f.work())
            return rock.lerp(launch, smooth((t - f.out() - f.work()) / f.out()));
        return null;
    }

    /** Eases the start and end of a flight, so a drone speeds up out of the bay and slows into it. */
    private static double smooth(double x)
    {
        return x * x * (3 - 2 * x);
    }

    /** Drones at their rocks now, as this client draws them (the client tests wait for one before a screenshot). */
    public static int mining()
    {
        var mc = Minecraft.getInstance();
        if (mc.level == null)
            return 0;
        double time = mc.level.getGameTime();
        int count = 0;
        for (var bay : BAYS.values())
            for (var f : bay.flights())
                if (time - f.start() >= f.out() && time - f.start() < f.out() + f.work())
                    count++;
        return count;
    }

    /** Draws every drone out now; called once a frame with the other world gizmos. */
    public static void draw(LevelRenderer renderer)
    {
        var mc = Minecraft.getInstance();
        if (BAYS.isEmpty() || mc.level == null || mc.gui.screen() instanceof SceneScreen)
            return;
        String dimension = mc.level.dimension().identifier().toString();
        double time = mc.level.getGameTime() + mc.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        try (var ignored = renderer.collectPerFrameRenderThreadGizmos())
        {
            for (var bay : BAYS.values())
            {
                if (!bay.dimension().equals(dimension))
                    continue;
                for (var f : bay.flights())
                {
                    var p = at(bay.launch(), f, time);
                    if (p == null)
                        continue;
                    Gizmos.cuboid(new AABB(p.subtract(.25, .15, .25), p.add(.25, .15, .25)), GizmoStyle.strokeAndFill(GLOW, 1.5f, BODY));
                    Gizmos.point(p, GLOW, 6);
                    double t = time - f.start();
                    if (t >= f.out() && t < f.out() + f.work())
                    {
                        // The beam to the rock's surface pulses and wanders a little while it cuts; a fetch is a short green pickup glow instead.
                        int colour = f.fetch() ? FETCH : BEAM;
                        var surface = new Vec3(f.x(), f.y(), f.z()).add(Math.sin(time * .7) * .4, Math.cos(time * .9) * .4, Math.sin(time * .5) * .4);
                        Gizmos.line(p, surface, colour, 3 + (float) Math.abs(Math.sin(time * .4)) * 2);
                        Gizmos.point(surface, colour, 5);
                    }
                }
            }
        }
    }

    private DroneTripRenderer()
    {
    }
}
