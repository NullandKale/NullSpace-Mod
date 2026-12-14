package com.nullandkale.nullspace.perf;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.shipyard.ShipYard;
import com.nullandkale.nullspace.gameplay.station.StationBuilds;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.computer.ComputerImageCodec;
import com.nullandkale.nullspace.model.computer.VirtualComputer;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationLayout;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.function.Consumer;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * The fixture world of the performance test: reference ships on registered pads, some of them launched into space.
 * Every ship is built and moved through the real code paths, so the store, the journals and the world hold what
 * a live server would.
 */
final class PerfWorld
{
    static final int PITCH = 64, COLUMNS = 8;
    private static final BlockPos ORIGIN = new BlockPos(4096, 96, 4096);

    /** One ship of the fixture and the actor who stands aboard it. */
    static final class Ship
    {
        final int index;
        final BlockPos base;
        final String pad;
        String id = "";
        ServerPlayer actor;
        ServerLevel home;
        BlockPos helm;

        Ship(int index)
        {
            this.index = index;
            this.base = ORIGIN.offset(PITCH * (index % COLUMNS), 0, PITCH * (index / COLUMNS));
            this.pad = "Perf " + index;
        }

        BlockPos padController()
        {
            return helm == null ? base.offset(6, 3, 3) : helm;
        }
    }

    /** One finished move, for the playback of the run. Coordinates are the ship's base after the move. */
    record Move(int ship, boolean launch, boolean completed, double ms, String dimension, long baseX, long baseZ)
    {}

    final List<Ship> ships = new ArrayList<>();
    final List<CompoundTag> stations = new ArrayList<>();
    final List<ServerPlayer> crew = new ArrayList<>();
    int requestedCount, launchedCount;
    /** When set, each representative ship is a random catalog design (the video test) instead of the next in order. */
    Random designs;
    ServerPlayer builder;
    /**
     * Roof lights on every ship. Remote ships are drawn from the light stored at their blocks, and a ship in space
     * has none, so without these they are drawn at 15% brightness. Only the client test turns them on.
     */
    boolean beacons;
    /** Hulls of glass instead of stone, so a ship in view shows its rooms and machinery. Only the client test turns it on. */
    boolean glass;
    /** Told when a move starts, so the stage timings measure from the right moment. */
    LongConsumer stageClock = nanos ->
    {};
    Consumer<Move> listener = move ->
    {};
    private final ServerLevel planet;

    PerfWorld(ServerLevel planet)
    {
        this.planet = planet;
    }

    /** Builds one ship on its own registered pad. */
    Ship build(int index) throws IOException
    {
        var ship = new Ship(index);
        if (requestedCount > 0)
            return representative(ship);
        int minChunkX = ship.base.getX() >> 4, minChunkZ = ship.base.getZ() >> 4;
        for (int x = minChunkX; x <= minChunkX + 2; x++)
            for (int z = minChunkZ; z <= minChunkZ + 2; z++)
                planet.setChunkForced(x, z, true);
        ShipTestFixture.build(planet, ship.base);
        var pad = new PadScanner.Pad(ship.base.getX(), ship.base.getX() + 7, ship.base.getY(), ship.base.getZ(), ship.base.getZ() + 7);
        PadComputers.register(planet, ship.base.offset(-1, 1, 3), pad, ship.pad, false);
        for (int x = 2; x <= 5; x++)
            planet.setBlock(ship.base.offset(x, 3, 5), new Block[]{ModBlocks.GENERATOR, ModBlocks.BATTERY, ModBlocks.AIR_SUPPLY, ModBlocks.LOCAL_SCANNER}[x - 2].defaultBlockState(), 18);
        if (glass)
            for (int x = 0; x <= 6; x++)
                for (int z = 0; z <= 6; z++)
                    for (int y = 2; y <= 6; y++)
                        if (planet.getBlockState(ship.base.offset(x, y, z)).is(Blocks.STONE))
                            planet.setBlock(ship.base.offset(x, y, z), Blocks.GLASS.defaultBlockState(), 18);
        if (beacons)
            for (var at : new int[][]{{0, 0}, {6, 0}, {0, 6}, {6, 6}, {3, 3}})
                planet.setBlock(ship.base.offset(at[0], 7, at[1]), Blocks.SEA_LANTERN.defaultBlockState(), 18);
        SystemsUpgrade.upgrade(planet, ShipTopology.resolve(planet, ship.padController()));
        ship.id = WorldStore.get(planet.getServer()).at(planet, ship.padController()).getStringOr("id", "");
        ships.add(ship);
        return ship;
    }

