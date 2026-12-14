package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.BrokenMachines;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestCounts;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Surveys for the first-hour investigations (docs/design/ship-fuel-and-power-design.md and docs/design/first-hour.md), not checks: each passes without
 * doing anything unless {@code nullspace.survey.firsthour} is set. Run with
 * {@code Run-FocusedTests.ps1 -Classes ...FirstHourSurveyGameTest -JvmProperties -Dnullspace.survey.firsthour=true}. Results go to the log and to
 * {@code build/first-hour-survey-*.txt}.
 */
public final class FirstHourSurveyGameTest
{
    private static final String PLANET = "sol_ares";

    private static boolean wanted()
    {
        return System.getProperty("nullspace.survey.firsthour") != null;
    }

    private static void write(String name, StringBuilder out) throws IOException
    {
        var file = Path.of("build", "first-hour-survey-" + name + ".txt").toAbsolutePath();
        Files.createDirectories(file.getParent());
        Files.writeString(file, out.toString());
        NullSpace.LOGGER.info("FIRST HOUR SURVEY {} -> {}\n{}", name, file, out);
    }

    private static long count(Map<BlockPos, BlockState> plan, Block block)
    {
        return plan.values().stream().filter(s -> s.is(block)).count();
    }

    /**
     * The idle draw the power code serves a starting ship (requests 1, 4 per Air Supply, 1, 3, 2, 0): controls 1, doors 1, cameras and scanners up to 2
     * together, each Air Supply 4, engines nothing at rest; limited by what the working generators can deliver (16 each at tier 0).
     */
    private static long served(long computers, long doors, long cameras, long airs, long generators)
    {
        long draw = (computers > 0 ? 1 : 0) + (doors > 0 ? 1 : 0) + Math.min(2, cameras) + 4 * airs;
        return Math.min(draw, 16 * generators);
    }

