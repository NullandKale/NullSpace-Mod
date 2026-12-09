package com.nullandkale.nullspace.testing;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;

/**
 * Who asks for chunks. Every load, whether a {@code getChunk} that may load, a hold or a forced chunk, adds a ticket through {@code TicketStorage.addTicket}
 * (TicketStorageRequestMixin), and this sees each one. Which chunks happen to be loaded is server-wide state that other tests and the game change between
 * any two ticks (a ship's docking list loads the hull of every vessel near it), so a test never judges it. It judges what its own code asked for:
 * {@link #loads} records the tickets added during one call, on this thread, where no other test's code runs, whatever was loaded before or after. A test
 * whose fixture must stay unloaded {@link #watch}es it and, if something loads it anyway, names who did with {@link #loader}.
 */
public final class ChunkRequests
{
    /** A chunk becomes full where a ticket's level falls to this (ChunkLevel's full chunk level). */
    private static final int FULL = 33;
    private static final ThreadLocal<List<long[]>> RECORDING = new ThreadLocal<>();
    /** Watched chunks, and the stack of the first ticket that would load each. */
    private static final Map<Long, String> WATCHED = new ConcurrentHashMap<>();
    private static final String NOT_YET = "";

    /** Called for every ticket added: where, and at what level (lower loads further). */
    public static void ticket(long key, int level)
    {
        int radius = FULL - level;
        if (radius < 0)
            return;
        int x = ChunkPos.getX(key), z = ChunkPos.getZ(key);
        var recording = RECORDING.get();
        if (recording != null)
            recording.add(new long[]{x, z, radius});
        if (WATCHED.isEmpty())
            return;
        for (var entry : WATCHED.entrySet())
            if (entry.getValue().isEmpty() && Math.max(Math.abs(ChunkPos.getX(entry.getKey()) - x), Math.abs(ChunkPos.getZ(entry.getKey()) - z)) <= radius)
            {
                var trace = new StringWriter();
                new Throwable("ticket at chunk " + x + ", " + z + " radius " + radius).printStackTrace(new PrintWriter(trace));
                entry.setValue(trace.toString());
            }
    }

    /** Whether {@code call} asked for the chunk at {@code at} to load (a ticket that makes it full), whether or not it was loaded already. */
    public static boolean loads(BlockPos at, Runnable call)
    {
        var outer = RECORDING.get();
        var mine = new ArrayList<long[]>();
        RECORDING.set(mine);
        try
        {
            call.run();
        }
        finally
        {
            RECORDING.set(outer);
            if (outer != null)
                outer.addAll(mine);
        }
        int cx = at.getX() >> 4, cz = at.getZ() >> 4;
        return mine.stream().anyMatch(t -> Math.max(Math.abs(t[0] - cx), Math.abs(t[1] - cz)) <= t[2]);
    }

    /** Notes from now on the first ticket that would load the chunk at {@code at}. */
    public static void watch(BlockPos at)
    {
        WATCHED.put(ChunkPos.pack(at), NOT_YET);
    }

    /** The stack of the first ticket that would have loaded a watched chunk, or empty. Stops watching it. */
    public static String loader(BlockPos at)
    {
        var trace = WATCHED.remove(ChunkPos.pack(at));
        return trace == null ? "" : trace;
    }

    private ChunkRequests()
    {
    }
}
