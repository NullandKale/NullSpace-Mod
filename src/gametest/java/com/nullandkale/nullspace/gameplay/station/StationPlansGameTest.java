package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.worldgen.shipgen.Spec;
import com.nullandkale.nullspace.worldgen.stations.EncounterStations;
import com.nullandkale.nullspace.worldgen.stations.StationPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;
import com.nullandkale.nullspace.worldgen.stations.StationStructure;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.block.Blocks;

/** A player's station plans (docs/design/stations.md#building-a-station): each design a harbor, clear of the platform; and the cores of the world's stations. */
public final class StationPlansGameTest
{
    @GameTest(maxTicks = 600)
    public void eachDesignPlansAHarborOfItsBerthsClearOfThePlatform(GameTestHelper ctx)
    {
        for (var design : StationPlans.Design.values())
            for (int station = 0; station < 3; station++)
            {
                long id = UUID.nameUUIDFromBytes((design + "-" + station).getBytes(StandardCharsets.UTF_8)).toString().hashCode() * 31L;
                var specs = new ArrayList<StationSpec>();
                for (int attempt = 0; attempt < StationPlans.ATTEMPTS; attempt++)
                    specs.add(new StationSpec(design.maker, StationSpec.Purpose.HARBOR, StationSpec.Size.LARGE, StationSpec.Condition.OPERATIONAL, id + attempt));
                var planned = StationPlans.plan(specs);
                var plan = planned.plan();
                String what = design + " station " + station;
                ctx.assertTrue(plan.width() <= StationPlans.AREA && plan.depth() <= StationPlans.AREA && StationPlans.clearOfPlatform(plan), what + " fits the station's area and keeps clear of the platform");
                // The area grows to the plan's size: a block outside it would not be the station's, and would stand in a joined ship's way.
                var outside = planned.blocks().blocks().keySet().stream().filter(at -> at.getX() < 0 || at.getZ() < 0 || at.getX() >= plan.width() || at.getZ() >= plan.depth()).findFirst();
                ctx.assertTrue(outside.isEmpty(), what + " has every block inside its area: " + outside);
                ctx.assertTrue(plan.berths().size() >= design.berths, what + " has its " + design.berths + " berths: " + plan.berths().size());
                ctx.assertTrue(plan.problems().isEmpty(), what + " is a sound plan: " + plan.problems());
                var socket = StationPlans.socket(planned);
                var hall = planned.room(plan.arrival());
                ctx.assertTrue(socket != null && WarpCores.lit(planned.blocks().blocks().get(socket)) && planned.rooms().get(hall.id()).containsKey(socket), what + " has the socket for its lit warp core in the arrival hall");
                ctx.assertTrue(planned.blocks().blocks().get(planned.blocks().core()).is(ModBlocks.STATION_CORE) && planned.rooms().get(hall.id()).containsKey(planned.blocks().core()), what + " has its Station Core in the arrival hall");
                int shared = planned.rooms().values().stream().mapToInt(Map::size).sum();
                ctx.assertTrue(shared >= planned.blocks().blocks().size(), what + " shares every block among its rooms");
                ctx.assertTrue(StationPlans.next(new CompoundTag(), planned).equals(List.of(hall)), what + " builds its arrival hall first");
                for (var room : plan.rooms())
                    ctx.assertTrue(StationPlans.cost(room) == (room.w() * room.d() >= 150 ? 2 : 1), what + " prices its rooms by size");
            }
        ctx.succeed();
    }

    @GameTest(maxTicks = 600)
    public void theWorldsStationsHaveABurntOutCoreAndADerelictsShaftIsCracked(GameTestHelper ctx)
    {
        int cores = 0;
        for (long seed = 1; seed <= 6; seed++)
        {
            var spec = EncounterStations.encounter(seed * 7919);
            var plan = EncounterStations.build(spec, 2);
            for (var e : plan.blocks().entrySet())
                if (e.getValue().is(WarpCores.WARP_CORE))
                {
                    cores++;
                    ctx.assertTrue(!WarpCores.lit(e.getValue()), "A station the world made has a burnt-out core");
                    var above = plan.blocks().get(e.getKey().above());
                    ctx.assertTrue(above == null || !above.is(Blocks.GLASS), "A derelict's core shaft is cracked: no glass just above its core");
                }
        }
        ctx.assertTrue(cores > 0, "The world's stations carry warp cores in their engineering rooms");
        var operational = StationStructure.build(StationPlanner.generate(new StationSpec(Spec.Maker.HALCYON, StationSpec.Purpose.RESEARCH, StationSpec.Size.LARGE, StationSpec.Condition.OPERATIONAL, 7919)));
        var core = operational.blocks().entrySet().stream().filter(e -> e.getValue().is(WarpCores.WARP_CORE)).findFirst();
        ctx.assertTrue(core.isEmpty() || operational.blocks().getOrDefault(core.get().getKey().above(), Blocks.AIR.defaultBlockState()).is(Blocks.GLASS), "An operational station's core rises through a glass shaft");
        ctx.succeed();
    }
}
