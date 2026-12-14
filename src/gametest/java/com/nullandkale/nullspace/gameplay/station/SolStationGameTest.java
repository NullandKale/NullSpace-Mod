package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.blueprint.NamedPoint;
import com.nullandkale.nullspace.worldgen.condition.DerelictHistory;
import com.nullandkale.nullspace.worldgen.encounters.OrbitalStations;
import com.nullandkale.nullspace.worldgen.encounters.SitePoints;
import com.nullandkale.nullspace.worldgen.shipgen.StationGenerator;
import com.nullandkale.nullspace.worldgen.stations.EncounterStations;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationRooms;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.RandomSource;
import net.minecraft.world.Container;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Sol's station, neutral ground nobody can repair, gives air and a way to make fuel (docs/design/stations.md): a tree farm whose oaks anyone may cut and
 * whose beds are planted again, a Generator that starts with eight coal, and an Air Supply in the arrival hall with a barrel of empty canisters.
 */
public final class SolStationGameTest
{
    private static BlockState at(StationBlueprint.Plan plan, BlockPos pos)
    {
        return plan.blocks().getOrDefault(pos, Blocks.AIR.defaultBlockState());
    }

    @GameTest(maxTicks = 200)
    public void solsStationKeepsATreeFarmAndPublicAirWholeInTheWreck(GameTestHelper ctx)
    {
        var spec = OrbitalStations.spec(ctx.getLevel().getServer().overworld().getSeed(), LocalSpaces.HOME);
        var calm = EncounterStations.neutral(spec, 0, DerelictHistory.of(spec.seed(), 0));
        var wrecked = EncounterStations.neutral(spec, 3, DerelictHistory.of(spec.seed(), 3));
        for (var plan : List.of(calm, wrecked))
        {
            var beds = plan.points(StationRooms.TREE_BED);
            ctx.assertTrue(beds.size() >= 2, "The farm has oak beds: " + beds.size() + " in " + spec.description() + ", rooms that could hold it " + EncounterStations.farmRooms(StationPlanner.generate(spec)));
            for (var bed : beds)
            {
                var root = bed.pos();
                ctx.assertTrue(at(plan, root).is(Blocks.OAK_LOG) && at(plan, root.below()).is(Blocks.DIRT), "Each bed holds a grown oak on dirt at " + root);
                for (var above : BlockPos.betweenClosed(root.offset(-1, 1, -1), root.offset(1, 5, 1)))
                {
                    var state = at(plan, above);
                    ctx.assertTrue(state.isAir() || state.is(Blocks.OAK_LOG) || state.is(Blocks.OAK_LEAVES), "Nothing but the tree stands over a bed, so a sapling planted after a cut grows: " + state + " at " + above);
                }
                int lights = 0;
                for (int dx = -1; dx <= 1; dx += 2)
                    for (int dz = -1; dz <= 1; dz += 2)
                        lights += at(plan, root.offset(dx, 0, dz)).is(Blocks.PEARLESCENT_FROGLIGHT) ? 1 : 0;
                ctx.assertTrue(lights == 4, "Each bed is lit at its four corners");
            }
            var generators = plan.points(StationRooms.PROVISION);
            ctx.assertTrue(generators.size() == 1 && at(plan, generators.getFirst().pos()).is(ModBlocks.GENERATOR) && generators.getFirst().argument().equals("8"), "The farm has one Generator, marked for eight coal");
            var farm = beds.getFirst().pos();
            boolean air = false;
            for (var near : BlockPos.betweenClosed(farm.offset(-16, 1, -16), farm.offset(16, 1, 16)))
                air |= at(plan, near).is(ModBlocks.AIR_SUPPLY);
            ctx.assertTrue(air, "The farm keeps its own air, which saplings need");
            var barrels = plan.points(StationRooms.CANISTERS);
            ctx.assertTrue(barrels.size() == 1 && at(plan, barrels.getFirst().pos()).is(Blocks.BARREL), "The arrival hall has a barrel marked for empty canisters");
            var barrel = barrels.getFirst().pos();
            ctx.assertTrue(Direction.Plane.HORIZONTAL.stream().anyMatch(d -> at(plan, barrel.relative(d)).is(ModBlocks.AIR_SUPPLY)), "An Air Supply stands beside the canisters");
        }
        // The damage of the most dangerous zone leaves both rooms as built.
        var kept = new ArrayList<BlockPos>();
        for (var bed : calm.points(StationRooms.TREE_BED))
            for (var near : BlockPos.betweenClosed(bed.pos().offset(-3, -1, -3), bed.pos().offset(3, 5, 3)))
                kept.add(near.immutable());
        var barrel = calm.points(StationRooms.CANISTERS).getFirst().pos();
        for (var near : BlockPos.betweenClosed(barrel.offset(-2, -1, -2), barrel.offset(2, 3, 2)))
            kept.add(near.immutable());
        for (var pos : kept)
            ctx.assertTrue(at(calm, pos).equals(at(wrecked, pos)), "The wreck's damage leaves the farm and the hall's air whole: " + at(calm, pos) + " became " + at(wrecked, pos) + " at " + pos);
        ctx.succeed();
    }

