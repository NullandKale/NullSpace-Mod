package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.core.mixin.ServerLevelEntitiesAccessor;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.BooleanSupplier;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;

/**
 * Waits in a test for what loads on other threads. Entities and chunks load asynchronously, and a test server never sleeps between ticks, so ten ticks can last
 * a few milliseconds: a test that waits a fixed number of ticks and then launches or lands a ship passes when the machine is idle and fails with "Ship
 * passengers are still loading" when it is busy. In a test that launches, lands or recovers a ship, hold the chunks it needs with {@link #hold} and wait with
 * {@link #afterLoaded}, not with {@code ctx.runAfterDelay} (see {@code GameTestHygieneTest}).
 *
 * <p>Only the chunks this test holds are waited for: many tests force chunks and never release them, and a chunk that an earlier test left forced says nothing
 * about this test's fixture.
 */
public final class TestWaits
{
    private record Held(ServerLevel level, long chunk)
    {}

    private static final Map<GameTestHelper, List<Held>> HELD = new WeakHashMap<>();

    /** Forces a chunk loaded for this test and remembers it, so that {@link #afterLoaded} can wait for its entities. */
    public static void hold(GameTestHelper ctx, ServerLevel level, int chunkX, int chunkZ)
    {
        level.setChunkForced(chunkX, chunkZ, true);
        synchronized (HELD)
        {
            HELD.computeIfAbsent(ctx, ignored -> new ArrayList<>()).add(new Held(level, new ChunkPos(chunkX, chunkZ).pack()));
        }
    }

    /**
     * Lets a chunk this test held go again: the test's waits no longer wait for it, and it is no longer forced once no other test holds it. Tests running side
     * by side hold the same orbit slots; one that let them go while another still waited for them left that wait looking at chunks that would never load.
     */
    public static void release(GameTestHelper ctx, ServerLevel level, int chunkX, int chunkZ)
    {
        var chunk = new Held(level, new ChunkPos(chunkX, chunkZ).pack());
        synchronized (HELD)
        {
            var held = HELD.get(ctx);
            if (held != null)
                held.remove(chunk);
            if (HELD.values().stream().noneMatch(others -> others.contains(chunk)))
                level.setChunkForced(chunkX, chunkZ, false);
        }
    }

    /** Lets go of every chunk held by a test that is done, except those another running test also holds (called by the test queue each tick). */
    public static void releaseFinished()
    {
        synchronized (HELD)
        {
            var done = new ArrayList<Held>();
            for (var iterator = HELD.entrySet().iterator(); iterator.hasNext();)
            {
                var entry = iterator.next();
                var info = ((com.nullandkale.nullspace.testing.mixin.GameTestHelperAccessor) entry.getKey()).nullspace$testInfo();
                if (info != null && info.isDone())
                {
                    done.addAll(entry.getValue());
                    iterator.remove();
                }
            }
            for (var chunk : done)
                if (HELD.values().stream().noneMatch(others -> others.contains(chunk)))
                    chunk.level().setChunkForced(ChunkPos.getX(chunk.chunk()), ChunkPos.getZ(chunk.chunk()), false);
        }
    }

    /**
     * Runs {@code then} once at least {@code minTicks} have passed and every chunk this test holds has its entities. With none held it is a plain delay. The
     * test's own tick limit ends a wait that never finishes.
     */
    public static void afterLoaded(GameTestHelper ctx, int minTicks, Runnable then)
    {
        ctx.runAfterDelay(minTicks, () -> until(ctx, () -> held(ctx), then));
    }

