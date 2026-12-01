package com.nullandkale.nullspace.gameplay.ship.structure;

import com.nullandkale.nullspace.core.mixin.EntitySectionsAccessor;
import com.nullandkale.nullspace.core.mixin.ServerLevelEntitiesAccessor;

import java.util.*;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;

/**
 * Include loaded inactive sections: the ordinary world entity getter only sees tracked sections.
 */
public final class HullEntities
{
    public static List<Entity> inBounds(ServerLevel level, HullScan.Bounds bounds)
    {
        var manager = ((ServerLevelEntitiesAccessor) level).nullspace$entities();
        var sections = ((EntitySectionsAccessor) manager).nullspace$sections();
        var result = new ArrayList<Entity>();
        var box = bounds.box();
        for (int x = (bounds.min().getX() - 2) >> 4; x <= (bounds.max().getX() + 2) >> 4; x++)
            for (int z = (bounds.min().getZ() - 2) >> 4; z <= (bounds.max().getZ() + 2) >> 4; z++)
                sections.getExistingSectionsInChunk(new ChunkPos(x, z).pack()).forEach(section -> section.getEntities().filter(entity -> !entity.isRemoved() && box.intersects(entity.getBoundingBox())).forEach(result::add));
        return result;
    }

    public static void requireLoaded(ServerLevel level, HullScan.Bounds bounds)
    {
        if (!loaded(level, bounds))
            throw new IllegalArgumentException("Ship passengers are still loading; try again shortly");
    }

    public static boolean loaded(ServerLevel level, HullScan.Bounds bounds)
    {
        var manager = ((ServerLevelEntitiesAccessor) level).nullspace$entities();
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                if (!manager.areEntitiesLoaded(new ChunkPos(x, z).pack()))
                    return false;
        return true;
    }

    /** An area to load: its level and bounds. */
    public record Area(ServerLevel level, HullScan.Bounds bounds)
    {}

    /**
     * An area's chunks and the creatures and items in them loading (docs/design/operations.md). Entities load on other threads and are only taken up between
     * ticks, so whatever needs them (a move, a rebuild, a test's next step) waits for this. The chunks are ticketed while it runs. Done once every chunk has
     * its entities. Its subject is the level and the bounds.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<Area> LOAD = new com.nullandkale.nullspace.core.operations.OperationKind<>("area-load", com.nullandkale.nullspace.core.ServerContext.Phase.SESSIONS, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(net.minecraft.server.MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, Area area)
        {
            var b = area.bounds();
            for (int x = b.min().getX() >> 4; x <= b.max().getX() >> 4; x++)
                for (int z = b.min().getZ() >> 4; z <= b.max().getZ() >> 4; z++)
                    area.level().getChunkSource().addTicketWithRadius(net.minecraft.server.level.TicketType.PORTAL, new ChunkPos(x, z), 2);
            if (loaded(area.level(), b))
            {
                operation.done("loaded");
                return Step.FINISHED;
            }
            operation.waiting("chunks and their creatures and items loading");
            return Step.WAITING;
        }
    };

    /** Loads an area: the operation loading it, started now or the one already running. It finishes at once (on its first step) if the area is loaded. */
    public static com.nullandkale.nullspace.core.operations.Operation load(ServerLevel level, HullScan.Bounds bounds)
    {
        String subject = level.dimension().identifier() + " " + bounds.min().toShortString() + " " + bounds.max().toShortString();
        return com.nullandkale.nullspace.core.operations.Operations.start(level.getServer(), LOAD, subject, new Area(level, bounds));
    }

    private HullEntities()
    {
    }
}
