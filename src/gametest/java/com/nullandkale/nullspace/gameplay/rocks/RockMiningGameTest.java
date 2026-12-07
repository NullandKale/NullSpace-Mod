package com.nullandkale.nullspace.gameplay.rocks;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.dev.SphereLab;
import com.nullandkale.nullspace.gameplay.combat.ShipCombat;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmMachines;
import com.nullandkale.nullspace.gameplay.farms.FarmStop;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.model.space.BrokenRocks;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.TestZones;

import java.util.*;
import java.util.function.DoublePredicate;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

/**
 * Asteroid mining (docs/design/planet-farms.md#asteroid-mining, docs/development/0.10.0-build-plan.md#commit-3-asteroid-mining): the cannon breaks a rock in
 * as many hits as its size takes and the scoop gathers what it held within 64 blocks; out of reach or out of room it is lost; a broken rock is gone from the
 * shots and the save until it comes back; drones in a scoop mine the rocks in reach while someone is aboard and say why they stop; nebulae and rogue planets
 * have rock fields, and a view saved by an older layout is rebuilt with them.
 */
public final class RockMiningGameTest
{
    /** The cannon's muzzle in a SphereLab ship with its weapon at (31, 15, 16) facing east: where its shots start, in the ship's frame. */
    private static final Vec3 MUZZLE = new Vec3(32.1, 15.5, 16.5);

    private static final List<GalaxyPlan.FeatureType> ROCKY = List.of(GalaxyPlan.FeatureType.NEBULA, GalaxyPlan.FeatureType.ROGUE_PLANET, GalaxyPlan.FeatureType.ASTEROID_FIELD);

    /** The chart's rock zones that the travel tests do not go to: nebulae first, then rogue planets, then asteroid fields. */
    private static List<String> rockZones(MinecraftServer server)
    {
        String elsewhere = TestZones.elsewhere(server);
        return StarSystems.galaxy(server).features().stream().filter(f -> ROCKY.contains(f.type()) && !f.id().equals(elsewhere)).sorted(Comparator.comparingInt(f -> ROCKY.indexOf(f.type()))).map(GalaxyPlan.Feature::id).toList();
    }

    /** A SphereLab ship in a rock zone, a Cargo Scoop on its first deck with a chest on it; armed, it has a cannon and the systems to power it and the scoop. */
    private static CompoundTag ship(ServerLevel level, BlockPos base, String zone, boolean armed)
    {
        var store = WorldStore.get(level.getServer());
        SphereLab.buildShip(level, base.below());
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", TravelService.SPACE.identifier().toString());
        ship.putLong("base", base.asLong());
        ship.putLong("controller", SphereLab.controller(base.below()).asLong());
        ship.putString("localSpace", zone);
        ship.putDouble("simYaw", 0);
        ship.put("crew", new ListTag());
        TestVessels.add(store, ship);
        level.setBlock(scoop(base), FarmBlocks.CARGO_SCOOP.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(scoop(base).above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        if (armed)
        {
            level.setBlock(base.offset(31, 15, 16), ModBlocks.WEAPON.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST), 18);
            level.setBlock(base.offset(14, 5, 21), ModBlocks.GENERATOR.defaultBlockState(), 18);
            FuelSystem.provision(level, base.offset(14, 5, 21), 64);
            level.setBlock(base.offset(15, 5, 21), ModBlocks.BATTERY.defaultBlockState(), 18);
            level.setBlock(base.offset(16, 5, 21), ModBlocks.AIR_SUPPLY.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.NORTH), 18);
            SystemsUpgrade.upgrade(level, ship);
            ship.getCompoundOrEmpty("systems").putIntArray("requests", new int[]{1, 2, 1, 0, 0, 2});
        }
        return ship;
    }

    private static BlockPos scoop(BlockPos base)
    {
        return base.offset(13, 5, 21);
    }

    private static void hold(GameTestHelper ctx, ServerLevel level, BlockPos base)
    {
        for (int x = base.getX() >> 4; x <= (base.getX() + 32) >> 4; x++)
            for (int z = base.getZ() >> 4; z <= (base.getZ() + 32) >> 4; z++)
                TestWaits.hold(ctx, level, x, z);
    }