    List<Ship> movers()
    {
        return requestedCount == 0 ? ships : ships.subList(0, Math.min(8, ships.size()));
    }

    void refresh()
    {
        stations.replaceAll(station -> Objects.requireNonNull(WorldStore.get(server()).repository().find(station.getStringOr("id", "")), "Fixture station disappeared"));
    }

    private Ship representative(Ship ship) throws IOException
    {
        var level = ship.index >= launchedCount && (ship.index - launchedCount) % 2 == 1 ? WorldStore.level(server(), "nullspace:sol_ares") : planet;
        ship.home = level;
        var presets = ShipBlueprints.PRESETS;
        var preset = presets.get(designs != null ? designs.nextInt(presets.size()) : ship.index % presets.size());
        for (int x = (ship.base.getX() - 1) >> 4; x <= (ship.base.getX() + 32) >> 4; x++)
            for (int z = (ship.base.getZ() - 1) >> 4; z <= (ship.base.getZ() + 32) >> 4; z++)
            {
                level.setChunkForced(x, z, true);
                level.getChunk(x, z);
            }
        // Planet terrain can rise above the fixed pad elevation. Clear its entire launch
        // column, including terrain above the 32-block build volume, before placing cargo.
        for (int x = ship.base.getX() - 1; x <= ship.base.getX() + 32; x++)
            for (int z = ship.base.getZ() - 1; z <= ship.base.getZ() + 32; z++)
                for (int y = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z); y > ship.base.getY(); y--)
                {
                    var at = new BlockPos(x, y, z);
                    if (!level.getBlockState(at).isAir())
                        level.setBlock(at, Blocks.AIR.defaultBlockState(), 18);
                }
        ShipYard.buildPad(level, ship.base, 32, 32, ship.pad);
        var pad = new PadScanner.Pad(ship.base.getX(), ship.base.getX() + 31, ship.base.getY(), ship.base.getZ(), ship.base.getZ() + 31);
        var origin = ShipBlueprints.origin(preset, pad, 32);
        for (var entry : ShipBlueprints.blocks(preset).entrySet())
        {
            var at = origin.offset(entry.getKey());
            level.setBlock(at, entry.getValue(), 18);
            if (entry.getValue().is(ModBlocks.GENERATOR))
                FuelSystem.provision(level, at, 64);
        }
        if (beacons)
        {
            // A ship in space has no stored light, so it is drawn at 15 percent brightness: roof lights on the top of the hull,
            // only on columns the ship's own blocks occupy, so no light is left loose beside the hull.
            var tops = new HashMap<Long, Integer>();
            for (var key : ShipBlueprints.blocks(preset).keySet())
                tops.merge(((long) key.getX() << 32) | (key.getZ() & 0xffffffffL), key.getY(), Math::max);
            for (var spot : new double[][]{{.2, .2}, {.8, .2}, {.2, .8}, {.8, .8}, {.5, .5}, {.5, .2}, {.5, .8}, {.2, .5}, {.8, .5}})
            {
                int wantedX = (int) (preset.width() * spot[0]), wantedZ = (int) (preset.depth() * spot[1]);
                int bestX = 0, bestZ = 0, bestTop = -1, bestDistance = Integer.MAX_VALUE;
                for (var column : tops.entrySet())
                {
                    int x = (int) (column.getKey() >> 32), z = (int) (long) column.getKey();
                    int distance = Math.abs(x - wantedX) + Math.abs(z - wantedZ);
                    if (distance < bestDistance)
                    {
                        bestDistance = distance;
                        bestX = x;
                        bestZ = z;
                        bestTop = column.getValue();
                    }
                }
                if (bestTop >= 0 && bestDistance <= 6 && bestTop + 1 < 32)
                    level.setBlock(origin.offset(bestX, bestTop + 1, bestZ), Blocks.SEA_LANTERN.defaultBlockState(), 18);
            }
        }
        ship.helm = origin.offset(preset.helm());
        var record = ShipTopology.resolve(level, ship.helm);
        ship.id = record.getStringOr("id", "");
        String address = PlanetSurfaces.address(level);
        if (address != null)
            record.putString("localSpace", address);
        record.putString("name", preset.name());
        record.putString("blueprint", preset.id());
        if (!crew.isEmpty())
            record.putString("owner", crew.get(ship.index % crew.size()).getUUID().toString());
        SystemsUpgrade.upgrade(level, record);
        var shulker = new ItemStack(Items.SHULKER_BOX);
        shulker.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(Collections.nCopies(27, new ItemStack(Items.IRON_INGOT, 64))));
        for (var at : BlockPos.betweenClosed(WorldStore.bounds(record).min(), WorldStore.bounds(record).max()))
            if ((level.getBlockEntity(at) instanceof ChestBlockEntity || level.getBlockEntity(at) instanceof BarrelBlockEntity) && level.getBlockEntity(at) instanceof Container container)
            {
                for (int slot = 0; slot < container.getContainerSize(); slot++)
                    container.setItem(slot, slot % 3 == 0 ? shulker.copy() : new ItemStack(slot % 3 == 1 ? Items.COAL : Items.BREAD, 64));
                container.setChanged();
            }
        var scan = ShipService.inspect(level, ship.helm).scan();
        var boarding = scan.boarding();
        for (int i = 0; i < 2; i++)
        {
            var pig = EntityTypes.PIG.create(level, EntitySpawnReason.COMMAND);
            pig.setNoAi(true);
            pig.setPos(boarding.getX() + .5, boarding.getY(), boarding.getZ() + .5);
            level.addFreshEntity(pig);
        }
        var terminal = scan.blocks().stream().filter(at -> level.getBlockState(at).is(ModBlocks.TERMINAL)).findFirst();
        if (terminal.isEmpty())
        {
            terminal = BlockPos.betweenClosedStream(scan.bounds().min(), scan.bounds().max()).map(BlockPos::immutable).filter(at -> !at.equals(boarding) && !at.equals(boarding.above()) && level.getBlockState(at).isAir() && scan.pressure().breathable(at) && level.getBlockState(at.below()).isCollisionShapeFullBlock(level, at.below())).findFirst();
            if (terminal.isEmpty())
                throw new IllegalStateException("No cargo computer position in " + preset.id());
            level.setBlock(terminal.get(), ModBlocks.TERMINAL.defaultBlockState(), 18);
        }
        if (terminal.isPresent())
        {
            var computer = new VirtualComputer((name, args) -> 0);
            computer.files.write("/home/crew/cargo", "cargo manifest\n".repeat(256));
            var data = new CompoundTag();
            data.putString("id", UUID.nameUUIDFromBytes(("perf-computer-" + ship.index).getBytes(StandardCharsets.UTF_8)).toString());
            data.putString("owner", record.getStringOr("owner", ""));
            data.putBoolean("powered", true);
            data.put("image", ComputerImageCodec.encode(computer.save()));
            var computers = new CompoundTag();
            computers.put(Long.toString(terminal.get().subtract(WorldStore.pos(record, "base")).asLong()), data);
            record.put("computers", computers);
        }
        ships.add(ship);
        return ship;
    }

    void stationFixture(int count)
    {
        for (int index = 0; index < count; index++)
        {
            var metadata = new CompoundTag();
            metadata.putBoolean("worldGenerated", true);
            var station = StationBuilds.queueAmbient(server(), UUID.nameUUIDFromBytes(("perf-station-" + index).getBytes(StandardCharsets.UTF_8)).toString(), "Perf Station " + index, LocalSpaces.HOME, new Vec3(2000 + index * 300, 0, 2000), StationBlueprint.build(StationLayout.waypoint()), metadata);
            stations.add(station);
        }
    }

    boolean parkCrew()
    {
        var boardings = new ArrayList<BlockPos>();
        for (var ship : movers())
        {
            var record = record(ship);
            var level = WorldStore.level(server(), record.getStringOr("dimension", ""));
            var bounds = WorldStore.bounds(record);
            for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
                for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                    level.setChunkForced(x, z, true);
            try (var needs = Operations.collect())
            {
                try
                {
                    boardings.add(ShipService.preflight(level, WorldStore.pos(record, "controller")).scan().boarding());
                }
                catch (NotReady loading)
                {
                    if (!loading.getMessage().contains("loading"))
                        throw loading;
                    // Its area is still loading: the caller waits for the operations named here, then asks again.
                    needed = needs.needed();
                    return false;
                }
            }
        }
        var ids = crew.stream().map(p -> p.getUUID().toString()).collect(Collectors.toSet());
        for (var ship : ships)
            record(ship).getListOrEmpty("crew").removeIf(t -> ids.contains(((CompoundTag) t).getStringOr("id", "")));
        for (int index = 0; index < movers().size(); index++)
        {
            var ship = movers().get(index);
            ship.actor = crew.get(index);
            var record = record(ship);
            var level = WorldStore.level(server(), record.getStringOr("dimension", ""));
            var boarding = boardings.get(index);
            ship.actor.teleportTo(level, boarding.getX() + .5, boarding.getY(), boarding.getZ() + .5, Set.of(), 0, 0, true);
        }
        return true;
    }

    MinecraftServer server()
    {
        return planet.getServer();
    }

    /** The record of the ship, wherever it is now. */
    CompoundTag record(Ship ship)
    {
        return WorldStore.get(planet.getServer()).repository().find(ship.id);
    }

    boolean inSpace(Ship ship)
    {
        var record = record(ship);
        return record != null && record.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString());
    }

    /** Launches or lands the ship with its own actor. Returns the outcome message when the move did not complete. */
    /** What the last move waited for when it could not run yet (an area loading): the operations a caller waits for before trying it again. */
    List<Operation> needed = List.of();

    String move(Ship ship)
    {
        try (var needs = Operations.collect())
        {
            String problem = moveNow(ship);
            needed = needs.needed();
            return problem;
        }
    }

    private String moveNow(Ship ship)
    {
        var server = planet.getServer();
        var record = record(ship);
        var level = WorldStore.level(server, record.getStringOr("dimension", ""));
        var controller = WorldStore.pos(record, "controller");
        var base = WorldStore.pos(record, "base");
        var actor = ship.actor;
        ShipService.Inspection inspection;
        try
        {
            inspection = ShipService.preflight(level, controller);
        }
        catch (NotReady loading)
        {
            return loading.getMessage();
        }
        var boarding = inspection.scan().boarding();
        actor.teleportTo(level, boarding.getX() + .5, boarding.getY(), boarding.getZ() + .5, Set.of(), 0, 0, true);
        boolean launch = !inSpace(ship);
        long started = System.nanoTime();
        stageClock.accept(started);
        String problem;
        try
        {
            var result = TravelService.transfer(actor, controller, launch ? "" : ship.pad, inspection);
            problem = result.outcome() == TravelService.Outcome.COMPLETED ? "" : result.message();
        }
        catch (NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException refused)
        {
            // Expected refusals, such as chunk entities still loading, arrive as exceptions.
            problem = refused.getMessage();
        }
        double ms = (System.nanoTime() - started) / 1e6;
        var after = record(ship);
        var at = WorldStore.pos(after, "base");
        listener.accept(new Move(ship.index, launch, problem.isEmpty(), ms, after.getStringOr("dimension", ""), at.getX(), at.getZ()));
        return problem;
    }
}
