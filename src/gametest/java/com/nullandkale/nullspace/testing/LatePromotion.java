package com.nullandkale.nullspace.testing;

import java.util.ArrayDeque;
import java.util.List;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

/**
 * Test servers make a newly loaded chunk visible at the start of the next tick, never within the tick that loaded it. Minecraft hands a chunk's promotion
 * (its entities becoming visible, its blocks and entities ticking) to the main thread once it has loaded, and whether that runs before the work that asked
 * for the chunk carries on depends on the machine: here it always did, on a CI runner it did not, and work that looked for what it had just placed on fresh
 * ground found nothing there (the release CI of December 7). Holding every promotion to the next tick gives every machine the slow case, so such work fails
 * in every run instead of on CI only.
 *
 * <p>Only with {@code nullspace.test.latePromotion} (the server test runs) and once the server ticks: its start loads the spawn chunks without ticking. A
 * promotion that the chunk no longer warrants when it runs (unloaded or demoted meanwhile) is dropped (ChunkMapLatePromotionMixin).
 */
public final class LatePromotion
{
    private static final boolean ENABLED = Boolean.getBoolean("nullspace.test.latePromotion");
    private static final ArrayDeque<Runnable> HELD = new ArrayDeque<>();
    private static boolean ticking;
    private static boolean running;

    static
    {
        if (ENABLED)
        {
            ServerTickEvents.START_SERVER_TICK.register(server -> release());
            ServerLifecycleEvents.SERVER_STOPPING.register(server ->
            {
                ticking = false;
                HELD.clear();
            });
        }
    }

    /** Whether a promotion handed to the main thread now waits for the next tick. Server thread only. */
    public static boolean holding()
    {
        return ENABLED && ticking;
    }

    /** Holds a promotion for the start of the next tick. Server thread only. */
    public static void hold(Runnable promotion)
    {
        HELD.add(promotion);
    }

    /** Whether the held promotions are running now. */
    public static boolean running()
    {
        return running;
    }

    private static void release()
    {
        ticking = true;
        if (HELD.isEmpty())
            return;
        var batch = List.copyOf(HELD);
        HELD.clear();
        running = true;
        try
        {
            batch.forEach(Runnable::run);
        }
        finally
        {
            running = false;
        }
    }

    private LatePromotion()
    {
    }
}
