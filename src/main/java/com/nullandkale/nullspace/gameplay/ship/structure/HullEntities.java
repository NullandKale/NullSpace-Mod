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
        return inBox(level, Entity.class, bounds.box());
    }

    /**
     * The entities of a class whose boxes meet {@code box}, in every loaded section. {@code level.getEntitiesOfClass} misses a chunk loaded this tick: its
     * sections become visible to that getter only when the chunk's promotion runs on the main thread later, which on a slow machine (a CI runner) is after
     * the work that loaded it. Work that builds and fills an area in one tick (a start's ship, its suit stand and frames) looks here.
     */
    public static <T extends Entity> List<T> inBox(ServerLevel level, Class<T> type, net.minecraft.world.phys.AABB box)
    {
        var manager = ((ServerLevelEntitiesAccessor) level).nullspace$entities();
        var sections = ((EntitySectionsAccessor) manager).nullspace$sections();
        var result = new ArrayList<T>();
        for (int x = ((int) Math.floor(box.minX) - 2) >> 4; x <= ((int) Math.floor(box.maxX) + 2) >> 4; x++)
            for (int z = ((int) Math.floor(box.minZ) - 2) >> 4; z <= ((int) Math.floor(box.maxZ) + 2) >> 4; z++)
                sections.getExistingSectionsInChunk(new ChunkPos(x, z).pack()).forEach(section -> section.getEntities().filter(entity -> type.isInstance(entity) && !entity.isRemoved() && box.intersects(entity.getBoundingBox())).map(type::cast).forEach(result::add));
        return result;
    }

    /**
     * The loaded entity with this id, hidden or not, or null. {@code level.getEntity(uuid)} knows only the visible ones, so an entity added to a chunk loaded
     * this tick (a restored passenger, a mount teleported aboard) is not found there until the chunk's promotion runs: the level still knows its id, and the
     * sections are searched for it.
     */
    public static Entity byId(ServerLevel level, UUID id)
    {
        var manager = ((ServerLevelEntitiesAccessor) level).nullspace$entities();
        if (!manager.isLoaded(id))
            return null;
        var visible = level.getEntity(id);
        if (visible != null)
            return visible;
        var sections = ((EntitySectionsAccessor) manager).nullspace$sections();
        var chunks = sections.getAllChunksWithExistingSections().iterator();
        while (chunks.hasNext())
        {
            var found = sections.getExistingSectionsInChunk(chunks.nextLong()).flatMap(section -> section.getEntities()).filter(entity -> !entity.isRemoved() && entity.getUUID().equals(id)).findFirst();
            if (found.isPresent())
                return found.get();
        }
        return null;
    }

    /** Whether the entity is in the level now, hidden or not: added and not removed. The check after adding one, which {@code getEntity(uuid) == entity} is not for a chunk loaded this tick. */
    public static boolean registered(ServerLevel level, Entity entity)
    {
        return !entity.isRemoved() && byId(level, entity.getUUID()) == entity;
    }

    /** Thrown by work that needs an area's creatures and items before they have loaded; the work has already said it needs the load ({@link #ready}). */
    public static final class StillLoading extends com.nullandkale.nullspace.core.operations.NotReady
    {
        StillLoading()
        {
            this("The area's creatures and items are loading");
        }

        StillLoading(String message)
        {
            super(message);
        }
    }

    /**
     * For work that reads only an area's blocks (a hull's shape, a shot's path, a pad's ship): throws {@link StillLoading}, having said the work needs the
     * area's load, if a chunk of it has no blocks loaded yet. Its creatures and items need not have loaded: those of a chunk loaded this tick are only taken
     * up after its promotion, and work that builds there and reads it back in the same tick (a test, a start) would otherwise always wait.
     */
    public static void requireBlocks(ServerLevel level, HullScan.Bounds bounds)
    {
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                if (!level.hasChunk(x, z))
                {
                    com.nullandkale.nullspace.core.operations.Operations.needs(load(level, bounds));
                    throw new StillLoading("The area is loading");
                }
    }

    /** As {@link #ready}, throwing {@link StillLoading} if the area is not loaded yet. */
    public static void requireLoaded(ServerLevel level, HullScan.Bounds bounds)
    {
        if (!ready(level, bounds))
            throw new StillLoading();
    }

    /**
     * Whether an area's creatures and items are loaded. If not, starts loading it and says the work running now needs that load
     * ({@link com.nullandkale.nullspace.core.operations.Operations#needs}): an operation whose step asks waits for the load instead of asking again each
     * tick, and a request collecting what it needs runs again when the area has loaded.
     */
    public static boolean ready(ServerLevel level, HullScan.Bounds bounds)
    {
        if (loaded(level, bounds))
            return true;
        com.nullandkale.nullspace.core.operations.Operations.needs(load(level, bounds));
        return false;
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

    /**
     * The ticket an area load holds its chunks with: no timeout, so a load that waits a long time on a busy machine keeps its chunks, and removed when the
     * load ends. It loads and simulates the chunks (entities only load in a simulated chunk) and keeps their level active, as a portal's ticket does.
     */
    private static final net.minecraft.server.level.TicketType TICKET = net.minecraft.core.Registry.register(net.minecraft.core.registries.BuiltInRegistries.TICKET_TYPE, net.minecraft.resources.Identifier.parse("nullspace:area_load"), new net.minecraft.server.level.TicketType(net.minecraft.server.level.TicketType.NO_TIMEOUT, net.minecraft.server.level.TicketType.FLAG_LOADING | net.minecraft.server.level.TicketType.FLAG_SIMULATION | net.minecraft.server.level.TicketType.FLAG_KEEP_DIMENSION_ACTIVE));

    /** The chunks the running loads of one server hold, counted per level and chunk: loads that share a chunk keep its ticket until the last is done. */
    private static final class Held
    {
        final Map<ServerLevel, Map<Long, Integer>> chunks = new HashMap<>();
        final Set<com.nullandkale.nullspace.core.operations.Operation> holding = Collections.newSetFromMap(new IdentityHashMap<>());
    }

    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Held> HELD = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("area-load-tickets", server -> new Held()));

    /** Which level each entity manager belongs to, for the event that it has taken up loaded entities (see EntityLoadsMixin). */
    private static final Map<Object, java.lang.ref.WeakReference<ServerLevel>> LEVELS = Collections.synchronizedMap(new WeakHashMap<>());

    /** An area to load: its level and bounds. */
    public record Area(ServerLevel level, HullScan.Bounds bounds)
    {}

    /**
     * An area's chunks and the creatures and items in them loading (docs/design/operations.md). Entities load on other threads and are only taken up between
     * ticks, so whatever needs them (a move, a rebuild, a test's next step) waits for this. Its chunks are held with {@link #TICKET} from the start until it
     * ends. It is not stepped while it waits: the level wakes it when it takes up loaded entities ({@link #entitiesTakenUp}), and it is done once every chunk
     * has its entities. Its subject is the level and the bounds.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<Area> LOAD = new com.nullandkale.nullspace.core.operations.OperationKind<>("area-load", com.nullandkale.nullspace.core.ServerContext.Phase.SESSIONS, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(net.minecraft.server.MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, Area area)
        {
            if (loaded(area.level(), area.bounds()))
            {
                operation.done("loaded");
                return Step.FINISHED;
            }
            operation.sleep("chunks and their creatures and items loading");
            return Step.WAITING;
        }
    };

    /** Loads an area: the operation loading it, started now or the one already running. It finishes on its first step if the area is loaded. */
    public static com.nullandkale.nullspace.core.operations.Operation load(ServerLevel level, HullScan.Bounds bounds)
    {
        String subject = level.dimension().identifier() + " " + bounds.min().toShortString() + " " + bounds.max().toShortString();
        var operation = com.nullandkale.nullspace.core.operations.Operations.start(level.getServer(), LOAD, subject, new Area(level, bounds));
        var held = HELD.state(level.getServer());
        if (!operation.finished() && held.holding.add(operation))
        {
            LEVELS.put(((ServerLevelEntitiesAccessor) level).nullspace$entities(), new java.lang.ref.WeakReference<>(level));
            hold(held, level, bounds, 1);
            com.nullandkale.nullspace.core.operations.Operations.whenFinished(operation, done ->
            {
                held.holding.remove(done);
                hold(held, level, bounds, -1);
            });
        }
        return operation;
    }

    private static void hold(Held held, ServerLevel level, HullScan.Bounds bounds, int change)
    {
        var counts = held.chunks.computeIfAbsent(level, l -> new HashMap<>());
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
            {
                var chunk = new ChunkPos(x, z);
                int now = counts.merge(chunk.pack(), change, Integer::sum);
                if (change > 0 && now == change)
                    level.getChunkSource().addTicketWithRadius(TICKET, chunk, 2);
                else if (now <= 0)
                {
                    counts.remove(chunk.pack());
                    level.getChunkSource().removeTicketWithRadius(TICKET, chunk, 2);
                }
            }
        if (counts.isEmpty())
        {
            held.chunks.remove(level);
            LEVELS.remove(((ServerLevelEntitiesAccessor) level).nullspace$entities());
        }
    }

    /**
     * The event that a level has taken up entities that finished loading (called on the server thread by EntityLoadsMixin): wakes that level's area loads
     * so each looks once whether it is complete.
     */
    public static void entitiesTakenUp(Object manager)
    {
        var owner = LEVELS.get(manager);
        var level = owner == null ? null : owner.get();
        if (level == null)
            return;
        for (var operation : com.nullandkale.nullspace.core.operations.Operations.unfinished(level.getServer(), LOAD))
            if (operation.asleep() && operation.<Area>job().level() == level)
                operation.wake();
    }

    private HullEntities()
    {
    }
}
