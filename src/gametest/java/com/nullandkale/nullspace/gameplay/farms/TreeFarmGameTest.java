package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.content.AlienPlants;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.BodyType;
import com.nullandkale.nullspace.testing.TestPads;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.phys.AABB;

/**
 * The Tree Farm and its drones (docs/design/planet-farms.md#tree-farm, docs/development/0.10.0-build-plan.md#commit-2-drones-and-the-tree-farm): a grown
 * tree felled whole into the chest and a sapling planted in its place, four giant saplings planted as a 2×2 and the giant felled, every stop and its reason,
 * no work without air, alien saplings farmed on their own world's ground without air, the ring refused both ways, the simulation ticket on its ring's
 * chunks, and drones home through a restart, one lost when killed.
 */
public final class TreeFarmGameTest
{
    /** A farm's ground: the farm on the west side of a ring round a {@code size} square of dirt, a chest west of it and a generator north of it. */
    private record Farm(BlockPos at, PadScanner.Pad pad)
    {
        TreeFarmBlockEntity entity(ServerLevel level)
        {
            return (TreeFarmBlockEntity) level.getBlockEntity(at);
        }

        Container chest(ServerLevel level)
        {
            return (Container) level.getBlockEntity(at.west());
        }

        MachineBlockEntity generator(ServerLevel level)
        {
            return (MachineBlockEntity) level.getBlockEntity(at.north());
        }

        List<TreeGrid.Site> sites()
        {
            return TreeGrid.sites(pad);
        }

        /** The air the trees grow in: the ring and eight blocks round it, forty up. */
        AABB space()
        {
            return new AABB(pad.minX() - 9, pad.y() + 1, pad.minZ() - 9, pad.maxX() + 10, pad.y() + 41, pad.maxZ() + 10);
        }
    }

    /** Lays out a farm at {@code corner} (the ring's north-west corner on the floor's level) and holds its chunks; the blocks go in once they have loaded. */
    private static Farm farm(GameTestHelper ctx, ServerLevel level, BlockPos corner, int size)
    {
        var pad = new PadScanner.Pad(corner.getX() + 1, corner.getX() + size, corner.getY(), corner.getZ() + 1, corner.getZ() + size);
        var farm = new Farm(new BlockPos(corner.getX(), corner.getY() + 1, corner.getZ() + 1 + size / 2), pad);
        for (var chunk : FarmArea.chunks(new int[]{pad.minX() - 10, pad.minZ() - 10, pad.maxX() + 10, pad.maxZ() + 10}))
            TestWaits.hold(ctx, level, chunk.x(), chunk.z());
        return farm;
    }

    /** Builds a farm's blocks: stone under it all, the cobblestone ring and a grass and dirt floor, clear air above, the farm with its drones, the chest and a generator with coal. */
    private static void build(ServerLevel level, Farm farm, int drones, int coal)
    {
        build(level, farm, drones, coal, null);
    }

