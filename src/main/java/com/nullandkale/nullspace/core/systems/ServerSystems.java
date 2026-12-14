package com.nullandkale.nullspace.core.systems;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;

import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Predicate;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;

/**
 * The one owner of a server's lifetime (docs/design/lifecycle.md): the only code that listens to the server starting, ticking and stopping. It starts every
 * registered {@link ServerSystem} in the order they were registered, ticks them phase by phase (in registration order within a phase), stops them in the
 * reverse order, and drops their state with the server. A system can be paused on one server, and each one's time per tick is kept for the systems command.
 */
public final class ServerSystems
{
    /** Where one server is in its life. */
    public enum Life
    {
        STARTING, RUNNING, STOPPING, STOPPED
    }

    private static final List<ServerSystem<?>> SYSTEMS = new CopyOnWriteArrayList<>();
    private static final EnumMap<ServerContext.Phase, List<ServerSystem<?>>> BY_PHASE = new EnumMap<>(ServerContext.Phase.class);
    private static volatile boolean serverStarted;
    private static final ServerContext.Key<Run> RUN = new ServerContext.Key<>();
    private static boolean initialized;

    /** One server's life: where it is, what is paused, and each system's time per tick. */
    private static final class Run
    {
        Life life = Life.STARTING;
        final Set<ServerSystem<?>> paused = new HashSet<>();
        final Map<ServerSystem<?>, long[]> timing = new HashMap<>();
        /** The systems this server runs: all of them, except on the stand-in servers of the framework's own tests. */
        Predicate<ServerSystem<?>> runs = system -> true;
    }

    /**
     * Adds a system; a name is used once. A ticking system registers while the mod initializes, before any server starts, so that every server ticks the same
     * systems from its first tick. A system that only keeps state may register when its class first loads: its state is made when first asked for, and it
     * still stops with the server.
     */
    public static synchronized <S> ServerSystem<S> register(ServerSystem<S> system)
    {
        if (SYSTEMS.stream().anyMatch(s -> s.name().equals(system.name())))
            throw new IllegalStateException("Server system " + system.name() + " is registered twice");
        if (system.phase() != null && serverStarted)
            throw new IllegalStateException("Ticking server system " + system.name() + " registered after a server started; register it in the mod's initializer");
        SYSTEMS.add(system);
        if (system.phase() != null)
            BY_PHASE.computeIfAbsent(system.phase(), p -> new ArrayList<>()).add(system);
        return system;
    }

    /** Adds a registered system to its phase's ticks, when it is given its tick after it was made. */
    static synchronized void ticks(ServerSystem<?> system)
    {
        if (serverStarted)
            throw new IllegalStateException("Server system " + system.name() + " given a tick after a server started; give it in the mod's initializer");
        if (!SYSTEMS.contains(system))
            throw new IllegalStateException("Server system " + system.name() + " is given a tick before it is registered");
        BY_PHASE.computeIfAbsent(system.phase(), p -> new ArrayList<>()).add(system);
    }

