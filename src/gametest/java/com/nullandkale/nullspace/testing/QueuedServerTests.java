package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.testing.mixin.GameTestHelperAccessor;

import java.lang.reflect.Method;
import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.storage.LevelData;

/**
 * Runs the server GameTests as one long-lived grab bag instead of vanilla's fixed batches. Vanilla groups the tests by environment and runs the
 * groups one after another; here every test shares the one world, and the worker pulls whole classes from the {@link TestQueue} whenever fewer than
 * {@code nullspace.test.inFlight} of its tests are running, so the tests of many classes start and end at different times beside each other. A test
 * that only passes alone, or that leaves the world unfit for the next one, fails here: that is a game bug to fix, not a test to isolate.
 * <p>
 * Installed by {@link com.nullandkale.nullspace.testing.mixin.GameTestServerQueueMixin} in place of {@code GameTestServer.startTests}; the server
 * stops, writes its report and exits as vanilla does, once the queue is empty and every test it started is done.
 */
public final class QueuedServerTests
{
    private static final String ENTRYPOINT = "fabric-gametest";
    /** Tests running at once in one worker. 24, and then 16, ran a 4 GB worker out of memory beside the large hab gallery. */
    private static final int IN_FLIGHT = Integer.getInteger("nullspace.test.inFlight", 12);
    private static QueuedServerTests active;

    /** Where the test plots of this server start, for the ground the tests are given beside them (TestPlaces); null outside a queued run. */
    public static BlockPos plotOrigin()
    {
        var queue = active;
        return queue == null ? null : ((SpacedSpawner) queue.spawner).start;
    }

    private boolean finished;

    private final ServerLevel level;
    private final GameTestRunner.StructureSpawner spawner;
    private final MultipleTestTracker tracker = new MultipleTestTracker();
    private final TestQueue queue;
    private final Map<String, List<Holder.Reference<GameTestInstance>>> byClass = new LinkedHashMap<>();
    private final Map<String, List<GameTestInfo>> running = new LinkedHashMap<>();
    private final Set<String> failedToStart = new HashSet<>();
    /** The finished tests whose structure chunks were let go (TestWaits.releaseStructure). */
    private final Set<GameTestInfo> released = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean drained;

    private QueuedServerTests(MinecraftServer server, ServerLevel level)
    {
        this.level = level;
        // The same corner as vanilla's GameTestServer.startTests.
        RandomSource random = level.getRandom();
        BlockPos start = new BlockPos(random.nextIntBetweenInclusive(-14999992, 14999992), 4, random.nextIntBetweenInclusive(-14999992, 14999992));
        level.setRespawnData(LevelData.RespawnData.of(level.dimension(), start, 0.0F, 0.0F));
        this.spawner = new SpacedSpawner(start);
        // Built with no batches: building it makes it the runner the tests tick against (GameTestTicker.setRunner) and the place a retried test is
        // spawned again.
        GameTestRunner.Builder.fromBatches(List.of(), server).newStructureSpawner(spawner).build();
        var classOf = testClasses();
        // A run that names its tests (the restart scripts pass -Dfabric-api.gametest.filter, as vanilla's own runner reads it) runs only those.
        String selection = System.getProperty("fabric-api.gametest.filter");
        Set<Identifier> selected = selection == null || selection.isBlank() ? null : new HashSet<>(GameTestServer.getTestsForSelection(server.registryAccess(), selection).map(test -> test.key().identifier()).toList());
        var loose = new ArrayList<Holder.Reference<GameTestInstance>>();
        server.registryAccess().lookupOrThrow(Registries.TEST_INSTANCE).listElements().filter(test -> explicitlySelected() || !test.value().manualOnly()).filter(test -> selected == null || selected.contains(test.key().identifier())).forEach(test ->
        {
            String owner = classOf.get(test.key().identifier());
            if (owner == null)
                loose.add(test);
            else
                byClass.computeIfAbsent(owner, key -> new ArrayList<>()).add(test);
        });
        if (selected != null && byClass.isEmpty() && loose.isEmpty())
            throw new IllegalStateException("The test selection " + selection + " matches no test");
        this.queue = TestQueue.open("server", List.copyOf(selected == null ? classOf.values().stream().distinct().toList() : List.copyOf(byClass.keySet())));
        // Tests that belong to no class here (vanilla's always_pass) run in every worker, outside the queue.
        if (!loose.isEmpty())
            launch(null, loose);
        NullSpace.LOGGER.info("Queued game tests: {} classes registered, up to {} tests at once, start at {}", byClass.size(), IN_FLIGHT, start.toShortString());
    }

