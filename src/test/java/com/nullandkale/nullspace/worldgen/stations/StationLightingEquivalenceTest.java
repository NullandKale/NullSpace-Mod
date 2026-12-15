package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;
import com.nullandkale.nullspace.worldgen.stations.StationLighting.Result;
import com.nullandkale.nullspace.worldgen.stations.StationLighting.Torch;

import java.util.*;

import net.minecraft.core.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The faster lighting pass chooses exactly the torches the pass as it was chose ({@link StationLightingReference}), in the same order, in the same number
 * of rounds, and leaves the same cells dark: in the rooms of real planned habs, and in random rooms with pillars and torches already standing.
 * A unit test cannot build a hab's blocks, so the hab's space is made from its plan: its rooms' walls and slabs solid, their insides and doorways open,
 * a slab between the levels of a tall room, and outside every room open, as the build's own pass sees cells it has no block for.
 */
class StationLightingEquivalenceTest
{
    /** A space of solid cells; everything else lets light through. */
    private record Solid(Set<BlockPos> cells) implements StationLighting.Space
    {
        @Override
        public boolean transparent(BlockPos at)
        {
            return !cells.contains(at);
        }
    }

    /** What one lighting job is given, as the station build gives it. */
    private record Job(String name, Solid space, List<BlockPos> standing, List<BlockPos> existing, List<Torch> baseline, List<Torch> candidates)
    {}

