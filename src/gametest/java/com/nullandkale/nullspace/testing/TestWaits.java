package com.nullandkale.nullspace.testing;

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
 * {@link #loaded}, not with {@code ctx.runAfterDelay} (see {@code GameTestHygieneTest}).
 *
 * <p>Only the chunks this test holds are waited for: many tests force chunks and never release them, and a chunk that an earlier test left forced says nothing
 * about this test's fixture.
 */
public final class TestWaits
{
    private record Held(ServerLevel level, long chunk)
    {}

    private static final Map<GameTestHelper, List<Held>> HELD = new java.util.IdentityHashMap<>();
    private static final Map<GameTestHelper, List<Runnable>> CLEANUP = new java.util.IdentityHashMap<>();
    private static final java.util.Set<net.minecraft.gametest.framework.GameTestInfo> CLEANUP_FAILURES = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());

    public static boolean cleanupFailed(net.minecraft.gametest.framework.GameTestInfo info)
    {
        return CLEANUP_FAILURES.contains(info);
    }

    /** Releases a test-owned resource after success or failure, before another test takes its lane. Server-thread only. */
    public static void onFinish(GameTestHelper ctx, Runnable cleanup)
    {
        CLEANUP.computeIfAbsent(ctx, ignored -> new ArrayList<>()).add(cleanup);
    }

    /** Called by the test-only helper mixin for every native mock player, including players created by fixture helpers. */
    public static void mockPlayer(GameTestHelper ctx, net.minecraft.server.level.ServerPlayer player)
    {
        onFinish(ctx, () ->
        {
            var server = ctx.getLevel().getServer();
            // A respawn may have replaced this object with another player of the same UUID.
            if (server.getPlayerList().getPlayer(player.getUUID()) == player || player.level().players().contains(player))
                server.getPlayerList().remove(player);
        });
    }

    /** Forces a chunk loaded for this test and remembers it, so that {@link #loaded} can wait for its entities. */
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

    /** Holds a chunk for this test or lets it go, as {@code on} says (see {@link #hold} and {@link #release}). */
    public static void forced(GameTestHelper ctx, ServerLevel level, int chunkX, int chunkZ, boolean on)
    {
        if (on)
            hold(ctx, level, chunkX, chunkZ);
        else
            release(ctx, level, chunkX, chunkZ);
    }

    /** The chunks of each placed test's structure, kept from when it was first asked for: a finished test's block entity may be gone. */
    private static final Map<net.minecraft.gametest.framework.GameTestInfo, long[]> STRUCTURES = new WeakHashMap<>();

    private static long[] structure(net.minecraft.gametest.framework.GameTestInfo info)
    {
        return STRUCTURES.computeIfAbsent(info, test ->
        {
            try
            {
                var entity = test.getTestInstanceBlockEntity();
                return entity == null ? null : entity.getStructureBoundingBox().intersectingChunks().mapToLong(ChunkPos::pack).toArray();
            }
            catch (IllegalStateException unplaced)
            {
                // A test that never got a position has no structure.
                return null;
            }
        });
    }

    /**
     * Lets go of the chunks vanilla forced for a finished test's structure, except those a running test's structure or a test's hold still needs (called
     * by the test queue as each test finishes). Vanilla forces them when it places the structure (TestInstanceBlockEntity) and lets go of every forced
     * chunk only when a batch ends, and the queue runs no batches: every finished test's plot stayed loaded, each with the ring of partly generated
     * chunks round it, about 400 islands and 150,000 chunks by the end of a server's run, most of its heap (December 6).
     */
    public static void releaseStructure(net.minecraft.gametest.framework.GameTestInfo done, java.util.Collection<net.minecraft.gametest.framework.GameTestInfo> running)
    {
        var chunks = structure(done);
        if (chunks == null)
            return;
        var level = done.getLevel();
        var needed = new java.util.HashSet<Long>();
        for (var other : running)
            if (other != done && !other.isDone() && other.getLevel() == level)
            {
                var theirs = structure(other);
                if (theirs != null)
                    for (long chunk : theirs)
                        needed.add(chunk);
            }
        synchronized (HELD)
        {
            for (var held : HELD.values())
                for (var chunk : held)
                    if (chunk.level() == level)
                        needed.add(chunk.chunk());
        }
        for (long chunk : chunks)
            if (!needed.contains(chunk))
                level.setChunkForced(ChunkPos.getX(chunk), ChunkPos.getZ(chunk), false);
    }

    /** Lets go of every chunk held by a test that is done, except those another running test also holds (called by the test queue each tick). */
    public static void releaseFinished()
    {
        record Releasing(net.minecraft.gametest.framework.GameTestInfo test, Runnable action)
        {}
        var callbacks = new ArrayList<Releasing>();
        for (var iterator = CLEANUP.entrySet().iterator(); iterator.hasNext();)
        {
            var entry = iterator.next();
            var info = ((com.nullandkale.nullspace.testing.mixin.GameTestHelperAccessor) entry.getKey()).nullspace$testInfo();
            if (info != null && info.isDone())
            {
                for (var callback : entry.getValue())
                    callbacks.add(new Releasing(info, callback));
                iterator.remove();
            }
        }
        for (var cleanup : callbacks)
            try
            {
                cleanup.action().run();
            }
            catch (RuntimeException | AssertionError error)
            {
                CLEANUP_FAILURES.add(cleanup.test());
                com.nullandkale.nullspace.NullSpace.LOGGER.error("NULLSPACE_FIXTURE_CLEANUP_FAILED {}", cleanup.test().id(), error);
            }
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
     * Runs {@code then} once {@code ready} holds, for a wait on the simulated world reaching a state (an entity landing, air filling a room, a sound starting):
     * looks every tick. The simulated world moves with the ticks, so the ticks are its clock and nothing is paced to real time. Never for loading or for work,
     * which report themselves: {@link #loaded} and {@link #on}. It never gives up and carries on: a test that went ahead without what it waited for would fail
     * later with a message about something else. The test's own tick limit ends a wait that never finishes.
     */
    public static void until(GameTestHelper ctx, BooleanSupplier ready, Runnable then)
    {
        if (ready.getAsBoolean())
        {
            then.run();
            return;
        }
        // A new callback each time, never this one again: the framework keeps its scheduled callbacks in a map keyed by the Runnable and removes the entry of
        // the one it has just run, so a callback that schedules itself is dropped and the test waits out its tick limit.
        ctx.runAfterDelay(1, () -> until(ctx, ready, then));
    }

    /**
     * Runs {@code then} once the server system named {@code system} has run its tick after this call: what that system decides (a sound sent, a pad seen, a
     * turret's shot, a place built or not) is decided on its passes, so its next pass is when a change made now has been seen. For a check that something
     * did not happen, this is the moment it would have.
     */
    public static void nextPass(GameTestHelper ctx, String system, Runnable then)
    {
        var server = ctx.getLevel().getServer();
        long before = com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, system);
        describing(ctx, () -> "the next pass of the " + system + " system");
        until(ctx, () -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, system) > before, then);
    }

    /**
     * Steps something synchronous ({@code step}, such as a system's step or a maneuver's glide) until {@code done}, and fails as soon as a step leaves
     * {@code progress} where it was: the step is deterministic, so a step that changes nothing will never get there, and no number of steps is guessed.
     */
    public static void stepUntil(GameTestHelper ctx, Runnable step, BooleanSupplier done, java.util.function.Supplier<Object> progress, String what)
    {
        while (!done.getAsBoolean())
        {
            Object before = progress.get();
            step.run();
            if (!done.getAsBoolean() && java.util.Objects.equals(before, progress.get()))
                throw new IllegalStateException("A step made no progress toward " + what + ": still " + before);
        }
    }

    /**
     * Runs {@code body} every tick, as {@code ctx.onEachTick} does: a test's per-tick driver (a mock client answering its handshakes, a fixture stepped by
     * hand), never a wait. A wait is {@link #until}, {@link #on} or {@link #loaded}.
     */
    public static void eachTick(GameTestHelper ctx, Runnable body)
    {
        ctx.onEachTick(body);
    }

    /**
     * The one real-time limit of the test waits: how long a graphical test's wait may take, how long a dedicated server may take to start, and how long a
     * test's clock may stand still for work off the server's ticks. It ends a wait that would otherwise never end; it is never how long work is expected to
     * take.
     */
    public static final int LIMIT_MINUTES = 5;

    /**
     * Holds the orbit slot the next launch takes, waits for it to load as {@link #loaded} does, and runs {@code launch} with that slot while it is still the
     * first free one. Tests share the server, and another test's launch can take the slot during the wait: then the next free slot is held and waited for
     * instead. Launch inside {@code launch}, in the same tick, so that no other test can launch in between. The held area is a 32-block ship's at the slot,
     * with two blocks around it.
     */
    public static void launchSlot(GameTestHelper ctx, java.util.function.IntConsumer launch)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(com.nullandkale.nullspace.gameplay.travel.TravelService.SPACE);
        int slot = firstFreeSlot(server);
        int x = slot * com.nullandkale.nullspace.gameplay.travel.TravelService.SPACE_SPACING;
        for (int chunkX = (x - 2) >> 4; chunkX <= (x + 33) >> 4; chunkX++)
            for (int chunkZ = -1; chunkZ <= 2; chunkZ++)
                hold(ctx, space, chunkX, chunkZ);
        loaded(ctx, () ->
        {
            if (firstFreeSlot(server) == slot)
            {
                launch.accept(slot);
                return;
            }
            for (int chunkX = (x - 2) >> 4; chunkX <= (x + 33) >> 4; chunkX++)
                for (int chunkZ = -1; chunkZ <= 2; chunkZ++)
                    release(ctx, space, chunkX, chunkZ);
            launchSlot(ctx, launch);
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
        holding(ctx, operation::waitingOffTick);
        Operations.whenFinished(operation, finished ->
        {
            // The clock runs again before the next step is scheduled on it.
            holding(ctx, null);
            ctx.runAfterDelay(1, () ->
            {
                awaiting(ctx, null);
                then.run();
            });
        });
    }

    /**
     * Runs {@code work} now, as a player's request does ({@link com.nullandkale.nullspace.core.operations.Requests#whenReady}): if it refuses with
     * {@link com.nullandkale.nullspace.core.operations.NotReady} (an area outside the test's own, such as a fresh space slot, still loading), it runs again
     * once what it named has finished. A refusal that names nothing is a failure and is thrown.
     */
    public static void whenReady(GameTestHelper ctx, Runnable work)
    {
        List<Operation> needed;
        try (var needs = Operations.collect())
        {
            try
            {
                work.run();
                return;
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady notReady)
            {
                needed = needs.needed();
                if (needed.isEmpty())
                    throw notReady;
            }
        }
        onAll(ctx, needed, () -> whenReady(ctx, work));
    }

    /**
     * Runs {@code then} in the test once every one of the operations has finished, done or failed: for work that runs side by side (the loads of many areas),
     * which waited for one after another would take a tick or two each. A timeout names those still unfinished.
     */
    public static void onAll(GameTestHelper ctx, List<Operation> operations, Runnable then)
    {
        var all = List.copyOf(operations);
        awaiting(ctx, () -> "the end of " + String.join("; ", all.stream().filter(o -> !o.finished()).map(Operation::toString).toList()));
        holding(ctx, () -> all.stream().anyMatch(Operation::waitingOffTick));
        Operations.whenAllFinished(all, () ->
        {
            holding(ctx, null);
            ctx.runAfterDelay(1, () ->
            {
                awaiting(ctx, null);
                then.run();
            });
        });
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

    /** How long a test's clock may stand still for one wait on work off the server's ticks, in real time: then it runs, and the test's tick limit ends it. */
    private static final long HOLD_NANOS = LIMIT_MINUTES * 60 * 1_000_000_000L;

    private record Hold(java.util.function.BooleanSupplier offTick, long since)
    {}

    /** The tests waiting on work off the server's ticks (an area loading, light), whose clocks stand still meanwhile; server thread only. */
    private static final Map<net.minecraft.gametest.framework.GameTestInfo, Hold> HOLDS = new WeakHashMap<>();

    private static void holding(GameTestHelper ctx, java.util.function.BooleanSupplier offTick)
    {
        var info = ((com.nullandkale.nullspace.testing.mixin.GameTestHelperAccessor) ctx).nullspace$testInfo();
        if (info == null)
            return;
        if (offTick == null)
            HOLDS.remove(info);
        else
            HOLDS.put(info, new Hold(offTick, System.nanoTime()));
    }

    /**
     * Whether a test's tick clock stands still this tick (see GameTestClockMixin): it waits for work done off the server's ticks (an area's entities loading,
     * the light engine), for at most {@link #HOLD_NANOS} of real time. Work that advances with the ticks (a dock flying in, a build placing blocks) counts.
     */
    public static boolean holdsClock(net.minecraft.gametest.framework.GameTestInfo info)
    {
        var hold = HOLDS.get(info);
        return hold != null && System.nanoTime() - hold.since() < HOLD_NANOS && hold.offTick().getAsBoolean();
    }

    /** Says what a long test is in the middle of, for its failure message if it runs out of ticks (the state it was waiting to change). */
    public static void describing(GameTestHelper ctx, java.util.function.Supplier<String> what)
    {
        awaiting(ctx, what);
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
     * anything loading. Say so by using this and not {@code ctx.runAfterDelay}; a wait for loading is {@link #loaded}.
     */
    public static void afterTicks(GameTestHelper ctx, int ticks, String why, Runnable then)
    {
        if (why == null || why.isBlank())
            throw new IllegalArgumentException("Say what the time is for");
        ctx.runAfterDelay(ticks, then);
    }

    /**
     * Runs {@code then} once the light engine has worked out every light change made so far in an area: the blocks a test placed or removed there, and the
     * chunk round it that light crosses in from. The engine says so itself: it finishes the futures of {@code waitForPendingTasks} after the changes queued
     * before them in each chunk, so nothing is looked at each tick and no number of ticks is guessed.
     */
    public static void lit(GameTestHelper ctx, ServerLevel level, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds area, Runnable then)
    {
        var engine = level.getChunkSource().getLightEngine();
        var done = new ArrayList<java.util.concurrent.CompletableFuture<?>>();
        for (int x = (area.min().getX() >> 4) - 1; x <= (area.max().getX() >> 4) + 1; x++)
            for (int z = (area.min().getZ() >> 4) - 1; z <= (area.max().getZ() >> 4) + 1; z++)
                done.add(engine.waitForPendingTasks(x, z));
        awaiting(ctx, () -> "the light engine to finish the light changes in " + area.min().toShortString() + " to " + area.max().toShortString());
        holding(ctx, () -> true);
        var server = level.getServer();
        java.util.concurrent.CompletableFuture.allOf(done.toArray(java.util.concurrent.CompletableFuture[]::new)).whenComplete((ignored, failure) -> server.execute(() ->
        {
            holding(ctx, null);
            ctx.runAfterDelay(1, () ->
            {
                awaiting(ctx, null);
                if (failure != null)
                    throw new IllegalStateException("The light engine failed while preparing this fixture", failure);
                then.run();
            });
        }));
    }

    /** Runs {@code then} once every chunk this test holds has its entities (an {@code area-load} operation for each); with none held, in the test's next tick. */
    public static void loaded(GameTestHelper ctx, Runnable then)
    {
        List<Held> chunks;
        synchronized (HELD)
        {
            chunks = List.copyOf(HELD.getOrDefault(ctx, List.of()));
        }
        // Every load starts now and they are waited for together: one after another, a test holding a few hundred chunks spent its whole tick limit
        // only stepping from one load to the next.
        var loads = new ArrayList<Operation>();
        for (var chunk : chunks)
        {
            int x = ChunkPos.getX(chunk.chunk()) << 4, z = ChunkPos.getZ(chunk.chunk()) << 4;
            var bounds = new com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds(new net.minecraft.core.BlockPos(x, chunk.level().getMinY(), z), new net.minecraft.core.BlockPos(x + 15, chunk.level().getMaxY(), z + 15));
            loads.add(com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.load(chunk.level(), bounds));
        }
        onAll(ctx, loads, then);
    }

    /** Runs {@code then} once an area's chunks and their creatures and items have loaded (the {@code area-load} operation). */
    public static void loaded(GameTestHelper ctx, ServerLevel level, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds area, Runnable then)
    {
        on(ctx, com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.load(level, area), then);
    }

    private TestWaits()
    {
    }
}