    @GameTest(maxTicks = 200)
    public void anyoneCutsSolsOaksAndEachBedIsPlantedAgain(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var s = StationGameTest.fixture(ctx, level, false);
        s.putString("owner", "");
        s.putString("populationRole", "orbital");
        s.putString("localSpace", LocalSpaces.HOME);
        var p = StationGameTest.survivalPlayer(ctx);
        try
        {
            var controller = WorldStore.pos(s, "controller");
            var bed = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
            var base = WorldStore.pos(s, "base");
            SitePoints.write(s, List.of(new NamedPoint(bed.subtract(base), StationRooms.TREE_BED, "oak")));
            level.setBlock(bed.below(), Blocks.DIRT.defaultBlockState(), 3);
            level.setBlock(bed, Blocks.OAK_LOG.defaultBlockState(), 3);
            level.setBlock(bed.above(), Blocks.OAK_LEAVES.defaultBlockState(), 3);
            p.teleportTo(level, bed.getX() + .5, bed.getY(), bed.getZ() + 1.5, Set.of(), 0, 0, true);
            ctx.assertTrue(WarpCores.neutral(s), "The fixture is Sol's neutral station");
            ctx.assertTrue(p.gameMode.destroyBlock(bed.above()) && level.getBlockState(bed.above()).isAir(), "Anyone cuts a bed's leaves on neutral ground");
            ctx.assertTrue(p.gameMode.destroyBlock(bed), "Anyone cuts a bed's oak on neutral ground");
            ctx.assertTrue(level.getBlockState(bed).is(Blocks.OAK_SAPLING), "The cut bottom log is planted again: " + level.getBlockState(bed));
            ctx.assertTrue(!p.gameMode.destroyBlock(bed) && level.getBlockState(bed).is(Blocks.OAK_SAPLING), "The sapling itself is the station's, not anyone's to take");
            ctx.assertTrue(!p.gameMode.destroyBlock(bed.below()) && level.getBlockState(bed.below()).is(Blocks.DIRT), "Nothing else on neutral ground can be broken");
            // An oak log that is not a bed's tree is the station's like any other block.
            BlockPos stray = null;
            for (var step : List.of(new BlockPos(4, 0, 0), new BlockPos(-4, 0, 0), new BlockPos(0, 0, 4), new BlockPos(0, 0, -4)))
                if (stray == null && level.getBlockState(bed.offset(step)).isAir() && WorldStore.get(level.getServer()).at(level, bed.offset(step)) == s)
                    stray = bed.offset(step);
            ctx.assertTrue(stray != null, "The station has room for a stray log four blocks from the bed");
            level.setBlock(stray, Blocks.OAK_LOG.defaultBlockState(), 3);
            ctx.assertTrue(!p.gameMode.destroyBlock(stray) && level.getBlockState(stray).is(Blocks.OAK_LOG), "Only the beds' trees can be cut");
            level.setBlock(stray, Blocks.AIR.defaultBlockState(), 3);
            ctx.succeed();
        }
        finally
        {
            level.getServer().getPlayerList().remove(p);
            StationGameTest.cleanup(level, s);
        }
    }

