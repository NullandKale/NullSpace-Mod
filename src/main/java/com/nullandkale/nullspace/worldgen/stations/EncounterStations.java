package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.worldgen.blueprint.NamedPoint;
import com.nullandkale.nullspace.worldgen.condition.DerelictDamage;
import com.nullandkale.nullspace.worldgen.condition.DerelictHistory;
import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/** The abandoned station a journey contact leads to: a brief fixed by the encounter seed, planned like every other station. */
public final class EncounterStations
{
    public static StationSpec encounter(long seed)
    {
        var random = new Random(seed ^ 0x5A7E11A5L);
        var maker = Maker.values()[random.nextInt(Maker.values().length)];
        var purpose = StationSpec.Purpose.values()[random.nextInt(StationSpec.Purpose.values().length)];
        var size = random.nextInt(100) < 60 ? StationSpec.Size.COMPACT : StationSpec.Size.STANDARD;
        return new StationSpec(maker, purpose, size, StationSpec.Condition.DERELICT, seed);
    }

    /** The station's blocks, entity points and one marked loot chest per room, which a found station stocks. */
    public static StationBlueprint.Plan build(StationSpec spec)
    {
        return StationStructure.build(StationPlanner.generate(spec));
    }

    /** The same station as a wreck: the zone's danger sets how much of it is destroyed, the seed which story it tells. */
    public static StationBlueprint.Plan build(StationSpec spec, int danger)
    {
        return build(spec, danger, null);
    }

    /** As above, telling the story of {@code history} when it is not null. */
    public static StationBlueprint.Plan build(StationSpec spec, int danger, DerelictHistory history)
    {
        var layout = StationPlanner.generate(spec);
        return StationStructure.crackShaft(DerelictDamage.apply(layout, 0, StationStructure.build(layout), spec.seed(), danger, history).plan());
    }

    /**
     * Sol's station, neutral ground that nobody can repair (docs/design/stations.md): the same wreck, but one room is a tree farm and the arrival hall has an
     * Air Supply with a barrel of empty canisters beside it, and both rooms stand as built, untouched by the damage, so the air and the fuel work.
     */
    public static StationBlueprint.Plan neutral(StationSpec spec, int danger, DerelictHistory history)
    {
        var layout = StationPlanner.generate(spec);
        for (var farm : farmRooms(layout))
        {
            var rooms = layout.rooms().stream().map(r -> r == farm ? new StationPlan.Room(r.id(), StationPlan.Use.TREE_FARM, r.x(), r.y(), r.z(), r.w(), r.d(), r.levels(), r.climb()) : r).toList();
            var planned = new StationPlan(layout.spec(), layout.width(), layout.depth(), layout.height(), rooms, layout.doors(), layout.berths(), layout.arrival());
            var clean = StationStructure.build(planned);
            var box = farm.outer();
            if (clean.points(StationRooms.TREE_BED).stream().filter(p -> inside(box, p.pos())).count() < 2)
                continue;
            var blocks = new LinkedHashMap<>(clean.blocks());
            var points = new ArrayList<>(clean.points());
            var arrival = planned.room(planned.arrival());
            airSupply(blocks, points, arrival, clean.core());
            var furnished = new StationBlueprint.Plan(blocks, clean.core(), clean.docks(), points);
            var damaged = DerelictDamage.apply(planned, 0, furnished, spec.seed(), danger, history).plan();
            return StationStructure.crackShaft(restore(damaged, furnished, List.of(box, arrival.outer())));
        }
        // A station with no room fit for trees is still the wreck it always was.
        return build(spec, danger, history);
    }

    /**
     * The rooms that could be the farm, best first: a garden or growing bay, then a room with one door (nobody walks through it, so no path splits its beds),
     * then the lowest level (its sunk beds go into the hull, not a ceiling), then the largest. Each is at least six blocks inside each way.
     */
    public static List<StationPlan.Room> farmRooms(StationPlan layout)
    {
        var skip = EnumSet.of(StationPlan.Use.ARRIVAL, StationPlan.Use.DOCK, StationPlan.Use.CORRIDOR, StationPlan.Use.ENGINEERING);
        return layout.rooms().stream().filter(r -> !skip.contains(r.use()) && r.levels() == 1 && r.climb() == null && r.w() - 2 >= 6 && r.d() - 2 >= 6 && !r.id().equals(layout.arrival())).sorted(Comparator.<StationPlan.Room>comparingInt(r -> r.use() == StationPlan.Use.GARDEN || r.use() == StationPlan.Use.GROWING_BAY ? 0 : 1).thenComparingLong(r -> layout.doors().stream().filter(d -> d.a().equals(r.id()) || d.b().equals(r.id())).count()).thenComparingInt(StationPlan.Room::level).thenComparingInt(r -> -r.w() * r.d()).thenComparing(StationPlan.Room::id)).limit(4).toList();
    }

