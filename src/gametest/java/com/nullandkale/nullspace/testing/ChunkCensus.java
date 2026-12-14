package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ChunkHolds;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.testing.mixin.ChunkMapAccessor;
import com.nullandkale.nullspace.testing.mixin.ServerChunkCacheAccessor;
import com.nullandkale.nullspace.testing.mixin.TicketAccessor;
import com.nullandkale.nullspace.testing.mixin.TicketStorageAccessor;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ChunkLevel;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.Ticket;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * What keeps a test server's chunks loaded, logged when each class ends (NULLSPACE_CHUNKS): for each level with chunks, how many it holds and how many
 * of those are whole chunks, its players, and for each kind of ticket how many there are and about how many chunks they make whole (a ticket of radius
 * r makes a square of 2r + 1 a side whole; overlaps are counted twice). A whole chunk keeps a ring of partly generated ones round it, which is most of a
 * server's heap when its whole chunks lie in many small islands. Holds and portal tickets, which time out unless renewed, are told by the fewest and
 * most ticks they have left and by the vessels they stand on (kind, name, dock state), so a renewing writer can be found.
 */
public final class ChunkCensus
{
    public static void log(MinecraftServer server, String after)
    {
        int full = ChunkLevel.byStatus(FullChunkStatus.FULL);
        var line = new StringBuilder("NULLSPACE_CHUNKS after ").append(after).append(':');
        for (var level : server.getAllLevels())
        {
            var holders = ((ChunkMapAccessor) level.getChunkSource().chunkMap).nullspace$holders();
            if (holders.isEmpty())
                continue;
            int whole = 0;
            for (var holder : holders.values())
                if (holder.getLatestChunk() instanceof LevelChunk)
                    whole++;
            var tickets = ((TicketStorageAccessor) ((ServerChunkCacheAccessor) level.getChunkSource()).nullspace$ticketStorage()).nullspace$tickets();
            Map<String, long[]> kinds = new TreeMap<>();
            for (var list : tickets.values())
                for (var ticket : list)
                {
                    var counts = kinds.computeIfAbsent(String.valueOf(BuiltInRegistries.TICKET_TYPE.getKey(ticket.getType())), k -> new long[2]);
                    counts[0]++;
                    int radius = full - ticket.getTicketLevel();
                    if (radius >= 0)
                        counts[1] += (2L * radius + 1) * (2L * radius + 1);
                }
            var portals = portals(server, level, tickets);
            line.append(" | ").append(level.dimension().identifier()).append(": ").append(holders.size()).append(" chunks, ").append(whole).append(" whole, ").append(level.players().size()).append(" players;");
            kinds.forEach((kind, counts) -> line.append(' ').append(kind).append('=').append(counts[0]).append(" (").append(counts[1]).append(" whole)"));
            if (!portals.isEmpty())
                line.append(" holds on ").append(portals);
        }
        NullSpace.LOGGER.info(line.toString());
    }

    /** The holds and portal tickets of a level by the vessel they stand on, the most first, and the fewest and most ticks they have left. */
    private static String portals(MinecraftServer server, ServerLevel level, Long2ObjectOpenHashMap<List<Ticket>> tickets)
    {
        var store = WorldStore.existing(server);
        Map<Long, String> owners = new HashMap<>();
        if (store != null)
            for (var tag : store.ships())
            {
                var ship = (CompoundTag) tag;
                if (!ship.getStringOr("dimension", "").equals(level.dimension().identifier().toString()))
                    continue;
                var bounds = WorldStore.bounds(ship);
                var dock = ship.getCompoundOrEmpty("dock");
                String label = ship.getStringOr("kind", "ship") + " '" + ship.getStringOr("home", ship.getStringOr("name", "?")) + "'" + (ship.contains("dock") ? " dock " + dock.getStringOr("state", "?") : "") + (ship.getCompoundOrEmpty("dockLinks").isEmpty() ? "" : " berth") + (ship.contains("stationBuild") ? " building" : "");
                for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
                    for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                        owners.putIfAbsent(ChunkPos.pack(x, z), label);
            }
        Map<String, Integer> counts = new HashMap<>();
        long fewest = Long.MAX_VALUE, most = Long.MIN_VALUE;
        for (var entry : tickets.long2ObjectEntrySet())
            for (var ticket : entry.getValue())
                if (ticket.getType() == TicketType.PORTAL || ticket.getType() == ChunkHolds.HOLD)
                {
                    counts.merge(owners.getOrDefault(entry.getLongKey(), "no vessel"), 1, Integer::sum);
                    long left = ((TicketAccessor) ticket).nullspace$ticksLeft();
                    fewest = Math.min(fewest, left);
                    most = Math.max(most, left);
                }
        if (counts.isEmpty())
            return "";
        var out = new StringBuilder("(ticks left " + fewest + ".." + most + "):");
        counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(8).forEach(e -> out.append(' ').append(e.getValue()).append(' ').append(e.getKey()).append(';'));
        return out.toString();
    }

    private ChunkCensus()
    {
    }
}
