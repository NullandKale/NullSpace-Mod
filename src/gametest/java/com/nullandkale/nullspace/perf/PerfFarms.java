package com.nullandkale.nullspace.perf;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.farms.*;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;

import java.nio.file.*;
import java.util.*;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.levelgen.Heightmap;

import com.google.gson.*;

/**
 * The {@code farms} scenario (docs/development/0.10.0-build-plan.md#measurements): chunk-loaded machines on planets with no player on them (tree farms on the
 * breathable ones, which a world has two of, lasers on any), half
 * full-size Tree Farms felling giant jungle trees with eight drones each and half Mining Lasers firing, five machines to each owner (the default limit). The
 * worst case is measured: the scenario's upkeep empties the chests, tops up saplings, coal and TNT, and grows each replanted site at once, so every farm
 * always has a tree to fell instead of waiting minutes for random ticks. The upkeep's own time is recorded apart from the farm system's.
 */
final class PerfFarms
{
    private static final Identifier LAST = Identifier.fromNamespaceAndPath("nullspace-test", "perf_farms_last");
    private static final int SPACING = 128, FLOOR = 32, COLUMN = 120;

    private record Machine(ServerLevel level, BlockPos at, boolean farm, PadScanner.Pad pad, Set<ChunkPos> area)
    {}

    private final MinecraftServer server;
    private final int count;
    private final Path output;
    private final Runnable after;
    private final List<ServerLevel> planets = new ArrayList<>();
    private final List<Machine> machines = new ArrayList<>();
    private final JsonArray results = new JsonArray();
    private final List<Double> tickMs = new ArrayList<>();
    private int stepIndex = -1, tick;
    private long tickStart, runStart, stepStart, farmNanos, upkeepNanos, upkeepStart, emptied, felledAtStep, shotsAtStep;
    private boolean finished;

    private PerfFarms(MinecraftServer server, int count, Path output, Runnable after)
    {
        this.server = server;
        this.count = count;
        this.output = output;
        this.after = after;
    }

    /** Builds the machines over a few ticks (chunks generate first), then measures. Planets: one for five machines, three for 25, six for 50. */
    static void run(GameTestHelper ctx, int count, Path output)
    {
        var server = ctx.getLevel().getServer();
        var run = new PerfFarms(server, count, output, ctx::succeed);
        int planetCount = count <= 5 ? 1 : count <= 25 ? 3 : 6;
        // Tree farms need air, so they stand on the breathable planets; lasers spread over every planet chosen, airless ones too.
        var breathable = new ArrayList<ServerLevel>();
        var airless = new ArrayList<ServerLevel>();
        for (var level : server.getAllLevels())
            if (!level.dimension().equals(Level.OVERWORLD) && PlanetSurfaces.address(level) != null)
                (PlanetSurfaces.breathable(level) ? breathable : airless).add(level);
        Comparator<ServerLevel> byName = Comparator.comparing(level -> level.dimension().identifier().toString());
        breathable.sort(byName);
        airless.sort(byName);
        run.planets.addAll(breathable);
        run.planets.addAll(airless);
        if (breathable.isEmpty() || run.planets.size() < planetCount)
            throw new IllegalStateException("The farms scenario needs " + planetCount + " planets, one breathable; there are " + breathable.size() + " breathable and " + airless.size() + " airless");
        run.planets.subList(planetCount, run.planets.size()).clear();
        var farmPlanets = run.planets.stream().filter(breathable::contains).toList();
        var placed = new HashMap<ServerLevel, Integer>();
        for (int i = 0; i < count; i++)
        {
            boolean farm = i % 2 == 0;
            var level = farm ? farmPlanets.get(i / 2 % farmPlanets.size()) : run.planets.get(i / 2 % planetCount);
            int slot = placed.merge(level, 1, Integer::sum) - 1;
            int x = 4096 + slot % 4 * SPACING, z = 4096 + slot / 4 * SPACING;
            var pad = new PadScanner.Pad(x + 1, x + FLOOR, 0, z + 1, z + FLOOR);
            int[] reach = farm ? new int[]{pad.minX() - 10, pad.minZ() - 10, pad.maxX() + 10, pad.maxZ() + 10} : LaserShot.reach(new BlockPos(x, 0, z));
            var area = FarmArea.chunks(new int[]{reach[0] - 16, reach[1] - 16, reach[2] + 16, reach[3] + 16});
            for (var chunk : area)
                level.setChunkForced(chunk.x(), chunk.z(), true);
            run.machines.add(new Machine(level, new BlockPos(x, 0, z), farm, pad, area));
        }
        boolean[] built = {false};
        ctx.onEachTick(() ->
        {
            if (built[0] || run.machines.stream().anyMatch(m -> m.area.stream().anyMatch(c -> !m.level.hasChunk(c.x(), c.z()))))
                return;
            built[0] = true;
            run.build();
        });
    }

