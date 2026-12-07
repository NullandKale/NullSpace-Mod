package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.mixin.ChunkMapAccessor;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.SectionPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/** A farm machine whose chunk is loaded from disk (playtest, December 6: loading one hung the server). */
public final class FarmMachineLoadGameTest
{
    @GameTest(maxTicks = 2400)
    public void aMachineLoadedFromDiskIsRecordedWithoutHangingTheServer(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var at = TestPlaces.ground(ctx, 100).offset(500, 0, 500);
        int cx = SectionPos.blockToSectionCoord(at.getX()), cz = SectionPos.blockToSectionCoord(at.getZ());
        long chunk = ChunkPos.pack(cx, cz);
        TestWaits.hold(ctx, level, cx, cz);
        TestWaits.loaded(ctx, () ->
        {
            level.setBlock(at, FarmBlocks.CARGO_SCOOP.defaultBlockState(), Block.UPDATE_ALL);
            String key = FarmMachines.key(level, at);
            TestWaits.until(ctx, () -> FarmMachines.records(server).contains(key), () ->
            {
                // A machine with no record yet, as one in a structure or a world from before records: only its load can record it.
                FarmMachines.records(server).remove(key);
                TestWaits.release(ctx, level, cx, cz);
                // Gone from every map: a chunk still waiting to be saved comes back as it is, and only a chunk read from disk loads its machine again.
                var chunkMap = (ChunkMapAccessor) level.getChunkSource().chunkMap;
                TestWaits.describing(ctx, () -> "waiting for the machine's chunk to unload: visible " + chunkMap.nullspace$holders().containsKey(chunk) + ", updating " + chunkMap.nullspace$updating().containsKey(chunk) + ", waiting to save " + chunkMap.nullspace$pendingUnloads().containsKey(chunk));
                TestWaits.until(ctx, () -> !chunkMap.nullspace$holders().containsKey(chunk) && !chunkMap.nullspace$updating().containsKey(chunk) && !chunkMap.nullspace$pendingUnloads().containsKey(chunk), () ->
                {
                    // Read back from disk on the server thread, as a player walking up to it or the spawn area at start does. Before the fix this call never returned.
                    level.getChunk(cx, cz);
                    TestWaits.hold(ctx, level, cx, cz);
                    TestWaits.describing(ctx, () -> "waiting for the reloaded machine's record");
                    TestWaits.until(ctx, () -> FarmMachines.records(server).contains(key), () ->
                    {
                        ctx.assertTrue(level.getBlockState(at).is(FarmBlocks.CARGO_SCOOP), "The machine came back with its chunk");
                        level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
                        ctx.assertFalse(FarmMachines.records(server).contains(key), "Breaking it drops its record");
                        TestWaits.release(ctx, level, cx, cz);
                        ctx.succeed();
                    });
                });
            });
        });
    }
}
