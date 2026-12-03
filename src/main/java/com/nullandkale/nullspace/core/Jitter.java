package com.nullandkale.nullspace.core;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;

import java.util.*;

import net.minecraft.server.MinecraftServer;

/**
 * Jitter mode, for a focused test run that shakes out hidden timing (docs/development/test-hygiene.md). Off unless the game starts with
 * {@code -Dnullspace.jitter=<chance>}: then each operation's step is held back a tick with that chance, a worker's result reaches the server thread a few
 * ticks late, and a player's terminal and controller requests arrive late as over a slow connection, in the order they were sent. Code that depends on work
 * finishing within some number of ticks, rather than on the work itself, fails in a short run instead of only under the load of the full sweep. The seed is
 * {@code -Dnullspace.jitter.seed} (logged at start) so a failure can be run again the same way.
 */
public final class Jitter
{
    private static final double CHANCE = Double.parseDouble(System.getProperty("nullspace.jitter", "0"));
    private static final long SEED = Long.getLong("nullspace.jitter.seed", System.nanoTime());
    private static final Random RANDOM = new Random(SEED);
    /** The most ticks a late result or request is held. */
    private static final int MOST = 6;

    private record Late(long due, Runnable work)
    {}

    /** Work held back on one server, and when each player's last held request is due (their requests stay in order). */
    private static final class Held
    {
        final List<Late> late = new ArrayList<>();
        final Map<Object, Long> lastDue = new HashMap<>();
    }

    private static final ServerSystem<Held> SYSTEM = ServerSystems.register(ServerSystem.holding("jitter", server -> new Held()));

    /** Gives the system its tick, in the mod's initializer; it runs held work when it is due. */
    public static void initialize()
    {
        if (CHANCE > 0)
            NullSpace.LOGGER.warn("Jitter mode: chance {}, seed {} (-Dnullspace.jitter.seed={} runs it again the same way)", CHANCE, SEED, SEED);
        SYSTEM.ticking(ServerContext.Phase.SESSIONS, server ->
        {
            var held = SYSTEM.state(server);
            if (held.late.isEmpty())
                return;
            long now = server.getTickCount();
            var due = new ArrayList<Late>();
            held.late.removeIf(late -> late.due() <= now && due.add(late));
            for (var late : due)
                late.work().run();
        });
    }

    public static boolean enabled()
    {
        return CHANCE > 0;
    }

    /** Whether to hold this piece of work back a tick. Always false outside jitter mode. */
    public static synchronized boolean skip()
    {
        return CHANCE > 0 && RANDOM.nextDouble() < CHANCE;
    }

    /** Runs {@code work} on the server thread now, or in jitter mode a few ticks from now. Call it on the server thread. */
    public static void later(MinecraftServer server, Runnable work)
    {
        if (CHANCE <= 0)
        {
            work.run();
            return;
        }
        int ticks;
        synchronized (Jitter.class)
        {
            ticks = RANDOM.nextInt(MOST + 1);
        }
        SYSTEM.state(server).late.add(new Late(server.getTickCount() + ticks, work));
    }

    /**
     * Runs a request from {@code sender} on the server thread now, or in jitter mode a few ticks from now as over a slow connection: never before the
     * sender's earlier requests, as a connection keeps them in order. Call it on the server thread.
     */
    public static void inOrder(MinecraftServer server, Object sender, Runnable request)
    {
        if (CHANCE <= 0)
        {
            request.run();
            return;
        }
        int ticks;
        synchronized (Jitter.class)
        {
            ticks = RANDOM.nextInt(MOST + 1);
        }
        var held = SYSTEM.state(server);
        long due = Math.max(server.getTickCount() + ticks, held.lastDue.getOrDefault(sender, 0L));
        held.lastDue.put(sender, due);
        held.late.add(new Late(due, request));
    }

    private Jitter()
    {
    }
}
