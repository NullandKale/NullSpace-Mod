package com.nullandkale.nullspace.perf;

import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.rocks.Rocks;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.space.BrokenRocks;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.nio.file.*;
import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import com.google.gson.*;

/**
 * The {@code rocks} scenario (docs/development/0.10.0-build-plan.md#measurements): one rock zone, a nebula if the chart has one, with rocks broken at a rate
 * that rises each window from one a minute to four a second, by the calls a cannon shot makes (a trace through the standing rocks, then hits until it breaks),
 * and eight drone scoops working beside them by the calls a scoop makes (the nearest rock in reach, what it holds, the break). Every break raises the region's
 * revision, which rebuilds the server's rock tree and sends the region's definition to each viewer again: the definition's size is recorded, since that is
 * what each viewer is sent per break.
 */
final class PerfRocks
{
    /** Breaks a second in each window: one a minute, one in four seconds, one a second, four a second. */
    private static final double[] RATES = {1 / 60.0, .25, 1, 4};
    private static final int SCOOPS = 8, SCOOP_TICKS = 100;

    private final MinecraftServer server;
    private final Path output;
    private final Runnable after;
    private final String zone;
    private final SplittableRandom random = new SplittableRandom(20261206);
    private final List<Vec3> scoops = new ArrayList<>();
    /** Every instance of the zone, broken or not: their indices do not change. */
    private List<SpaceDefinition.Body> instances;
    private final JsonArray results = new JsonArray();
    private final List<Double> tickMs = new ArrayList<>(), shotMs = new ArrayList<>(), scoopMs = new ArrayList<>();
    private int stepIndex = -1, tick, breaks, scoopBreaks;
    private long tickStart, runStart, stepStart, revisionAtStep;
    private double owed;
    private boolean finished;

    private PerfRocks(MinecraftServer server, Path output, Runnable after)
    {
        this.server = server;
        this.output = output;
        this.after = after;
        var rocky = List.of(GalaxyPlan.FeatureType.NEBULA, GalaxyPlan.FeatureType.ROGUE_PLANET, GalaxyPlan.FeatureType.ASTEROID_FIELD);
        zone = StarSystems.galaxy(server).features().stream().filter(f -> rocky.contains(f.type())).min(Comparator.comparingInt(f -> rocky.indexOf(f.type()))).orElseThrow().id();
    }

    static void run(GameTestHelper ctx, Path output)
    {
        var run = new PerfRocks(ctx.getLevel().getServer(), output, ctx::succeed);
        // Each scoop's ship sits beside a rock of the zone, as a drone barge parked in a field would.
        run.instances = SpaceDefinitionCodec.decode(SceneCatalog.region(run.server, run.zone)).instances();
        var rocks = run.rocks();
        for (int i = 0; i < SCOOPS; i++)
        {
            var rock = rocks.get(run.random.nextInt(rocks.size()));
            run.scoops.add(rock.center().add(rock.radius() + 20, 0, 0));
        }
        run.runStart = System.nanoTime();
        ServerTickEvents.START_SERVER_TICK.register(server -> run.begin());
        ServerTickEvents.END_SERVER_TICK.register(server -> run.end());
    }

    private List<SpaceDefinition.Body> rocks()
    {
        return BrokenRocks.standing(SceneCatalog.region(server, zone), instances).stream().filter(b -> b.kind() == 3).toList();
    }

    private void begin()
    {
        if (finished)
            return;
        tickStart = System.nanoTime();
        tick++;
        if (stepIndex < 0)
            return;
        // The cannon: as many breaks this tick as the window's rate owes.
        owed += RATES[stepIndex] / 20;
        while (owed >= 1)
        {
            owed--;
            shoot();
        }
        // The scoops: each breaks the nearest rock in reach every hundred ticks, spread over the hundred.
        for (int i = 0; i < SCOOPS; i++)
            if ((tick + i * SCOOP_TICKS / SCOOPS) % SCOOP_TICKS == 0)
                scoop(scoops.get(i));
    }

    /** One cannon break: a shot at a standing rock from 20 blocks off, then hits until it breaks; the trace and every hit timed, not the choice of target. */
    private void shoot()
    {
        var scene = SceneCatalog.region(server, zone);
        int index;
        do
            index = random.nextInt(instances.size());
        while (instances.get(index).kind() != 3 || BrokenRocks.isBroken(scene, index));
        var rock = instances.get(index);
        long start = System.nanoTime();
        var hit = Rocks.trace(server, zone, rock.center().subtract(rock.radius() + 20, 0, 0), new Vec3(1, 0, 0), 20 + 2 * rock.radius());
        if (hit.isPresent())
            while (!Rocks.hit(server, zone, hit.get().index()).broken())
            {
            }
        shotMs.add((System.nanoTime() - start) / 1e6);
        if (hit.isPresent())
            breaks++;
    }