    private static boolean inside(StationPlan.Box box, BlockPos p)
    {
        return p.getX() >= box.x0() && p.getX() <= box.x1() && p.getY() >= box.y0() && p.getY() <= box.y1() && p.getZ() >= box.z0() && p.getZ() <= box.z1();
    }

    /** The damaged plan with every cell of {@code boxes} as the undamaged one had it, and those boxes' points as it marked them. */
    private static StationBlueprint.Plan restore(StationBlueprint.Plan damaged, StationBlueprint.Plan clean, List<StationPlan.Box> boxes)
    {
        var blocks = new LinkedHashMap<>(damaged.blocks());
        var points = new ArrayList<NamedPoint>();
        for (var point : damaged.points())
            if (boxes.stream().noneMatch(b -> inside(b, point.pos())))
                points.add(point);
        for (var point : clean.points())
            if (boxes.stream().anyMatch(b -> inside(b, point.pos())))
                points.add(point);
        for (var box : boxes)
            for (var at : BlockPos.betweenClosed(box.x0(), box.y0(), box.z0(), box.x1(), box.y1(), box.z1()))
            {
                var was = clean.blocks().get(at);
                if (was != null)
                    blocks.put(at.immutable(), was);
                else if (blocks.containsKey(at))
                    blocks.put(at.immutable(), Blocks.AIR.defaultBlockState());
            }
        return new StationBlueprint.Plan(blocks, damaged.core(), damaged.docks(), points);
    }

    /**
     * An Air Supply against a wall of the arrival hall, nearest the Station Core, with a barrel of eight empty canisters beside it: two floor cells along a
     * solid wall, clear to head height and in front, with no door, docking base, stair or ladder within two blocks.
     */
    static boolean airSupply(Map<BlockPos, BlockState> blocks, List<NamedPoint> points, StationPlan.Room hall, BlockPos core)
    {
        var i = hall.interior();
        var cells = new ArrayList<Spot>();
        for (int x = i.x0(); x <= i.x1(); x++)
            for (int z = i.z0(); z <= i.z1(); z++)
                for (var out : Direction.Plane.HORIZONTAL)
                {
                    var a = new BlockPos(x, i.y0(), z);
                    var b = a.relative(out.getClockWise());
                    if (solid(blocks, a.relative(out)) && solid(blocks, b.relative(out)) && fits(blocks, a, out) && fits(blocks, b, out))
                        cells.add(new Spot(a, b, out.getOpposite()));
                }
        cells.sort(Comparator.<Spot>comparingDouble(c -> c.supply().distSqr(core)).thenComparingLong(c -> c.supply().asLong()).thenComparingLong(c -> c.barrel().asLong()));
        if (cells.isEmpty())
            return false;
        var chosen = cells.getFirst();
        blocks.put(chosen.supply(), ModBlocks.AIR_SUPPLY.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, chosen.inward()));
        blocks.put(chosen.barrel(), Blocks.BARREL.defaultBlockState().setValue(BarrelBlock.FACING, Direction.UP));
        points.add(new NamedPoint(chosen.barrel(), StationRooms.CANISTERS, "8"));
        return true;
    }

    private record Spot(BlockPos supply, BlockPos barrel, Direction inward)
    {}

    private static boolean air(Map<BlockPos, BlockState> blocks, BlockPos at)
    {
        var state = blocks.get(at);
        return state == null || state.isAir();
    }

    private static boolean solid(Map<BlockPos, BlockState> blocks, BlockPos at)
    {
        var state = blocks.get(at);
        return state != null && !state.isAir() && !(state.getBlock() instanceof DoorBlock) && !(state.getBlock() instanceof IronBarsBlock) && !state.is(ModBlocks.DOCKING_BASE) && state.isSolid();
    }

    /** A floor cell against the wall on side {@code out}: clear to head height and in front, on a solid floor, with nothing to walk through near it. */
    private static boolean fits(Map<BlockPos, BlockState> blocks, BlockPos cell, Direction out)
    {
        var front = cell.relative(out.getOpposite());
        if (!air(blocks, cell) || !air(blocks, cell.above()) || !air(blocks, cell.above(2)) || !air(blocks, front) || !air(blocks, front.above()) || !solid(blocks, cell.below()) || !solid(blocks, front.below()))
            return false;
        for (var near : BlockPos.betweenClosed(cell.offset(-2, -1, -2), cell.offset(2, 3, 2)))
        {
            var state = blocks.get(near);
            if (state != null && (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof StairBlock || state.getBlock() instanceof LadderBlock || state.is(ModBlocks.DOCKING_BASE) || state.is(ModBlocks.STATION_CORE)))
                return false;
        }
        return true;
    }

    private EncounterStations()
    {
    }
}
