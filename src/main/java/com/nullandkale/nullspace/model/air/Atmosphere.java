package com.nullandkale.nullspace.model.air;

import java.util.*;

/**
 * Bounded cell quantities. Interior history keeps a breached room finite instead of mixing with
 * infinite vacuum.
 */
public final class Atmosphere
{
    /** The largest grid: a large station such as a hab, 512 by 64 by 512; an ordinary station is at most 128 by 32 by 128. */
    public static final int MAX_WIDTH = 512, MAX_HEIGHT = 64;
    public static final int SIZE = 32, CELLS = 32768, FULL = 1000, BREATHABLE = 250;

    public record Grid(int width, int height, int depth)
    {
        public Grid
        {
            if (width < 1 || width > MAX_WIDTH || height < 1 || height > MAX_HEIGHT || depth < 1 || depth > MAX_WIDTH)
                throw new IllegalArgumentException("Atmosphere exceeds station envelope");
        }

        public int cells()
        {
            return width * height * depth;
        }

        public int index(int x, int y, int z)
        {
            return x + z * width + y * width * depth;
        }

        public int x(int cell)
        {
            return cell % width;
        }

        public int y(int cell)
        {
            return cell / (width * depth);
        }

        public int z(int cell)
        {
            return cell / width % depth;
        }

        public int[] offsets()
        {
            return new int[]{-1, 1, -width * depth, width * depth, -width, width};
        }

        public boolean contains(int x, int y, int z)
        {
            return x >= 0 && x < width && y >= 0 && y < height && z >= 0 && z < depth;
        }
    }

    public static final Grid SHIP = new Grid(32, 32, 32);

    public record Room(int[] cells, int leaks)
    {}

    /** roomAt uses -1 for exterior/solid cells. Arrays belong to this bounded server topology. */
    public record Topology(List<Room> rooms, int[] roomAt, long displaced, long vented, Grid grid)
    {
        public Topology(List<Room> rooms, int[] roomAt, long displaced, long vented)
        {
            this(rooms, roomAt, displaced, vented, SHIP);
        }
    }

    private record Displacement(int[] sources, int[] destinations)
    {}

    /** A topology prepared off-thread. Quantities are read only when it is applied on the owning thread. */
    public static final class Rebuild
    {
        private final Topology topology;
        private final List<Displacement> displacements;
        private final boolean initialize;

        private Rebuild(Topology topology, List<Displacement> displacements, boolean initialize)
        {
            this.topology = topology;
            this.displacements = List.copyOf(displacements);
            this.initialize = initialize;
        }

        public Topology apply(int[] air)
        {
            if (air.length != topology.grid().cells())
                throw new IllegalArgumentException("Invalid atmosphere grid");
            for (int i = 0; i < air.length; i++)
                if (topology.roomAt()[i] >= 0 && air[i] < 0)
                    air[i] = initialize ? FULL : 0;
            long displaced = 0, vented = 0;
            for (var movement : displacements)
            {
                long quantity = 0;
                for (int cell : movement.sources())
                    quantity += Math.max(0, air[cell]);
                int count = movement.destinations().length;
                if (count == 0)
                    vented += quantity;
                else
                {
                    displaced += quantity;
                    long share = quantity / count, extra = quantity % count;
                    for (int n = 0; n < count; n++)
                    {
                        int cell = movement.destinations()[n];
                        air[cell] = Math.toIntExact(air[cell] + share + (n < extra ? 1 : 0));
                    }
                }
            }
            for (int i = 0; i < air.length; i++)
                if (topology.roomAt()[i] < 0)
                    air[i] = -1;
            return new Topology(topology.rooms(), topology.roomAt(), displaced, vented, topology.grid());
        }
    }

    public static int index(int x, int y, int z)
    {
        return x + z * 32 + y * 1024;
    }

    public static List<Room> rooms(boolean[] seals, int[] previous, boolean initialize)
    {
        return rebuild(seals, previous, initialize).rooms();
    }

    public static Topology rebuild(boolean[] seals, int[] previous, boolean initialize)
    {
        return rebuild(seals, previous, initialize, SHIP);
    }

    public static Topology rebuild(boolean[] seals, int[] previous, boolean initialize, Grid grid)
    {
        return prepare(seals, previous, initialize, grid).apply(previous);
    }

