package com.nullandkale.nullspace.gameplay.farms;

import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraft.world.level.ChunkPos;

/** The chunks under a farm machine's reach, a block area {minX, minZ, maxX, maxZ}: what its ticket holds and what must be loaded for it to work. */
public final class FarmArea
{
    public static Set<ChunkPos> chunks(int[] reach)
    {
        var chunks = new LinkedHashSet<ChunkPos>();
        for (int cx = reach[0] >> 4; cx <= reach[2] >> 4; cx++)
            for (int cz = reach[1] >> 4; cz <= reach[3] >> 4; cz++)
                chunks.add(new ChunkPos(cx, cz));
        return chunks;
    }

    private FarmArea()
    {
    }
}