    /**
     * Runs {@code then} once {@code ready} holds, for a wait on something that loads on other threads (mobs entering a level, a ship's passengers): looks every
     * tick and pauses as {@link #afterLoaded} does while it is not ready, so the test's tick limit is a floor of real time. It never gives up and carries on: a
     * test that went ahead without what it waited for would fail later with a message about something else. The test's own tick limit ends a wait that never
     * finishes.
     */
    public static void until(GameTestHelper ctx, BooleanSupplier ready, Runnable then)
    {
        if (ready.getAsBoolean())
        {
            then.run();
            return;
        }
        // Ticks do not pass at the speed of loading: a test server spins through them while the threads that load are starved by a busy machine, and a test's
        // tick limit would run out in a few seconds. Give the loading some real time each tick, once per server tick for every wait together: each wait
        // pausing on its own added up to seconds a tick with two dozen tests waiting side by side, and a server fell 23 minutes behind.
        pauseForLoading(ctx.getLevel().getServer().getTickCount());
        // A new callback each time, never this one again: the framework keeps its scheduled callbacks in a map keyed by the Runnable and removes the entry of
        // the one it has just run, so a callback that schedules itself is dropped and the test waits out its tick limit.
        ctx.runAfterDelay(1, () -> until(ctx, ready, then));
    }

    /**
     * True once an area's creatures and items have loaded, keeping its chunks ticketed meanwhile. They load on other threads and are only taken up between
     * ticks, so wait for this with {@link #until}, never within one tick.
     */
    public static boolean areaLoaded(ServerLevel level, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds area)
    {
        for (int x = area.min().getX() >> 4; x <= area.max().getX() >> 4; x++)
            for (int z = area.min().getZ() >> 4; z <= area.max().getZ() >> 4; z++)
                level.getChunkSource().addTicketWithRadius(net.minecraft.server.level.TicketType.PORTAL, new ChunkPos(x, z), 2);
        return com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.loaded(level, area);
    }

    /** How long a wait for loading gives the loader between looks, in real time. */
    private static final long PAUSE_MILLIS = 100;

    /** A real server tick: a test's per-tick loop never runs faster than this. */
    private static final long TICK_NANOS = 50_000_000L;

    private static long pacedTick = Long.MIN_VALUE, pacedAt, pausedTick = Long.MIN_VALUE;