    /** Finds rooms and displacement paths without changing the snapshot used to find them. */
    public static Rebuild prepare(boolean[] seals, int[] previous, boolean initialize, Grid grid)
    {
        int cells = grid.cells();
        var neighbors = neighborMasks(grid);
        var offsets = grid.offsets();
        if (seals.length != cells || previous.length != cells)
            throw new IllegalArgumentException("Invalid atmosphere grid");
        var outside = new BitSet(cells);
        int[] queue = new int[cells];
        int head = 0, tail = 0;
        for (int i = 0; i < cells; i++)
            if (!seals[i] && neighbors[i] != 63)
            {
                outside.set(i);
                queue[tail++] = i;
            }
        while (head < tail)
        {
            int i = queue[head++], mask = neighbors[i];
            for (int d = 0; d < 6; d++)
                if ((mask & (1 << d)) != 0)
                {
                    int n = i + offsets[d];
                    if (!seals[n] && !outside.get(n))
                    {
                        outside.set(n);
                        queue[tail++] = n;
                    }
                }
        }
        var interior = new BitSet(cells);
        for (int i = 0; i < cells; i++)
            if (!seals[i] && (!outside.get(i) || previous[i] >= 0))
            {
                interior.set(i);
            }
        // Follow whole clusters of newly filled old air cells. Thick walls must not
        // silently delete the gas in their middle. Old solid cells remain barriers.
        var displacements = new ArrayList<Displacement>();
        var filled = new BitSet(cells);
        int[] destinations = null, marked = null;
        int stamp = 0;
        for (int start = 0; start < cells; start++)
            if (seals[start] && previous[start] >= 0 && !filled.get(start))
            {
                if (destinations == null)
                {
                    destinations = new int[cells];
                    marked = new int[cells];
                }
                int count = 0;
                head = 0;
                tail = 0;
                stamp++;
                filled.set(start);
                queue[tail++] = start;
                while (head < tail)
                {
                    int i = queue[head++], mask = neighbors[i];
                    for (int d = 0; d < 6; d++)
                        if ((mask & (1 << d)) != 0)
                        {
                            int n = i + offsets[d];
                            if (seals[n] && previous[n] >= 0 && !filled.get(n))
                            {
                                filled.set(n);
                                queue[tail++] = n;
                            }
                            else if (interior.get(n) && marked[n] != stamp)
                            {
                                marked[n] = stamp;
                                destinations[count++] = n;
                            }
                        }
                }
                displacements.add(new Displacement(Arrays.copyOf(queue, tail), Arrays.copyOf(destinations, count)));
            }
        var result = new ArrayList<Room>();
        int[] roomAt = new int[cells];
        Arrays.fill(roomAt, -1);
        for (int start = interior.nextSetBit(0); start >= 0; start = interior.nextSetBit(start + 1))
        {
            if (roomAt[start] >= 0)
                continue;
            head = 0;
            tail = 0;
            int room = result.size(), leaks = 0;
            roomAt[start] = room;
            queue[tail++] = start;
            while (head < tail)
            {
                int i = queue[head++], mask = neighbors[i];
                leaks += 6 - Integer.bitCount(mask);
                for (int d = 0; d < 6; d++)
                    if ((mask & (1 << d)) != 0)
                    {
                        int n = i + offsets[d];
                        if (interior.get(n))
                        {
                            if (roomAt[n] < 0)
                            {
                                roomAt[n] = room;
                                queue[tail++] = n;
                            }
                        }
                        else if (!seals[n])
                            leaks++;
                    }
            }
            result.add(new Room(Arrays.copyOf(queue, tail), leaks));
        }
        return new Rebuild(new Topology(List.copyOf(result), roomAt, 0, 0, grid), displacements, initialize);
    }

    private static byte[] neighborMasks(Grid grid)
    {
        byte[] result = new byte[grid.cells()];
        int w = grid.width(), h = grid.height(), d = grid.depth(), i = 0;
        // Walked in the grid's own order, so no cell needs its coordinates divided out of its index.
        for (int y = 0; y < h; y++)
            for (int z = 0; z < d; z++)
            {
                int zy = (z > 0 ? 16 : 0) | (z < d - 1 ? 32 : 0) | (y > 0 ? 4 : 0) | (y < h - 1 ? 8 : 0);
                for (int x = 0; x < w; x++)
                    result[i++] = (byte) (zy | (x > 0 ? 1 : 0) | (x < w - 1 ? 2 : 0));
            }
        return result;
    }

    private Atmosphere()
    {
    }
}
