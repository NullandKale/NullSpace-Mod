package com.nullandkale.nullspace.gameplay.warpcore;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BeaconBeamBlock;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * A warp core's beam (docs/design/warp-core.md): a lit core shines straight up as a beacon does, through glass, and stops at the first solid
 * block. The beam is worked out on both sides, the client to draw it and the server to check containment and to colour what comes through a
 * failed one ({@link WarpCores}). Stained glass colours it as it colours a beacon's.
 */
public final class WarpCoreBlockEntity extends BlockEntity
{
    /** One stretch of the beam in one colour. */
    public record Section(int color, int height)
    {}

    private List<Section> sections = List.of();

    /** Whether the beam runs out of the world's blocks into open sky, rather than ending at a solid block. */
    private boolean open;

    /** The row the beam ends below: the solid block that stops it, or the first row above the world's blocks. */
    private int top;

    /** Server: how long until the core's failed containment lets the next monsters through, as a monster spawner counts. */
    int delay = -1;

    public WarpCoreBlockEntity(BlockPos pos, BlockState state)
    {
        super(WarpCores.CORE, pos, state);
    }

    public List<Section> sections()
    {
        return sections;
    }

    public boolean open()
    {
        return open;
    }

    /** The colour at the top of the beam: what its breach monsters are drawn in. Violet with no stained glass in the beam. */
    public int color()
    {
        return sections.isEmpty() ? WarpCores.COLOR : sections.getLast().color();
    }

    /** The cells the beam passes through, above the core, bottom first. Empty when the core is burnt out. */
    public List<BlockPos> beamCells()
    {
        var cells = new ArrayList<BlockPos>();
        if (!sections.isEmpty())
            for (int y = worldPosition.getY() + 1; y < top; y++)
                cells.add(new BlockPos(worldPosition.getX(), y, worldPosition.getZ()));
        return cells;
    }

    /** Works the beam out again from the blocks above the core. */
    public void trace(Level level)
    {
        if (!WarpCores.lit(getBlockState()))
        {
            sections = List.of();
            open = false;
            top = worldPosition.getY() + 1;
            return;
        }
        var found = new ArrayList<int[]>();
        found.add(new int[]{WarpCores.COLOR, 1});
        boolean tinted = false;
        int surface = Math.max(level.getHeight(Heightmap.Types.WORLD_SURFACE, worldPosition.getX(), worldPosition.getZ()), worldPosition.getY() + 1);
        int y = worldPosition.getY() + 1;
        boolean stopped = false;
        for (; y < surface; y++)
        {
            var state = level.getBlockState(new BlockPos(worldPosition.getX(), y, worldPosition.getZ()));
            var last = found.getLast();
            if (state.getBlock() instanceof BeaconBeamBlock glass)
            {
                int color = glass.getColor().getTextureDiffuseColor();
                if (!tinted)
                {
                    found.add(new int[]{color, 1});
                    tinted = true;
                }
                else if (color == last[0])
                    last[1]++;
                else
                    found.add(new int[]{ARGB.average(last[0], color), 1});
            }
            else if (state.getLightDampening() >= 15 && !state.is(Blocks.BEDROCK))
            {
                stopped = true;
                break;
            }
            else
                last[1]++;
        }
        var result = new ArrayList<Section>();
        for (var section : found)
            result.add(new Section(section[0], section[1]));
        sections = List.copyOf(result);
        open = !stopped;
        top = y;
    }

    /** A lit core leaving its socket, by any means but the world moving it, cracks the socket ({@link WarpCores#broken}). */
    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state)
    {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel server && WarpCores.lit(state))
            WarpCores.broken(server, pos, color());
    }

    public static void tick(Level level, BlockPos pos, BlockState state, WarpCoreBlockEntity core)
    {
        if ((level.getGameTime() + pos.asLong()) % 10 == 0 || core.top == 0)
            core.trace(level);
        if (level instanceof ServerLevel server)
            WarpCores.tick(server, pos, core);
    }
}