    /** Starts the queue; returns the tracker the server reports from. */
    public static MultipleTestTracker start(MinecraftServer server, ServerLevel level)
    {
        active = new QueuedServerTests(server, level);
        active.refill();
        return active.tracker;
    }

    /** Called where vanilla asks whether all tests are done: finishes classes, pulls more, and answers. */
    public static boolean done(MultipleTestTracker tracker)
    {
        if (active == null || active.tracker != tracker)
            return tracker.isDone();
        return active.tick();
    }

    private boolean tick()
    {
        // Clean before reporting a class or reusing its lane. Cleanup failures fail
        // that class's queue receipt while the remaining selected checks still run.
        TestWaits.releaseFinished();
        var all = running.values().stream().flatMap(List::stream).toList();
        for (var info : all)
            if (info.isDone() && released.add(info))
                TestWaits.releaseStructure(info, all);
        for (var iterator = running.entrySet().iterator(); iterator.hasNext();)
        {
            var entry = iterator.next();
            if (!entry.getValue().stream().allMatch(GameTestInfo::isDone))
                continue;
            iterator.remove();
            entry.getValue().forEach(released::remove);
            if (entry.getKey() != null)
            {
                queue.finish(entry.getKey(), !failedToStart.contains(entry.getKey()) && entry.getValue().stream().noneMatch(info -> info.hasFailed() || TestWaits.cleanupFailed(info)));
                ChunkCensus.log(level.getServer(), entry.getKey());
            }
        }
        freeLanes();
        refill();
        finished = drained && running.isEmpty() && tracker.isDone();
        return finished;
    }

    /** True when this server's tests are all done and its world is to be thrown away (nullspace.test.discardWorld), so it need not save on stopping. */
    public static boolean discardWorldOnStop(MinecraftServer server)
    {
        if (!(server instanceof GameTestServer) || active == null || !active.finished || !Boolean.getBoolean("nullspace.test.discardWorld"))
            return false;
        NullSpace.LOGGER.info("The tests are done and their world is discarded: stopping without saving it");
        return true;
    }

    private void refill()
    {
        while (!drained && inFlight() < IN_FLIGHT)
        {
            String name = queue.claim();
            if (name == null)
            {
                drained = true;
                break;
            }
            var tests = byClass.get(name);
            if (tests == null || tests.isEmpty())
            {
                NullSpace.LOGGER.error("Test class {} was claimed but has no tests registered in this worker", name);
                queue.finish(name, false);
                continue;
            }
            launch(name, tests);
        }
    }

    private int inFlight()
    {
        int count = 0;
        for (var infos : running.values())
            for (var info : infos)
                if (!info.isDone())
                    count++;
        return count;
    }

    private void launch(String owner, List<Holder.Reference<GameTestInstance>> tests)
    {
        var infos = new ArrayList<GameTestInfo>();
        running.put(owner, infos);
        for (var test : tests)
        {
            var info = new GameTestInfo(test, Rotation.NONE, level, RetryOptions.noRetries());
            info.addListener(new ReportGameListener());
            info.addListener(new FollowRetries(infos));
            var spawned = spawner.spawnStructure(info);
            if (spawned.isEmpty())
            {
                // Its class fails; the test never ran, so it is in no report, and the runner's inventory check names it as missing.
                NullSpace.LOGGER.error("Game test {} could not place its structure", test.key().identifier());
                failedToStart.add(owner);
                continue;
            }
            tracker.addTestToTrack(info);
            infos.add(info);
            takeLane(info);
            GameTestTicker.SINGLETON.add(spawned.get());
        }
    }

    /**
     * Gives every test a plot of its own, {@link #SPACING} blocks from the next. Vanilla's grid packs plots five blocks apart and clears each new plot as it
     * places it, which was harmless when a batch's plots were all placed before any of its tests ran; here plots are placed while other tests run, and a
     * test whose fixture reaches past its own plot (most do: ships, pads, rows of mobs) had it wiped by a neighbour's new plot.
     */
    /** Lanes of height in Terra's space, one per running test: more than a worker runs at once, with a whole class started together. */
    private static final int LANES = 38;
    private final BitSet lanesInUse = new BitSet();
    private final Map<GameTestInfo, Integer> lanes = new IdentityHashMap<>();

