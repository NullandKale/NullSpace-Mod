package com.nullandkale.nullspace.core.systems;

import com.nullandkale.nullspace.core.ServerContext;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;

import net.minecraft.server.MinecraftServer;

/**
 * One continuous part of the game that lives as long as a server does: sounds, gravity, life support, scenes, combat, ship systems, the operations scheduler
 * (docs/design/lifecycle.md). It owns one state object per server. The state is made from the saved records when the server starts (or when first asked
 * for, if something needs it earlier), stepped each tick in the system's phase, flushed and released when the server stops, and then dropped, so nothing a
 * system holds outlives its server or leaks into the next one. Register it with {@link ServerSystems#register}.
 *
 * <p>A system that only keeps state (a cache, a lease table) has no phase and is never ticked; it still starts and stops with the server. Work too slow for
 * the server thread runs on the system's own worker threads ({@link #workers}), which start and stop with the server too.
 *
 * @param <S> the system's state on one server
 */
public abstract class ServerSystem<S>
{
    /** What happens to a system's queued and running worker tasks when the server stops. */
    public enum Shutdown
    {
        /** Finished before the worlds save: writes that must reach the disk. */
        FINISH,
        /** Interrupted and dropped: computations rebuilt from the records at the next start. */
        CANCEL
    }

    private final String name;
    private ServerContext.Phase phase;
    final ServerContext.Key<S> key = new ServerContext.Key<>();
    final ServerContext.Key<Workers> workersKey = new ServerContext.Key<>();
    private Ticker<S> ticker;
    private int workerThreads, workerPriority = Thread.NORM_PRIORITY;
    private Shutdown shutdown;
    private final List<java.util.function.Consumer<MinecraftServer>> onStarted = new ArrayList<>(), onStopping = new ArrayList<>(), onStopped = new ArrayList<>();

    /** A system ticked in {@code phase}, or never ticked if {@code phase} is null. */
    protected ServerSystem(String name, ServerContext.Phase phase)
    {
        this.name = name;
        this.phase = phase;
    }

    public final String name()
    {
        return name;
    }

    public final ServerContext.Phase phase()
    {
        return phase;
    }

    /** Its state on a server, made now if it has none yet. */
    public final S state(MinecraftServer server)
    {
        return ServerContext.get(server).service(key, () -> create(server));
    }

    /** Its state on a server, or null if it has none (not made yet, or the server has stopped). */
    public final S existing(MinecraftServer server)
    {
        return ServerContext.isActive(server) ? ServerContext.get(server).existing(key) : null;
    }

    /** Makes the system's state for a server, from the saved records where it keeps any. */
    protected abstract S create(MinecraftServer server);

    /** Once every system on the server has its state: start what depends on other systems (restore operations, schedule work). */
    protected void started(MinecraftServer server, S state)
    {
        for (var hook : onStarted)
            hook.accept(server);
    }

    /** One tick, in the system's phase. Not called while the system is paused on that server. */
    protected void tick(MinecraftServer server, S state)
    {
        if (ticker != null)
            ticker.tick(server, state);
    }

    /** The server is stopping and the worlds are not saved yet: write what the state holds back to the records, release what it holds. */
    protected void stopping(MinecraftServer server, S state)
    {
        for (var hook : onStopping)
            hook.accept(server);
    }

    /** The server has stopped and saved; the state is dropped right after this. */
    protected void stopped(MinecraftServer server, S state)
    {
        for (var hook : onStopped)
            hook.accept(server);
    }

    /**
     * Gives a system that keeps state its tick, in the mod's initializer: the body reaches the state through {@link #state}. A system has one tick and one
     * phase.
     */
    public final ServerSystem<S> ticking(ServerContext.Phase phase, java.util.function.Consumer<MinecraftServer> tick)
    {
        if (this.phase != null || ticker != null)
            throw new IllegalStateException("Server system " + name + " already ticks");
        this.phase = phase;
        this.ticker = (server, state) -> tick.accept(server);
        ServerSystems.ticks(this);
        return this;
    }

    /** Runs once every system on a server has its state. */
    public final ServerSystem<S> onStarted(java.util.function.Consumer<MinecraftServer> hook)
    {
        onStarted.add(hook);
        return this;
    }

    /** Runs when the server is stopping, before the worlds save: flush to the records, release what is held. */
    public final ServerSystem<S> onStopping(java.util.function.Consumer<MinecraftServer> hook)
    {
        onStopping.add(hook);
        return this;
    }

    /** Runs after the server stopped and saved, before the state is dropped. */
    public final ServerSystem<S> onStopped(java.util.function.Consumer<MinecraftServer> hook)
    {
        onStopped.add(hook);
        return this;
    }