    private static ServerPlayer aboard(GameTestHelper ctx, ServerLevel level, BlockPos base)
    {
        var player = ctx.makeMockServerPlayerInLevel();
        player.teleportTo(level, base.getX() + 16.5, base.getY() + 15, base.getZ() + 23.5, Set.of(), 0, 0, true);
        return player;
    }

    private static List<SpaceDefinition.Body> instances(MinecraftServer server, String zone)
    {
        return SpaceDefinitionCodec.decode(SceneCatalog.region(server, zone)).instances();
    }

    private static boolean broken(MinecraftServer server, String zone, int index)
    {
        return BrokenRocks.isBroken(SceneCatalog.region(server, zone), index);
    }

    /**
     * Puts the ship so its cannon points east at a standing rock of the dense field near the arrival point, {@code gap} blocks short of it, the rock first in
     * line: one whose radius passes {@code size}, away from the arrival point where other vessels come. Returns the rock's index.
     */
    private static int aim(GameTestHelper ctx, MinecraftServer server, String zone, CompoundTag ship, DoublePredicate size, double gap, Set<Integer> used)
    {
        var rocks = instances(server, zone);
        for (int i = 0; i < rocks.size(); i++)
        {
            var rock = rocks.get(i);
            if (rock.kind() != 3 || !rock.id().contains(":near:") || used.contains(i) || broken(server, zone, i) || !size.test(rock.radius()) || rock.center().length() < 150)
                continue;
            var muzzle = rock.center().subtract(rock.radius() + gap, 0, 0);
            var hit = Rocks.trace(server, zone, muzzle, new Vec3(1, 0, 0), gap + 2 * rock.radius());
            if (hit.isEmpty() || hit.get().index() != i)
                continue;
            TestPlaces.sceneAt(ship, muzzle.subtract(MUZZLE));
            used.add(i);
            return i;
        }
        ctx.fail("The rock zone " + zone + " has no standing rock to aim at");
        return -1;
    }

    private static String fire(ServerPlayer player, CompoundTag ship)
    {
        ship.putLong("weaponReadyAt", 0);
        var controller = WorldStore.pos(ship, "controller");
        try
        {
            return ShipCombat.fire(player, controller);
        }
        catch (IllegalArgumentException refused)
        {
            // What the refusal saw: the ship the controller resolves to, and its power, against the test's own record.
            var level = (ServerLevel) player.level();
            var owner = com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology.find(level, controller).ship();
            throw new IllegalStateException(refused.getMessage() + " on tick " + level.getGameTime() + ": the test's ship " + power(level, ship) + "; the controller's " + (owner == ship ? "is the same record" : power(level, owner)), refused);
        }
    }

    private static String power(ServerLevel level, CompoundTag ship)
    {
        if (ship == null)
            return "none";
        var machines = new TreeMap<String, Integer>();
        for (var at : ShipSystems.equipment(level, ship))
            machines.merge(net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(level.getBlockState(at).getBlock()).getPath(), 1, Integer::sum);
        // The battery the fixture places, beside the generator.
        int stored = ShipSystems.enabled(ship) ? ShipSystems.deviceEnergy(ship, WorldStore.pos(ship, "base").offset(15, 5, 21)) : 0;
        return ship.getStringOr("id", "") + " (systems " + ShipSystems.enabled(ship) + ", controls " + ShipSystems.power(level, ship, PowerBus.System.CONTROLS) + ", air " + ShipSystems.power(level, ship, PowerBus.System.AIR) + ", weapons " + ShipSystems.power(level, ship, PowerBus.System.WEAPONS) + ", machines " + machines + ", fuel " + FuelSystem.available(level, ship) + ", battery " + stored + ", requests " + Arrays.toString(ship.getCompoundOrEmpty("systems").getIntArray("requests").orElse(new int[0])) + ")";
    }

