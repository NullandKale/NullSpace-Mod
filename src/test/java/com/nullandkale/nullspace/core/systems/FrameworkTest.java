package com.nullandkale.nullspace.core.systems;

import com.nullandkale.nullspace.core.Jitter;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.OperationKind;
import com.nullandkale.nullspace.core.operations.Operations;

import java.util.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.dedicated.DedicatedServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The server systems and the operations scheduler on their own, with no game around them (docs/design/lifecycle.md, docs/design/operations.md): a server's
 * life driven step by step on a stand-in server, so a mistake in the framework shows here in a second instead of in a 25-minute game test run (a holding
 * system given a tick once never ticked, and only the game tests saw computers, combat and ship systems stand still).
 *
 * <p>Systems and kinds register once for every server, before any starts, so they are all made here when the class loads; each test runs on a server of its
 * own.
 */
class FrameworkTest
{
    private static final List<MinecraftServer> SERVERS = new ArrayList<>();

    @AfterEach
    void releaseStandInServers()
    {
        for (var server : SERVERS)
            if (ServerContext.isActive(server))
            {
                ServerSystems.stopping(server);
                ServerSystems.stopped(server);
            }
        SERVERS.clear();
    }

    /** What the systems and operations did, in order, on the server of the running test. */
    private static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());

    private static final ServerSystem<Boolean> FIRST = ServerSystems.register(ServerSystem.holding("framework-first", server -> Boolean.TRUE)).onStarted(server -> LOG.add("first started")).onStopping(server -> LOG.add("first stopping")).onStopped(server -> LOG.add("first stopped"));
    private static final ServerSystem<Boolean> SECOND = ServerSystems.register(ServerSystem.holding("framework-second", server -> Boolean.TRUE)).onStarted(server -> LOG.add("second started")).onStopping(server -> LOG.add("second stopping")).onStopped(server -> LOG.add("second stopped"));
    private static final ServerSystem<Boolean> LATE_PHASE = ServerSystem.ticking("framework-save-phase", ServerContext.Phase.SAVE, server -> LOG.add("tick save"));
    private static final ServerSystem<Boolean> EARLY_PHASE = ServerSystem.ticking("framework-sessions-phase", ServerContext.Phase.SESSIONS, server -> LOG.add("tick sessions"));
    /** A system that keeps state and is given its tick afterwards: the shape whose tick was once lost. */
    private static final ServerSystem<int[]> HOLDING = ServerSystems.register(ServerSystem.holding("framework-holding", server -> new int[1]));
    private static final ServerSystem<Boolean> FINISHING = ServerSystems.register(ServerSystem.holding("framework-finishing", server -> Boolean.TRUE)).workers(1, Thread.NORM_PRIORITY, ServerSystem.Shutdown.FINISH);
    private static final ServerSystem<Boolean> CANCELLING = ServerSystems.register(ServerSystem.holding("framework-cancelling", server -> Boolean.TRUE)).workers(1, Thread.NORM_PRIORITY, ServerSystem.Shutdown.CANCEL);

    /** A job that counts its steps and finishes after {@code steps} of them; it can wait, sleep, throw, or say what it needs. */
    private static final class Job
    {
        final String name;
        int steps, stepped;
        boolean waiting, throwing, sleep;
        Operation needs;

        Job(String name, int steps)
        {
            this.name = name;
            this.steps = steps;
        }
    }

    private static final OperationKind<Job> COUNTING = kind("framework-counting", Integer.MAX_VALUE);
    /** One operation a tick may make progress. */
    private static final OperationKind<Job> ONE_TURN = kind("framework-one-turn", 1);

    static
    {
        HOLDING.ticking(ServerContext.Phase.FIXTURES, server -> HOLDING.state(server)[0]++);
        Operations.register(COUNTING);
        Operations.register(ONE_TURN);
    }

    private static OperationKind<Job> kind(String name, int turns)
    {
        return new OperationKind<>(name, ServerContext.Phase.COMBAT, turns)
        {
            @Override
            protected Step step(MinecraftServer server, Operation operation, Job job)
            {
                job.stepped++;
                LOG.add("step " + job.name);
                if (job.throwing)
                    throw new IllegalStateException("broke on purpose");
                if (job.needs != null && !Operations.needs(job.needs))
                    return Step.WAITING;
                if (job.sleep)
                {
                    operation.sleep("waiting to be woken");
                    job.sleep = false;
                    return Step.WAITING;
                }
                if (job.waiting)
                {
                    operation.waiting("told to wait");
                    return Step.WAITING;
                }
                if (job.stepped >= job.steps)
                {
                    operation.done("counted");
                    return Step.FINISHED;
                }
                return Step.PROGRESSED;
            }
        };
    }

    /** A stand-in server: a real server class with none of its parts made. The framework only keys its state by it and reads its tick count. */
    private static MinecraftServer server()
    {
        try
        {
            var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            var server = (MinecraftServer) ((sun.misc.Unsafe) field.get(null)).allocateInstance(DedicatedServer.class);
            SERVERS.add(server);
            return server;
        }
        catch (ReflectiveOperationException unavailable)
        {
            throw new AssertionError("A stand-in server could not be made", unavailable);
        }
    }

    /** The systems these tests run: their own, the operations scheduler and jitter. Other tests may have loaded the game's systems, which need a real server. */
    private static boolean ours(ServerSystem<?> system)
    {
        return system.name().startsWith("framework-") || system.name().startsWith("operations") || system.name().equals("jitter");
    }

    private static void start(MinecraftServer server)
    {
        ServerSystems.startOnly(server, FrameworkTest::ours);
    }

    private static MinecraftServer started()
    {
        var server = server();
        start(server);
        LOG.clear();
        return server;
    }

    private static List<String> logged(String prefix)
    {
        synchronized (LOG)
        {
            return LOG.stream().filter(line -> line.startsWith(prefix)).toList();
        }
    }

    @Test
    void systemsStartInOrderStopInReverseAndTheirStateGoesWithTheServer()
    {
        var server = server();
        LOG.clear();
        start(server);
        assertEquals(List.of("first started", "second started"), LOG.stream().filter(l -> l.startsWith("first") || l.startsWith("second")).toList());
        assertEquals(ServerSystems.Life.RUNNING, ServerSystems.life(server));
        assertNotNull(FIRST.existing(server));
        LOG.clear();
        ServerSystems.stopping(server);
        assertEquals(ServerSystems.Life.STOPPING, ServerSystems.life(server));
        ServerSystems.stopped(server);
        assertEquals(List.of("second stopping", "first stopping", "second stopped", "first stopped"), LOG.stream().filter(l -> l.startsWith("first") || l.startsWith("second")).toList());
        assertEquals(ServerSystems.Life.STOPPED, ServerSystems.life(server));
        assertNull(FIRST.existing(server), "A stopped server's state is dropped");
        assertFalse(ServerContext.isActive(server));
    }

    @Test
    void systemsTickPhaseByPhaseAndAPausedOneStandsStill()
    {
        var server = started();
        ServerSystems.tick(server);
        assertEquals(List.of("tick sessions", "tick save"), logged("tick "));
        LOG.clear();
        assertTrue(ServerSystems.pause(server, "framework-sessions-phase"));
        ServerSystems.tick(server);
        assertEquals(List.of("tick save"), logged("tick "));
        assertTrue(ServerSystems.resume(server, "framework-sessions-phase"));
    }

    @Test
    void aHoldingSystemGivenATickTicks()
    {
        var server = started();
        ServerSystems.tick(server);
        ServerSystems.tick(server);
        assertEquals(2, HOLDING.state(server)[0]);
    }

    @Test
    void aTickingSystemCannotJoinOnceAServerHasStarted()
    {
        // Set for this test alone: a stand-in server does not count as one that started, so the other tests here can still run theirs.
        boolean was = ServerSystems.serverStarted(true);
        try
        {
            assertThrows(IllegalStateException.class, () -> ServerSystem.ticking("framework-too-late", ServerContext.Phase.SAVE, server ->
            {}));
        }
        finally
        {
            ServerSystems.serverStarted(was);
        }
    }

    @Test
    void anOperationIsSteppedUntilItFinishesAndThenRunsWhatWaitsForIt()
    {
        var server = started();
        var job = new Job("count", 3);
        var operation = Operations.start(server, COUNTING, "a", job);
        var finished = new AtomicBoolean();
        Operations.whenFinished(operation, o -> finished.set(true));
        ServerSystems.tick(server);
        ServerSystems.tick(server);
        assertFalse(finished.get());
        ServerSystems.tick(server);
        assertTrue(finished.get());
        assertEquals(Operation.State.DONE, operation.state());
        ServerSystems.tick(server);
        assertEquals(3, job.stepped, "A finished operation is not stepped again");
        assertTrue(Operations.current(server, COUNTING, "a").isEmpty());
    }

    @Test
    void startingTheSameWorkReturnsItAndDifferentWorkReplacesIt()
    {
        var server = started();
        var job = new Job("same", 10);
        var first = Operations.start(server, COUNTING, "subject", job);
        assertSame(first, Operations.start(server, COUNTING, "subject", job));
        var other = Operations.start(server, COUNTING, "subject", new Job("other", 10));
        assertNotSame(first, other);
        assertEquals(Operation.State.FAILED, first.state());
        assertTrue(first.note().startsWith("replaced"));
    }

    @Test
    void anOperationThatAwaitsAnotherIsNotSteppedUntilThatOneHasFinished()
    {
        var server = started();
        var child = new Job("child", 3);
        var childOperation = Operations.start(server, COUNTING, "child", child);
        var parent = new Job("parent", 1);
        var parentOperation = Operations.start(server, COUNTING, "parent", parent);
        parentOperation.await(childOperation);
        ServerSystems.tick(server);
        ServerSystems.tick(server);
        assertEquals(0, parent.stepped, "The parent waits for its child");
        assertTrue(parentOperation.note().contains("framework-counting child"), parentOperation.note());
        ServerSystems.tick(server);
        assertEquals(Operation.State.DONE, childOperation.state());
        ServerSystems.tick(server);
        assertEquals(Operation.State.DONE, parentOperation.state(), "The parent is stepped again once its child is done");
    }

    @Test
    void whatAStepNeedsItWaitsForAndARequestCanCollectIt()
    {
        var server = started();
        var load = Operations.start(server, COUNTING, "load", new Job("load", 3));
        var job = new Job("needs", 1);
        job.needs = load;
        var operation = Operations.start(server, COUNTING, "needs", job);
        ServerSystems.tick(server);
        assertEquals(List.of(load), operation.awaited(), "A step that needs unfinished work waits for it");
        int stepped = job.stepped;
        ServerSystems.tick(server);
        assertEquals(stepped, job.stepped, "It is not stepped while it waits");
        // The work it needs finishes first in this tick (it started first), and it is stepped right after, in the same tick.
        ServerSystems.tick(server);
        assertEquals(Operation.State.DONE, load.state());
        assertEquals(Operation.State.DONE, operation.state());

        var pending = Operations.start(server, COUNTING, "pending", new Job("pending", 5));
        try (var needs = Operations.collect())
        {
            assertFalse(Operations.needs(pending));
            assertEquals(List.of(pending), needs.needed());
        }
        assertTrue(Operations.needs(load), "Finished work is not needed");
    }

    @Test
    void aSleepingOperationIsPassedOverUntilAnEventWakesIt()
    {
        var server = started();
        var job = new Job("sleeper", 2);
        job.sleep = true;
        var operation = Operations.start(server, COUNTING, "sleeper", job);
        ServerSystems.tick(server);
        assertTrue(operation.asleep());
        assertTrue(operation.waitingOffTick(), "Asleep, it waits on something outside the ticks");
        int stepped = job.stepped;
        ServerSystems.tick(server);
        ServerSystems.tick(server);
        assertEquals(stepped, job.stepped, "Asleep, it is not stepped");
        operation.wake();
        ServerSystems.tick(server);
        assertEquals(Operation.State.DONE, operation.state());
    }

    @Test
    void aKindsTurnsAreSharedAndAWaitingOperationUsesNone()
    {
        var server = started();
        var waiting = new Job("waiter", 5);
        waiting.waiting = true;
        var a = new Job("a", 5);
        var b = new Job("b", 5);
        Operations.start(server, ONE_TURN, "waiter", waiting);
        Operations.start(server, ONE_TURN, "a", a);
        Operations.start(server, ONE_TURN, "b", b);
        ServerSystems.tick(server);
        assertEquals(1, waiting.stepped);
        assertEquals(1, a.stepped, "A waiting operation does not use the kind's one turn");
        assertEquals(0, b.stepped, "One operation a tick makes progress");
    }

    @Test
    void aStepThatThrowsFailsItsOperationAndNothingElse()
    {
        var server = started();
        var broken = new Job("broken", 5);
        broken.throwing = true;
        var fine = new Job("fine", 1);
        var brokenOperation = Operations.start(server, COUNTING, "broken", broken);
        var fineOperation = Operations.start(server, COUNTING, "fine", fine);
        ServerSystems.tick(server);
        assertEquals(Operation.State.FAILED, brokenOperation.state());
        assertEquals("broke on purpose", brokenOperation.note());
        assertEquals(Operation.State.DONE, fineOperation.state());
    }

    @Test
    void whenAllFinishedRunsOnceEveryOperationHasEnded()
    {
        var server = started();
        var one = Operations.start(server, COUNTING, "one", new Job("one", 1));
        var two = Operations.start(server, COUNTING, "two", new Job("two", 2));
        var ran = new AtomicInteger();
        Operations.whenAllFinished(List.of(one, two), ran::incrementAndGet);
        ServerSystems.tick(server);
        assertEquals(0, ran.get());
        ServerSystems.tick(server);
        assertEquals(1, ran.get());
        Operations.whenAllFinished(List.of(), ran::incrementAndGet);
        assertEquals(2, ran.get(), "With nothing to wait for it runs at once");
    }

    @Test
    void aFinishingPoolFinishesItsWorkBeforeTheServerStopsAndACancellingOneIsInterrupted() throws Exception
    {
        var server = started();
        var release = new CountDownLatch(1);
        var finishedWrite = new AtomicBoolean();
        FINISHING.run(server, () ->
        {
            try
            {
                release.await(5, TimeUnit.SECONDS);
            }
            catch (InterruptedException interrupted)
            {
                Thread.currentThread().interrupt();
            }
            finishedWrite.set(true);
        });
        var started = new CountDownLatch(1);
        var interrupted = new AtomicBoolean();
        CANCELLING.run(server, () ->
        {
            started.countDown();
            try
            {
                Thread.sleep(10_000);
            }
            catch (InterruptedException stopped)
            {
                interrupted.set(true);
            }
        });
        assertTrue(started.await(5, TimeUnit.SECONDS));
        release.countDown();
        ServerSystems.stopping(server);
        assertTrue(finishedWrite.get(), "A finishing pool's work is done before the worlds save");
        for (int i = 0; i < 50 && !interrupted.get(); i++)
            Thread.sleep(20);
        assertTrue(interrupted.get(), "A cancelling pool's running work is interrupted");
        var refused = FINISHING.async(server, () -> 1);
        assertTrue(refused.isCancelled() || refused.isCompletedExceptionally(), "A stopping server takes no new work");
        ServerSystems.stopped(server);
    }

    @Test
    void jitterIsOffUnlessAskedFor()
    {
        assertFalse(Jitter.enabled());
        for (int i = 0; i < 100; i++)
            assertFalse(Jitter.skip());
    }
}