    /**
     * Gives the system worker threads of its own: {@code threads} of them at {@code priority}, made for each server when first used and stopped while that
     * server stops (after the system's own stopping hooks), as {@code shutdown} says.
     */
    public final ServerSystem<S> workers(int threads, int priority, Shutdown shutdown)
    {
        if (workerThreads != 0)
            throw new IllegalStateException("Server system " + name + " already has workers");
        if (threads < 1)
            throw new IllegalArgumentException("A system's workers need at least one thread");
        this.workerThreads = threads;
        this.workerPriority = priority;
        this.shutdown = shutdown;
        return this;
    }

    final boolean hasWorkers()
    {
        return workerThreads > 0;
    }

    /** This system's workers on a server, made now if they are not yet; null once the server has begun to stop. */
    final Workers workers(MinecraftServer server)
    {
        if (!hasWorkers())
            throw new IllegalStateException("Server system " + name + " has no workers; give it some with workers(...)");
        var life = ServerSystems.life(server);
        if (life == ServerSystems.Life.STOPPING || life == ServerSystems.Life.STOPPED)
            return ServerContext.isActive(server) ? ServerContext.get(server).existing(workersKey) : null;
        return ServerContext.get(server).service(workersKey, () -> new Workers(name, workerThreads, workerPriority, shutdown));
    }

    /** Runs {@code work} on this system's workers for {@code server}; its future is cancelled if the server is stopping. */
    public final <T> CompletableFuture<T> async(MinecraftServer server, Supplier<T> work)
    {
        var workers = workers(server);
        if (workers == null)
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException("The server is stopping"));
        return workers.async(work);
    }

    /** As {@link #async(MinecraftServer, Supplier)}, for work with no result. */
    public final CompletableFuture<Void> run(MinecraftServer server, Runnable work)
    {
        return async(server, () ->
        {
            work.run();
            return null;
        });
    }

    /**
     * Runs {@code then} on the server thread with the result of a task on this system's workers (or its failure), unless that server has stopped meanwhile:
     * a result never reaches a server other than the one that asked for it.
     */
    public final <T> void onServer(MinecraftServer server, CompletableFuture<T> future, java.util.function.BiConsumer<T, Throwable> then)
    {
        var asked = ServerContext.isActive(server) ? ServerContext.get(server).existing(workersKey) : null;
        future.whenComplete((result, failure) -> server.execute(() ->
        {
            if (ServerSystems.life(server) != ServerSystems.Life.RUNNING)
                return;
            var now = ServerContext.get(server).existing(workersKey);
            if (asked != null && now != asked)
                return;
            then.accept(result, failure);
        }));
    }

    /** True on a worker thread whose server is stopping a cancelled pool, or on an interrupted thread: a long task stops early. */
    public final boolean cancelled(MinecraftServer server)
    {
        var workers = ServerContext.isActive(server) ? ServerContext.get(server).existing(workersKey) : null;
        return workers == null ? Thread.currentThread().isInterrupted() : workers.cancelled();
    }

    /** One line for the systems command: what the system holds or is doing. */
    protected String describe(MinecraftServer server, S state)
    {
        return "";
    }

    /** A system made from functions, for one with a state and nothing to do but tick it. */
    public static <S> ServerSystem<S> of(String name, ServerContext.Phase phase, Function<MinecraftServer, S> create, Ticker<S> tick)
    {
        var system = new ServerSystem<S>(name, phase)
        {
            @Override
            protected S create(MinecraftServer server)
            {
                return create.apply(server);
            }
        };
        ((ServerSystem<S>) system).ticker = tick;
        return system;
    }

    /** A system with no state of its own, ticked in {@code phase}: it works on the saved records or on another system's state. Registered. */
    public static ServerSystem<Boolean> ticking(String name, ServerContext.Phase phase, java.util.function.Consumer<MinecraftServer> tick)
    {
        return ServerSystems.register(of(name, phase, server -> Boolean.TRUE, (server, ignored) -> tick.accept(server)));
    }

    /** A system with no state and no tick, only start and stop hooks (attach them with {@link #onStarted} and the rest). Registered. */
    public static ServerSystem<Boolean> lifecycle(String name)
    {
        return ServerSystems.register(holding(name, server -> Boolean.TRUE));
    }

    /** A system that only keeps state, never ticked unless given a tick with {@link #ticking(ServerContext.Phase, java.util.function.Consumer)}. */
    public static <S> ServerSystem<S> holding(String name, Function<MinecraftServer, S> create)
    {
        return of(name, null, create, null);
    }

    @FunctionalInterface
    public interface Ticker<S>
    {
        void tick(MinecraftServer server, S state);
    }

    @Override
    public String toString()
    {
        return name;
    }
}