    private static Map<Item, Integer> contents(Container container)
    {
        var counts = new HashMap<Item, Integer>();
        for (int i = 0; i < container.getContainerSize(); i++)
            if (!container.getItem(i).isEmpty())
                counts.merge(container.getItem(i).getItem(), container.getItem(i).getCount(), Integer::sum);
        return counts;
    }

    private static Map<Item, Integer> plus(Map<Item, Integer> counts, List<ItemStack> stacks)
    {
        var sum = new HashMap<>(counts);
        for (var stack : stacks)
            sum.merge(stack.getItem(), stack.getCount(), Integer::sum);
        return sum;
    }

    @GameTest(maxTicks = 600)
    public void theCannonBreaksRocksIntoTheScoopLosesThemOutOfReachOrRoomAndABrokenRockStaysGoneUntilItComesBack(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        String zone = rockZones(server).getFirst();
        var anchor = TestPlaces.ground(ctx, 0);
        var base = new BlockPos(anchor.getX(), 96, anchor.getZ());
        var ship = ship(level, base, zone, true);
        var player = aboard(ctx, level, base);
        hold(ctx, level, base);
        TestWaits.loaded(ctx, () -> TestWaits.until(ctx, () -> ShipSystems.power(level, ship, PowerBus.System.WEAPONS) >= 2, () ->
        {
            var chest = (Container) level.getBlockEntity(scoop(base).above());
            var used = new HashSet<Integer>();
            long revision = SceneCatalog.region(server, zone).getLongOr("revision", 0);

            // A small rock 20 blocks off breaks at one hit, and all it held goes into the chest on the scoop.
            int small = aim(ctx, server, zone, ship, r -> r < 8, 20, used);
            var held = Rocks.held(server, zone, small);
            ctx.assertTrue(!held.isEmpty(), "A rock holds something");
            String result = fire(player, ship);
            ctx.assertTrue(result.startsWith("Rock broken: ") && result.endsWith(" into the scoop"), "The shot breaks the rock into the scoop: " + result);
            ctx.assertTrue(contents(chest).equals(plus(Map.of(), held)), "The chest holds what the rock held: " + contents(chest) + ", expected " + held);
            ctx.assertTrue(broken(server, zone, small), "The rock is broken");
            ctx.assertTrue(SceneCatalog.region(server, zone).getLongOr("revision", 0) == revision + 1, "Breaking it raised the region's revision, so viewers are sent the change");
            var muzzle = com.nullandkale.nullspace.gameplay.scene.SceneService.pose(ship).toUniverse(MUZZLE);
            var after = Rocks.trace(server, zone, muzzle, new Vec3(1, 0, 0), 200);
            ctx.assertTrue(after.isEmpty() || after.get().index() != small, "A shot passes where the broken rock was");

            // A rock of 8 blocks or more takes a second hit; the first leaves it standing and gives nothing.
            int big = aim(ctx, server, zone, ship, r -> r >= 8 && r < 16, 20, used);
            var before = contents(chest);
            result = fire(player, ship);
            ctx.assertTrue(result.equals("Rock hit: 1 more hit breaks it"), "The first hit says what is left: " + result);
            ctx.assertTrue(!broken(server, zone, big) && contents(chest).equals(before), "The rock stands and the chest is as it was");
            var bigHeld = Rocks.held(server, zone, big);
            result = fire(player, ship);
            ctx.assertTrue(result.startsWith("Rock broken: ") && result.endsWith(" into the scoop"), "The second hit breaks it: " + result);
            ctx.assertTrue(broken(server, zone, big) && contents(chest).equals(plus(before, bigHeld)), "and what it held is in the chest");

            // Broken 80 blocks off, past the scoop's 64, what a rock held is lost.
            int far = aim(ctx, server, zone, ship, r -> r < 8, 80, used);
            before = contents(chest);
            result = fire(player, ship);
            ctx.assertTrue(result.startsWith("Rock broken out of the scoop's reach (64 blocks): ") && result.endsWith(" lost"), "A rock broken out of reach is lost: " + result);
            ctx.assertTrue(broken(server, zone, far) && contents(chest).equals(before), "It is broken all the same, and nothing came in");

            // With no room in the chest, it is lost too, and the chest loses nothing.
            for (int i = 0; i < chest.getContainerSize(); i++)
                chest.setItem(i, new ItemStack(Items.DIRT, 64));
            int full = aim(ctx, server, zone, ship, r -> r < 8, 20, used);
            result = fire(player, ship);
            ctx.assertTrue(result.endsWith(" lost, with no powered scoop aboard with room for it"), "A rock with no room for it is lost: " + result);
            ctx.assertTrue(broken(server, zone, full) && contents(chest).equals(Map.of(Items.DIRT, 64 * chest.getContainerSize())), "The full chest is as it was");

            // The broken rocks are in the saved store, so a restart keeps them broken.
            var store = WorldStore.get(server);
            store.save();
            try
            {
                var saved = WorldStore.read(store.storeFile()).getCompoundOrEmpty("localScenes").getCompoundOrEmpty(zone);
                var savedBroken = BrokenRocks.broken(saved);
                for (int index : List.of(small, big, far, full))
                    ctx.assertTrue(Arrays.stream(savedBroken).anyMatch(i -> i == index), "The saved region has rock " + index + " broken: " + Arrays.toString(savedBroken));
            }
            catch (java.io.IOException error)
            {
                throw new java.io.UncheckedIOException(error);
            }

            // When their time comes the rocks are back, read as the region is read; the shot meets the small one again.
            var scene = SceneCatalog.region(server, zone);
            var indices = BrokenRocks.broken(scene);
            var backs = scene.getLongArray(BrokenRocks.BACK).orElseThrow();
            var mine = Set.of(small, big, far, full);
            var order = new ArrayList<Integer>();
            for (int i = 0; i < indices.length; i++)
                if (mine.contains(indices[i]))
                    order.add(i);
            for (int i = 0; i < indices.length; i++)
                if (!mine.contains(indices[i]))
                    order.add(i);
            // This test's rocks come back now; any other test's keep their times, after them in the list.
            var nextIndices = new int[indices.length];
            var nextBacks = new long[indices.length];
            for (int i = 0; i < order.size(); i++)
            {
                nextIndices[i] = indices[order.get(i)];
                nextBacks[i] = mine.contains(nextIndices[i]) ? 0 : backs[order.get(i)];
            }
            scene.putIntArray(BrokenRocks.BROKEN, nextIndices);
            scene.putLongArray(BrokenRocks.BACK, nextBacks);
            long beforeRegrowth = scene.getLongOr("revision", 0);
            for (int index : mine)
                ctx.assertTrue(!broken(server, zone, index), "Rock " + index + " is back");
            ctx.assertTrue(SceneCatalog.region(server, zone).getLongOr("revision", 0) == beforeRegrowth + 1, "The rocks coming back raised the revision once");
            TestPlaces.sceneAt(ship, Vec3.ZERO);
            var smallRock = instances(server, zone).get(small);
            var again = Rocks.trace(server, zone, smallRock.center().subtract(smallRock.radius() + 20, 0, 0), new Vec3(1, 0, 0), 20 + 2 * smallRock.radius());
            ctx.assertTrue(again.isPresent() && again.get().index() == small, "A shot meets the rock that came back");
            for (int i = 0; i < chest.getContainerSize(); i++)
                chest.setItem(i, ItemStack.EMPTY);
            ctx.succeed();
        }));
    }

