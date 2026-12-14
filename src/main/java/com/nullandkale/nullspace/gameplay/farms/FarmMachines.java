package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.OperationKind;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.rocks.DroneBayBlockEntity;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;

import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerBlockEntityEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.TickTask;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.gamerules.GameRule;

/**
 * The farm system (docs/design/planet-farms.md#chunk-loading): every farm machine's record, its chunk ticket, and the operation that runs it.
 *
 * <ul>
 * <li><b>Records.</b> One per machine in the world store's {@value #SECTION} section, keyed by its place: its kind, the area its work reaches, who placed it,
 * whether its chunk loading switch is on and for whom, and whether it was working. A machine's block entity makes its record when it loads, so a machine
 * placed any way (by hand, a command, a test) has one, and breaking it removes it.</li>
 * <li><b>Work.</b> A machine works as an operation of {@link #RUN}, from when it can until it stops; the operation's outcome is the reason it stopped. The
 * system's pass, once a second, starts the operation of each machine in a loaded chunk that can work, so a machine starts again once what stopped it is
 * fixed. Nothing else ticks: a stopped machine costs a record.</li>
 * <li><b>Chunk loading.</b> While a machine works and is kept loaded it holds a ticket on the chunks of its reach, and releases it when it stops, so a
 * stopped machine's planet can go idle. In single player the host's machines are always kept loaded; on a server each player switches it on per machine, up
 * to the game rule {@link #CHUNK_LOADED_MACHINES} (5 by default), and a switched-on machine keeps running while that player is offline. A machine without
 * it works only while a player keeps its chunks loaded, as a vanilla farm does.</li>
 * <li><b>Power.</b> A generator touching the machine that is not part of a ship burns its own fuel for it ({@link #generator}).</li>
 * </ul>
 */
public final class FarmMachines
{
    public static final String SECTION = "farmMachines";

    /** The chunk-loaded machines each player may have on a server; 0 turns machine chunk loading off for players. */
    public static final GameRule<Integer> CHUNK_LOADED_MACHINES = GameRuleBuilder.forInteger(5).range(0, 1024).buildAndRegister(Identifier.parse("nullspace:chunk_loaded_machines"));