    private void scoop(Vec3 middle)
    {
        long start = System.nanoTime();
        var rock = Rocks.nearest(server, zone, middle, Rocks.REACH, index -> false);
        if (rock.isPresent())
        {
            Rocks.held(server, zone, rock.getAsInt());
            Rocks.breakRock(server, zone, rock.getAsInt());
            scoopBreaks++;
        }
        scoopMs.add((System.nanoTime() - start) / 1e6);
    }

    private void end()
    {
        if (finished)
            return;
        double ms = (System.nanoTime() - tickStart) / 1e6;
        long now = System.nanoTime();
        if (stepIndex < 0)
        {
            if (now - runStart >= PerfRun.WARMUP_TICKS * 50_000_000L)
                startStep(now);
            pace(ms);
            return;
        }
        tickMs.add(ms);
        if (now - stepStart >= PerfRun.STEP_TICKS * 50_000_000L)
        {
            record(now);
            if (++stepIndex >= RATES.length)
            {
                finish();
                return;
            }
            startStep(now);
        }
        pace(ms);
    }

    private void startStep(long now)
    {
        if (stepIndex < 0)
            stepIndex = 0;
        stepStart = now;
        tickMs.clear();
        shotMs.clear();
        scoopMs.clear();
        breaks = 0;
        scoopBreaks = 0;
        revisionAtStep = SceneCatalog.region(server, zone).getLongOr("revision", 0);
    }

    private static void pace(double elapsedMs)
    {
        long wait = 50_000_000L - (long) (elapsedMs * 1e6);
        if (wait > 0)
            java.util.concurrent.locks.LockSupport.parkNanos(wait);
    }

    private static JsonObject stats(List<Double> values)
    {
        var json = new JsonObject();
        json.addProperty("count", values.size());
        if (values.isEmpty())
            return json;
        var sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        json.addProperty("median", sorted.get(sorted.size() / 2));
        json.addProperty("p95", sorted.get(Math.min(sorted.size() - 1, (int) (sorted.size() * .95))));
        json.addProperty("max", sorted.getLast());
        return json;
    }

    private void record(long now)
    {
        double seconds = (now - stepStart) / 1e9;
        var scene = SceneCatalog.region(server, zone);
        var json = new JsonObject();
        json.addProperty("scenario", "rocks");
        json.addProperty("zone", zone);
        json.addProperty("step", "window " + (stepIndex + 1));
        json.addProperty("breaksPerSecondAsked", RATES[stepIndex]);
        json.addProperty("seconds", seconds);
        json.add("tickMs", stats(tickMs));
        json.addProperty("ticksOver50ms", tickMs.stream().filter(v -> v > 50).count());
        json.addProperty("cannonBreaks", breaks);
        json.add("shotMs", stats(shotMs));
        json.addProperty("scoopBreaks", scoopBreaks);
        json.add("scoopMs", stats(scoopMs));
        json.addProperty("revisionsPerSecond", (scene.getLongOr("revision", 0) - revisionAtStep) / seconds);
        json.addProperty("rocksStanding", rocks().size());
        json.addProperty("rocksBroken", BrokenRocks.broken(scene).length);
        try
        {
            var bytes = new java.io.ByteArrayOutputStream();
            NbtIo.write(scene, new java.io.DataOutputStream(bytes));
            json.addProperty("definitionBytes", bytes.size());
        }
        catch (java.io.IOException error)
        {
            throw new java.io.UncheckedIOException(error);
        }
        json.addProperty("heapUsedMb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576);
        results.add(json);
        System.getLogger(PerfRocks.class.getName()).log(System.Logger.Level.INFO, "rocks window " + (stepIndex + 1) + ": " + json);
    }

    private void finish()
    {
        finished = true;
        var root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        root.addProperty("scenario", "rocks");
        root.addProperty("accounting", "paced 50 ms ticks; a cannon break is the trace and every hit until it breaks, a scoop break the nearest rock, what it holds and the break; each break raises the region's revision, which sends the definition to every viewer");
        root.addProperty("seconds", (System.nanoTime() - runStart) / 1e9);
        root.add("steps", results);
        root.addProperty("javaVersion", System.getProperty("java.version"));
        root.addProperty("processors", Runtime.getRuntime().availableProcessors());
        try
        {
            Files.createDirectories(output.getParent());
            Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(root));
        }
        catch (java.io.IOException error)
        {
            throw new java.io.UncheckedIOException(error);
        }
        after.run();
    }
}