    @GameTest(maxTicks = 1200)
    public void dronesMineTheRocksInReachIntoTheChestWhileSomeoneIsAboardAndSayWhyTheyStop(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var zones = rockZones(server);
        String zone = zones.get(Math.min(1, zones.size() - 1));
        var anchor = TestPlaces.ground(ctx, 0);
        var base = new BlockPos(anchor.getX(), 96, anchor.getZ());
        var ship = ship(level, base, zone, false);
        hold(ctx, level, base);
        // The middle of the ship goes beside a big rock at the edge of the wide belt, with a few rocks in reach: the drones' work, rock by rock.
        var rocks = instances(server, zone);
        Vec3 middle = null;
        List<Integer> inReach = List.of();
        search : for (var rock : rocks)
        {
            if (rock.kind() != 3 || !rock.id().contains(":field:"))
                continue;
            for (var direction : Direction.values())
            {
                var at = rock.center().add(Vec3.atLowerCornerOf(direction.getUnitVec3i()).scale(rock.radius() + 40));
                var reach = new ArrayList<Integer>();
                for (int i = 0; i < rocks.size(); i++)
                    if (rocks.get(i).kind() == 3 && !broken(server, zone, i) && rocks.get(i).center().distanceTo(at) - rocks.get(i).radius() <= Rocks.REACH)
                        reach.add(i);
                if (reach.size() >= 2 && reach.size() <= 3)
                {
                    middle = at;
                    inReach = reach;
                    break search;
                }
            }
        }
        ctx.assertTrue(middle != null, "The belt of " + zone + " has an edge with two or three rocks in reach");
        TestPlaces.sceneAt(ship, middle.subtract(16, 16, 16));
        var expectedRocks = inReach;
        TestWaits.loaded(ctx, () ->
        {
            var at = scoop(base);
            var scoop = (CargoScoopBlockEntity) level.getBlockEntity(at);
            ctx.assertTrue(scoop.problem(level) == FarmStop.NOBODY_ABOARD, "A ship's drones need someone aboard: " + scoop.problem(level));
            // A station of the test's own, in the same zone with nobody aboard: its scoop does not wait for a crew.
            var stationBase = TestPlaces.ground(ctx, 96);
            var station = new CompoundTag();
            station.putString("id", UUID.randomUUID().toString());
            station.putString("kind", "station");
            station.putString("dimension", TravelService.SPACE.identifier().toString());
            station.putLong("base", stationBase.asLong());
            station.putInt("width", 8);
            station.putInt("height", 8);
            station.putInt("depth", 8);
            station.putString("localSpace", zone);
            TestVessels.add(server, station);
            var stationScoop = stationBase.offset(2, 1, 2);
            level.setBlock(stationScoop, FarmBlocks.CARGO_SCOOP.defaultBlockState(), Block.UPDATE_ALL);
            var stationProblem = ((CargoScoopBlockEntity) level.getBlockEntity(stationScoop)).problem(level);
            ctx.assertTrue(stationProblem != FarmStop.NOBODY_ABOARD && stationProblem != FarmStop.NOT_ABOARD, "A station's scoop mines with nobody aboard: " + stationProblem);
            level.setBlock(stationScoop, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            TestVessels.remove(server, station);
            aboard(ctx, level, base);
            ctx.assertTrue(scoop.problem(level) == FarmStop.NO_MINERS, "With nobody missing, it needs drones: " + scoop.problem(level));
            scoop.setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, CargoScoopBlockEntity.DRONES));
            level.setBlock(at.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            ctx.assertTrue(scoop.problem(level) == FarmStop.NO_HOLD, "With drones, it needs a chest: " + scoop.problem(level));
            level.setBlock(at.above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
            var hold = (Container) level.getBlockEntity(at.above());
            ctx.assertTrue(scoop.problem(level) == null, "With a chest, it can work: " + scoop.problem(level));
            // A scoop on the ground has no rocks to mine.
            var ground = TestPlaces.ground(ctx, 0).above(2);
            ctx.getLevel().setBlock(ground, FarmBlocks.CARGO_SCOOP.defaultBlockState(), Block.UPDATE_ALL);
            var grounded = (CargoScoopBlockEntity) ctx.getLevel().getBlockEntity(ground);
            ctx.assertTrue(grounded.problem(ctx.getLevel()) == FarmStop.NOT_ABOARD, "A scoop off a ship says to build it into one: " + grounded.problem(ctx.getLevel()));
            ctx.getLevel().setBlock(ground, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            ctx.assertTrue(FarmMachines.record(ctx.getLevel(), ground).isEmpty(), "and broken, it leaves no record");

            var expected = new HashMap<Item, Integer>();
            for (int index : expectedRocks)
                for (var stack : Rocks.held(server, zone, index))
                    expected.merge(stack.getItem(), stack.getCount(), Integer::sum);
            var run = FarmMachines.start(level, at).orElseThrow();
            TestWaits.on(ctx, run, () ->
            {
                ctx.assertTrue(run.note().equals(FarmStop.NO_ROCKS.text()), "It stops when no rock is left in reach: " + run.note());
                ctx.assertTrue(scoop.status() == FarmStop.NO_ROCKS, "Its screen says why");
                ctx.assertTrue(scoop.mined() == expectedRocks.size(), "Its drones broke every rock in reach: " + scoop.mined() + " of " + expectedRocks);
                for (int index : expectedRocks)
                    ctx.assertTrue(broken(server, zone, index), "Rock " + index + " is broken");
                ctx.assertTrue(contents(hold).equals(expected), "The chest holds what they held: " + contents(hold) + ", expected " + expected);
                ctx.assertTrue(FarmMachines.ticketed(level, at).isEmpty(), "A stopped scoop holds no ticket");
                ctx.succeed();
            });
        });
    }

    @GameTest
    public void nebulaeAndRoguePlanetsHaveRockFieldsWithinTheBudgetAndAnOlderViewIsRebuiltWithThem(GameTestHelper ctx)
    {
        for (long seed = 1; seed <= 12; seed++)
        {
            var galaxy = GalaxyPlan.generate(seed);
            for (var feature : galaxy.features())
            {
                if (feature.type() != GalaxyPlan.FeatureType.NEBULA && feature.type() != GalaxyPlan.FeatureType.ROGUE_PLANET)
                    continue;
                var definition = SpaceDefinitionCodec.decode(StarSystems.scene(galaxy, feature.id()));
                ctx.assertTrue(definition.fields().stream().anyMatch(f -> f.id().endsWith(":field")) && definition.fields().stream().anyMatch(f -> f.id().endsWith(":near")), "A " + feature.type() + " has a wide belt and a dense cluster to mine: " + feature.id());
                long rocks = definition.instances().stream().filter(b -> b.kind() == 3).count();
                ctx.assertTrue(rocks > 0 && definition.instances().size() <= SpaceDefinition.MAX_INSTANCES, "Its rocks fit the budget: " + rocks + " in " + feature.id());
            }
        }
        // A view saved before nebulae and rogue planets had rocks is rebuilt as it is read, with the same bodies and the fields added.
        var server = ctx.getLevel().getServer();
        var taken = new HashSet<>(rockZones(server).subList(0, Math.min(2, rockZones(server).size())));
        taken.add(TestZones.elsewhere(server));
        var galaxy = StarSystems.galaxy(server);
        var feature = galaxy.features().stream().filter(f -> (f.type() == GalaxyPlan.FeatureType.NEBULA || f.type() == GalaxyPlan.FeatureType.ROGUE_PLANET) && !taken.contains(f.id())).findFirst();
        if (feature.isEmpty())
        {
            ctx.succeed();
            return;
        }
        String zone = feature.get().id();
        var current = StarSystems.scene(galaxy, zone);
        var old = current.copy();
        old.putInt("layoutVersion", StarSystems.SCENE_LAYOUT - 1);
        old.put("fields", new ListTag());
        WorldStore.get(server).section("localScenes").put(zone, old);
        var rebuilt = SceneCatalog.region(server, zone);
        ctx.assertTrue(rebuilt.getIntOr("layoutVersion", 0) == StarSystems.SCENE_LAYOUT, "The older view is rebuilt");
        var oldBodies = SpaceDefinitionCodec.decode(old).bodies();
        var newBodies = SpaceDefinitionCodec.decode(rebuilt).bodies();
        ctx.assertTrue(oldBodies.equals(newBodies), "Every body is as it was");
        ctx.assertTrue(SpaceDefinitionCodec.decode(rebuilt).fields().size() >= 2, "and the rock fields are there");
        ctx.succeed();
    }
}
