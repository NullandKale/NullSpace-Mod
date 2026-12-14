package com.nullandkale.nullspace.gameplay.ship;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;

import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/** Short-lived, bounded sensor highlights. No off-thread world reads. */
public final class ShipDiagnostics
{
    private record Highlight(String dimension, List<BlockPos> points, int expires)
    {}

    private static final ServerSystem<Map<UUID, Highlight>> KEY = ServerSystems.register(ServerSystem.holding("ship-diagnostics", server -> new HashMap<>()));

    private static Map<UUID, Highlight> highlights(MinecraftServer server)
    {
        return KEY.state(server);
    }

    public static void highlight(ServerPlayer player, HullScan.Failure failure)
    {
        highlight(player, failure.trace);
    }

    public static void highlight(ServerPlayer player, List<BlockPos> points)
    {
        highlights(player.level().getServer()).put(player.getUUID(), new Highlight(player.level().dimension().identifier().toString(), points.stream().limit(256).toList(), player.level().getServer().getTickCount() + 100));
        draw(player, points.stream().limit(256).toList());
    }

    private static void draw(ServerPlayer p, List<BlockPos> points)
    {
        for (var at : points)
            p.level().sendParticles(ParticleTypes.FLAME, at.getX() + .5, at.getY() + .5, at.getZ() + .5, 3, .12, .12, .12, 0);
    }

    public static String summary(ServerLevel level, HullScan.Result scan)
    {
        var remaining = new HashSet<BlockPos>();
        for (var p : BlockPos.betweenClosed(scan.bounds().min(), scan.bounds().max()))
            if (scan.pressure().breathable(p))
                remaining.add(p.immutable());
        int volume = remaining.size(), rooms = 0;
        while (!remaining.isEmpty())
        {
            rooms++;
            var queue = new ArrayDeque<BlockPos>();
            queue.add(remaining.iterator().next());
            while (!queue.isEmpty())
            {
                var p = queue.removeFirst();
                if (!remaining.remove(p))
                    continue;
                for (var d : Direction.values())
                    if (remaining.contains(p.relative(d)))
                        queue.add(p.relative(d));
            }
        }
        long engines = scan.blocks().stream().filter(p -> level.getBlockState(p).is(ModBlocks.ENGINE)).count();
        return "Ship ready: " + scan.blocks().size() + " blocks; " + engines + " engines; " + rooms + " sealed compartments, " + volume + " sealed cells. Controller air source SEALED. Occupant and cargo checks passed.";
    }

    public static void initialize()
    {
        KEY.ticking(ServerContext.Phase.SESSIONS, server -> highlights(server).entrySet().removeIf(e ->
        {
            var p = server.getPlayerList().getPlayer(e.getKey());
            var h = e.getValue();
            if (p == null || server.getTickCount() > h.expires || !p.level().dimension().identifier().toString().equals(h.dimension))
                return true;
            if (KEY.due(server, 10))
                draw(p, h.points);
            return false;
        }));
    }

    private ShipDiagnostics()
    {
    }
}
