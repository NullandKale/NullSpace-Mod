package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPads;
import com.nullandkale.nullspace.testing.TestWaits;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.SaplingBlock;

/**
 * Plants need oxygen (docs/design/planet-resources.md, plants): on Ares, which has no air, wheat and a sapling outside do not grow, by bone meal or by
 * random ticks; wheat and a sapling in a sealed, powered hull with air grow, and once its door is opened and the room vents, neither does. On Terra it grows as
 * in vanilla. Own environment: it builds a ship on Ares.
 */
public final class PlantAirGameTest
{
    private static boolean meal(ServerLevel level, BlockPos at)
    {
        return BoneMealItem.growCrop(new ItemStack(Items.BONE_MEAL, 64), level, at);
    }

    /** Bone meals a sapling up to twenty times: vanilla's bone meal takes on a sapling only 45 percent of the time. True once it advanced. */
    private static boolean mealSapling(ServerLevel level, BlockPos at)
    {
        for (int i = 0; i < 20; i++)
        {
            meal(level, at);
            var state = level.getBlockState(at);
            if (state.is(net.minecraft.tags.BlockTags.LOGS) || state.is(Blocks.OAK_SAPLING) && state.getValue(SaplingBlock.STAGE) > 0)
                return true;
        }
        return false;
    }

    private static int age(ServerLevel level, BlockPos at)
    {
        var state = level.getBlockState(at);
        return state.getBlock() instanceof CropBlock crop ? crop.getAge(state) : -1;
    }

    private static void plantWheat(ServerLevel level, BlockPos at)
    {
        level.setBlock(at.below(), Blocks.FARMLAND.defaultBlockState(), 18);
        level.setBlock(at, Blocks.WHEAT.defaultBlockState(), 18);
    }

    @GameTest(maxTicks = 2400)
    public void plantsGrowOnlyWhereThereIsAir(GameTestHelper ctx) throws Exception
    {
        var server = ctx.getLevel().getServer();
        ServerLevel ares = server.getLevel(PlanetSurfaces.dimension(server, "sol_ares"));
        ctx.assertTrue(ares != null && !PlanetSurfaces.breathable(ares), "Ares exists and has no air");
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 160);
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                TestWaits.hold(ctx, ares, (base.getX() >> 4) + x, (base.getZ() >> 4) + z);
        for (int x = -2; x <= 2; x++)
            for (int z = -2; z <= 2; z++)
                ares.getChunk((base.getX() >> 4) + x, (base.getZ() >> 4) + z);

        // On Terra, wheat grows as in vanilla.
        var terra = ctx.absolutePos(new BlockPos(1, 2, 1));
        plantWheat(ctx.getLevel(), terra);
        ctx.assertTrue(meal(ctx.getLevel(), terra) && age(ctx.getLevel(), terra) > 0, "Wheat grows where there is air");

        // Outside, in vacuum: neither bone meal nor random ticks grow wheat or a sapling.
        var field = base.offset(-20, 1, -20);
        plantWheat(ares, field);
        ctx.assertTrue(!meal(ares, field) && age(ares, field) == 0, "Bone meal grows nothing in vacuum");
        for (int i = 0; i < 400; i++)
            ares.getBlockState(field).randomTick(ares, field, ares.getRandom());
        ctx.assertTrue(age(ares, field) == 0, "Random ticks grow nothing in vacuum");
        var sapling = base.offset(-24, 1, -20);
        ares.setBlock(sapling.below(), Blocks.DIRT.defaultBlockState(), 18);
        ares.setBlock(sapling, Blocks.OAK_SAPLING.defaultBlockState(), 18);
        ctx.assertTrue(!mealSapling(ares, sapling), "A sapling in vacuum does not grow");

        // Inside a sealed hull whose Air Supply has filled the room: wheat and a sapling grow. The air system steps every fifth server tick, so
        // the room is watched across real ticks.
        var helm = ShipTestFixture.build(ares, base);
        TestPads.register(ares, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), "Plant air test");
        var ship = ShipTopology.resolve(ares, helm);
        SystemsUpgrade.upgrade(ares, ship);
        var room = base.offset(3, 4, 4);
        plantWheat(ares, room);
        var growing = base.offset(2, 4, 4);
        ares.setBlock(growing.below(), Blocks.DIRT.defaultBlockState(), 18);
        ares.setBlock(growing, Blocks.OAK_SAPLING.defaultBlockState(), 18);
        var later = base.offset(4, 4, 4);
        ares.setBlock(later.below(), Blocks.DIRT.defaultBlockState(), 18);
        ShipSystems.loaded(ares, ship);
        // Step the systems until the room has air, each step adding some.
        TestWaits.stepUntil(ctx, () -> ShipSystems.stepNow(ares, ship), () -> ShipAir.breathable(ares, ship, room), () -> ShipAir.rooms(ares, ship).stream().mapToLong(ShipAir.RoomReading::quantity).sum(), "the room filling");
        {
            ctx.assertTrue(meal(ares, room) && age(ares, room) > 0, "Wheat in a room with air grows");
            ctx.assertTrue(mealSapling(ares, growing), "A sapling in a room with air grows");

            // The room vents (its door open, a breach beside it and its Air Supply switched off): growth stops.
            ShipDoors.setOpen(ares, base.offset(3, 3, 0), true);
            ares.setBlock(base.offset(2, 3, 0), Blocks.AIR.defaultBlockState(), 18);
            ares.setBlock(base.offset(2, 4, 0), Blocks.AIR.defaultBlockState(), 18);
            ship.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (net.minecraft.nbt.CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:air_supply")).forEach(d -> d.putBoolean("enabled", false));
            ShipSystems.loaded(ares, ship);
            // The breach changes the seals, and the room is worked out again on the ship systems' worker between ticks (AirSystem.refresh): step the systems
            // once a tick until the room has vented; stepping within one tick never sees the worker's rooms.
            TestWaits.describing(ctx, () -> "the room venting: " + ShipAir.rooms(ares, ship).stream().mapToLong(ShipAir.RoomReading::quantity).sum() + " air");
            TestWaits.until(ctx, () ->
            {
                ShipSystems.stepNow(ares, ship);
                return !ShipAir.breathable(ares, ship, room);
            }, () ->
            {
                int before = age(ares, room);
                ctx.assertTrue(!meal(ares, room) && age(ares, room) == before, "Wheat in a vented room stops growing");
                ares.setBlock(later, Blocks.OAK_SAPLING.defaultBlockState(), 18);
                ctx.assertTrue(!mealSapling(ares, later), "A sapling in a vented room does not grow");
                StationGameTest.cleanup(ares, ship);
                ctx.succeed();
            });
        }
    }
}