    @GameTest(maxTicks = 2400)
    public void fuelEconomyAndASaplingInACrashedShip(GameTestHelper ctx) throws IOException
    {
        if (!wanted())
        {
            ctx.succeed();
            return;
        }
        var out = new StringBuilder();
        out.append("design | decks | generators | Air Supplies | engines | cameras+scanners | batteries | orbit draw | orbit coal | orbit hours | crash generators | crash Air Supplies | crash draw | crash coal | crash hours\n");
        for (var preset : ShipBlueprints.PRESETS)
        {
            var plan = ShipBlueprints.blocks(preset);
            long gens = count(plan, ModBlocks.GENERATOR), airs = count(plan, ModBlocks.AIR_SUPPLY), engines = count(plan, ModBlocks.ENGINE);
            long cameras = count(plan, ModBlocks.CAMERA) + count(plan, ModBlocks.LOCAL_SCANNER), batteries = count(plan, ModBlocks.BATTERY);
            long computers = count(plan, ModBlocks.COMPUTER) + count(plan, ModBlocks.TERMINAL), doors = count(plan, ModBlocks.COMPUTER) + count(plan, ModBlocks.DOCKING_BASE);
            int shipClass = StartDifficulty.shipClass(preset.decks());
            long crashGens = gens - CrashDamage.broken((int) gens, shipClass), crashAirs = airs - CrashDamage.broken((int) airs, shipClass);
            long orbitDraw = served(computers, doors, cameras, airs, gens), crashDraw = served(computers, doors, cameras, crashAirs, crashGens);
            long orbitCoal = gens * FuelSystem.STARTING_COAL, crashCoal = crashGens * FuelSystem.STARTING_COAL;
            out.append(String.format(Locale.ROOT, "%s | %d | %d | %d | %d | %d | %d | %d | %d | %.2f | %d | %d | %d | %d | %.2f%n", preset.id(), preset.decks(), gens, airs, engines, cameras, batteries, orbitDraw, orbitCoal, orbitCoal / FuelSystem.fuelPerHour((int) orbitDraw), crashGens, crashAirs, crashDraw, crashCoal, crashCoal / FuelSystem.fuelPerHour((int) crashDraw)));
        }

        var server = ctx.getLevel().getServer();
        PlanetSurfaces.ensureLanding(server, PLANET);
        var player = ctx.makeMockServerPlayerInLevel();
        var ship = SpaceStart.start(player, new WorldStartSettings(true, "rivet_spark", true, false, "desert"));
        var level = server.getLevel(PlanetSurfaces.dimension(server, PLANET));
        try
        {
            long gens = TestCounts.blocks(level, ship, ModBlocks.GENERATOR), airs = TestCounts.blocks(level, ship, ModBlocks.AIR_SUPPLY), broken = TestCounts.blocks(level, ship, BrokenMachines.GENERATOR) + TestCounts.blocks(level, ship, BrokenMachines.AIR_SUPPLY) + TestCounts.blocks(level, ship, BrokenMachines.ENGINE);
            // Let the batteries fill first, so the measured minute is the steady idle burn: step until a step adds no charge.
            int[] charge = {-1};
            while (true)
            {
                ShipSystems.stepNow(level, ship);
                int now = ship.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:battery")).mapToInt(d -> d.getIntOr("energy", 0)).sum();
                if (now == charge[0])
                    break;
                charge[0] = now;
            }
            int before = FuelSystem.available(level, ship);
            int ticks = 1200;
            var granted = new long[PowerBus.System.values().length];
            for (int i = 0; i < ticks; i++)
            {
                ShipSystems.stepNow(level, ship);
                for (var system : PowerBus.System.values())
                    granted[system.ordinal()] += ShipSystems.power(level, ship, system);
            }
            int spent = before - FuelSystem.available(level, ship);
            double perHour = spent * (72000.0 / ticks) / FuelSystem.UNITS_PER_FUEL;
            out.append("\nReal crash, rivet_spark on ").append(PLANET).append(": working generators ").append(gens).append(", working Air Supplies ").append(airs).append(", broken machines ").append(broken).append('\n');
            out.append("After the batteries filled: fuel ").append(FuelSystem.display(before)).append(", spent over ").append(ticks).append(" ticks ").append(FuelSystem.display(spent)).append(String.format(Locale.ROOT, " = %.2f coal an hour, %.2f hours of the fuel left%n", perHour, before / (double) FuelSystem.UNITS_PER_FUEL / perHour));
            out.append("Power granted by subsystem (a grant is burned only where there is demand; engines at rest have none):");
            for (var system : PowerBus.System.values())
                out.append(String.format(Locale.ROOT, " %s %.2f", system, granted[system.ordinal()] / (double) ticks));
            out.append('\n');

            // The tallest clear space anywhere inside the hull, and whether the kit's oak sapling can grow in front of the helm.
            var bounds = WorldStore.bounds(ship);
            int tallest = 0;
            for (int x = bounds.min().getX(); x <= bounds.max().getX(); x++)
                for (int z = bounds.min().getZ(); z <= bounds.max().getZ(); z++)
                {
                    int run = 0;
                    boolean floor = false;
                    for (int y = bounds.min().getY(); y <= bounds.max().getY(); y++)
                    {
                        var state = level.getBlockState(new BlockPos(x, y, z));
                        if (state.isAir())
                            run = floor ? run + 1 : 0;
                        else
                        {
                            if (floor && run > tallest)
                                tallest = run;
                            floor = true;
                            run = 0;
                        }
                    }
                }
            var controller = WorldStore.pos(ship, "controller");
            var at = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
            while (level.getBlockState(at.below()).isAir())
                at = at.below();
            int clear = 0;
            while (level.getBlockState(at.above(clear)).isAir())
                clear++;
            level.setBlock(at, Blocks.DIRT.defaultBlockState(), 3);
            var sapling = at.above();
            level.setBlock(sapling, Blocks.OAK_SAPLING.defaultBlockState(), 3);
            boolean grew = false;
            for (int i = 0; i < 200 && !grew; i++)
            {
                var state = level.getBlockState(sapling);
                if (state.getBlock() instanceof SaplingBlock block)
                    block.advanceTree(level, sapling, state, level.getRandom());
                grew = level.getBlockState(sapling).is(BlockTags.LOGS);
            }
            out.append("\nTallest clear space inside the hull: ").append(tallest).append(" blocks. In front of the helm: ").append(clear).append(" clear above the floor, so ").append(clear - 1).append(" above a sapling on dirt.\n");
            out.append("Oak sapling in front of the helm grew into a tree after 200 growth attempts: ").append(grew).append('\n');
        }
        finally
        {
            for (var left : HullEntities.inBox(level, Entity.class, WorldStore.bounds(ship).box().inflate(2)).stream().filter(e -> !(e instanceof Player)).toList())
                left.discard();
            StationGameTest.cleanup(level, ship);
            var store = WorldStore.get(server);
            var world = store.section("crashWorld");
            for (var key : Set.copyOf(world.keySet()))
                world.remove(key);
            store.section("crashSites").remove(PLANET);
        }
        write("fuel-and-sapling", out);
        ctx.succeed();
    }

