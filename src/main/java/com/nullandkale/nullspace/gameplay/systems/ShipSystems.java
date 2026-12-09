package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationService;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.air.SpatialAir;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;

/**
 * Ship-owned state is included in the existing before/after transfer journal. A ship gets powered
 * systems and finite air once a generator and an Air Supply are connected.
 */
public final class ShipSystems
{
    static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<String, ShipRuntime>> KEY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.<Map<String, ShipRuntime>>holding("ship-systems", server -> new java.util.HashMap<>())).workers(1, Thread.MIN_PRIORITY, com.nullandkale.nullspace.core.systems.ServerSystem.Shutdown.CANCEL);

    static Map<String, ShipRuntime> live(MinecraftServer server)
    {
        return KEY.state(server);
    }

    public static void edited(MinecraftServer server, ShipRepository.Change change)
    {
        if (!change.fields().contains("systems") && !change.fields().contains("base") && !change.fields().contains("dimension"))
            return;
        var runtimes = KEY.existing(server);
        var r = runtimes == null ? null : runtimes.get(change.ship().value());
        if (r != null)
            r.source = null;
    }

    public static void replaced(MinecraftServer server)
    {
        var runtimes = KEY.existing(server);
        if (runtimes == null)
            return;
        // Only the vessels the replacement changed start over. A record the replacement left alone keeps its object (ShipRepository.replace), and
        // resetting every vessel at every launch anywhere dropped other ships' door commands and controller state mid-operation.
        var current = new java.util.IdentityHashMap<CompoundTag, Boolean>();
        var store = com.nullandkale.nullspace.core.save.WorldStore.existing(server);
        if (store != null)
            for (Tag t : store.ships())
                current.put((CompoundTag) t, Boolean.TRUE);
        for (var r : runtimes.values())
            if (r.source == null || !current.containsKey(r.source))
            {
                r.doors.clear();
                r.commander = null;
                r.commandController = null;
                r.dirty = true;
                r.power = null;
            }
    }

    /** Whether vessels' air takes a step this server tick (it steps on the ship systems' clock, every fifth tick; see AirSystem.tick). */
    public static boolean airStepsNow(net.minecraft.server.MinecraftServer server)
    {
        return KEY.due(server, 5);
    }

    public static boolean enabled(CompoundTag ship)
    {
        return ship != null && ship.contains("systems");
    }

    public static int deviceEnergy(CompoundTag ship, BlockPos pos)
    {
        long local = pos.subtract(WorldStore.pos(ship, "base")).asLong();
        return state(ship).getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getLongOr("position", Long.MIN_VALUE) == local).mapToInt(d -> d.getIntOr("energy", 0)).sum();
    }

    public static String deviceId(CompoundTag ship, BlockPos pos)
    {
        long local = pos.subtract(WorldStore.pos(ship, "base")).asLong();
        return state(ship).getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getLongOr("position", Long.MIN_VALUE) == local).map(d -> d.getStringOr("id", "")).findFirst().orElse("");
    }

    public static void setEnabled(ServerLevel level, CompoundTag ship, BlockPos pos, boolean enabled)
    {
        for (var tag : state(ship).getListOrEmpty("devices"))
        {
            var d = (CompoundTag) tag;
            if (d.getLongOr("position", Long.MIN_VALUE) == pos.subtract(WorldStore.pos(ship, "base")).asLong())
                d.putBoolean("enabled", enabled);
        }
        var r = runtime(level, ship);
        r.power = null;
        r.revision++;
        WorldStore.get(level.getServer()).requestSave();
    }

    public static Set<BlockPos> connected(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship))
            return ShipTopology.discover(level, ship);
        var r = runtime(level, ship);
        if (r.dirty)
            rebuild(level, ship, r, false);
        return r.blocks;
    }

    /** Re-read a vessel after its terrain has been loaded, preserving saved device and air state. */
    public static void loaded(ServerLevel level, CompoundTag ship)
    {
        var r = runtime(level, ship);
        r.dirty = true;
        r.power = null;
    }

    public static List<BlockPos> equipment(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship))
            return connected(level, ship).stream().filter(p -> DeviceInventory.device(level.getBlockState(p).getBlock())).sorted(Comparator.comparingLong(BlockPos::asLong)).toList();
        var r = runtime(level, ship);
        if (r.dirty)
            rebuild(level, ship, r, false);
        return r.equipment;
    }

    /** The vessel's salvage and security turrets, as its systems found them; none before its systems are set up. */
    public static List<BlockPos> turrets(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship))
            return List.of();
        var r = runtime(level, ship);
        if (r.dirty)
            rebuild(level, ship, r, false);
        return r.turrets;
    }

    /** The trunk cores of the vessel's golden apple trees, as its systems found them; none before its systems are set up. */
    public static List<BlockPos> trees(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship))
            return List.of();
        var r = runtime(level, ship);
        if (r.dirty)
            rebuild(level, ship, r, false);
        return r.trees;
    }

    /** The vessel's warp cores, lit or burnt out, as its systems found them; none before its systems are set up. */
    public static List<BlockPos> cores(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship))
            return List.of();
        var r = runtime(level, ship);
        if (r.dirty)
            rebuild(level, ship, r, false);
        return r.cores;
    }

    static ShipRuntime runtime(ServerLevel level, CompoundTag ship)
    {
        var runtimes = live(level.getServer());
        String id = ship.getStringOr("id", "");
        var r = runtimes.get(id);
        if (r == null || r.source != ship)
        {
            var replacement = new ShipRuntime();
            replacement.source = ship;
            if (r != null)
                replacement.revision = r.revision + 1;
            r = replacement;
            runtimes.put(id, r);
        }
        return r;
    }

    /** Writes the air of every live large station into its saved systems; run before the store is saved (see {@link AirStore}). */
    public static void flushLargeAir(MinecraftServer server)
    {
        var runtimes = KEY.existing(server);
        if (runtimes == null)
            return;
        for (var r : runtimes.values())
            flush(r);
    }

    /** Writes a live large vessel's air, seals and candidates into its saved systems. */
    private static void flush(ShipRuntime r)
    {
        if (r.air == null || r.source == null || !enabled(r.source) || !AirStore.large(grid(r.source)))
            return;
        AirStore.write(state(r.source), r.air, grid(r.source));
        if (r.seals != null)
            AirStore.writeSeals(state(r.source), r.seals);
        if (r.candidates != null)
            state(r.source).putLongArray("candidates", r.candidates.toLongArray());
    }

    /** How near a player must be for a large vessel to keep what it holds for its air; the systems step it only with one within 80 blocks. */
    static final int ASLEEP = 128;

    /**
     * A large vessel with nobody near is not stepped (see the systems tick), and what it holds for its air, a few numbers for each of its millions of
     * cells, is let go: written to its record as at a save, and read back when a player comes near or something asks about it (each reader rebuilds a
     * dirty runtime). It is let go only with no player within {@link #ASLEEP} blocks, so one walking at the edge of the 80 that step it does not load it
     * again and again; with none of its chunks loaded, since a block changes only in a loaded chunk; and with no door batch running.
     */
    private static void sleep(ServerLevel level, CompoundTag ship, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds bounds)
    {
        var runtimes = KEY.existing(level.getServer());
        var r = runtimes == null ? null : runtimes.get(ship.getStringOr("id", ""));
        if (r == null || r.air == null && r.seals == null && r.members == null && r.atmosphere == null || !r.doors.isEmpty())
            return;
        var near = bounds.box().inflate(ASLEEP);
        if (level.players().stream().anyMatch(p -> near.contains(p.position())))
            return;
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                if (level.hasChunk(x, z))
                    return;
        // A runtime kept for a record the store has since replaced is let go without writing it: the replacement starts from the new record, as a runtime
        // made for it would.
        if (r.source == ship)
            flush(r);
        if (r.pending != null)
        {
            r.pending.cancel(false);
            r.pending = null;
        }
        r.air = null;
        r.seals = null;
        r.atmosphere = null;
        r.rooms = List.of();
        r.members = null;
        r.candidates = null;
        r.blocks = Set.of();
        r.equipment = List.of();
        r.turrets = List.of();
        r.bays = List.of();
        r.trees = List.of();
        r.cores = List.of();
        r.devices.clear();
        r.batteryDevices = List.of();
        r.flows = List.of();
        r.roomPercents = null;
        r.roomPercentsRooms = null;
        r.airDirty = false;
        r.power = null;
        r.dirty = true;
        r.revision++;
        com.nullandkale.nullspace.gameplay.habs.HabVessels.release(level.getServer(), ship.getStringOr("id", ""));
    }

    /** Whether a vessel's systems hold its air now: a large one lets it go while nobody is near (see {@link #sleep}). */
    public static boolean holdsAir(MinecraftServer server, CompoundTag ship)
    {
        var runtimes = KEY.existing(server);
        var r = runtimes == null ? null : runtimes.get(ship.getStringOr("id", ""));
        return r != null && r.source == ship && r.air != null;
    }

    static CompoundTag state(CompoundTag ship)
    {
        return ship.getCompoundOrEmpty("systems");
    }

    public static int revision(ServerLevel level, CompoundTag ship)
    {
        var r = runtime(level, ship);
        if (enabled(ship) && r.dirty)
            rebuild(level, ship, r, false);
        return r.revision;
    }

    /** How many doors the ship has queued to move: those a command asked for that its steps have not moved yet. */
    public static int doorsQueued(ServerLevel level, CompoundTag ship)
    {
        return runtime(level, ship).doors.size();
    }

    public static void cancel(ServerPlayer player, BlockPos controller)
    {
        for (var r : live(player.level().getServer()).values())
            if (r.commander == player && controller.equals(r.commandController) && !r.doors.isEmpty())
            {
                r.result = "Door batch CANCELLED: terminal closed";
                r.doorResults.add(r.result);
                r.doors.clear();
            }
    }

    public static void cancelTransit(ServerLevel level, CompoundTag ship)
    {
        var r = runtime(level, ship);
        if (!r.doors.isEmpty())
        {
            r.result = "Door batch CANCELLED: transfer";
            r.doorResults.add(r.result);
            r.doors.clear();
        }
        r.dirty = true;
    }

    public static Atmosphere.Grid grid(CompoundTag ship)
    {
        return StationAccess.station(ship) ? new Atmosphere.Grid(ship.getIntOr("width", 32), Math.clamp(ship.getIntOr("height", 32), 32, ship.getBooleanOr("hab", false) ? Atmosphere.MAX_HEIGHT : 32), ship.getIntOr("depth", 32)) : Atmosphere.SHIP;
    }

    static int local(CompoundTag ship, BlockPos p)
    {
        var d = p.subtract(WorldStore.pos(ship, "base"));
        return grid(ship).index(d.getX(), d.getY(), d.getZ());
    }

    public static void changed(ServerLevel level, BlockPos p, boolean replaced)
    {
        StationService.changed(level, p, replaced);
        for (Tag t : WorldStore.get(level.getServer()).ships())
        {
            var ship = (CompoundTag) t;
            if (!enabled(ship) || !ship.getStringOr("dimension", "").equals(level.dimension().identifier().toString()) || !WorldStore.bounds(ship).contains(p))
                continue;
            var r = runtime(level, ship);
            // A large vessel that is asleep (or not read since the server started) is read before the change, so that the change reaches its saved seals.
            if (large(ship) && r.seals == null && state(ship).getIntArray("sealz").isPresent() && !TravelService.worldMutation())
                rebuild(level, ship, r, false);
            if (r.seals != null && r.members != null && large(ship))
            {
                // A large vessel works out only what the change touches: its seals, and its devices if one came or went.
                if (AirSystem.reseal(level, ship, r, p))
                    r.airDirty = true;
                if (DeviceInventory.track(level, r, p))
                    r.dirty = true;
            }
            else
            {
                // A small hab knows its own blocks, so a block placed against them is added to them (a large one did that above).
                if (com.nullandkale.nullspace.gameplay.habs.HabVessels.is(ship) && !large(ship) && !replaced)
                    com.nullandkale.nullspace.gameplay.habs.HabVessels.placed(level, ship, p);
                r.dirty = true;
            }
            // A destroyed/disconnected supply cannot authorize a shot or launch using last
            // tick's grant. Journal placement preserves the frozen transfer allocation.
            if (!TravelService.worldMutation())
                r.power = null;
            // Journal replay temporarily removes the same blocks before restoring them.
            // The journal owns device identities and energy during that mutation.
            if (replaced && !TravelService.worldMutation())
            {
                long pos = p.subtract(WorldStore.pos(ship, "base")).asLong();
                state(ship).getListOrEmpty("devices").removeIf(d -> ((CompoundTag) d).getLongOr("position", Long.MIN_VALUE) == pos);
            }
        }
    }

    /** True for a large station, such as a hab: it is simulated from its own records and not from the chunks round it (see AirStore). */
    static boolean large(CompoundTag ship)
    {
        return StationAccess.station(ship) && AirStore.large(grid(ship));
    }

    /** How many times this vessel's air has been worked out on the calling thread (a pass over its whole grid); the tests read it to see what a change costs it. */
    public static int airRebuilds(ServerLevel level, CompoundTag ship)
    {
        return runtime(level, ship).airRebuilds;
    }

    /** How many times this vessel's seals were scanned all at once on the calling thread; a hab built by the terrain tick is scanned beforehand, a few milliseconds a tick (SealScan). */
    public static int sealScans(ServerLevel level, CompoundTag ship)
    {
        return runtime(level, ship).sealScans;
    }

    static void rebuild(ServerLevel level, CompoundTag ship, ShipRuntime r, boolean initialize)
    {
        r.rebuiltAt = r.devicesAt = level.getServer().getTickCount();
        long started = System.nanoTime();
        DeviceInventory.rebuild(level, ship, r);
        long devices = System.nanoTime();
        // A large vessel that has its rooms keeps them: its air is worked out again on the worker (AirSystem.refresh), not here.
        if (!(large(ship) && r.atmosphere != null))
        {
            r.airRebuilds++;
            AirSystem.rebuild(level, ship, r, initialize);
        }
        long done = System.nanoTime();
        if (done - started > 50_000_000L)
            com.nullandkale.nullspace.NullSpace.LOGGER.info("SYSTEMS rebuild of {} ({} cells) took {} ms: devices {} ms, air {} ms", ship.getStringOr("home", ship.getStringOr("id", "")), grid(ship).cells(), (done - started) / 1_000_000, (devices - started) / 1_000_000, (done - devices) / 1_000_000);
        r.dirty = false;
        r.revision++;
    }

    static boolean active(ShipRuntime r, BlockPos pos)
    {
        var d = r.devices.get(BlockPos.asLong(pos.getX() - r.base.getX(), pos.getY() - r.base.getY(), pos.getZ() - r.base.getZ()));
        return d == null || d.getBooleanOr("enabled", true);
    }

    /**
     * Steps a vessel's systems now, for a caller that needs them to take a change at once (new power requests, an upgrade, a blast) rather than at the next
     * tick: the system's own tick then passes this vessel over for the rest of the tick, so its systems are never stepped twice in one tick by accident. A
     * caller that steps it several times in one tick (a survey fast-forwarding a minute) means to.
     */
    public static void stepNow(ServerLevel level, CompoundTag ship)
    {
        tick(level, ship);
    }

    static void tick(ServerLevel level, CompoundTag ship)
    {
        if (!enabled(ship) || !StationAccess.ready(ship) || TransferLocks.locked(level, WorldStore.pos(ship, "base")))
            return;
        var r = runtime(level, ship);
        long now = level.getServer().getTickCount();
        r.steppedAt = now;
        if (large(ship))
        {
            // Many blocks change at once in a large vessel, and its air takes a pass over millions of cells: it is rebuilt at most every two seconds, and the
            // devices that are in loaded chunks are found again every five (those in the others are off).
            if (r.dirty && (now - r.rebuiltAt >= 40 || r.atmosphere == null))
                rebuild(level, ship, r, false);
            else if (now - r.devicesAt >= 100)
            {
                DeviceInventory.rebuild(level, ship, r);
                r.devicesAt = now;
            }
            AirSystem.refresh(level, ship, r, now);
        }
        else if (r.dirty)
            rebuild(level, ship, r, false);
        PowerSystem.tick(level, ship, r);
        DoorSystem.tick(level, r);
        AirSystem.tick(level, ship, r);
        Turrets.tick(level, ship, r);
        RepairBays.tick(level, ship, r);
    }

    static int grant(ShipRuntime r, PowerBus.System system)
    {
        return r.power == null ? 0 : r.power.delivered().getOrDefault(system, 0);
    }

    public static int power(ServerLevel level, CompoundTag ship, PowerBus.System system)
    {
        if (!enabled(ship))
            return Integer.MAX_VALUE;
        var r = runtime(level, ship);
        if (r.dirty && !TravelService.worldMutation())
            rebuild(level, ship, r, false);
        if (r.power == null)
        {
            var a = PowerSystem.allocate(level, ship, r);
            var p = a.result();
            r.power = new PowerBus.Result(a.stored(), p.generated(), p.discharged(), p.consumed(), p.charged(), p.curtailed(), p.delivered());
        }
        return grant(r, system);
    }

    /**
     * The engines' thrust: each engine (1 + its tier) x 2 at its normal level and more when overclocked ({@code MachinePower.output}), scaled down
     * when the bus grants the engines less than their levels allow.
     */
    public static double engineThrust(ServerLevel level, CompoundTag ship)
    {
        int grant = power(level, ship, PowerBus.System.ENGINES);
        var r = runtime(level, ship);
        return r.engineAllowance == 0 ? 0 : PowerSystem.engineThrust(level, ship, r) * Math.min(1.0, grant / (double) r.engineAllowance);
    }

    /** True when a kind of machine gets less power than it draws now: the pool ran short and it was not among the first served. */
    static boolean shortOf(ShipRuntime r, PowerBus.System system)
    {
        return r.power != null && r.power.shortOf(system, Math.min(r.demand[system.ordinal()], r.allowance[system.ordinal()]));
    }

    /** What one kind of machine draws now: its machines' idle draws, or their levels while in use (the machine power model). */
    public static int demand(ServerLevel level, CompoundTag ship, PowerBus.System system)
    {
        power(level, ship, system);
        return runtime(level, ship).demand[system.ordinal()];
    }

    /** What the cell in front of an Air Supply received from its supplies at the last air step: 0 while they are off, unpowered or filling a canister. */
    public static int outletOutput(ServerLevel level, CompoundTag ship, BlockPos outlet)
    {
        return runtime(level, ship).outletOutput.getOrDefault(outlet, 0);
    }

    /** What one Air Supply put into its room at the last air step: 0 while it is off, unpowered or filling a canister. */
    public static int supplyOutput(ServerLevel level, CompoundTag ship, BlockPos supply)
    {
        return runtime(level, ship).supplyOutput.getOrDefault(supply, 0);
    }

    /** Suited players breathing from this vessel's tether in space this tick: their air is a load on the ship ({@code LifeSupport}). */
    public static void tetherUsers(ServerLevel level, CompoundTag ship, int users)
    {
        var r = runtime(level, ship);
        long now = level.getServer().getTickCount();
        r.tetherUsers = r.tetherAt == now ? r.tetherUsers + users : users;
        r.tetherAt = now;
    }

    public static int[] powerStats(ServerLevel level, CompoundTag ship)
    {
        power(level, ship, PowerBus.System.CONTROLS);
        var r = runtime(level, ship);
        var p = r.power;
        return p == null ? new int[4] : new int[]{p.generated() - p.curtailed(), p.consumed(), p.charged(), p.energy()};
    }

    /** Read actual generation/use separately from demand, including unmet demand. */
    public static int[] powerDisplay(ServerLevel level, CompoundTag ship)
    {
        var actual = powerStats(level, ship);
        var allocation = PowerSystem.allocate(level, ship, runtime(level, ship));
        return new int[]{actual[0], actual[1], actual[2], actual[3], allocation.demand(), allocation.capacity()};
    }

    public static boolean active(CompoundTag ship, BlockPos pos)
    {
        long local = pos.subtract(WorldStore.pos(ship, "base")).asLong();
        return state(ship).getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getLongOr("position", Long.MIN_VALUE) == local).allMatch(d -> d.getBooleanOr("enabled", true));
    }

    public static void initialize()
    {
        KEY.ticking(ServerContext.Phase.SYSTEMS, server ->
        {
            for (Tag t : WorldStore.get(server).ships())
            {
                var ship = (CompoundTag) t;
                if (!enabled(ship))
                    continue;
                var level = WorldStore.level(server, ship.getStringOr("dimension", ""));
                var bounds = WorldStore.bounds(ship);
                if (level.players().stream().noneMatch(p -> bounds.box().inflate(80).contains(p.position())) && (!DockingService.engaged(ship) || DockingService.unattended(server, ship)))
                {
                    if (large(ship))
                        sleep(level, ship, bounds);
                    continue;
                }
                boolean loaded = true;
                if (large(ship))
                    // A large vessel runs with its controller's chunk and the chunks round the player; the rest of it is its records.
                    loaded = level.hasChunkAt(WorldStore.pos(ship, "controller"));
                else
                    for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
                        for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                            if (!level.hasChunk(x, z))
                                loaded = false;
                if (loaded)
                    // A vessel a caller stepped this tick already (stepNow) is passed over: its systems never run twice in one tick.
                    if (runtime(level, ship).steppedAt != server.getTickCount())
                        tick(level, ship);
            }
        }).alsoEvery(200, server -> WorldStore.get(server).requestSave());
    }

    private ShipSystems()
    {
    }
}