    /** Every chunk is loaded: lays out each machine on the surface, switches its chunk loading on for its owner, starts it, and lets the setup's hold go. */
    private void build()
    {
        for (int i = 0; i < machines.size(); i++)
        {
            var m = machines.get(i);
            var owner = new UUID(0x5045524600000000L, i / 5);
            String name = "perf-owner-" + i / 5;
            var level = m.level;
            int y = Math.max(level.getSeaLevel() + 1, level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, m.at.getX() + FLOOR / 2, m.at.getZ() + FLOOR / 2));
            BlockPos at;
            if (m.farm)
            {
                var pad = new PadScanner.Pad(m.pad.minX(), m.pad.maxX(), y, m.pad.minZ(), m.pad.maxZ());
                at = new BlockPos(pad.minX() - 1, y + 1, pad.minZ() + FLOOR / 2);
                for (int x = pad.minX() - 9; x <= pad.maxX() + 9; x++)
                    for (int z = pad.minZ() - 9; z <= pad.maxZ() + 9; z++)
                    {
                        boolean inside = x >= pad.minX() && x <= pad.maxX() && z >= pad.minZ() && z <= pad.maxZ();
                        level.setBlock(new BlockPos(x, y - 1, z), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        level.setBlock(new BlockPos(x, y, z), (inside ? Blocks.GRASS_BLOCK : pad.onRing(x, z) ? Blocks.COBBLESTONE : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
                        for (int dy = 1; dy <= 40; dy++)
                            level.setBlock(new BlockPos(x, y + dy, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                level.setBlock(at, FarmBlocks.TREE_FARM.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(at.west(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
                ((Container) level.getBlockEntity(at)).setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, TreeFarmBlockEntity.DRONES));
                // Every site starts with its giant grown, as a farm a player left running for a while would.
                for (var site : TreeGrid.sites(pad))
                    grow(level, site);
                m = new Machine(level, at, true, pad, m.area);
            }
            else
            {
                // A planet has about seventy blocks of ground, which a laser shoots through in two minutes: it stands on a column of stone 120 blocks
                // higher, so every laser fires into solid stone for the whole run.
                int ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, m.at.getX(), m.at.getZ());
                at = new BlockPos(m.at.getX(), Math.min(level.getMaxY() - 8, ground + COLUMN), m.at.getZ());
                for (int dx = -LaserShot.REACH; dx <= LaserShot.REACH; dx++)
                    for (int dz = -LaserShot.REACH; dz <= LaserShot.REACH; dz++)
                    {
                        for (int stone = ground - 1; stone < at.getY(); stone++)
                            level.setBlock(new BlockPos(at.getX() + dx, stone, at.getZ() + dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                        for (int dy = 0; dy <= 3; dy++)
                            level.setBlock(at.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                level.setBlock(at, FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
                level.setBlock(at.above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
                m = new Machine(level, at, false, null, m.area);
            }
            level.setBlock(at.north(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
            machines.set(i, m);
            upkeep(m);
            FarmMachines.placed(level, at, owner, name);
            String switched = FarmMachines.toggle(level, at, owner, name);
            if (!switched.startsWith("Chunk loading on"))
                throw new IllegalStateException("The farms scenario's machine was not kept loaded: " + switched);
            FarmMachines.start(level, at).orElseThrow();
        }
        for (var m : machines)
            for (var chunk : m.area)
                m.level.setChunkForced(chunk.x(), chunk.z(), false);
        runStart = System.nanoTime();
        ServerTickEvents.START_SERVER_TICK.register(this::begin);
        ServerTickEvents.END_SERVER_TICK.addPhaseOrdering(Event.DEFAULT_PHASE, LAST);
        ServerTickEvents.END_SERVER_TICK.register(LAST, this::end);
    }

    /** A giant jungle tree on a site, from four saplings, as random ticks would grow it. */
    private static void grow(ServerLevel level, TreeGrid.Site site)
    {
        for (var cell : site.cells(true))
            level.setBlock(cell, Blocks.JUNGLE_SAPLING.defaultBlockState(), Block.UPDATE_CLIENTS);
        TreeGrower.JUNGLE.growTree(level, level.getChunkSource().getGenerator(), site.at(), level.getBlockState(site.at()), level.getRandom());
    }

    /** What a player's sorting and supply would do: the chest emptied of what the machine made, saplings, coal blocks and TNT topped up. */
    private void upkeep(Machine m)
    {
        var level = m.level;
        if (!level.hasChunkAt(m.at) || !(level.getBlockEntity(m.at.north()) instanceof MachineBlockEntity generator))
            return;
        if (generator.getItem(3).getCount() < 32)
            generator.setItem(3, new ItemStack(Items.COAL_BLOCK, 64));
        var chest = (Container) level.getBlockEntity(m.farm ? m.at.west() : m.at.above());
        for (int slot = 0; slot < chest.getContainerSize(); slot++)
        {
            var stack = chest.getItem(slot);
            if (!stack.isEmpty() && !(m.farm && slot < 2 && stack.is(Items.JUNGLE_SAPLING)))
            {
                emptied += stack.getCount();
                chest.setItem(slot, ItemStack.EMPTY);
            }
        }
        if (m.farm)
        {
            chest.setItem(0, new ItemStack(Items.JUNGLE_SAPLING, 64));
            chest.setItem(1, new ItemStack(Items.JUNGLE_SAPLING, 64));
            // A site its drones have just planted grows its giant now, so the farm always has felling to do.
            for (var site : TreeGrid.sites(m.pad))
                if (site.cells(true).stream().allMatch(cell -> level.getBlockState(cell).is(Blocks.JUNGLE_SAPLING)))
                    grow(level, site);
        }
        else if (level.getBlockEntity(m.at) instanceof MiningLaserBlockEntity laser && laser.getItem(0).getCount() < 32)
            laser.setItem(0, new ItemStack(Items.TNT, 64));
    }

    private long farmNanos()
    {
        return ServerSystems.nanos(server, "operations-terrain") + ServerSystems.nanos(server, "farm-machines");
    }

    private void begin(MinecraftServer unused)
    {
        if (finished)
            return;
        tickStart = System.nanoTime();
        tick++;
        // Once a second, each machine's upkeep: spread over the second, a twentieth of the machines a tick.
        upkeepStart = System.nanoTime();
        for (int i = tick % 20; i < machines.size(); i += 20)
            upkeep(machines.get(i));
        upkeepNanos += System.nanoTime() - upkeepStart;
    }

    private void end(MinecraftServer unused)
    {
        if (finished)
            return;
        double ms = (System.nanoTime() - tickStart) / 1e6;
        long now = System.nanoTime();
        if (stepIndex < 0)
        {
            if (now - runStart >= PerfRun.WARMUP_TICKS * 50_000_000L)
                startStep(now);
            pace(ms);
            return;
        }
        tickMs.add(ms);
        if (now - stepStart >= PerfRun.STEP_TICKS * 50_000_000L)
        {
            record(now);
            if (++stepIndex * PerfRun.STEP_TICKS >= PerfRun.IDLE_TICKS)
            {
                finish();
                return;
            }
            startStep(now);
        }
        pace(ms);
    }

    private void startStep(long now)
    {
        if (stepIndex < 0)
            stepIndex = 0;
        stepStart = now;
        tickMs.clear();
        farmNanos = farmNanos();
        upkeepNanos = 0;
        emptied = 0;
        felledAtStep = felled();
        shotsAtStep = shots();
    }

    private static void pace(double elapsedMs)
    {
        long wait = 50_000_000L - (long) (elapsedMs * 1e6);
        if (wait > 0)
            java.util.concurrent.locks.LockSupport.parkNanos(wait);
    }

    private long felled()
    {
        long total = 0;
        for (var m : machines)
            if (m.farm && m.level.hasChunkAt(m.at) && m.level.getBlockEntity(m.at) instanceof TreeFarmBlockEntity farm)
                total += farm.felled();
        return total;
    }

    private long shots()
    {
        long total = 0;
        for (var m : machines)
            if (!m.farm && m.level.hasChunkAt(m.at) && m.level.getBlockEntity(m.at) instanceof MiningLaserBlockEntity laser)
                total += laser.shots();
        return total;
    }

    private void record(long now)
    {
        var json = new JsonObject();
        int ticks = tickMs.size();
        json.addProperty("scenario", "farms");
        json.addProperty("machines", count);
        json.addProperty("planets", planets.size());
        json.addProperty("step", "window " + (stepIndex + 1));
        json.addProperty("seconds", (now - stepStart) / 1e9);
        var sorted = new ArrayList<>(tickMs);
        Collections.sort(sorted);
        var stats = new JsonObject();
        stats.addProperty("count", ticks);
        stats.addProperty("median", sorted.get(ticks / 2));
        stats.addProperty("p95", sorted.get(Math.min(ticks - 1, (int) (ticks * 0.95))));
        stats.addProperty("max", sorted.getLast());
        json.add("tickMs", stats);
        json.addProperty("ticksOver50ms", sorted.stream().filter(v -> v > 50).count());
        json.addProperty("farmMsPerTick", (farmNanos() - farmNanos) / 1e6 / ticks);
        json.addProperty("upkeepMsPerTick", upkeepNanos / 1e6 / ticks);
        json.addProperty("treesFelled", felled() - felledAtStep);
        json.addProperty("shots", shots() - shotsAtStep);
        json.addProperty("itemsMade", emptied);
        int loaded = 0, simulated = 0, active = 0, entities = 0, drones = 0;
        var perDimension = new JsonObject();
        for (var level : planets)
        {
            var dim = new JsonObject();
            int levelSimulated = 0;
            var near = new HashSet<ChunkPos>();
            for (var m : machines)
                if (m.level == level)
                    near.addAll(m.area);
            for (var chunk : near)
                if (level.shouldTickBlocksAt(chunk.pack()))
                    levelSimulated++;
            int levelEntities = 0, levelDrones = 0;
            for (var entity : level.getAllEntities())
            {
                levelEntities++;
                if (entity.getType() == FarmBlocks.DRONE)
                    levelDrones++;
            }
            dim.addProperty("loadedChunks", level.getChunkSource().getLoadedChunksCount());
            dim.addProperty("simulatedChunks", levelSimulated);
            dim.addProperty("keptActive", level.getChunkSource().hasActiveTickets());
            dim.addProperty("entities", levelEntities);
            dim.addProperty("drones", levelDrones);
            perDimension.add(level.dimension().identifier().toString(), dim);
            loaded += level.getChunkSource().getLoadedChunksCount();
            simulated += levelSimulated;
            active += level.getChunkSource().hasActiveTickets() ? 1 : 0;
            entities += levelEntities;
            drones += levelDrones;
        }
        json.addProperty("loadedChunks", loaded);
        json.addProperty("simulatedChunks", simulated);
        json.addProperty("levelsKeptActive", active);
        json.addProperty("entities", entities);
        json.addProperty("drones", drones);
        json.add("dimensions", perDimension);
        var statuses = new TreeMap<String, Integer>();
        for (var m : machines)
            if (m.level.hasChunkAt(m.at) && m.level.getBlockEntity(m.at) instanceof FarmMachine machine)
                statuses.merge((m.farm ? "tree farm " : "laser ") + machine.status().name().toLowerCase(Locale.ROOT), 1, Integer::sum);
            else
                statuses.merge((m.farm ? "tree farm " : "laser ") + "unloaded", 1, Integer::sum);
        var statusJson = new JsonObject();
        statuses.forEach(statusJson::addProperty);
        json.add("statuses", statusJson);
        json.addProperty("heapUsedMb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1048576);
        results.add(json);
        System.getLogger(PerfFarms.class.getName()).log(System.Logger.Level.INFO, "farms " + count + " window " + (stepIndex + 1) + ": longest tick " + stats.get("max") + " ms, farm " + json.get("farmMsPerTick") + " ms a tick, " + statuses);
    }

    private void finish()
    {
        finished = true;
        var root = new JsonObject();
        root.addProperty("schemaVersion", 1);
        root.addProperty("scenario", "farms");
        root.addProperty("machines", count);
        root.addProperty("accounting", "paced 50 ms ticks; farm time is the operations-terrain and farm-machines systems; upkeep (chests emptied, supplies and instant regrowth) apart");
        root.addProperty("seconds", (System.nanoTime() - runStart) / 1e9);
        root.add("steps", results);
        root.addProperty("javaVersion", System.getProperty("java.version"));
        root.addProperty("processors", Runtime.getRuntime().availableProcessors());
        try
        {
            Files.createDirectories(output.getParent());
            Files.writeString(output, new GsonBuilder().setPrettyPrinting().create().toJson(root));
        }
        catch (java.io.IOException error)
        {
            throw new java.io.UncheckedIOException(error);
        }
        after.run();
    }
}
