package com.nullandkale.nullspace.gameplay.travel;

import com.nullandkale.nullspace.testing.TestWaits;

import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.PressurePlateBlock;
import net.minecraft.world.level.block.state.properties.AttachFace;

/**
 * A pressure plate or button that a lock holds down comes up once the lock ends. A ship's area refuses block changes while it jumps, moves or docks, and
 * a plate's own tick reschedules only while something presses it, so a plate stepped off during a jump stayed down for good, with its door open (0.9.0).
 */
public final class LockedPlatesGameTest
{
    @GameTest(maxTicks = 300)
    public void aPlateAndAButtonHeldDownByALockComeUpAfterIt(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var plate = ctx.absolutePos(new BlockPos(1, 1, 1));
        var button = ctx.absolutePos(new BlockPos(3, 1, 1));
        level.setBlock(plate.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(button.below(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(plate, Blocks.STONE_PRESSURE_PLATE.defaultBlockState().setValue(PressurePlateBlock.POWERED, true), 3);
        level.setBlock(button, Blocks.STONE_BUTTON.defaultBlockState().setValue(ButtonBlock.FACE, AttachFace.FLOOR).setValue(ButtonBlock.POWERED, true), 3);
        // As a press leaves them: each comes up on its own tick once nothing holds it down.
        level.scheduleTick(plate, Blocks.STONE_PRESSURE_PLATE, 20);
        level.scheduleTick(button, Blocks.STONE_BUTTON, 20);
        long due = level.getGameTime() + 20;
        // The same lock a ship's move leaves on its area until it is resolved, over just these two blocks.
        String dimension = level.dimension().identifier().toString(), id = "locked-plates-" + UUID.randomUUID();
        UnresolvedJournals.put(server, new UnresolvedJournals.Entry(id, 0, "MOVE", "locked-plates-test", List.of(), dimension, dimension, plate.offset(-1, -1, -1), button.offset(1, 1, 1), BlockPos.ZERO, UnresolvedJournals.State.SET_ASIDE, "test lock", server.getTickCount(), null));
        // Their own release ticks come due and run while the lock holds (the level runs a tick at its due game time); the lock refuses the release and
        // schedules a retry (TransferLocks.retryRelease), so a tick is always scheduled while it holds. Once the due time has passed, both must still be down.
        TestWaits.describing(ctx, () -> "the plate's and button's release ticks coming due at game time " + due + ", now " + level.getGameTime());
        TestWaits.until(ctx, () -> level.getGameTime() > due, () ->
        {
            boolean held = powered(level, plate) && powered(level, button);
            ctx.assertTrue(level.getBlockTicks().hasScheduledTick(plate, Blocks.STONE_PRESSURE_PLATE) && level.getBlockTicks().hasScheduledTick(button, Blocks.STONE_BUTTON), "The lock refused the releases and scheduled their retries");
            UnresolvedJournals.remove(server, id);
            ctx.assertTrue(held, "The lock holds the plate and the button down past their own release tick");
            // Once the lock ends, both come up.
            TestWaits.describing(ctx, () -> "the plate and the button coming up once the lock ended: " + level.getBlockState(plate) + ", " + level.getBlockState(button));
            TestWaits.until(ctx, () -> !powered(level, plate) && !powered(level, button), ctx::succeed);
        });
    }

    private static boolean powered(ServerLevel level, BlockPos at)
    {
        return level.getBlockState(at).getSignal(level, at, Direction.UP) > 0;
    }
}