    /** The job a planned hab's rooms make, laid out as {@code StationStructure.light} lays out its candidates: wall sites, the regular row, then floor torches. */
    private static Job planned(String name, StationPlan plan)
    {
        var solid = new HashSet<BlockPos>();
        var open = new HashSet<BlockPos>();
        for (var room : plan.rooms())
        {
            var o = room.outer();
            var i = room.interior();
            for (int x = o.x0(); x <= o.x1(); x++)
                for (int y = o.y0(); y <= o.y1(); y++)
                    for (int z = o.z0(); z <= o.z1(); z++)
                    {
                        boolean inside = x >= i.x0() && x <= i.x1() && y >= i.y0() && y <= i.y1() && z >= i.z0() && z <= i.z1();
                        // A tall room has a slab and a floor under each upper level, its well apart.
                        boolean slab = (y - room.y()) % StationPlan.PITCH <= 1 && y > room.y() + 1 && !(x - i.x0() < 3 && z - i.z0() < 3);
                        (inside && !slab ? open : solid).add(new BlockPos(x, y, z));
                    }
        }
        for (var door : plan.doors())
        {
            open.add(door.at());
            open.add(door.at().above());
        }
        solid.removeAll(open);
        var space = new Solid(solid);
        var doorColumns = new HashSet<BlockPos>();
        for (var door : plan.doors())
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++)
                    doorColumns.add(new BlockPos(door.at().getX() + dx, 0, door.at().getZ() + dz));
        var standing = new ArrayList<BlockPos>();
        var baseline = new ArrayList<Torch>();
        var candidates = new ArrayList<Torch>();
        for (var room : plan.rooms())
        {
            var i = room.interior();
            for (int level = 0; level < room.levels(); level++)
            {
                int floorY = room.y() + level * StationPlan.PITCH + 2;
                for (int x = i.x0(); x <= i.x1(); x++)
                    for (int z = i.z0(); z <= i.z1(); z++)
                    {
                        var cell = new BlockPos(x, floorY, z);
                        if (space.transparent(cell) && space.transparent(cell.above()) && !space.transparent(cell.below()))
                            standing.add(cell);
                        for (var side : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST))
                        {
                            boolean touches = side == Direction.WEST ? x == i.x0() : side == Direction.EAST ? x == i.x1() : side == Direction.NORTH ? z == i.z0() : z == i.z1();
                            if (!touches || doorColumns.contains(new BlockPos(x, 0, z)))
                                continue;
                            for (int h : new int[]{3, 5, 4})
                            {
                                var at = cell.above(h - 1);
                                if (!space.transparent(at.relative(side)) && space.transparent(at))
                                {
                                    var torch = new Torch(at, side);
                                    candidates.add(torch);
                                    int along = side.getAxis() == Direction.Axis.Z ? x - i.x0() : z - i.z0();
                                    int length = side.getAxis() == Direction.Axis.Z ? i.x1() - i.x0() : i.z1() - i.z0();
                                    if (h == 3 && Math.abs(along - length / 2) % 8 == 0 && along >= 1 && along <= length - 1)
                                        baseline.add(torch);
                                    break;
                                }
                            }
                        }
                    }
            }
        }
        for (var cell : standing)
            candidates.add(new Torch(cell, null));
        return new Job(name, space, standing, List.of(), baseline, candidates);
    }

    /** A random room, {@code w} by {@code d} and five high, with pillars, some torches already standing and a random order of candidates. */
    private static Job random(long seed)
    {
        var random = new Random(seed);
        int w = 6 + random.nextInt(40), d = 6 + random.nextInt(40);
        var solid = new HashSet<BlockPos>();
        for (int x = 0; x <= w + 1; x++)
            for (int z = 0; z <= d + 1; z++)
                for (int y = 0; y <= 6; y++)
                    if (x == 0 || z == 0 || x == w + 1 || z == d + 1 || y == 0 || y == 6)
                        solid.add(new BlockPos(x, y, z));
        for (int p = random.nextInt(w * d / 12 + 1); p > 0; p--)
        {
            int x = 1 + random.nextInt(w), z = 1 + random.nextInt(d), h = 1 + random.nextInt(5);
            for (int y = 1; y <= h; y++)
                solid.add(new BlockPos(x, y, z));
        }
        // A doorway out of the room now and then, for light to leak through into the open.
        if (random.nextBoolean())
        {
            solid.remove(new BlockPos(0, 1, 1 + random.nextInt(d)));
            solid.remove(new BlockPos(w + 1, 2, 1 + random.nextInt(d)));
        }
        var space = new Solid(solid);
        var standing = new ArrayList<BlockPos>();
        var candidates = new ArrayList<Torch>();
        var existing = new ArrayList<BlockPos>();
        var baseline = new ArrayList<Torch>();
        for (int x = 1; x <= w; x++)
            for (int z = 1; z <= d; z++)
            {
                var cell = new BlockPos(x, 1, z);
                if (!space.transparent(cell))
                    continue;
                standing.add(cell);
                candidates.add(new Torch(cell, null));
                for (var side : List.of(Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST))
                    for (int y = 2; y <= 4; y++)
                    {
                        var at = new BlockPos(x, y, z);
                        if (space.transparent(at) && !space.transparent(at.relative(side)))
                        {
                            candidates.add(new Torch(at, side));
                            if (random.nextInt(60) == 0)
                                baseline.add(new Torch(at, side));
                            if (random.nextInt(200) == 0)
                                existing.add(at);
                        }
                    }
            }
        Collections.shuffle(candidates, random);
        return new Job("random room " + seed + " (" + w + "x" + d + ")", space, standing, existing, baseline, candidates);
    }

    private static void same(Job job, int rounds)
    {
        Result was = StationLightingReference.light(job.space(), job.standing(), job.existing(), job.baseline(), job.candidates(), rounds);
        Result now = StationLighting.light(job.space(), job.standing(), job.existing(), job.baseline(), job.candidates(), rounds);
        assertEquals(was.torches(), now.torches(), job.name() + ": the same torches, in the same order");
        assertEquals(was.rounds(), now.rounds(), job.name() + ": the same rounds");
        assertEquals(was.dark(), now.dark(), job.name() + ": the same cells left dark");
    }

    @Test
    void plannedHabsGetTheSameTorches()
    {
        int lit = 0;
        for (var maker : Maker.values())
            for (var purpose : new StationSpec.Purpose[]{StationSpec.Purpose.HABITATION, StationSpec.Purpose.RESEARCH, StationSpec.Purpose.INDUSTRY})
                for (var size : new StationSpec.Size[]{StationSpec.Size.COMPACT, StationSpec.Size.STANDARD})
                {
                    long seed = 1 + purpose.ordinal() * 3L + size.ordinal();
                    var hab = HabPlanner.generate(new StationSpec(maker, purpose, size, StationSpec.Condition.OPERATIONAL, seed));
                    var job = planned(maker + " " + purpose + " " + size + " seed " + seed, hab.plan());
                    same(job, 12);
                    lit += job.standing().size();
                }
        assertTrue(lit > 10_000, "The habs give the pass real work: " + lit + " standing cells");
    }

    @Test
    void aLargeHabGetsTheSameTorches()
    {
        var hab = HabPlanner.generate(new StationSpec(Maker.BASTION, StationSpec.Purpose.HABITATION, StationSpec.Size.LARGE, StationSpec.Condition.OPERATIONAL, 7));
        same(planned("a large hab", hab.plan()), 12);
    }

    @Test
    void randomRoomsGetTheSameTorches()
    {
        for (long seed = 1; seed <= 200; seed++)
            same(random(seed), seed % 5 == 0 ? 2 : 12);
    }
}
