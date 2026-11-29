package com.nullandkale.nullspace.model.space;

/**
 * Where the land past the loaded terrain is sampled, shared by the server that samples it and the client and shaders that draw it.
 * <p>
 * Near the player the ground is a set of nested square grids (levels), each twice as coarse and twice as wide as the one inside it,
 * centred on the player and moved in steps of an eighth of their width. The finest level starts inside the render distance, so the
 * seam where real terrain stops always has fine ground behind it; the coarsest reaches past the horizon seen from the build limit.
 * <p>
 * A whole planet is one square map in the azimuthal equidistant projection around world block 0, 0: a block {@code r} blocks from the
 * origin in direction {@code phi} lies {@code r / BLOCK_RADIUS} radians from the map's pole on the sphere, in that direction. The disk
 * reaches the antipode at {@code pi * BLOCK_RADIUS} blocks. The sky draws the ground of the planet you stand on from the same map,
 * and a planet seen from space is coloured by it, so the land under a landing site is the land seen from orbit.
 */
public final class GroundGrid
{
    /** Cells along each side of a near level. */
    public static final int NEAR_SIZE = 96;
    public static final int NEAR_LEVELS = 5;
    /** The finest level's cell, in blocks. */
    public static final int NEAR_CELL = 8;
    /** Texels along each side of a planet map. */
    public static final int PLANET_SIZE = 384;
    /**
     * A planet's radius in blocks. The sky raises the camera one atmosphere height per 512 blocks and every atmosphere is 4% of its
     * planet's radius ({@code PlanetSky}), so every planet is the same size in blocks.
     */
    public static final double BLOCK_RADIUS = 512 / .04;

    /** A level's cell size in blocks. */
    public static int cell(int level)
    {
        return NEAR_CELL << level;
    }

    /** How far a level's centre moves at once: an eighth of its width, so walking around never resamples it. */
    public static int step(int level)
    {
        return cell(level) * NEAR_SIZE / 8;
    }

    /** The centre (x or z) of a level for a viewer at {@code coordinate}. */
    public static int center(int level, double coordinate)
    {
        int step = step(level);
        return (int) Math.floor(coordinate / step + .5) * step;
    }

    /** The block coordinate (x or z) at the middle of cell {@code index} of a level centred on {@code center}. */
    public static double cellCenter(int level, int center, int index)
    {
        return center + (index + .5 - NEAR_SIZE / 2.) * cell(level);
    }

    /**
     * How many levels, finest first, a viewer this far above the ground needs: enough that the coarsest reaches the horizon. Standing
     * on the ground that is the finest two; the build limit needs all five.
     */
    public static int levelsNeeded(double heightAboveGround)
    {
        double horizon = Math.sqrt(2 * BLOCK_RADIUS * Math.max(1, heightAboveGround));
        int levels = 2;
        while (levels < NEAR_LEVELS && horizon > .8 * NEAR_SIZE / 2. * cell(levels - 1))
            levels++;
        return levels;
    }

    /** The side of the square a planet map covers, in blocks. */
    public static double planetSpan()
    {
        return 2 * Math.PI * BLOCK_RADIUS;
    }

    /** The world block x, z at the middle of planet map texel u, v, or null for texels outside the disk. */
    public static double[] planetWorld(int u, int v)
    {
        double x = ((u + .5) / PLANET_SIZE - .5) * planetSpan(), z = ((v + .5) / PLANET_SIZE - .5) * planetSpan();
        return Math.hypot(x, z) > Math.PI * BLOCK_RADIUS ? null : new double[]{x, z};
    }

    /**
     * The world block x, z under a point of a planet given as a unit normal in the planet's own (unspun) frame: the map's pole is +Z,
     * world +X runs along +X and world +Z along +Y. The planet shader does the same.
     */
    public static double[] normalToWorld(double nx, double ny, double nz)
    {
        double angle = Math.acos(Math.clamp(nz, -1, 1)), heading = Math.atan2(ny, nx);
        return new double[]{Math.cos(heading) * angle * BLOCK_RADIUS, Math.sin(heading) * angle * BLOCK_RADIUS};
    }

    /** The unit normal in the planet's frame over world block x, z; the inverse of {@link #normalToWorld}. */
    public static double[] worldToNormal(double x, double z)
    {
        double angle = Math.hypot(x, z) / BLOCK_RADIUS, heading = Math.atan2(z, x);
        return new double[]{Math.sin(angle) * Math.cos(heading), Math.sin(angle) * Math.sin(heading), Math.cos(angle)};
    }

    private GroundGrid()
    {
    }
}