    @GameTest(maxTicks = 12000)
    public void fuelNearEachPlanetTypesLanding(GameTestHelper ctx) throws IOException
    {
        if (!wanted())
        {
            ctx.succeed();
            return;
        }
        var server = ctx.getLevel().getServer();
        int radius = 72;
        int[][] spots = {{0, 0}, {1500, -900}};
        var out = new StringBuilder();
        out.append("Within ").append(radius).append(" blocks (the tether) of two spots per type. 'near' is within 16 blocks of the column's ground; a lava bucket burns as 12.5 coal, a log as 0.19 (or 1 as charcoal), a kelp as 0.25 (dried into blocks)\n");
        out.append("type | spot | coal ore near | coal ore deep | lava sources near | lava deep | logs | kelp | dead bushes\n");
        for (var type : new String[]{"desert", "ice", "lava", "ocean", "jungle", "barren"})
        {
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse("nullspace:surface_" + type + "_a")));
            if (level == null)
            {
                out.append(type).append(" | no level\n");
                continue;
            }
            for (var spot : spots)
            {
                long coalNear = 0, coalDeep = 0, lavaNear = 0, lavaDeep = 0, logs = 0, kelp = 0, bushes = 0;
                for (int cx = (spot[0] - radius) >> 4; cx <= (spot[0] + radius) >> 4; cx++)
                    for (int cz = (spot[1] - radius) >> 4; cz <= (spot[1] + radius) >> 4; cz++)
                        level.getChunk(cx, cz);
                for (int x = spot[0] - radius; x <= spot[0] + radius; x++)
                    for (int z = spot[1] - radius; z <= spot[1] + radius; z++)
                    {
                        int dx = x - spot[0], dz = z - spot[1];
                        if (dx * dx + dz * dz > radius * radius)
                            continue;
                        int ground = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                        for (int y = level.getMinY(); y <= top; y++)
                        {
                            var pos = new BlockPos(x, y, z);
                            var state = level.getBlockState(pos);
                            boolean near = y >= ground - 16;
                            if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE))
                            {
                                if (near)
                                    coalNear++;
                                else
                                    coalDeep++;
                            }
                            else if (state.getFluidState().is(FluidTags.LAVA) && state.getFluidState().isSource())
                            {
                                if (near)
                                    lavaNear++;
                                else
                                    lavaDeep++;
                            }
                            else if (state.is(BlockTags.LOGS))
                                logs++;
                            else if (state.is(Blocks.KELP) || state.is(Blocks.KELP_PLANT))
                                kelp++;
                            else if (state.is(Blocks.DEAD_BUSH))
                                bushes++;
                        }
                    }
                out.append(type).append(" | ").append(spot[0]).append(',').append(spot[1]).append(" | ").append(coalNear).append(" | ").append(coalDeep).append(" | ").append(lavaNear).append(" | ").append(lavaDeep).append(" | ").append(logs).append(" | ").append(kelp).append(" | ").append(bushes).append('\n');
            }
        }
        write("planet-fuel", out);
        ctx.succeed();
    }

    /**
     * What a small crash's repair needs (docs/design/planet-resources.md, escaping a crash: about 17 iron, 18 copper, 5 redstone, 3 sand, 17 planks and 40
     * cobblestone) against what lies within the tether of two spots on each planet type, in blocks: ore at any depth under the spot (a player digs down),
     * sand, logs and stone near the surface. An ore block gives one raw iron, two to five raw copper, four or five redstone; a log four planks. On a
     * breathable world the kit's sapling and dirt grow wood, so only an airless one must have trees; sand on an airless world comes from its mobs as well,
     * so only the breathable types and the desert must have it in the ground. Fails, after writing the table, if any type is short.
     */
    @GameTest(maxTicks = 12000)
    public void repairMaterialsNearEachPlanetTypesLanding(GameTestHelper ctx) throws IOException
    {
        if (!wanted())
        {
            ctx.succeed();
            return;
        }
        var server = ctx.getLevel().getServer();
        int radius = 72;
        int[][] spots = {{0, 0}, {1500, -900}};
        var out = new StringBuilder();
        var shortOn = new StringBuilder();
        out.append("Within ").append(radius).append(" blocks (the tether) of two spots per type; ores at any depth, the rest within 16 blocks of the column's ground\n");
        out.append("type | spot | iron ore | copper ore | redstone ore | coal ore | sand | logs | stone\n");
        for (var type : new String[]{"desert", "ice", "lava", "ocean", "jungle", "barren", "toxic"})
        {
            var level = server.getLevel(ResourceKey.create(Registries.DIMENSION, Identifier.parse("nullspace:surface_" + type + "_a")));
            if (level == null)
            {
                out.append(type).append(" | no level\n");
                continue;
            }
            for (var spot : spots)
            {
                long iron = 0, copper = 0, redstone = 0, coal = 0, sand = 0, logs = 0, stone = 0;
                for (int cx = (spot[0] - radius) >> 4; cx <= (spot[0] + radius) >> 4; cx++)
                    for (int cz = (spot[1] - radius) >> 4; cz <= (spot[1] + radius) >> 4; cz++)
                        level.getChunk(cx, cz);
                for (int x = spot[0] - radius; x <= spot[0] + radius; x++)
                    for (int z = spot[1] - radius; z <= spot[1] + radius; z++)
                    {
                        int dx = x - spot[0], dz = z - spot[1];
                        if (dx * dx + dz * dz > radius * radius)
                            continue;
                        int ground = level.getHeight(Heightmap.Types.OCEAN_FLOOR, x, z);
                        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                        for (int y = level.getMinY(); y <= top; y++)
                        {
                            var state = level.getBlockState(new BlockPos(x, y, z));
                            boolean near = y >= ground - 16;
                            if (state.is(BlockTags.IRON_ORES))
                                iron++;
                            else if (state.is(BlockTags.COPPER_ORES))
                                copper++;
                            else if (state.is(Blocks.REDSTONE_ORE) || state.is(Blocks.DEEPSLATE_REDSTONE_ORE))
                                redstone++;
                            else if (state.is(Blocks.COAL_ORE) || state.is(Blocks.DEEPSLATE_COAL_ORE))
                                coal++;
                            else if (near && state.is(BlockTags.SAND))
                                sand++;
                            else if (near && state.is(BlockTags.LOGS))
                                logs++;
                            else if (near && state.is(BlockTags.BASE_STONE_OVERWORLD))
                                stone++;
                        }
                    }
                out.append(type).append(" | ").append(spot[0]).append(',').append(spot[1]).append(" | ").append(iron).append(" | ").append(copper).append(" | ").append(redstone).append(" | ").append(coal).append(" | ").append(sand).append(" | ").append(logs).append(" | ").append(stone).append('\n');
                boolean breathable = type.equals("ocean") || type.equals("jungle"), groundSand = breathable || type.equals("desert");
                if (iron < 17 || copper < 6 || redstone < 2 || coal < 8 || !breathable && logs < 5 || stone < 40 || groundSand && sand < 3)
                    shortOn.append(type).append(" at ").append(spot[0]).append(',').append(spot[1]).append("; ");
            }
        }
        write("repair-materials", out);
        ctx.assertTrue(shortOn.isEmpty(), "Every planet type has a small crash's repair within the tether: short on " + shortOn);
        ctx.succeed();
    }
}