    private static synchronized void pauseForLoading(long tick)
    {
        if (tick == pausedTick)
            return;
        pausedTick = tick;
        try
        {
            Thread.sleep(PAUSE_MILLIS);
        }
        catch (InterruptedException interrupted)
        {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Runs {@code body} every tick, as {@code ctx.onEachTick} does, but never faster than real time. A server that has fallen behind runs its ticks back to back to
     * catch up, and a per-tick loop that counts its budget in ticks burned it while the work it watched (docking, building, loading) still took real time: a
     * journey test spent its 1,600 ticks in 32 seconds and stopped one phase short. The pause is taken once per server tick, by the first paced loop that runs
     * in it, so tests running side by side do not add up their pauses.
     */
    public static void eachTick(GameTestHelper ctx, Runnable body)
    {
        var server = ctx.getLevel().getServer();
        ctx.onEachTick(() ->
        {
            pace(server.getTickCount());
            body.run();
        });
    }

    private static synchronized void pace(long tick)
    {
        if (tick == pacedTick)
            return;
        long now = System.nanoTime(), wait = TICK_NANOS - (now - pacedAt);
        if (pacedTick != Long.MIN_VALUE && wait > 0)
        {
            try
            {
                Thread.sleep(wait / 1_000_000L, (int) (wait % 1_000_000L));
            }
            catch (InterruptedException interrupted)
            {
                Thread.currentThread().interrupt();
            }
            now = System.nanoTime();
        }
        pacedTick = tick;
        pacedAt = now;
    }

    /**
     * Holds the orbit slot the next launch takes, waits as {@link #afterLoaded} does, and runs {@code launch} with that slot while it is still the first free
     * one. Tests share the server, and another test's launch can take the slot during the wait: then the next free slot is held and waited for instead. Launch
     * inside {@code launch}, in the same tick, so that no other test can launch in between. The held area is a 32-block ship's at the slot, with two blocks
     * around it.
     */
    public static void launchSlot(GameTestHelper ctx, int minTicks, java.util.function.IntConsumer launch)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(com.nullandkale.nullspace.gameplay.travel.TravelService.SPACE);
        int slot = firstFreeSlot(server);
        int x = slot * com.nullandkale.nullspace.gameplay.travel.TravelService.SPACE_SPACING;
        for (int chunkX = (x - 2) >> 4; chunkX <= (x + 33) >> 4; chunkX++)
            for (int chunkZ = -1; chunkZ <= 2; chunkZ++)
                hold(ctx, space, chunkX, chunkZ);
        afterLoaded(ctx, minTicks, () ->
        {
            if (firstFreeSlot(server) == slot)
            {
                launch.accept(slot);
                return;
            }
            for (int chunkX = (x - 2) >> 4; chunkX <= (x + 33) >> 4; chunkX++)
                for (int chunkZ = -1; chunkZ <= 2; chunkZ++)
                    release(ctx, space, chunkX, chunkZ);
            launchSlot(ctx, 1, launch);
        });
    }

    /** The orbit slot the next launch into space takes. */
    public static int firstFreeSlot(net.minecraft.server.MinecraftServer server)
    {
        int slot = 0;
        while (!com.nullandkale.nullspace.gameplay.travel.TransferLocks.spaceSlotFree(server, slot))
            slot++;
        return slot;
    }

    private static final Map<net.minecraft.gametest.framework.GameTestInfo, java.util.function.Supplier<String>> AWAITED = new WeakHashMap<>();

    /**
     * Runs {@code then} in the test once the operation has finished, done or failed (docs/design/operations.md): no number of ticks is guessed and nothing is
     * looked at each tick. {@code then} runs in the test's own next tick, so what it asserts fails the test. A test whose operation never finishes fails at its
     * tick limit, and its failure names the operation's state and note.
     */
    public static void on(GameTestHelper ctx, Operation operation, Runnable then)
    {
        awaiting(ctx, () -> "the end of " + operation);
        Operations.whenFinished(operation, finished -> ctx.runAfterDelay(1, () ->
        {
            awaiting(ctx, null);
            then.run();
        }));
    }

    /** As {@link #on}, and fails the test at once if the operation failed, with its note. */
    public static void onDone(GameTestHelper ctx, Operation operation, Runnable then)
    {
        on(ctx, operation, () ->
        {
            if (operation.state() != Operation.State.DONE)
                throw new IllegalStateException("Operation " + operation + " did not finish");
            then.run();
        });
    }

    /** Runs {@code then} in the test once the operation passes a phase (a dock clamped, a transfer committed). Fails the test if it finished without passing it. */
    public static void onPhase(GameTestHelper ctx, Operation operation, String phase, Runnable then)
    {
        awaiting(ctx, () -> phase + " of " + operation);
        Operations.whenPhase(operation, phase, reached -> ctx.runAfterDelay(1, () ->
        {
            awaiting(ctx, null);
            then.run();
        }));
        Operations.whenFinished(operation, finished ->
        {
            if (!finished.passed(phase))
                ctx.runAfterDelay(1, () ->
                {
                    throw new IllegalStateException("Operation " + finished + " finished without reaching " + phase);
                });
        });
    }

    /** Runs {@code then} once the unfinished operation of a kind on a subject, or at once if there is none (it has finished, or never had work). */
    public static void onCurrent(GameTestHelper ctx, com.nullandkale.nullspace.core.operations.OperationKind<?> kind, String subject, Runnable then)
    {
        var operation = Operations.current(ctx.getLevel().getServer(), kind, subject);
        if (operation.isEmpty())
            then.run();
        else
            on(ctx, operation.get(), then);
    }

    /**
     * Runs {@code then} after each operation in turn has finished: each step is looked up when the one before it is over (a build, then the save that
     * releases it), and a step that names none is skipped. {@code then} runs in a later tick of the test.
     */
    @SafeVarargs
    public static void after(GameTestHelper ctx, Runnable then, java.util.function.Supplier<java.util.Optional<Operation>>... steps)
    {
        after(ctx, then, 0, steps);
    }

    /** As {@link #after(GameTestHelper, Runnable, java.util.function.Supplier[])}, with {@code then} last. */
    @SuppressWarnings("unchecked")
    public static void after(GameTestHelper ctx, java.util.List<java.util.function.Supplier<java.util.Optional<Operation>>> steps, Runnable then)
    {
        after(ctx, then, 0, steps.toArray(java.util.function.Supplier[]::new));
    }

    private static void after(GameTestHelper ctx, Runnable then, int index, java.util.function.Supplier<java.util.Optional<Operation>>[] steps)
    {
        for (int i = index; i < steps.length; i++)
        {
            var operation = steps[i].get();
            if (operation.isPresent())
            {
                int next = i + 1;
                on(ctx, operation.get(), () -> after(ctx, then, next, steps));
                return;
            }
        }
        ctx.runAfterDelay(1, then);
    }

    /** What a test is waiting for, for its failure message: an operation and its state, or nothing. */
    public static String awaited(net.minecraft.gametest.framework.GameTestInfo info)
    {
        synchronized (AWAITED)
        {
            var what = AWAITED.get(info);
            return what == null ? null : what.get();
        }
    }

    private static void awaiting(GameTestHelper ctx, java.util.function.Supplier<String> what)
    {
        var info = ((com.nullandkale.nullspace.testing.mixin.GameTestHelperAccessor) ctx).nullspace$testInfo();
        if (info == null)
            return;
        synchronized (AWAITED)
        {
            if (what == null)
                AWAITED.remove(info);
            else
                AWAITED.put(info, what);
        }
    }

    /**
     * Runs {@code then} after {@code ticks} ticks, for a wait that is about time passing (a protocol timeout expiring, a countdown running out) and not about
     * anything loading. Say so by using this and not {@code ctx.runAfterDelay}; a wait for loading is {@link #afterLoaded}.
     */
    public static void afterTicks(GameTestHelper ctx, int ticks, String why, Runnable then)
    {
        if (why == null || why.isBlank())
            throw new IllegalArgumentException("Say what the time is for");
        ctx.runAfterDelay(ticks, then);
    }

    /**
     * Runs {@code then} once a level's light engine has worked through every light change handed to it: none queued, none scheduled, none in its engines.
     * Light is worked out on its own thread, so a test that reads light after changing blocks waits for this, not for a number of ticks.
     */
    public static void lit(GameTestHelper ctx, ServerLevel level, Runnable then)
    {
        // A block change hands its light update to the light engine's own thread, which queues it there; the level takes it up at the end of its tick. So the
        // engine is looked at from the next tick on, and must be idle on two ticks running, not on the first look.
        java.util.function.BooleanSupplier idle = () ->
        {
            var engine = level.getChunkSource().getLightEngine();
            var queued = (com.nullandkale.nullspace.testing.mixin.ThreadedLightEngineAccessor) engine;
            return queued.nullspace$lightTasks().isEmpty() && !queued.nullspace$scheduled().get() && !engine.hasLightWork();
        };
        ctx.runAfterDelay(1, () -> until(ctx, idle, () -> ctx.runAfterDelay(1, () -> until(ctx, idle, then))));
    }

    /** Runs {@code then} once every chunk this test holds has its entities, with no fixed wait first; with none held, in the test's next tick. */
    public static void loaded(GameTestHelper ctx, Runnable then)
    {
        ctx.runAfterDelay(1, () -> until(ctx, () -> held(ctx), then));
    }

    /** Runs {@code then} once an area's chunks and their creatures and items have loaded (the {@code area-load} operation). */
    public static void loaded(GameTestHelper ctx, ServerLevel level, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds area, Runnable then)
    {
        on(ctx, com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.load(level, area), then);
    }

    private static boolean held(GameTestHelper ctx)
    {
        List<Held> chunks;
        synchronized (HELD)
        {
            chunks = List.copyOf(HELD.getOrDefault(ctx, List.of()));
        }
        for (var chunk : chunks)
            if (!((ServerLevelEntitiesAccessor) chunk.level()).nullspace$entities().areEntitiesLoaded(chunk.chunk()))
                return false;
        return true;
    }

    private TestWaits()
    {
    }
}
