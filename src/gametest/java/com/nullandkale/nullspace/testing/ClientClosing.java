package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;

/**
 * Whether the client is still closing a world: inside {@code Minecraft.disconnect}, which waits for the integrated server's thread to end. Fabric lets test
 * code run while it waits (the server ticks in step with the test, and needs the test's ticks to stop), and the client has already dropped its level and its
 * server by then, so a test sees the world closed and goes on to open the next one inside that wait. When the old server's thread ended, the disconnect
 * finished on top of the new world's start: it put its saving screen up, marked the client as not on a local server and unloaded the level from the
 * renderers, and the new world never joined (graphics-1 sat on "Saving world" for five minutes in three release checks, each time after the class before
 * it had closed its world).
 * <p>
 * A world load that starts while the client is closing waits here until the disconnect has returned, and starts on the client's next tick
 * ({@link com.nullandkale.nullspace.testing.mixin.ClientClosingMixin}); the queue waits for the disconnect to return before the next class
 * ({@link QueuedClientTests}). Render thread only.
 */
public final class ClientClosing
{
    private static int disconnecting;
    private static Runnable heldLoad;

    /** Whether a disconnect has started and not yet returned. */
    public static boolean inProgress()
    {
        return disconnecting > 0;
    }

    public static void entered()
    {
        disconnecting++;
    }

    public static void left()
    {
        disconnecting--;
    }

    /** Keeps a world load that started while the client was closing, to start once it has closed. */
    public static void hold(Runnable load)
    {
        if (heldLoad != null)
            throw new IllegalStateException("A second world load started while the last world was still closing");
        NullSpace.LOGGER.info("A world load waits for the last world to finish closing");
        heldLoad = load;
    }

    /** The held world load, once the client has finished closing; null while it is still closing or when none is held. */
    public static Runnable takeHeld()
    {
        if (heldLoad == null || inProgress())
            return null;
        var load = heldLoad;
        heldLoad = null;
        return load;
    }

    private ClientClosing()
    {
    }
}
