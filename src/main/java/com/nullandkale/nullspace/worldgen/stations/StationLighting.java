package com.nullandkale.nullspace.worldgen.stations;

import java.util.*;

import net.minecraft.core.*;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * The torch lighting pass. It runs in rounds over a finished structure: a regular, mirrored set of
 * wall torches first, then repeated simulate-and-fix rounds that add a torch wherever a standing
 * cell is still too dark. It treats torches already in the world as light sources, so it can be run
 * again after rooms are furnished and only adds what the furniture left dark.
 * <p>
 * Weighing a candidate torch looks only at the cells it would light to {@link #MINIMUM}, six steps
 * from it, and works them out once for the whole pass: the space does not change while it runs. Until
 * December 2026 each weighing spread a whole torch's light, thirteen steps, again for every dark cell
 * near it, and that was nearly all of the time it took to build a station or a hab. The torches it
 * chooses are the same; {@code StationLightingEquivalenceTest} holds it to the pass as it was.
 */
public final class StationLighting
{
    /** What a torch gives off, and the dimmest light a standing cell may have. */
    public static final int TORCH = 14, MINIMUM = 8;

    /** What the pass needs to know about the world. */
    public interface Space
    {
        /** True when block light passes through the cell (air, glass, doors, stairs, torches). The position may be a mutable one: read it, never keep it. */
        boolean transparent(BlockPos at);
    }

    /**
     * A torch: the cell it occupies and, for a wall torch, the direction from that cell to the wall
     * that holds it; {@code null} for a standing torch on the floor.
     */
    public record Torch(BlockPos at, Direction wall)
    {}

    /** The torches to add, how many rounds it took, and any standing cells it could not light. */
    public record Result(List<Torch> torches, int rounds, List<BlockPos> dark)
    {}

    private static final Comparator<BlockPos> ORDER = Comparator.comparingInt((BlockPos p) -> p.getY()).thenComparingInt((BlockPos p) -> p.getX()).thenComparingInt((BlockPos p) -> p.getZ());

    private static final Direction[] DIRECTIONS = Direction.values();

    /** The eight-cell box a position is in, as one number, for finding the torches near a cell without looking at them all. */
    private static long box(int x, int y, int z)
    {
        return ((long) (x >> 3) & 0x1FFFFF) << 42 | ((long) (y >> 3) & 0x1FFFFF) << 21 | ((long) (z >> 3) & 0x1FFFFF);
    }

    /** Block light by cell, spread through one space, and the cells each weighed torch would light to the minimum. */
    private static final class Light
    {
        private final Space space;
        private final BlockPos.MutableBlockPos probe = new BlockPos.MutableBlockPos();
        private final LongArrayFIFOQueue queue = new LongArrayFIFOQueue();
        final Long2IntOpenHashMap level = new Long2IntOpenHashMap();
        private final Long2ObjectOpenHashMap<long[]> reaches = new Long2ObjectOpenHashMap<>();

        Light(Space space)
        {
            this.space = space;
        }

        private boolean transparent(long at)
        {
            return space.transparent(probe.set(BlockPos.getX(at), BlockPos.getY(at), BlockPos.getZ(at)));
        }

        /** Sets a torch's own cell to full light, to be spread by {@link #spread}. */
        void source(long at)
        {
            level.put(at, TORCH);
            queue.enqueue(at);
        }

        /** Spreads the light queued so far, a level dimmer with each step through a transparent cell, as far as it goes. */
        void spread()
        {
            spread(level, 1);
        }

        /** Spreads light from the queued cells into {@code into} as long as the next step is still at least {@code floor}. */
        private void spread(Long2IntOpenHashMap into, int floor)
        {
            while (!queue.isEmpty())
            {
                long at = queue.dequeueLong();
                int next = into.get(at) - 1;
                if (next < floor)
                    continue;
                for (var d : DIRECTIONS)
                {
                    long to = BlockPos.offset(at, d);
                    if (into.get(to) < next && transparent(to))
                    {
                        into.put(to, next);
                        queue.enqueue(to);
                    }
                }
            }
        }

        /**
         * The cells a torch at {@code at} alone would light to the minimum, its own included: those six steps or fewer from it. Light spread from one
         * torch is its full level less the steps it took, so these are the same cells a whole torch's spread lights to the minimum.
         */
        long[] reach(long at)
        {
            var known = reaches.get(at);
            if (known != null)
                return known;
            var local = new Long2IntOpenHashMap();
            local.put(at, TORCH);
            queue.enqueue(at);
            spread(local, MINIMUM);
            known = local.keySet().toLongArray();
            reaches.put(at, known);
            return known;
        }

        /** A torch is placed: its cells are not weighed again. */
        void placed(long at)
        {
            reaches.remove(at);
        }
    }

    /**
     * Lights {@code standing} cells to at least {@link #MINIMUM}. {@code existing} are torches already
     * placed; {@code baseline} go in first, as the regular pattern; {@code candidates} are the only
     * places a fixing round may add one, in preference order.
     */
    public static Result light(Space space, Collection<BlockPos> standing, Collection<BlockPos> existing, List<Torch> baseline, List<Torch> candidates, int maxRounds)
    {
        var light = new Light(space);
        var level = light.level;
        var sources = new LongOpenHashSet();
        var added = new ArrayList<Torch>();
        for (var at : existing)
            if (sources.add(at.asLong()))
                light.source(at.asLong());
        for (var torch : baseline)
            if (sources.add(torch.at().asLong()))
            {
                added.add(torch);
                light.source(torch.at().asLong());
            }
        light.spread();
        // The candidates by the eight-cell box they are in: a dark cell only needs the torches within eight cells, which are in the 27 boxes round it.
        var index = new HashMap<Long, ArrayList<Torch>>();
        for (var c : candidates)
            index.computeIfAbsent(box(c.at().getX(), c.at().getY(), c.at().getZ()), k -> new ArrayList<>()).add(c);
        var ordered = new ArrayList<>(standing);
        ordered.sort(ORDER);
        int rounds = 0;
        var dark = new ArrayList<BlockPos>();
        while (true)
        {
            dark.clear();
            for (var cell : ordered)
                if (level.get(cell.asLong()) < MINIMUM)
                    dark.add(cell);
            if (dark.isEmpty() || rounds >= maxRounds)
                break;
            rounds++;
            boolean progress = false;
            // Darkest cells first; later fixes in the round may already have lit the rest.
            dark.sort(Comparator.comparingInt((BlockPos c) -> level.get(c.asLong())).thenComparing(ORDER));
            var darkSet = new LongOpenHashSet(dark.size());
            for (var cell : dark)
                darkSet.add(cell.asLong());
            for (var cell : List.copyOf(dark))
            {
                if (level.get(cell.asLong()) >= MINIMUM)
                    continue;
                Torch best = null;
                int bestGain = 0;
                int checked = 0;
                var near = new ArrayList<Torch>();
                for (int bx = -1; bx <= 1; bx++)
                    for (int by = -1; by <= 1; by++)
                        for (int bz = -1; bz <= 1; bz++)
                        {
                            var here = index.get(box(cell.getX() + bx * 8, cell.getY() + by * 8, cell.getZ() + bz * 8));
                            if (here != null)
                                for (var c : here)
                                    if (!sources.contains(c.at().asLong()) && c.at().distManhattan(cell) <= TORCH - MINIMUM + 2)
                                        near.add(c);
                        }
                near.sort(Comparator.comparingInt((Torch c) -> c.at().distManhattan(cell)).thenComparing(c -> c.at(), ORDER));
                for (var c : near)
                {
                    if (checked++ >= 6)
                        break;
                    // A wall torch is worth a little more than a floor torch that lights the same cells.
                    int gain = gain(light, darkSet, c.at().asLong()) * 2 + (c.wall() != null ? 1 : 0);
                    if (gain > bestGain)
                    {
                        best = c;
                        bestGain = gain;
                    }
                }
                if (best == null || bestGain < 2)
                    continue;
                long at = best.at().asLong();
                sources.add(at);
                added.add(best);
                light.placed(at);
                light.source(at);
                light.spread();
                progress = true;
            }
            if (!progress)
                break;
        }
        dark.clear();
        for (var cell : ordered)
            if (level.get(cell.asLong()) < MINIMUM)
                dark.add(cell);
        return new Result(List.copyOf(added), rounds, List.copyOf(dark));
    }

    /** How many currently dark cells a torch at {@code at} would bring up to the minimum. */
    private static int gain(Light light, LongOpenHashSet dark, long at)
    {
        int gain = 0;
        for (long cell : light.reach(at))
            if (dark.contains(cell) && light.level.get(cell) < MINIMUM)
                gain++;
        return gain;
    }

    private StationLighting()
    {
    }
}
