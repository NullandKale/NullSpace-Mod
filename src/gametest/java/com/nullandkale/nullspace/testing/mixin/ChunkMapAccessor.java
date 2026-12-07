package com.nullandkale.nullspace.testing.mixin;

import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ChunkMap;

import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** A level's chunk holders, for the census of what keeps chunks loaded (ChunkCensus). */
@Mixin(ChunkMap.class)
public interface ChunkMapAccessor
{
    @Accessor("visibleChunkMap")
    Long2ObjectLinkedOpenHashMap<ChunkHolder> nullspace$holders();
}
