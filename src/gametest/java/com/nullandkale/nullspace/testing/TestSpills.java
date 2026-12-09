package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;

import java.security.CodeSource;
import java.util.Objects;

import net.minecraft.core.BlockPos;
import net.minecraft.world.Container;

/**
 * A container that test code overwrites with {@code setBlock} spills what it holds as item entities, scattered at random (Minecraft's
 * {@code BlockEntity.preRemoveSideEffects}). Where they land is luck: RecipeClientGameTest replaced the reference lab's stocked generator with stone, and in
 * one run of many a coal item came to rest across the hull's edge and the launch refused it. Test servers therefore treat every such spill as a test bug,
 * whether or not the items happen to land in the way: a test clears a container ({@code Container.clearContent}) before it overwrites the block. Spills
 * caused by game code (a player breaking a chest, a farm emptying itself) are the game's own and are not looked at.
 *
 * <p>A spill is test code's when the first frame of this mod on the stack below the drop, past a block entity's own removal ({@code preRemoveSideEffects},
 * which a machine overrides to drop its own things), is a class that is not in the mod's own code source (the gametest classes). {@link #MODE} {@code fail} throws there; {@code log} only names it, for a sweep that collects them all.
 */
public final class TestSpills
{
    /** {@code fail} throws at the spill; {@code log} writes a NULLSPACE_TEST_SPILL line and carries on. */
    private static final String MODE = System.getProperty("nullspace.test.spills", "fail");
    private static final CodeSource GAME = NullSpace.class.getProtectionDomain().getCodeSource();
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** Called as a removed container is about to drop its contents at {@code pos}. */
    public static void dropping(BlockPos pos, Container container)
    {
        if (container.isEmpty())
            return;
        var culprit = WALKER.walk(frames -> frames.filter(f -> f.getDeclaringClass().getName().startsWith("com.nullandkale.nullspace.")).filter(f -> f.getDeclaringClass() != TestSpills.class && !f.getDeclaringClass().getName().startsWith("com.nullandkale.nullspace.testing.mixin.") && !f.getMethodName().equals("preRemoveSideEffects")).findFirst()).orElse(null);
        if (culprit == null || Objects.equals(culprit.getDeclaringClass().getProtectionDomain().getCodeSource(), GAME))
        {
            if (MODE.equals("log"))
                NullSpace.LOGGER.info("NULLSPACE_GAME_SPILL at {} by {}", pos.toShortString(), culprit == null ? "vanilla" : culprit.getClassName() + "." + culprit.getMethodName() + ":" + culprit.getLineNumber());
            return;
        }
        String where = culprit.getClassName() + "." + culprit.getMethodName() + ":" + culprit.getLineNumber();
        String message = "Test code spilled a container's contents at " + pos.toShortString() + " by overwriting its block (" + where + "): clear the container before replacing it, or the items land at random";
        if (MODE.equals("log"))
            NullSpace.LOGGER.warn("NULLSPACE_TEST_SPILL {}", message);
        else
            throw new IllegalStateException(message);
    }

    private TestSpills()
    {
    }
}