    /** As {@link #build(ServerLevel, Farm, int, int)}, with a floor of {@code cover} instead of grass and dirt when it is given. */
    private static void build(ServerLevel level, Farm farm, int drones, int coal, Block cover)
    {
        var pad = farm.pad();
        var space = farm.space();
        for (int x = (int) space.minX; x < space.maxX; x++)
            for (int z = (int) space.minZ; z < space.maxZ; z++)
            {
                var floor = new BlockPos(x, pad.y(), z);
                boolean inside = x >= pad.minX() && x <= pad.maxX() && z >= pad.minZ() && z <= pad.maxZ();
                level.setBlock(floor.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                // The floor is grass and dirt, as a player's would be; grass is not in the dirt tag, so both must count.
                Block ground = cover != null ? cover : (x + z) % 2 == 0 ? Blocks.GRASS_BLOCK : Blocks.DIRT;
                level.setBlock(floor, (inside ? ground : pad.onRing(x, z) ? Blocks.COBBLESTONE : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int y = pad.y() + 1; y < space.maxY; y++)
                    level.setBlock(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        level.setBlock(farm.at(), FarmBlocks.TREE_FARM.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(farm.at().west(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(farm.at().north(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        if (coal > 0)
            farm.generator(level).setItem(3, new ItemStack(Items.COAL, coal));
        if (drones > 0)
            farm.entity(level).setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, drones));
    }

    /** Grows a tree on a site from saplings standing there, as a random tick would. */
    private static void grow(GameTestHelper ctx, ServerLevel level, BlockPos at, TreeGrower grower)
    {
        var state = level.getBlockState(at);
        ctx.assertTrue(grower.growTree(level, level.getChunkSource().getGenerator(), at, state, level.getRandom()), "The tree grows at " + at + " from " + state);
    }

    private static int count(Container container, Item item)
    {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++)
            if (container.getItem(i).is(item))
                total += container.getItem(i).getCount();
        return total;
    }

    /** The logs, and the leaves that are not a player's, standing in an area. */
    private static int treeBlocks(ServerLevel level, AABB area, boolean logs)
    {
        int found = 0;
        for (var pos : BlockPos.betweenClosed((int) area.minX, (int) area.minY, (int) area.minZ, (int) area.maxX - 1, (int) area.maxY - 1, (int) area.maxZ - 1))
        {
            var state = level.getBlockState(pos);
            if (logs ? state.is(BlockTags.LOGS) : state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT))
                found++;
        }
        return found;
    }

    private static int drones(ServerLevel level, Farm farm)
    {
        return com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, com.nullandkale.nullspace.gameplay.farms.Drone.class, farm.space()).size();
    }

    @GameTest(maxTicks = 2400)
    public void aGrownTreeIsFelledWholeIntoTheChestAndASaplingPlantedInItsPlace(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var farm = farm(ctx, level, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 7);
        TestWaits.loaded(ctx, () ->
        {
            build(level, farm, 1, 8);
            var site = farm.sites().getFirst().at();
            level.setBlock(site, Blocks.BIRCH_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
            grow(ctx, level, site, TreeGrower.BIRCH);
            int logs = treeBlocks(level, farm.space(), true);
            ctx.assertTrue(logs >= 5 && treeBlocks(level, farm.space(), false) > 10, "A birch stands on the site: " + logs + " logs");
            farm.chest(level).setItem(0, new ItemStack(Items.BIRCH_SAPLING, 1));
            var entity = farm.entity(level);
            int fuel = farm.generator(level).available();
            ctx.assertTrue(FarmMachines.groundStatus(level, farm.at().north(), farm.generator(level)).equals("Powering the farm machine beside it"), "The generator says it powers the farm");
            FarmMachines.start(level, farm.at()).orElseThrow();
            TestWaits.describing(ctx, () -> "the drone felling the birch: " + entity.out() + " out, status " + entity.status());
            TestWaits.until(ctx, () -> entity.felled() >= 1, () ->
            {
                ctx.assertTrue(treeBlocks(level, farm.space(), true) == 0 && treeBlocks(level, farm.space(), false) == 0, "Every log and leaf of the tree is taken");
                TestWaits.describing(ctx, () -> "the drone home and the sapling planted: " + entity.out() + " out, site " + level.getBlockState(site));
                TestWaits.until(ctx, () -> entity.out() == 0 && level.getBlockState(site).getBlock() instanceof SaplingBlock, () ->
                {
                    ctx.assertTrue(count(farm.chest(level), Items.BIRCH_LOG) == logs, "Every log is in the chest: " + count(farm.chest(level), Items.BIRCH_LOG) + " of " + logs);
                    ctx.assertTrue(entity.getItem(0).is(FarmBlocks.DRONE_ITEM) && entity.getItem(0).getCount() == 1 && drones(level, farm) == 0, "The drone is back in its slot, and no drone is left in the world");
                    ctx.assertTrue(farm.generator(level).available() < fuel, "Its flight burned the generator's fuel");
                    ctx.assertTrue(entity.buffer().isEmpty(), "Nothing waits with nowhere to go");
                    ctx.assertTrue(FarmMachines.ticketed(level, farm.at()).isEmpty(), "A farm not switched on holds no ticket");
                    com.nullandkale.nullspace.testing.TestBlocks.set(level, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    ctx.assertTrue(FarmMachines.record(level, farm.at()).isEmpty(), "A broken farm's record is gone");
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 4800)
    public void fourJungleSaplingsGoInAsATwoByTwoAndTheGiantTheyGrowIsFelled(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var farm = farm(ctx, level, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 7);
        TestWaits.loaded(ctx, () ->
        {
            build(level, farm, 1, 32);
            farm.chest(level).setItem(0, new ItemStack(Items.JUNGLE_SAPLING, 4));
            var entity = farm.entity(level);
            var site = farm.sites().getFirst();
            FarmMachines.start(level, farm.at()).orElseThrow();
            TestWaits.describing(ctx, () -> "four saplings planted: " + entity.out() + " out, status " + entity.status());
            TestWaits.until(ctx, () -> entity.out() == 0 && site.cells(true).stream().allMatch(cell -> level.getBlockState(cell).is(Blocks.JUNGLE_SAPLING)), () ->
            {
                ctx.assertTrue(site.wide() && count(farm.chest(level), Items.JUNGLE_SAPLING) == 0, "All four went in as a 2x2");
                ctx.assertTrue(entity.status() == FarmStop.GROWING && FarmMachines.running(level, farm.at()).isPresent(), "It waits for them to grow: " + entity.status());
                grow(ctx, level, site.at(), TreeGrower.JUNGLE);
                int logs = treeBlocks(level, farm.space(), true);
                ctx.assertTrue(site.cells(true).stream().allMatch(cell -> level.getBlockState(cell).is(BlockTags.LOGS)) && logs > 30, "A giant jungle tree stands on all four: " + logs + " logs");
                TestWaits.describing(ctx, () -> "the giant felled: " + entity.out() + " out, felled " + entity.felled());
                TestWaits.until(ctx, () -> entity.felled() >= 1 && entity.out() == 0, () ->
                {
                    ctx.assertTrue(treeBlocks(level, farm.space(), true) == 0, "Every log of the giant is taken, branches too: " + treeBlocks(level, farm.space(), true));
                    ctx.assertTrue(treeBlocks(level, farm.space(), false) == 0, "and every leaf: " + treeBlocks(level, farm.space(), false));
                    ctx.assertTrue(count(farm.chest(level), Items.JUNGLE_LOG) == logs, "and every log is in the chest: " + count(farm.chest(level), Items.JUNGLE_LOG) + " of " + logs);
                    com.nullandkale.nullspace.testing.TestBlocks.set(level, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 2400)
    public void everyStopSaysWhyHoldsNoTicketAndTheRingIsRefusedBothWays(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var square = TestPlaces.ground(ctx, 100);
        var reasons = List.of(FarmStop.RING_BROKEN, FarmStop.PAD_RING, FarmStop.NO_DRONES, FarmStop.NO_CONTAINER, FarmStop.NO_GENERATOR, FarmStop.NO_FUEL, FarmStop.NO_SAPLINGS, FarmStop.OUTPUT_FULL);
        var farms = new ArrayList<Farm>();
        for (int i = 0; i < reasons.size(); i++)
            farms.add(farm(ctx, level, square.offset(40 + 40 * i, 0, 40), 7));
        String padName = "tree-farm-pad-" + UUID.randomUUID().toString().substring(0, 8);
        var padFarm = farms.get(reasons.indexOf(FarmStop.PAD_RING));
        var computer = new BlockPos(padFarm.pad().maxX() + 1, padFarm.pad().y() + 1, padFarm.pad().minZ() + 3);
        TestWaits.loaded(ctx, () ->
        {
            // The pad is registered first, as a pad built before anyone put a farm on its ring (a farm on a ring makes it the farm's, and the pad computer refuses it).
            try
            {
                TestPads.register(level, computer, padFarm.pad(), padName, false);
            }
            catch (java.io.IOException failed)
            {
                throw new IllegalStateException(failed);
            }
            for (int i = 0; i < reasons.size(); i++)
            {
                var reason = reasons.get(i);
                var farm = farms.get(i);
                // A farm whose chest or generator is taken away had nothing in it, so nothing drops.
                build(level, farm, reason == FarmStop.NO_DRONES ? 0 : 1, reason == FarmStop.NO_FUEL || reason == FarmStop.NO_GENERATOR ? 0 : 8);
                if (reason != FarmStop.NO_CONTAINER)
                    farm.chest(level).setItem(0, new ItemStack(Items.BIRCH_SAPLING, 4));
                switch (reason)
                {
                    case RING_BROKEN -> level.setBlock(new BlockPos(farm.pad().maxX() + 1, farm.pad().y(), farm.pad().minZ() + 2), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
                    case NO_CONTAINER -> level.setBlock(farm.at().west(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    case NO_GENERATOR -> level.setBlock(farm.at().north(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    // Dark oak grows only from four: three are nothing to plant.
                    case NO_SAPLINGS -> farm.chest(level).setItem(0, new ItemStack(Items.DARK_OAK_SAPLING, 3));
                    case OUTPUT_FULL ->
                    {
                        // A grown tree and a chest of dirt: the drone fells it and comes home with nowhere to put the wood.
                        var chest = farm.chest(level);
                        for (int slot = 0; slot < chest.getContainerSize(); slot++)
                            chest.setItem(slot, new ItemStack(Items.DIRT, 64));
                        var site = farm.sites().getFirst().at();
                        level.setBlock(site, Blocks.BIRCH_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
                        grow(ctx, level, site, TreeGrower.BIRCH);
                    }
                    default ->
                        {
                    }
                }
            }
            level.setBlock(computer, PadComputers.BLOCK.defaultBlockState(), Block.UPDATE_ALL);
            int logs = treeBlocks(level, farms.getLast().space(), true);
            var players = new ArrayList<UUID>();
            var runs = new ArrayList<com.nullandkale.nullspace.core.operations.Operation>();
            for (var farm : farms)
            {
                // Each switched on for a player of its own, so it would hold a ticket while it worked.
                players.add(UUID.randomUUID());
                ctx.assertTrue(FarmMachines.toggle(level, farm.at(), players.getLast(), "tree-farm-stop-test").startsWith("Chunk loading on"), "The switch goes on");
                runs.add(FarmMachines.start(level, farm.at()).orElseThrow());
            }
            TestWaits.onAll(ctx, runs, () ->
            {
                for (int i = 0; i < farms.size(); i++)
                {
                    var entity = farms.get(i).entity(level);
                    ctx.assertTrue(runs.get(i).note().equals(reasons.get(i).text()), "Farm " + i + " says why it stopped: " + runs.get(i).note() + ", expected " + reasons.get(i).text());
                    ctx.assertTrue(entity.status() == reasons.get(i), "Its screen shows it: " + entity.status());
                    ctx.assertTrue(entity.out() == 0 && drones(level, farms.get(i)) == 0, "A stopped farm has no drone out");
                    ctx.assertTrue(FarmMachines.ticketed(level, farms.get(i).at()).isEmpty(), "A stopped farm holds no ticket: " + reasons.get(i));
                }
                var full = farms.getLast();
                var buffered = full.entity(level).buffer().stream().filter(stack -> stack.is(Items.BIRCH_LOG)).mapToInt(ItemStack::getCount).sum();
                ctx.assertTrue(buffered == logs && treeBlocks(level, full.space(), true) == 0, "A full chest loses nothing: the felled tree's " + logs + " logs wait in the farm (" + buffered + ")");
                ctx.assertTrue(full.entity(level).getItem(0).getCount() == 1, "and its drone is home");
                // The pad computer refuses a farm's ring, as the farm refused the pad's.
                var drones = farms.get(reasons.indexOf(FarmStop.NO_DRONES));
                String said;
                try
                {
                    said = PadComputers.register(level, drones.at(), drones.pad(), "tree-farm-ring", false);
                }
                catch (java.io.IOException failed)
                {
                    throw new IllegalStateException(failed);
                }
                ctx.assertTrue(said.startsWith("This ring belongs to a Tree Farm"), "A pad computer refuses a farm's ring: " + said);
                // Nothing changed, so the next pass starts none of them again.
                TestWaits.nextPass(ctx, "farm-machines", () ->
                {
                    for (var farm : farms)
                        ctx.assertTrue(FarmMachines.running(level, farm.at()).isEmpty(), "A farm that cannot work is not started: " + farm.at());
                    // Room in the chest: the waiting wood goes in and the farm starts again.
                    for (int slot = 0; slot < 4; slot++)
                        full.chest(level).setItem(slot, ItemStack.EMPTY);
                    TestWaits.describing(ctx, () -> "the full farm's wood going in once there is room");
                    TestWaits.until(ctx, () -> full.entity(level).buffer().isEmpty(), () ->
                    {
                        ctx.assertTrue(count(full.chest(level), Items.BIRCH_LOG) == logs, "The waiting logs are in the chest");
                        var repository = PadRepository.get(level.getServer());
                        var kept = new ArrayList<>(repository.all());
                        kept.removeIf(pad -> pad.name().equals(padName) || pad.name().equals("tree-farm-ring"));
                        try
                        {
                            repository.replace(kept);
                        }
                        catch (java.io.IOException failed)
                        {
                            throw new IllegalStateException(failed);
                        }
                        level.setBlock(computer, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                        for (int i = 0; i < farms.size(); i++)
                        {
                            FarmMachines.toggle(level, farms.get(i).at(), players.get(i), "tree-farm-stop-test");
                            com.nullandkale.nullspace.testing.TestBlocks.set(level, farms.get(i).at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                        }
                        ctx.succeed();
                    });
                });
            });
        });
    }

    @GameTest(maxTicks = 1200)
    public void aFarmWithoutAirSaysSoAndSendsNoDrone(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        ServerLevel ares = server.getLevel(PlanetSurfaces.dimension(server, "sol_ares"));
        ctx.assertTrue(ares != null && !PlanetSurfaces.breathable(ares), "Ares exists and has no air");
        var farm = farm(ctx, ares, TestPlaces.ground(ctx, 160).offset(40, 0, 40), 7);
        TestWaits.loaded(ctx, () ->
        {
            build(ares, farm, 2, 8);
            farm.chest(ares).setItem(0, new ItemStack(Items.BIRCH_SAPLING, 4));
            var entity = farm.entity(ares);
            ctx.assertTrue(entity.problem(ares) == FarmStop.NO_AIR, "On airless ground it says plants need air: " + entity.problem(ares));
            var run = FarmMachines.start(ares, farm.at()).orElseThrow();
            TestWaits.on(ctx, run, () ->
            {
                ctx.assertTrue(run.note().equals(FarmStop.NO_AIR.text()) && entity.status() == FarmStop.NO_AIR, "It stops for want of air: " + run.note());
                ctx.assertTrue(entity.getItem(0).getCount() == 2 && count(farm.chest(ares), Items.BIRCH_SAPLING) == 4, "No drone went out and nothing was planted");
                com.nullandkale.nullspace.testing.TestBlocks.set(ares, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                ctx.succeed();
            });
        });
    }

    @GameTest(maxTicks = 2400)
    public void onItsOwnAirlessWorldAFarmPlantsTheAlienSaplingsOnThatGroundAndFellsTheirTrees(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        ServerLevel ares = server.getLevel(PlanetSurfaces.dimension(server, "sol_ares"));
        ctx.assertTrue(ares != null && !PlanetSurfaces.breathable(ares) && AlienPlants.GROUND.get(BodyType.DESERT) == Blocks.SAND, "Ares exists, a Desert world with no air and sand for ground");
        var farm = farm(ctx, ares, TestPlaces.ground(ctx, 160).offset(80, 0, 80), 7);
        TestWaits.loaded(ctx, () ->
        {
            build(ares, farm, 1, 16, Blocks.SAND);
            // Birch saplings first in the chest: they would starve without air, so the farm passes them over for the rustwood, Ares's own.
            farm.chest(ares).setItem(0, new ItemStack(Items.BIRCH_SAPLING, 4));
            farm.chest(ares).setItem(1, new ItemStack(AlienPlants.RUSTWOOD_SAPLING, 2));
            var entity = farm.entity(ares);
            ctx.assertTrue(entity.problem(ares) == null, "A ring round Ares's sand is a farm's ring, and with Ares's own saplings it has work without air: " + entity.problem(ares));
            var site = farm.sites().getFirst().at();
            FarmMachines.start(ares, farm.at()).orElseThrow();
            TestWaits.describing(ctx, () -> "a rustwood sapling planted: " + entity.out() + " out, status " + entity.status() + ", site " + ares.getBlockState(site));
            TestWaits.until(ctx, () -> entity.out() == 0 && ares.getBlockState(site).is(AlienPlants.RUSTWOOD_SAPLING), () ->
            {
                ctx.assertTrue(count(farm.chest(ares), Items.BIRCH_SAPLING) == 4, "No birch was planted: " + count(farm.chest(ares), Items.BIRCH_SAPLING) + " left of 4");
                var sapling = (SaplingBlock) AlienPlants.RUSTWOOD_SAPLING;
                sapling.advanceTree(ares, site, ares.getBlockState(site).setValue(SaplingBlock.STAGE, 1), ares.getRandom());
                int logs = 0;
                for (var pos : BlockPos.betweenClosed((int) farm.space().minX, (int) farm.space().minY, (int) farm.space().minZ, (int) farm.space().maxX - 1, (int) farm.space().maxY - 1, (int) farm.space().maxZ - 1))
                    logs += ares.getBlockState(pos).is(AlienPlants.RUSTWOOD_LOG) ? 1 : 0;
                int grown = logs;
                ctx.assertTrue(grown >= 4, "A rustwood grew on the site: " + grown + " logs");
                TestWaits.describing(ctx, () -> "the rustwood felled: " + entity.out() + " out, felled " + entity.felled());
                TestWaits.until(ctx, () -> entity.felled() >= 1 && entity.out() == 0, () ->
                {
                    ctx.assertTrue(count(farm.chest(ares), AlienPlants.RUSTWOOD_LOG.asItem()) == grown, "Every rustwood log is in the chest: " + count(farm.chest(ares), AlienPlants.RUSTWOOD_LOG.asItem()) + " of " + grown);
                    com.nullandkale.nullspace.testing.TestBlocks.set(ares, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 1200)
    public void aSwitchedOnFarmKeepsItsRingSimulatedWithNobodyNear(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        ctx.assertTrue(FarmMachines.SIMULATION.doesLoad() && FarmMachines.SIMULATION.doesSimulate() && !FarmMachines.SIMULATION.shouldKeepDimensionActive() && !FarmMachines.SIMULATION.persist(), "The farm's ticket loads and simulates, and lets its dimension idle");
        var corner = TestPlaces.ground(ctx, 100).offset(40, 0, 40);
        var farm = farm(ctx, level, corner, 13);
        var player = UUID.randomUUID();
        TestWaits.loaded(ctx, () ->
        {
            build(level, farm, 1, 8);
            // Saplings on every site: the farm has nothing to do but wait for them, holding its ticket so they grow.
            for (var site : farm.sites())
                level.setBlock(site.at(), Blocks.BIRCH_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
            var entity = farm.entity(level);
            ctx.assertTrue(FarmMachines.toggle(level, farm.at(), player, "tree-farm-ticket-test").startsWith("Chunk loading on"), "The switch goes on");
            FarmMachines.start(level, farm.at()).orElseThrow();
            var ring = new int[]{farm.pad().minX() - 1, farm.pad().minZ() - 1, farm.pad().maxX() + 1, farm.pad().maxZ() + 1};
            // Until it has looked over its ring it knows only its own block; then its ticket moves to the ring's chunks.
            TestWaits.describing(ctx, () -> "the farm's ticket on its ring: " + FarmMachines.ticketed(level, farm.at()) + ", status " + entity.status());
            TestWaits.until(ctx, () -> FarmMachines.ticketed(level, farm.at()).equals(FarmArea.chunks(ring)), () ->
            {
                ctx.assertTrue(java.util.Arrays.equals(entity.reach(), ring), "Its reach is its ring: " + java.util.Arrays.toString(entity.reach()));
                ctx.assertTrue(FarmMachines.ticketed(level, farm.at()).equals(FarmArea.chunks(ring)), "Its ticket holds its ring's chunks: " + FarmMachines.ticketed(level, farm.at()));
                ctx.assertTrue(entity.status() == FarmStop.GROWING, "It waits for its saplings: " + entity.status());
                // The test lets the chunks go: the farm's ticket alone keeps them, ticking blocks (random ticks grow saplings) but not entities.
                for (var chunk : FarmArea.chunks(new int[]{farm.pad().minX() - 10, farm.pad().minZ() - 10, farm.pad().maxX() + 10, farm.pad().maxZ() + 10}))
                    TestWaits.release(ctx, level, chunk.x(), chunk.z());
                TestWaits.describing(ctx, () -> "the ring's chunks ticking blocks by the farm's ticket alone");
                TestWaits.until(ctx, () -> FarmMachines.ticketed(level, farm.at()).stream().allMatch(chunk -> level.shouldTickBlocksAt(chunk.pack()) && !level.isPositionEntityTicking(chunk.getMiddleBlockPosition(farm.pad().y()))), () ->
                {
                    FarmMachines.toggle(level, farm.at(), player, "tree-farm-ticket-test");
                    com.nullandkale.nullspace.testing.TestBlocks.set(level, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    ctx.assertTrue(FarmMachines.ticketed(level, farm.at()).isEmpty(), "A broken farm's ticket goes");
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 3600)
    public void dronesComeHomeThroughARestartAndOneKilledIsLost(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var farm = farm(ctx, level, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 13);
        TestWaits.loaded(ctx, () ->
        {
            build(level, farm, 2, 16);
            var sites = farm.sites();
            for (var site : List.of(sites.getFirst(), sites.getLast()))
            {
                level.setBlock(site.at(), Blocks.BIRCH_SAPLING.defaultBlockState(), Block.UPDATE_ALL);
                grow(ctx, level, site.at(), TreeGrower.BIRCH);
            }
            var entity = farm.entity(level);
            FarmMachines.start(level, farm.at()).orElseThrow();
            TestWaits.describing(ctx, () -> "both drones out: " + entity.out());
            TestWaits.until(ctx, () -> entity.out() == 2, () ->
            {
                ctx.assertTrue(entity.getItem(0).isEmpty() && drones(level, farm) == 2, "Both drones are out as entities and the slot is empty");
                // What a save holds while they are out is what a restart reads: both drones back in the slot (drones themselves are never saved).
                var tag = entity.saveWithoutMetadata(level.registryAccess());
                var copy = new TreeFarmBlockEntity(farm.at(), entity.getBlockState());
                copy.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tag));
                ctx.assertTrue(copy.getItem(0).is(FarmBlocks.DRONE_ITEM) && copy.getItem(0).getCount() == 2 && copy.out() == 0, "A restart finds both drones in the slot: " + copy.getItem(0));
                // One drone is destroyed: it is lost, and the other fells both trees.
                entity.drones().getFirst().kill(level);
                TestWaits.describing(ctx, () -> "the other drone felling both trees: felled " + entity.felled() + ", " + entity.out() + " out");
                TestWaits.until(ctx, () -> entity.felled() >= 2 && entity.out() == 0, () ->
                {
                    ctx.assertTrue(entity.getItem(0).getCount() == 1, "One drone is home and the killed one is lost: " + entity.getItem(0));
                    ctx.assertTrue(drones(level, farm) == 0, "No drone entity is left after the work");
                    ctx.assertTrue(treeBlocks(level, farm.space(), true) == 0, "Both trees are felled");
                    com.nullandkale.nullspace.testing.TestBlocks.set(level, farm.at(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                    ctx.succeed();
                });
            });
        });
    }
}
