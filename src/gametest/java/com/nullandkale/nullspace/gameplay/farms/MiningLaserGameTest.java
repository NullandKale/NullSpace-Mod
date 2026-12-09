package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * The Mining Laser and the farm system under it (docs/design/planet-farms.md#mining-laser, docs/development/0.10.0-build-plan.md#commit-1-the-farm-foundation-and-the-mining-laser):
 * a shot's core and ore sweep into the chest above, the blast that hurts creatures and spares items, the generator off a ship that powers it, every stop
 * and its released ticket, the shaft taken up where it was left, and the chunk loading switch at its limit.
 */
public final class MiningLaserGameTest
{
    /** A laser on a column of stone {@code depth} deep (bedrock below if {@code bedrockBelow}), a chest on top and a fuelled generator beside it; its chunks held. */
    private static BlockPos laser(GameTestHelper ctx, BlockPos at, int depth, boolean bedrockBelow, int coal)
    {
        var level = ctx.getLevel();
        for (var chunk : FarmArea.chunks(LaserShot.reach(at)))
            TestWaits.hold(ctx, level, chunk.x(), chunk.z());
        for (int dx = -LaserShot.REACH - 1; dx <= LaserShot.REACH + 1; dx++)
            for (int dz = -LaserShot.REACH - 1; dz <= LaserShot.REACH + 1; dz++)
            {
                for (int dy = 1; dy <= depth; dy++)
                    level.setBlock(at.offset(dx, -dy, dz), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(at.offset(dx, -depth - 1, dz), (bedrockBelow ? Blocks.BEDROCK : Blocks.STONE).defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int dy = 0; dy <= 3; dy++)
                    level.setBlock(at.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        level.setBlock(at, FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(at.above(), Blocks.CHEST.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(at.east(), ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        if (coal > 0)
            ((MachineBlockEntity) level.getBlockEntity(at.east())).setItem(3, new ItemStack(Items.COAL, coal));
        return at;
    }

    private static MiningLaserBlockEntity entity(ServerLevel level, BlockPos at)
    {
        return (MiningLaserBlockEntity) level.getBlockEntity(at);
    }

    private static int count(Container container, net.minecraft.world.item.Item item)
    {
        int total = 0;
        for (int i = 0; i < container.getContainerSize(); i++)
            if (container.getItem(i).is(item))
                total += container.getItem(i).getCount();
        return total;
    }

    private static Mob still(ServerLevel level, Vec3 at)
    {
        var mob = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.COMMAND);
        mob.setPos(at);
        mob.setNoAi(true);
        mob.setPersistenceRequired();
        level.addFreshEntity(mob);
        return mob;
    }

    @GameTest(maxTicks = 900)
    public void twoShotsTakeTheCoreAndTheSlabsOreIntoTheChestHurtCreaturesAndSpareItems(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var at = laser(ctx, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 12, false, 8);
        TestWaits.loaded(ctx, () ->
        {
            // The first shot's core is a pocket already dug, with a creature and a dropped item in it; its ore is out in the slab.
            for (var cell : LaserShot.core(at, LaserShot.top(at.getY(), 0)))
                level.setBlock(cell, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(at.offset(5, -2, 0), Blocks.IRON_ORE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(at.offset(-8, -3, 8), Blocks.DEEPSLATE_GOLD_ORE.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(at.offset(9, -2, 0), Blocks.COAL_ORE.defaultBlockState(), Block.UPDATE_CLIENTS);
            // The second shot's core is stone with water in it, and a diamond ore beside it in the slab.
            level.setBlock(at.offset(1, -5, 1), Blocks.WATER.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(at.offset(0, -5, 3), Blocks.DIAMOND_ORE.defaultBlockState(), Block.UPDATE_CLIENTS);
            var zombie = still(level, new Vec3(at.getX() + .5, at.getY() - 3, at.getZ() + .5));
            var item = new ItemEntity(level, at.getX() + .5, at.getY() - 3, at.getZ() + 1.5, new ItemStack(Items.IRON_INGOT, 5));
            item.setNeverPickUp();
            level.addFreshEntity(item);
            var laser = entity(level, at);
            laser.setItem(0, new ItemStack(Items.TNT, 2));
            var generator = (MachineBlockEntity) level.getBlockEntity(at.east());
            int fuel = generator.available();
            ctx.assertTrue(generator.duration(new ItemStack(FarmBlocks.CHARCOAL_BLOCK)) == generator.duration(new ItemStack(Items.COAL_BLOCK)) && generator.duration(new ItemStack(FarmBlocks.CHARCOAL_BLOCK)) > 0, "A charcoal block burns as long as a coal block");
            ctx.assertTrue(FarmMachines.groundStatus(level, at.east(), generator).equals("Powering the farm machine beside it"), "The generator says it powers the laser: " + FarmMachines.groundStatus(level, at.east(), generator));
            var run = FarmMachines.start(level, at).orElseThrow();
            TestWaits.on(ctx, run, () ->
            {
                var chest = laser.output(level);
                ctx.assertTrue(run.note().equals(FarmStop.NO_TNT.text()), "It stops when the TNT is used up: " + run.note());
                ctx.assertTrue(laser.shots() == 2 && laser.getItem(0).isEmpty(), "Two shots used two TNT: " + laser.shots());
                ctx.assertTrue(count(chest, Items.COBBLESTONE) == 26, "The second core's stone is in the chest (26 stone and the water): " + count(chest, Items.COBBLESTONE));
                ctx.assertTrue(count(chest, Items.RAW_IRON) == 1 && count(chest, Items.RAW_GOLD) == 1 && count(chest, Items.DIAMOND) == 1, "Every ore of both slabs is in the chest, as a diamond pickaxe drops it");
                ctx.assertTrue(level.getBlockState(at.offset(9, -2, 0)).is(Blocks.COAL_ORE), "Ore past the reach stays");
                ctx.assertTrue(level.getBlockState(at.offset(4, -2, 0)).is(Blocks.STONE) && level.getBlockState(at.offset(-2, -5, 0)).is(Blocks.STONE), "The stone round the shaft and the ore stays");
                for (int dy = 1; dy <= 6; dy++)
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++)
                        {
                            var state = level.getBlockState(at.offset(dx, -dy, dz));
                            ctx.assertTrue(state.isAir(), "The shaft is open six blocks down: " + at.offset(dx, -dy, dz) + " " + state);
                        }
                ctx.assertTrue(level.getBlockState(at.offset(0, -7, 0)).is(Blocks.STONE), "and no further");
                ctx.assertTrue(item.isAlive() && item.getItem().getCount() == 5, "The blast spares a dropped item");
                ctx.assertTrue(!zombie.isAlive() || zombie.getHealth() < zombie.getMaxHealth(), "The blast hurts a creature in the shaft");
                ctx.assertTrue(generator.available() == fuel - 2 * MiningLaserBlockEntity.SHOT_FUEL, "Each shot burns the generator's fuel: " + fuel + " -> " + generator.available());
                ctx.assertTrue(laser.status() == FarmStop.NO_TNT, "Its screen says why it stopped");
                ctx.assertTrue(FarmMachines.ticketed(level, at).isEmpty(), "A stopped laser holds no ticket");
                ctx.assertTrue(!FarmMachines.record(level, at).getBooleanOr("working", true), "A stopped laser is not taken up again at a restart");
                ctx.succeed();
            });
        });
    }

    @GameTest(maxTicks = 900)
    public void everyStopSaysWhyLeavesTheTntAndHoldsNoTicket(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var square = TestPlaces.ground(ctx, 100);
        var noTnt = laser(ctx, square.offset(40, 0, 40), 6, false, 8);
        var noChest = laser(ctx, square.offset(80, 0, 40), 6, false, 8);
        var noGenerator = laser(ctx, square.offset(120, 0, 40), 6, false, 8);
        var noFuel = laser(ctx, square.offset(160, 0, 40), 6, false, 0);
        var full = laser(ctx, square.offset(200, 0, 40), 6, false, 8);
        var bedrock = laser(ctx, square.offset(240, 0, 40), 0, true, 8);
        TestWaits.loaded(ctx, () ->
        {
            com.nullandkale.nullspace.testing.TestBlocks.set(level, noChest.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            com.nullandkale.nullspace.testing.TestBlocks.set(level, noGenerator.east(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            var chest = entity(level, full).output(level);
            for (int i = 0; i < chest.getContainerSize(); i++)
                chest.setItem(i, new ItemStack(Items.DIRT, 64));
            for (var at : List.of(noChest, noGenerator, noFuel, full, bedrock))
                entity(level, at).setItem(0, new ItemStack(Items.TNT, 3));
            // Each laser is switched on for a player of its own, so it would hold a ticket while it worked.
            var players = new ArrayList<UUID>();
            var expected = List.of(FarmStop.NO_TNT, FarmStop.NO_OUTPUT, FarmStop.NO_GENERATOR, FarmStop.NO_FUEL, FarmStop.OUTPUT_FULL, FarmStop.BEDROCK);
            var places = List.of(noTnt, noChest, noGenerator, noFuel, full, bedrock);
            var runs = new ArrayList<com.nullandkale.nullspace.core.operations.Operation>();
            for (var at : places)
            {
                players.add(UUID.randomUUID());
                ctx.assertTrue(FarmMachines.toggle(level, at, players.getLast(), "farm-stop-test").startsWith("Chunk loading on"), "The switch goes on");
                runs.add(FarmMachines.start(level, at).orElseThrow());
            }
            TestWaits.onAll(ctx, runs, () ->
            {
                for (int i = 0; i < places.size(); i++)
                {
                    var laser = entity(level, places.get(i));
                    ctx.assertTrue(runs.get(i).note().equals(expected.get(i).text()), "Laser " + i + " says why it stopped: " + runs.get(i).note() + ", expected " + expected.get(i).text());
                    ctx.assertTrue(laser.status() == expected.get(i), "Its screen shows it: " + laser.status());
                    ctx.assertTrue(laser.shots() == 0, "No shot was made: " + laser.shots());
                    ctx.assertTrue(i == 0 || laser.getItem(0).getCount() == 3, "A stopped shot uses no TNT");
                    ctx.assertTrue(FarmMachines.ticketed(level, places.get(i)).isEmpty(), "A stopped laser holds no ticket: " + expected.get(i));
                }
                ctx.assertTrue(count(chest, Items.DIRT) == 64 * chest.getContainerSize(), "A full chest loses nothing");
                ctx.assertTrue(level.getBlockState(full.below()).is(Blocks.STONE), "A shot whose ore would not fit takes no block");
                ctx.assertTrue(level.getBlockState(bedrock.below()).is(Blocks.BEDROCK), "Bedrock stays");
                // Nothing changed, so the next pass starts none of them again: a stopped machine costs its record.
                TestWaits.nextPass(ctx, "farm-machines", () ->
                {
                    for (var at : places)
                        ctx.assertTrue(FarmMachines.running(level, at).isEmpty(), "A machine that cannot work is not started: " + at);
                    for (int i = 0; i < places.size(); i++)
                        FarmMachines.toggle(level, places.get(i), players.get(i), "farm-stop-test");
                    ctx.succeed();
                });
            });
        });
    }

    @GameTest(maxTicks = 900)
    public void aWorkingLaserHoldsALoadingTicketOnItsChunksAndPicksUpItsShaftWhereItLeftOff(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        ctx.assertTrue(FarmMachines.LOADING.doesLoad() && !FarmMachines.LOADING.doesSimulate() && !FarmMachines.LOADING.shouldKeepDimensionActive() && !FarmMachines.LOADING.persist(), "The laser's ticket only loads: nothing ticks in its chunks and its dimension may idle");
        var at = laser(ctx, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 9, false, 8);
        var player = UUID.randomUUID();
        TestWaits.loaded(ctx, () ->
        {
            var laser = entity(level, at);
            laser.setItem(0, new ItemStack(Items.TNT, 1));
            ctx.assertTrue(FarmMachines.toggle(level, at, player, "farm-ticket-test").startsWith("Chunk loading on"), "The switch goes on");
            var first = FarmMachines.start(level, at).orElseThrow();
            TestWaits.describing(ctx, () -> "the laser taking its ticket");
            TestWaits.until(ctx, () -> !FarmMachines.ticketed(level, at).isEmpty() || first.finished(), () ->
            {
                ctx.assertTrue(FarmMachines.ticketed(level, at).equals(FarmArea.chunks(LaserShot.reach(at))), "While it works, its ticket holds the four chunks of its slab: " + FarmMachines.ticketed(level, at));
                TestWaits.on(ctx, first, () ->
                {
                    ctx.assertTrue(laser.shots() == 1 && FarmMachines.ticketed(level, at).isEmpty(), "One shot, then the ticket goes");
                    // What it saved is what a restart reads: the depth, the status and the owner come back from its tag.
                    laser.owner(player, "farm-ticket-test");
                    var tag = laser.saveWithoutMetadata(level.registryAccess());
                    var copy = new MiningLaserBlockEntity(at, laser.getBlockState());
                    copy.loadWithComponents(net.minecraft.world.level.storage.TagValueInput.create(net.minecraft.util.ProblemReporter.DISCARDING, level.registryAccess(), tag));
                    ctx.assertTrue(copy.shots() == 1 && copy.status() == FarmStop.NO_TNT && player.equals(copy.ownerId()) && copy.ownerName().equals("farm-ticket-test"), "Its shaft's depth, status and owner are saved");
                    // TNT put back starts it again from the next pass, three blocks lower than the first shot.
                    laser.setItem(0, new ItemStack(Items.TNT, 1));
                    TestWaits.describing(ctx, () -> "the pass starting the laser again");
                    TestWaits.until(ctx, () -> laser.shots() == 2, () ->
                    {
                        for (int dy = 4; dy <= 6; dy++)
                            ctx.assertTrue(level.getBlockState(at.offset(0, -dy, 0)).isAir(), "The second shot goes on below the first: " + dy);
                        ctx.assertTrue(level.getBlockState(at.offset(0, -7, 0)).is(Blocks.STONE), "and stops three blocks lower");
                        FarmMachines.toggle(level, at, player, "farm-ticket-test");
                        ctx.succeed();
                    });
                });
            });
        });
    }

    @GameTest(maxTicks = 400)
    public void theSwitchKeepsUpToTheLimitLoadedAndNamesThemWhenFull(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        int limit = FarmMachines.limit(server);
        ctx.assertTrue(limit == 5, "Five chunk-loaded machines per player by default: " + limit);
        var square = TestPlaces.ground(ctx, 100);
        var places = new ArrayList<BlockPos>();
        for (int i = 0; i <= limit; i++)
        {
            var at = square.offset(40 + 20 * i, 0, 40);
            level.setBlock(at, FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
            places.add(at);
        }
        var player = UUID.randomUUID();
        for (int i = 0; i < limit; i++)
        {
            String said = FarmMachines.toggle(level, places.get(i), player, "farm-limit-test");
            ctx.assertTrue(said.startsWith("Chunk loading on") && said.contains((i + 1) + " of " + limit), "Machine " + i + " is switched on: " + said);
            ctx.assertTrue(FarmMachines.keptLoaded(server, FarmMachines.record(level, places.get(i))) && FarmMachines.switchState(server, FarmMachines.record(level, places.get(i))) == 1, "and kept loaded");
        }
        var last = places.get(limit);
        String refused = FarmMachines.toggle(level, last, player, "farm-limit-test");
        ctx.assertTrue(refused.startsWith("You keep " + limit + " machines loaded"), "At the limit the switch refuses: " + refused);
        for (int i = 0; i < limit; i++)
            ctx.assertTrue(refused.contains(places.get(i).getX() + " " + places.get(i).getY() + " " + places.get(i).getZ()), "and names where each loaded machine is: " + refused);
        ctx.assertTrue(FarmMachines.switchState(server, FarmMachines.record(level, last)) == 0 && FarmMachines.loadedCount(server, player) == limit, "The refused machine stays off");
        // Another player has places of their own.
        ctx.assertTrue(FarmMachines.toggle(level, last, UUID.randomUUID(), "farm-limit-other").startsWith("Chunk loading on"), "The limit is each player's");
        FarmMachines.toggle(level, last, player, "farm-limit-test");
        ctx.assertTrue(FarmMachines.switchState(server, FarmMachines.record(level, last)) == 0, "Switching it again turns it off, whoever switched it on");
        // Breaking a loaded machine frees its place.
        level.setBlock(places.getFirst(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        ctx.assertTrue(FarmMachines.record(level, places.getFirst()).isEmpty() && FarmMachines.loadedCount(server, player) == limit - 1, "A broken machine's record and place are gone");
        ctx.assertTrue(FarmMachines.toggle(level, last, player, "farm-limit-test").startsWith("Chunk loading on"), "and the next machine may take it");
        for (var at : places.subList(1, places.size()))
            level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        ctx.assertTrue(FarmMachines.loadedCount(server, player) == 0, "Breaking them frees every place");
        ctx.succeed();
    }

    @GameTest(maxTicks = 900)
    public void aLaserAboardAShipDoesNotWorkAndAShipBelowStopsTheShaft(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var at = laser(ctx, TestPlaces.ground(ctx, 100).offset(40, 0, 40), 12, false, 8);
        TestWaits.loaded(ctx, () ->
        {
            var laser = entity(level, at);
            laser.setItem(0, new ItemStack(Items.TNT, 3));
            ctx.assertTrue(laser.problem(level) == null, "Ready to fire");
            // A vessel's record round the laser, then one in the shaft below it: added and removed within this tick, so no system sees a ship without its blocks.
            var store = com.nullandkale.nullspace.core.save.WorldStore.get(level.getServer());
            var around = vessel(level, at.offset(-4, -2, -4));
            com.nullandkale.nullspace.testing.TestVessels.add(store, around);
            var aboard = laser.problem(level);
            com.nullandkale.nullspace.testing.TestVessels.remove(store, around);
            ctx.assertTrue(aboard == FarmStop.ABOARD, "A laser aboard a ship does not work: " + aboard);
            var hab = vessel(level, at.offset(-4, -2, -4));
            hab.putBoolean("hab", true);
            com.nullandkale.nullspace.testing.TestVessels.add(store, hab);
            var inHab = laser.problem(level);
            com.nullandkale.nullspace.testing.TestVessels.remove(store, hab);
            ctx.assertTrue(inHab == null, "A hab is ground for a farm: " + inHab);
            var below = vessel(level, at.offset(-1, -12, -1));
            com.nullandkale.nullspace.testing.TestVessels.add(store, below);
            var first = laser.work(level);
            var second = laser.work(level);
            com.nullandkale.nullspace.testing.TestVessels.remove(store, below);
            ctx.assertTrue(first == null, "The first shot is clear of the ship: " + first);
            ctx.assertTrue(second == FarmStop.IN_THE_WAY, "A ship in the next core stops the shaft: " + second);
            ctx.assertTrue(laser.shots() == 1 && laser.getItem(0).getCount() == 2 && level.getBlockState(at.offset(0, -4, 0)).is(Blocks.STONE), "The stopped shot takes nothing and uses no TNT");
            ctx.succeed();
        });
    }

    /** A vessel's record of 8 blocks each way at a corner: its bounds are all that the laser reads. */
    private static net.minecraft.nbt.CompoundTag vessel(ServerLevel level, BlockPos base)
    {
        var record = new net.minecraft.nbt.CompoundTag();
        record.putString("id", UUID.randomUUID().toString());
        record.putString("dimension", level.dimension().identifier().toString());
        record.putLong("base", base.asLong());
        record.putInt("width", 8);
        record.putInt("height", 8);
        record.putInt("depth", 8);
        return record;
    }

    @GameTest(maxTicks = 400)
    public void anOffShipGeneratorSaysItPowersNothingWithoutAMachineAndAShipMachineStillNeedsAShip(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var at = TestPlaces.ground(ctx, 100).offset(40, 0, 40);
        level.setBlock(at, ModBlocks.GENERATOR.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(at.west(10), ModBlocks.ENGINE.defaultBlockState(), Block.UPDATE_ALL);
        var generator = (MachineBlockEntity) level.getBlockEntity(at);
        ctx.assertTrue(FarmMachines.groundStatus(level, at, generator).startsWith("Connect this block"), "A lone generator still asks for a ship");
        ctx.assertTrue(FarmMachines.groundStatus(level, at.west(10), (MachineBlockEntity) level.getBlockEntity(at.west(10))).startsWith("Connect this block"), "So does any other machine");
        level.setBlock(at.below(), FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
        ctx.assertTrue(FarmMachines.groundStatus(level, at, generator).startsWith("Connect this block"), "A generator above a laser stands where its chest goes, and powers nothing");
        level.setBlock(at.north(), FarmBlocks.MINING_LASER.defaultBlockState(), Block.UPDATE_ALL);
        ctx.assertTrue(FarmMachines.groundStatus(level, at, generator).equals("Load fuel to power the farm machine beside it"), "Beside a laser it asks for fuel: " + FarmMachines.groundStatus(level, at, generator));
        for (var place : List.of(at, at.west(10), at.below(), at.north()))
            level.setBlock(place, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        ctx.succeed();
    }
}