    /** Loading only: the chunks stay in memory for a laser's shots, but nothing in them ticks and they keep no dimension active. */
    public static final TicketType LOADING = Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.parse("nullspace:farm_loading"), new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING));

    /**
     * Loading and simulation: a tree farm's saplings grow by random ticks, which run in a block-ticking chunk whether or not a player is near. It keeps no
     * dimension active, so entities and block entities there stop with nobody near; the farm system moves the drones itself.
     */
    public static final TicketType SIMULATION = Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.parse("nullspace:farm_simulation"), new TicketType(TicketType.NO_TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION));

    /** The system's state on one server: the chunks each machine's ticket holds now. Tickets are never saved; the records retake them at a start. */
    private static final class State
    {
        final Map<String, Held> held = new HashMap<>();
    }

    private record Held(ServerLevel level, TicketType type, Set<ChunkPos> chunks)
    {}

    private static final ServerSystem<State> KEY = ServerSystems.register(ServerSystem.holding("farm-machines", server -> new State()));

    /** How many machines' work may go on in one tick: a shot, or a tick of a tree farm's drones, is one machine's turn. Enough for every farm on a server to fly its drones each tick. */
    private static final int TURNS = 64;

    /** A farm machine at work, from when it can work until it stops (docs/design/operations.md). Its subject is the machine's key; done says why it stopped. */
    public static final OperationKind<String> RUN = new OperationKind<>("farm-machine", ServerContext.Phase.TERRAIN, TURNS)
    {
        @Override
        protected Step step(MinecraftServer server, Operation operation, String key)
        {
            return FarmMachines.step(server, operation, key);
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            // A machine that was working when the server stopped works again; its operation retakes the ticket and waits for its chunks.
            for (var key : new TreeSet<>(records(server).keySet()))
                if (records(server).getCompoundOrEmpty(key).getBooleanOr("working", false))
                    begin(server, key);
        }

        @Override
        protected boolean gone(MinecraftServer server, Operation operation, String key)
        {
            if (records(server).contains(key))
                return false;
            release(server, key);
            return true;
        }
    };

    public static void initialize()
    {
        Operations.register(RUN);
        KEY.ticking(ServerContext.Phase.TERRAIN, FarmMachines::pass).every(20);
        KEY.onStopping(server ->
        {
            var state = KEY.existing(server);
            if (state != null)
                for (var key : new ArrayList<>(state.held.keySet()))
                    release(server, key);
        });
        // The event fires while the chunk is still being finished (its block entities are set before it is full), so the record waits for a task of its own:
        // asking for the machine's block entity then, from inside the load, waited for the very chunk being loaded and hung the server (playtest, December 6).
        // schedule, not execute: execute runs at once on the server thread.
        ServerBlockEntityEvents.BLOCK_ENTITY_LOAD.register((entity, level) ->
        {
            if (entity instanceof FarmMachine machine)
            {
                var server = level.getServer();
                var pos = entity.getBlockPos().immutable();
                server.schedule(new TickTask(server.getTickCount(), () -> known(level, pos, machine)));
            }
        });
    }

    static CompoundTag records(MinecraftServer server)
    {
        return WorldStore.get(server).section(SECTION);
    }

    /** A machine's key, the subject of its operation: its dimension and place. */
    public static String key(ServerLevel level, BlockPos pos)
    {
        return level.dimension().identifier() + "/" + pos.getX() + "/" + pos.getY() + "/" + pos.getZ();
    }

    /** The record of the machine at a place, or an empty tag. */
    public static CompoundTag record(ServerLevel level, BlockPos pos)
    {
        return records(level.getServer()).getCompoundOrEmpty(key(level, pos));
    }

    /** Makes sure a machine that has loaded has its record, as its block entity has it (a machine placed by a command or a test included). */
    static void known(ServerLevel level, BlockPos pos, FarmMachine machine)
    {
        // Only a chunk that is loaded and full: this never loads or waits for one (a chunk that unloaded again loads the machine again later).
        var chunk = level.getChunkSource().getChunkNow(SectionPos.blockToSectionCoord(pos.getX()), SectionPos.blockToSectionCoord(pos.getZ()));
        if (chunk == null || !(chunk.getBlockEntity(pos) instanceof FarmMachine present) || present != machine)
            return;
        var records = records(level.getServer());
        String key = key(level, pos);
        var record = records.getCompoundOrEmpty(key);
        // A tree farm's reach is its ring, found after it loads and changed when the ring is rebuilt; what changed is saved.
        boolean changed = !records.contains(key) || !Arrays.equals(record.getIntArray("reach").orElse(null), machine.reach()) || !record.getStringOr("ownerName", "").equals(machine.ownerName());
        if (!changed)
            return;
        record.putString("dimension", level.dimension().identifier().toString());
        record.putLong("pos", pos.asLong());
        record.putString("kind", machine.kind());
        record.putIntArray("reach", machine.reach());
        record.putString("ownerName", machine.ownerName());
        records.put(key, record);
        WorldStore.get(level.getServer()).requestSave();
    }

    /** A player placed a machine: it is theirs, which in single player keeps the host's machines loaded. */
    public static void placed(ServerLevel level, BlockPos pos, UUID owner, String name)
    {
        if (level.getBlockEntity(pos) instanceof FarmMachine machine)
        {
            machine.owner(owner, name);
            known(level, pos, machine);
        }
    }

    /** A machine was broken or replaced: its ticket goes, its record goes, and its switch's place is free for its player. */
    public static void removed(ServerLevel level, BlockPos pos)
    {
        var server = level.getServer();
        String key = key(level, pos);
        release(server, key);
        if (records(server).contains(key))
        {
            records(server).remove(key);
            WorldStore.get(server).requestSave();
        }
    }

    /** Starts a machine's work, or returns the operation already at it; marks it working, so a restart takes it up again. */
    public static Operation begin(MinecraftServer server, String key)
    {
        var record = records(server).getCompoundOrEmpty(key);
        if (!record.getBooleanOr("working", false))
        {
            record.putBoolean("working", true);
            WorldStore.get(server).requestSave();
        }
        return Operations.start(server, RUN, key, key);
    }

    /** Starts the work of the machine at a place now, as the pass would: its record made if it has none yet, and the operation started or returned. */
    public static Optional<Operation> start(ServerLevel level, BlockPos pos)
    {
        if (!(level.getBlockEntity(pos) instanceof FarmMachine machine))
            return Optional.empty();
        known(level, pos, machine);
        return Optional.of(begin(level.getServer(), key(level, pos)));
    }

    /** The operation working the machine at a place, if it is working. */
    public static Optional<Operation> running(ServerLevel level, BlockPos pos)
    {
        return Operations.current(level.getServer(), RUN, key(level, pos));
    }

    /** The system's pass, once a second: starts each machine in a loaded chunk that can work and is not working, and forgets machines that are gone. */
    private static void pass(MinecraftServer server)
    {
        var records = records(server);
        for (var key : new ArrayList<>(records.keySet()))
        {
            var record = records.getCompoundOrEmpty(key);
            var level = level(server, record);
            if (level == null)
                continue;
            var pos = BlockPos.of(record.getLongOr("pos", 0));
            if (!level.hasChunkAt(pos))
                continue;
            if (!(level.getBlockEntity(pos) instanceof FarmMachine machine))
            {
                removed(level, pos);
                continue;
            }
            if (Operations.current(server, RUN, key).isEmpty())
            {
                boolean ready = machine.problem(level) == null;
                // What it found (a tree farm's ring) goes into its record, which the pad computer reads to refuse a farm's ring.
                known(level, pos, machine);
                if (ready && loaded(level, machine.reach()))
                    begin(server, key);
            }
        }
    }

    private static OperationKind.Step step(MinecraftServer server, Operation operation, String key)
    {
        var record = records(server).getCompoundOrEmpty(key);
        var level = level(server, record);
        if (level == null)
            return stop(server, operation, key, null, null, null, "its dimension is gone");
        var pos = BlockPos.of(record.getLongOr("pos", 0));
        if (level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof FarmMachine present)
            known(level, pos, present);
        int[] reach = record.getIntArray("reach").orElse(new int[]{pos.getX(), pos.getZ(), pos.getX(), pos.getZ()});
        boolean kept = keptLoaded(server, record);
        if (kept)
            hold(server, key, level, ticketOf(record), reach);
        else
            release(server, key);
        if (!loaded(level, reach))
        {
            if (!kept)
                return stop(server, operation, key, level, level.hasChunkAt(pos) && level.getBlockEntity(pos) instanceof FarmMachine idle ? idle : null, FarmStop.NOBODY_NEAR, FarmStop.NOBODY_NEAR.text());
            operation.waiting("its chunks loading");
            return OperationKind.Step.WAITING;
        }
        if (!(level.getBlockEntity(pos) instanceof FarmMachine machine))
        {
            removed(level, pos);
            operation.done("the machine is gone");
            return OperationKind.Step.FINISHED;
        }
        var problem = machine.problem(level);
        known(level, pos, machine);
        if (problem != null)
            return stop(server, operation, key, level, machine, problem, problem.text());
        if (!machine.due(level.getGameTime()))
        {
            if (machine.status() != FarmStop.GROWING)
                machine.status(FarmStop.WORKING);
            operation.waiting("its next piece of work");
            return OperationKind.Step.WAITING;
        }
        problem = machine.work(level);
        if (problem != null && problem.stops())
            return stop(server, operation, key, level, machine, problem, problem.text());
        machine.status(problem == null ? FarmStop.WORKING : problem);
        if (problem != null)
        {
            operation.waiting(problem.text());
            return OperationKind.Step.WAITING;
        }
        operation.running("working");
        return OperationKind.Step.PROGRESSED;
    }

    /** Ends a machine's work: its ticket goes, it is no longer working, what it had out comes home, and its screen and the operation say why. */
    private static OperationKind.Step stop(MinecraftServer server, Operation operation, String key, ServerLevel level, FarmMachine machine, FarmStop reason, String why)
    {
        release(server, key);
        var record = records(server).getCompoundOrEmpty(key);
        if (record.getBooleanOr("working", false))
        {
            record.putBoolean("working", false);
            WorldStore.get(server).requestSave();
        }
        if (machine != null)
            machine.stopped(level);
        if (machine != null && reason != null)
            machine.status(reason);
        operation.done(why);
        return OperationKind.Step.FINISHED;
    }

    /** The ticket a machine's kind holds, read from its record so it is known while the machine's own chunk is not loaded. */
    private static TicketType ticketOf(CompoundTag record)
    {
        return record.getStringOr("kind", "").equals(TreeFarmBlockEntity.KIND) ? SIMULATION : LOADING;
    }

    /** A loading ticket at the full chunk level is enough to keep a chunk; random ticks need one level more, so a simulation ticket reaches a block further. */
    private static int radius(TicketType type)
    {
        return type.doesSimulate() ? 1 : 0;
    }

    private static ServerLevel level(MinecraftServer server, CompoundTag record)
    {
        String dimension = record.getStringOr("dimension", "");
        if (dimension.isEmpty())
            return null;
        try
        {
            return WorldStore.level(server, dimension);
        }
        catch (IllegalArgumentException missing)
        {
            return null;
        }
    }

    /** Whether every chunk of a block area is loaded. */
    static boolean loaded(ServerLevel level, int[] reach)
    {
        for (var chunk : FarmArea.chunks(reach))
            if (!level.hasChunk(chunk.x(), chunk.z()))
                return false;
        return true;
    }

    private static void hold(MinecraftServer server, String key, ServerLevel level, TicketType type, int[] reach)
    {
        var state = KEY.state(server);
        var held = state.held.get(key);
        var chunks = FarmArea.chunks(reach);
        if (held != null && held.level == level && held.type == type && held.chunks.equals(chunks))
            return;
        release(server, key);
        for (var chunk : chunks)
            level.getChunkSource().addTicketWithRadius(type, chunk, radius(type));
        state.held.put(key, new Held(level, type, chunks));
    }

    private static void release(MinecraftServer server, String key)
    {
        var state = KEY.existing(server);
        if (state == null)
            return;
        var held = state.held.remove(key);
        if (held != null)
            for (var chunk : held.chunks)
                held.level.getChunkSource().removeTicketWithRadius(held.type, chunk, radius(held.type));
    }

    /** The chunks the machine at a place holds a ticket on now, and the ticket's type; empty when it holds none. For the farm tests. */
    public static Set<ChunkPos> ticketed(ServerLevel level, BlockPos pos)
    {
        var state = KEY.existing(level.getServer());
        var held = state == null ? null : state.held.get(key(level, pos));
        return held == null ? Set.of() : Set.copyOf(held.chunks);
    }

    /** The limit of chunk-loaded machines per player on this server. */
    public static int limit(MinecraftServer server)
    {
        return server.getGameRules().get(CHUNK_LOADED_MACHINES);
    }

    /** Whether the host of a single player world placed it: their machines are always kept loaded. */
    static boolean host(MinecraftServer server, CompoundTag record)
    {
        String name = record.getStringOr("ownerName", "");
        return !name.isEmpty() && !server.isDedicatedServer() && server.isSingleplayerOwner(new NameAndId(new UUID(0, 0), name));
    }

    /** Whether a machine's chunks are kept loaded while it works: the host's in single player, or switched on within its player's limit. */
    public static boolean keptLoaded(MinecraftServer server, CompoundTag record)
    {
        if (host(server, record))
            return true;
        String loader = record.getStringOr("loader", "");
        if (loader.isEmpty())
            return false;
        // A lowered limit keeps the player's earliest switches; the rest keep their switch on but load nothing until there is room.
        var mine = loadedBy(server, loader);
        int rank = mine.indexOf(record);
        return rank >= 0 && rank < limit(server);
    }

    /** The machines a player has switched chunk loading on for, earliest first. */
    static List<CompoundTag> loadedBy(MinecraftServer server, String player)
    {
        var records = records(server);
        return records.keySet().stream().sorted().map(records::getCompoundOrEmpty).filter(r -> r.getStringOr("loader", "").equals(player)).sorted(Comparator.comparingLong(r -> r.getLongOr("since", 0))).toList();
    }

    /** What the switch of a machine is, for its screen: 0 off, 1 on and loaded, 2 on but past the limit, 3 always on (the host's, in single player). */
    public static int switchState(MinecraftServer server, CompoundTag record)
    {
        if (host(server, record))
            return 3;
        if (record.getStringOr("loader", "").isEmpty())
            return 0;
        return keptLoaded(server, record) ? 1 : 2;
    }

    /** How many machines a player has switched chunk loading on for. */
    public static int loadedCount(MinecraftServer server, UUID player)
    {
        return loadedBy(server, player.toString()).size();
    }

    /**
     * Turns a machine's chunk loading switch on or off for a player, and says what happened. Switching it on counts against that player and is refused at the
     * limit, naming their loaded machines and where they are; switching it off frees the place.
     */
    public static String toggle(ServerLevel level, BlockPos pos, UUID player, String name)
    {
        var server = level.getServer();
        String key = key(level, pos);
        if (!(level.getBlockEntity(pos) instanceof FarmMachine machine))
            return "There is no farm machine here";
        known(level, pos, machine);
        var record = records(server).getCompoundOrEmpty(key);
        if (host(server, record))
            return "Single player: your machines always keep running while you are away";
        String loader = record.getStringOr("loader", "");
        if (!loader.isEmpty())
        {
            record.remove("loader");
            record.remove("loaderName");
            record.remove("since");
            WorldStore.get(server).requestSave();
            return loader.equals(player.toString()) ? "Chunk loading off: it runs only while someone is near" : "Chunk loading off (it was on for " + record.getStringOr("loaderName", "another player") + ")";
        }
        int limit = limit(server);
        var mine = loadedBy(server, player.toString());
        if (limit == 0)
            return "Machine chunk loading is off on this server";
        if (mine.size() >= limit)
        {
            var places = new ArrayList<String>();
            for (var other : mine)
                places.add(describe(server, other));
            return "You keep " + mine.size() + " machines loaded, the limit here. Switch one off first: " + String.join("; ", places);
        }
        record.putString("loader", player.toString());
        record.putString("loaderName", name);
        record.putLong("since", level.getGameTime());
        WorldStore.get(server).requestSave();
        NullSpace.LOGGER.info("Chunk loading on for the {} at {} by {}", record.getStringOr("kind", "machine"), key, name);
        return "Chunk loading on: it keeps running while you are away (" + (mine.size() + 1) + " of " + limit + ")";
    }

    /** A machine and where it is, for the list a refused switch shows. */
    private static String describe(MinecraftServer server, CompoundTag record)
    {
        var pos = BlockPos.of(record.getLongOr("pos", 0));
        var level = level(server, record);
        String place = level == null ? record.getStringOr("dimension", "?") : Objects.requireNonNullElse(PlanetSurfaces.address(level), record.getStringOr("dimension", "?"));
        String kind = switch (record.getStringOr("kind", "machine"))
        {
            case "mining_laser" -> "Mining Laser";
            case TreeFarmBlockEntity.KIND -> "Tree Farm";
            case DroneBayBlockEntity.KIND -> "Drone Bay";
            default -> record.getStringOr("kind", "machine");
        };
        return kind + " at " + pos.getX() + " " + pos.getY() + " " + pos.getZ() + " on " + place;
    }

    /** Whether a pad's ring is a Tree Farm's: the pad computer refuses to register it, as a farm refuses a registered pad's ring. */
    public static boolean farmRing(ServerLevel level, PadScanner.Pad pad)
    {
        String dimension = level.dimension().identifier().toString();
        var records = records(level.getServer());
        for (var key : records.keySet())
        {
            var record = records.getCompoundOrEmpty(key);
            if (!record.getStringOr("kind", "").equals(TreeFarmBlockEntity.KIND) || !record.getStringOr("dimension", "").equals(dimension))
                continue;
            int[] reach = record.getIntArray("reach").orElse(new int[0]);
            int y = BlockPos.of(record.getLongOr("pos", 0)).getY() - 1;
            // The farm's reach is its ring and floor; a pad's bounds are its floor, so the pad ring is the bounds and one block round them.
            if (reach.length == 4 && y == pad.y() && reach[0] <= pad.maxX() + 1 && reach[2] >= pad.minX() - 1 && reach[1] <= pad.maxZ() + 1 && reach[3] >= pad.minZ() - 1)
                return true;
        }
        return false;
    }

    /** Whether a place is aboard a ship or station (a hab is ground for a farm). */
    public static boolean aboard(ServerLevel level, BlockPos pos)
    {
        var vessel = WorldStore.get(level.getServer()).at(level, pos);
        return vessel != null && !vessel.getBooleanOr("hab", false);
    }

    /** The bounds of every ship, station and hab that reaches into a laser's slab, other than a hab the laser stands in. */
    public static List<HullScan.Bounds> vessels(ServerLevel level, BlockPos laser, int reach, int bottom, int top)
    {
        String dimension = level.dimension().identifier().toString();
        var found = new ArrayList<HullScan.Bounds>();
        var ships = WorldStore.get(level.getServer()).ships();
        for (int i = 0; i < ships.size(); i++)
        {
            if (!(ships.get(i) instanceof CompoundTag ship) || !ship.getStringOr("dimension", "").equals(dimension))
                continue;
            var bounds = WorldStore.bounds(ship);
            if (bounds.max().getX() < laser.getX() - reach || bounds.min().getX() > laser.getX() + reach || bounds.max().getZ() < laser.getZ() - reach || bounds.min().getZ() > laser.getZ() + reach || bounds.max().getY() < bottom || bounds.min().getY() > top)
                continue;
            if (ship.getBooleanOr("hab", false) && bounds.contains(laser))
                continue;
            found.add(bounds);
        }
        return found;
    }

    /**
     * A generator touching a machine that is not part of a ship or station (theirs burn for them; a hab is ground, as for the machine): one with at least
     * {@code fuel} left if there is one,
     * otherwise any, so the machine can say it is out of fuel; null with none touching it. The chest above is never a generator's place.
     */
    public static MachineBlockEntity generator(ServerLevel level, BlockPos pos, int fuel)
    {
        MachineBlockEntity any = null;
        for (var direction : Direction.values())
        {
            if (direction == Direction.UP)
                continue;
            var at = pos.relative(direction);
            if (level.getBlockEntity(at) instanceof MachineBlockEntity machine && machine.generator() && !aboard(level, at))
            {
                if (machine.available() >= fuel)
                    return machine;
                if (any == null)
                    any = machine;
            }
        }
        return any;
    }

    /**
     * What a machine block that is not part of a ship says on its screen: a generator touching a farm machine burns for it (with or without the fuel it needs);
     * any other machine needs a ship.
     */
    public static String groundStatus(ServerLevel level, BlockPos pos, MachineBlockEntity machine)
    {
        if (machine.generator())
            for (var direction : Direction.values())
                if (direction != Direction.DOWN && level.getBlockEntity(pos.relative(direction)) instanceof FarmMachine)
                    return machine.available() > 0 ? "Powering the farm machine beside it" : "Load fuel to power the farm machine beside it";
        return "Connect this block to a ship controller on a registered pad";
    }

    private FarmMachines()
    {
    }
}