    /**
     * The height of this test's lane in the shared space, 0 for a test outside the queue. Lanes keep a test's ships and stations apart from every other
     * test's while staying inside the local space's 8192-block reach (FlightDynamics.LOCAL_RADIUS), which docking routes may not leave, and clear of height 0,
     * where tests without a lane fly: 1200 blocks up or down, then 250 more for each further lane, to 5700.
     */
    public static double laneHeight(GameTestHelper ctx)
    {
        var info = ((GameTestHelperAccessor) ctx).nullspace$testInfo();
        if (active == null || info == null)
            return 0;
        Integer lane = active.lanes.get(info);
        if (lane == null)
            return 0;
        return (lane % 2 == 0 ? 1 : -1) * (1200 + 250 * (lane / 2));
    }

    private void takeLane(GameTestInfo info)
    {
        int lane = lanesInUse.nextClearBit(0);
        if (lane >= LANES)
            return;
        lanesInUse.set(lane);
        lanes.put(info, lane);
    }

    private void freeLanes()
    {
        for (var iterator = lanes.entrySet().iterator(); iterator.hasNext();)
        {
            var entry = iterator.next();
            if (entry.getKey().isDone())
            {
                lanesInUse.clear(entry.getValue());
                iterator.remove();
            }
        }
    }

    private static final class SpacedSpawner implements GameTestRunner.StructureSpawner
    {
        static final int SPACING = 512, ROW = 16;
        private final BlockPos start;
        private int next;

        SpacedSpawner(BlockPos start)
        {
            this.start = start;
        }

        @Override
        public Optional<GameTestInfo> spawnStructure(GameTestInfo info)
        {
            int index = next++;
            var corner = start.offset(index % ROW * SPACING, 0, index / ROW * SPACING);
            info.setTestBlockPos(corner);
            var prepared = info.prepareTestStructure();
            if (prepared == null)
                return Optional.empty();
            prepared.startExecution(1);
            return Optional.of(info);
        }
    }

    /** A retried test is a fresh copy: its class is only done when the copy is. */
    private record FollowRetries(List<GameTestInfo> infos) implements GameTestListener
    {
        @Override
        public void testStructureLoaded(GameTestInfo info)
        {
        }

        @Override
        public void testPassed(GameTestInfo info, GameTestRunner runner)
        {
        }

        @Override
        public void testFailed(GameTestInfo info, GameTestRunner runner)
        {
            // Said at once, not only in the report written at the end: a worker that never reaches the end (out of time, out of memory) still names them.
            var error = info.getError();
            String message = error == null ? "unknown" : String.valueOf(error.getMessage()).replace('\n', ' ');
            // A test that ran out of ticks waiting for an operation says which one and what that operation was waiting for in turn.
            String awaited = TestWaits.awaited(info);
            if (awaited != null)
                message += "; it was waiting for " + awaited;
            NullSpace.LOGGER.error("NULLSPACE_TEST_FAILED {}: {}", info.id(), message);
        }

        @Override
        public void testAddedForRerun(GameTestInfo original, GameTestInfo copy, GameTestRunner runner)
        {
            infos.add(copy);
            copy.addListener(this);
            if (active != null)
                active.tracker.addTestToTrack(copy);
        }
    }

    /** Test id to class name, named as Fabric names them (TestAnnotationLocator: mod id, then the snake case of "Class_method"). */
    private static Map<Identifier, String> testClasses()
    {
        var classes = new LinkedHashMap<Identifier, String>();
        for (var entrypoint : FabricLoader.getInstance().getEntrypointContainers(ENTRYPOINT, Object.class))
        {
            Class<?> type = entrypoint.getEntrypoint().getClass();
            String mod = entrypoint.getProvider().getMetadata().getId();
            for (Class<?> level = type; level != null; level = level.getSuperclass())
                for (Method method : level.getDeclaredMethods())
                    if (method.isAnnotationPresent(GameTest.class) && (!method.getAnnotation(GameTest.class).manualOnly() || explicitlySelected()))
                        classes.put(Identifier.fromNamespaceAndPath(mod, snake(type.getSimpleName() + "_" + method.getName())), type.getName());
        }
        return classes;
    }

    private static String snake(String name)
    {
        return name.replaceAll("([a-z])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    private static boolean explicitlySelected()
    {
        return Boolean.getBoolean("nullspace.test.explicitSelection") || !System.getProperty("fabric-api.gametest.filter", "").isBlank();
    }
}
