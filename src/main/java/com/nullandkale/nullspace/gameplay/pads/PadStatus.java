package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.PadRepository;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** Advisory destination status has a global read budget and never loads terrain. */
public final class PadStatus
{
    public static final int READS_PER_TICK = 2048;
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<PadStatus> KEY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("pad-status", server -> new PadStatus()));

    private record Cached(PadRegistry.Status status, int tick)
    {}

    private static final class Job
    {
        final PadRegistry.Pad pad;
        int cursor;
        boolean floor = true;

        Job(PadRegistry.Pad pad)
        {
            this.pad = pad;
        }
    }

    private final Map<String, Cached> cached = new HashMap<>();
    private final LinkedHashMap<String, Job> pending = new LinkedHashMap<>();
    private long revision = -1;
    private int lastReads;

    private static PadStatus get(MinecraftServer s)
    {
        return KEY.state(s);
    }

    /** How long an inspection's result stands before the next read inspects the pad again, in server ticks. */
    public static final int FRESH_TICKS = 40;

    /** True while a pad has an inspection result younger than {@link #FRESH_TICKS}: a read now returns it without inspecting again. */
    public static boolean fresh(MinecraftServer server, PadRegistry.Pad pad)
    {
        var s = KEY.existing(server);
        var cached = s == null || s.revision != PadRepository.get(server).revision() ? null : s.cached.get(pad.id());
        return cached != null && server.getTickCount() - cached.tick < FRESH_TICKS;
    }

    public static PadRegistry.Status status(MinecraftServer server, PadRegistry.Pad pad)
    {
        var s = get(server);
        long version = PadRepository.get(server).revision();
        if (s.revision != version)
        {
            s.cached.clear();
            s.pending.clear();
            s.revision = version;
        }
        var old = s.cached.get(pad.id());
        if (old != null && server.getTickCount() - old.tick < FRESH_TICKS)
            return old.status;
        if (s.pending.putIfAbsent(pad.id(), new Job(pad)) == null)
            com.nullandkale.nullspace.core.operations.Operations.start(server, INSPECTION, pad.id(), pad.id());
        return new PadRegistry.Status(pad, PadRegistry.State.UNKNOWN, "Inspecting destination");
    }

    public static void changed(ServerLevel level, BlockPos p)
    {
        var s = KEY.existing(level.getServer());
        if (s == null)
            return;
        var watched = new HashSet<PadRegistry.Pad>();
        for (var value : s.cached.values())
            watched.add(value.status.pad());
        for (var value : s.pending.values())
            watched.add(value.pad);
        for (var pad : watched)
        {
            if (!pad.dimension().equals(level.dimension().identifier().toString()))
                continue;
            var b = pad.bounds();
            if (p.getX() >= b.minX() - 1 && p.getX() <= b.maxX() + 1 && p.getZ() >= b.minZ() - 1 && p.getZ() <= b.maxZ() + 1 && p.getY() >= b.y() || p.equals(pad.computer()))
            {
                s.cached.remove(pad.id());
                s.pending.remove(pad.id());
            }
        }
    }

    public static int lastReads(MinecraftServer server)
    {
        return get(server).lastReads;
    }

    /** One tick of one pad's inspection, within the reads left this tick: the pad's status once it is read through, or null. */
    private PadRegistry.Status inspect(MinecraftServer server, Job job)
    {
        PadRegistry.Status result = null;
        ServerLevel level = server.getLevel(net.minecraft.resources.ResourceKey.create(net.minecraft.core.registries.Registries.DIMENSION, net.minecraft.resources.Identifier.parse(job.pad.dimension())));
        if (level == null)
        {
            result = new PadRegistry.Status(job.pad, PadRegistry.State.UNAVAILABLE, "Dimension missing");
        }
        var b = job.pad.bounds();
        if (result == null)
            lastReads++;
        if (result == null && (!level.hasChunkAt(job.pad.computer()) || !level.getBlockState(job.pad.computer()).is(PadComputers.BLOCK)))
        {
            result = new PadRegistry.Status(job.pad, level.hasChunkAt(job.pad.computer()) ? PadRegistry.State.UNAVAILABLE : PadRegistry.State.UNKNOWN, "Computer missing or terrain not loaded");
        }
        while (result == null && lastReads < READS_PER_TICK)
        {
            int width = job.floor ? b.width() + 2 : b.width(), depth = job.floor ? b.depth() + 2 : b.depth();
            if (job.cursor >= width * depth)
            {
                if (job.floor)
                {
                    job.floor = false;
                    job.cursor = 0;
                    continue;
                }
                result = new PadRegistry.Status(job.pad, PadRegistry.State.READY, "Surface, border and sky clear");
                break;
            }
            int x = b.minX() + job.cursor % width - (job.floor ? 1 : 0), z = b.minZ() + job.cursor / width - (job.floor ? 1 : 0);
            job.cursor++;
            lastReads++;
            var pos = new BlockPos(x, b.y(), z);
            if (!level.hasChunkAt(pos))
            {
                result = new PadRegistry.Status(job.pad, PadRegistry.State.UNKNOWN, "Terrain not loaded");
                break;
            }
            if (job.floor)
            {
                var state = level.getBlockState(pos);
                boolean ring = b.onRing(x, z);
                if (ring ? !state.is(Blocks.COBBLESTONE) : !PadFloor.is(state))
                {
                    result = new PadRegistry.Status(job.pad, PadRegistry.State.UNAVAILABLE, "Pad floor or border changed");
                }
            }
            else if (level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) > b.y() + 1)
                result = new PadRegistry.Status(job.pad, PadRegistry.State.OCCUPIED, "Launch column is occupied");
        }
        return result;
    }

    /**
     * A pad being read through for a launch or landing (docs/design/operations.md): its floor, border and sky, within a shared budget of reads per tick. Done
     * with the pad's state and reason; failed if the pad changed while it was read (asking again starts a new inspection). Its subject is the pad's id.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<String> INSPECTION = new com.nullandkale.nullspace.core.operations.OperationKind<>("pad-inspection", ServerContext.Phase.SESSIONS, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String id)
        {
            var s = get(server);
            var job = s.pending.get(id);
            if (job == null)
            {
                var done = s.cached.get(id);
                if (done == null)
                    operation.failed("the pad changed while it was inspected");
                else
                    operation.done(done.status().state() + ": " + done.status().detail());
                return Step.FINISHED;
            }
            if (s.lastReads >= READS_PER_TICK)
            {
                operation.waiting("this tick's reads are used up");
                return Step.WAITING;
            }
            var result = s.inspect(server, job);
            if (result == null)
            {
                operation.running("reading the pad");
                return Step.PROGRESSED;
            }
            s.cached.put(id, new Cached(result, server.getTickCount()));
            s.pending.remove(id);
            operation.done(result.state() + ": " + result.detail());
            return Step.FINISHED;
        }
    };

    /** The inspection of a pad in progress, if one is. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> inspection(MinecraftServer server, String pad)
    {
        return com.nullandkale.nullspace.core.operations.Operations.current(server, INSPECTION, pad);
    }

    public static void initialize()
    {
        // Each tick starts a new budget of reads, shared by the inspections that run after it.
        KEY.ticking(ServerContext.Phase.SESSIONS, s -> KEY.state(s).lastReads = 0);
        com.nullandkale.nullspace.core.operations.Operations.register(INSPECTION);
    }

    private PadStatus()
    {
    }
}