    @GameTest(maxTicks = 2400)
    public void aBuiltStationFillsItsMarkedGeneratorAndCanisterBarrel(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var foundation = StationBlueprint.foundation();
        var blocks = new LinkedHashMap<>(foundation.blocks());
        var generator = new BlockPos(8, StationGenerator.BASE + 1, 8);
        var barrel = generator.east();
        blocks.put(generator, ModBlocks.GENERATOR.defaultBlockState());
        blocks.put(barrel, Blocks.BARREL.defaultBlockState());
        var plan = new StationBlueprint.Plan(blocks, foundation.core(), foundation.docks(), List.of(new NamedPoint(generator, StationRooms.PROVISION, "8"), new NamedPoint(barrel, StationRooms.CANISTERS, "8")));
        var metadata = new CompoundTag();
        metadata.putBoolean("worldGenerated", true);
        String id = UUID.randomUUID().toString();
        var queued = StationBuilds.queueAmbient(server, id, "Provisioned platform", LocalSpaces.HOME, TestPlaces.farScene(server), plan, metadata);
        ctx.assertTrue(queued != null, "The platform is queued");
        var poll = new Runnable[1];
        poll[0] = () ->
        {
            var station = WorldStore.get(server).repository().find(id);
            if (station == null || !StationAccess.ready(station) || BuildJournal.pending(server, id))
            {
                TestWaits.after(ctx, () -> poll[0].run(), () -> StationBuilds.begin(server, queued), () -> BuildJournal.savingOf(server, id));
                return;
            }
            try
            {
                var base = WorldStore.pos(station, "base");
                var machine = (MachineBlockEntity) space.getBlockEntity(base.offset(generator));
                var coal = machine.getItem(3);
                ctx.assertTrue(coal.is(Items.COAL) && coal.getCount() + (machine.burn() > 0 ? 1 : 0) == 8, "The marked Generator starts with its eight coal, not a delivered ship's 64: " + coal + ", burning " + machine.burn());
                var container = (Container) space.getBlockEntity(base.offset(barrel));
                int canisters = 0;
                for (int slot = 0; slot < container.getContainerSize(); slot++)
                {
                    var stack = container.getItem(slot);
                    if (stack.is(ModBlocks.AIR_CANISTER))
                    {
                        canisters += stack.getCount();
                        ctx.assertTrue(stack.getDamageValue() == stack.getMaxDamage(), "The canisters are empty, to be filled at the Air Supply");
                    }
                    else
                        ctx.assertTrue(stack.isEmpty(), "The barrel holds only canisters: " + stack);
                }
                ctx.assertTrue(canisters == 8, "The barrel holds eight canisters: " + canisters);
                container.clearContent();
                machine.clearContent();
                ctx.succeed();
            }
            finally
            {
                StationGameTest.cleanup(space, station);
            }
        };
        TestWaits.loaded(ctx, () -> poll[0].run());
    }

    /** A station room is five blocks high, and a four-high oak needs six clear over its sapling: the bed sunk one block into the floor gives it them. */
    @GameTest(maxTicks = 100)
    public void anOakGrowsFromASunkBedUnderAStationCeiling(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var floor = TestPlaces.ground(ctx, 96);
        var bed = floor.offset(3, 0, 3);
        // A floor and a ceiling five clear blocks above it, as a station room has, with froglights at the bed's corners.
        for (var at : BlockPos.betweenClosed(floor, floor.offset(6, 0, 6)))
        {
            level.setBlock(at, Blocks.SMOOTH_STONE.defaultBlockState(), 3);
            level.setBlock(at.above(6), Blocks.SMOOTH_STONE.defaultBlockState(), 3);
            for (int row = 1; row <= 5; row++)
                level.setBlock(at.above(row), Blocks.AIR.defaultBlockState(), 3);
        }
        for (int dx = -1; dx <= 1; dx += 2)
            for (int dz = -1; dz <= 1; dz += 2)
                level.setBlock(bed.offset(dx, 0, dz), Blocks.PEARLESCENT_FROGLIGHT.defaultBlockState(), 3);
        level.setBlock(bed.below(), Blocks.DIRT.defaultBlockState(), 3);
        level.setBlock(bed, Blocks.OAK_SAPLING.defaultBlockState(), 3);
        // Each growth attempt rolls the trunk's height (four to six) and a tenth are a fancy oak; only a four-high plain oak fits, so it takes a few.
        var random = RandomSource.create(5);
        for (int attempt = 0; attempt < 200 && level.getBlockState(bed).is(Blocks.OAK_SAPLING); attempt++)
            ((SaplingBlock) Blocks.OAK_SAPLING).advanceTree(level, bed, level.getBlockState(bed), random);
        ctx.assertTrue(level.getBlockState(bed).is(Blocks.OAK_LOG) && level.getBlockState(bed.above(3)).is(Blocks.OAK_LOG), "The sapling grows a four-high oak in its sunk bed: " + level.getBlockState(bed));
        for (var at : BlockPos.betweenClosed(floor.above(6), floor.offset(6, 6, 6)))
            ctx.assertTrue(level.getBlockState(at).is(Blocks.SMOOTH_STONE), "The oak stays under the ceiling");
        ctx.succeed();
    }
}