    /** Hooks the server's life once, when the mod initializes. */
    public static void initialize()
    {
        if (initialized)
            return;
        initialized = true;
        ServerLifecycleEvents.SERVER_STARTED.register(ServerSystems::start);
        ServerTickEvents.END_SERVER_TICK.register(ServerSystems::tick);
        ServerLifecycleEvents.SERVER_STOPPING.register(ServerSystems::stopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(ServerSystems::stopped);
        SystemsCommand.initialize();
    }

    private static Run run(MinecraftServer server)
    {
        return ServerContext.get(server).service(RUN, Run::new);
    }

    /**
     * How many times the system named {@code name} has run its tick on this server (its periodic parts run inside the tick). What a system decides runs on
     * its passes, so the next pass after a change is when the change has been seen: a test waits for that, not for a number of ticks.
     */
    public static long passes(MinecraftServer server, String name)
    {
        if (!ServerContext.isActive(server))
            return 0;
        var system = SYSTEMS.stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow(() -> new IllegalArgumentException("No server system named " + name));
        var time = run(server).timing.get(system);
        return time == null ? 0 : time[1];
    }

    /** The time the system named {@code name} has spent in its ticks on this server, in nanoseconds: what the systems command averages, for the performance test. */
    public static long nanos(MinecraftServer server, String name)
    {
        if (!ServerContext.isActive(server))
            return 0;
        var system = SYSTEMS.stream().filter(s -> s.name().equals(name)).findFirst().orElseThrow(() -> new IllegalArgumentException("No server system named " + name));
        var time = run(server).timing.get(system);
        return time == null ? 0 : time[0];
    }

    /** Where a server is in its life. */
    public static Life life(MinecraftServer server)
    {
        return ServerContext.isActive(server) ? run(server).life : Life.STOPPED;
    }

    private static void start(MinecraftServer server)
    {
        serverStarted = true;
        begin(server);
    }

    /**
     * Starts a stand-in server that runs only some systems, for the framework's own tests: they drive a server's life step by step without Fabric's events,
     * and the game's systems need a real server. It does not count as a server having started.
     */
    static void startOnly(MinecraftServer server, Predicate<ServerSystem<?>> runs)
    {
        run(server).runs = runs;
        begin(server);
    }

    /** Sets whether a server has started (whether ticking systems may still register), returning what it was: for the framework's own tests. */
    static boolean serverStarted(boolean started)
    {
        boolean was = serverStarted;
        serverStarted = started;
        return was;
    }

    private static void begin(MinecraftServer server)
    {
        var run = run(server);
        var systems = SYSTEMS.stream().filter(run.runs).toList();
        for (var system : systems)
            system.state(server);
        for (var system : systems)
            started(server, system);
        run.life = Life.RUNNING;
    }

    private static <S> void started(MinecraftServer server, ServerSystem<S> system)
    {
        system.started(server, system.state(server));
    }

    /** One server tick (package-private for the framework's own tests). */
    static void tick(MinecraftServer server)
    {
        var run = run(server);
        if (run.life != Life.RUNNING)
            return;
        for (var phase : ServerContext.Phase.values())
            for (var system : BY_PHASE.getOrDefault(phase, List.of()))
            {
                if (run.paused.contains(system) || !run.runs.test(system) || !system.dueNow(server))
                    continue;
                long began = System.nanoTime();
                tick(server, system);
                var time = run.timing.computeIfAbsent(system, s -> new long[2]);
                time[0] += System.nanoTime() - began;
                time[1]++;
            }
    }

    private static <S> void tick(MinecraftServer server, ServerSystem<S> system)
    {
        system.tick(server, system.state(server));
    }

    static void stopping(MinecraftServer server)
    {
        if (!ServerContext.isActive(server))
            return;
        run(server).life = Life.STOPPING;
        var systems = new ArrayList<>(SYSTEMS.stream().filter(run(server).runs).toList());
        Collections.reverse(systems);
        for (var system : systems)
            stopping(server, system);
    }

    private static <S> void stopping(MinecraftServer server, ServerSystem<S> system)
    {
        var state = system.existing(server);
        if (state != null)
            try
            {
                system.stopping(server, state);
            }
            catch (RuntimeException failure)
            {
                // One system failing to stop must not keep the others from writing their state back.
                NullSpace.LOGGER.error("Server system {} failed while stopping", system.name(), failure);
            }
        // Its workers stop after its own hooks, which may hand them a last write: a finishing pool drains before the worlds save, a cancelled one is dropped.
        var workers = ServerContext.get(server).existing(system.workersKey);
        if (workers != null)
            workers.stop();
    }

    static void stopped(MinecraftServer server)
    {
        if (!ServerContext.isActive(server))
            return;
        var systems = new ArrayList<>(SYSTEMS.stream().filter(run(server).runs).toList());
        Collections.reverse(systems);
        for (var system : systems)
            stopped(server, system);
        ServerContext.drop(server);
    }

    private static <S> void stopped(MinecraftServer server, ServerSystem<S> system)
    {
        var state = system.existing(server);
        if (state == null)
            return;
        try
        {
            system.stopped(server, state);
        }
        catch (RuntimeException failure)
        {
            NullSpace.LOGGER.error("Server system {} failed after stopping", system.name(), failure);
        }
    }

    /** Stops ticking a system on one server; its state stays. */
    public static boolean pause(MinecraftServer server, String name)
    {
        return find(name).map(system -> run(server).paused.add(system)).orElse(false);
    }

    public static boolean resume(MinecraftServer server, String name)
    {
        return find(name).map(system -> run(server).paused.remove(system)).orElse(false);
    }

    public static Optional<ServerSystem<?>> find(String name)
    {
        return SYSTEMS.stream().filter(s -> s.name().equals(name)).findFirst();
    }

    public static List<ServerSystem<?>> all()
    {
        return List.copyOf(SYSTEMS);
    }

    /** One line per system for the systems command: phase, paused, mean time per tick, and what it says about itself. */
    public static List<String> report(MinecraftServer server)
    {
        var run = run(server);
        var lines = new ArrayList<String>();
        for (var system : SYSTEMS)
        {
            var time = run.timing.get(system);
            String mean = time == null || time[1] == 0 ? "-" : String.format(Locale.ROOT, "%.3f ms", time[0] / 1e6 / time[1]);
            var workers = ServerContext.get(server).existing(system.workersKey);
            lines.add(system.name() + " [" + (system.phase() == null ? "state" : system.phase().name().toLowerCase(Locale.ROOT)) + system.cadence() + "]" + (run.paused.contains(system) ? " paused" : "") + " " + mean + describe(server, system) + (workers == null ? "" : "; workers: " + workers.describe()));
        }
        return lines;
    }

    private static <S> String describe(MinecraftServer server, ServerSystem<S> system)
    {
        var state = system.existing(server);
        if (state == null)
            return "";
        String said = system.describe(server, state);
        return said.isEmpty() ? "" : ": " + said;
    }

    private ServerSystems()
    {
    }
}
