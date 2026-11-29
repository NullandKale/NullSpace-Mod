package com.nullandkale.nullspace.testing;

import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldBuilder;
import net.minecraft.client.Minecraft;
import net.minecraft.server.MinecraftServer;

/**
 * The waits of a graphical test. Fabric's waits count ticks, and a client test's ticks pass as fast as frames are drawn: on an idle machine a limit of 200
 * ticks is a second or two, and on a busy one the threads that load chunks, build meshes, generate terrain or work out the sky are starved while the ticks
 * race on, so a wait for their work times out though nothing is wrong. These are Fabric's own waits, checked the same way each tick and failing with the
 * same message, except that a timeout is only accepted once {@link #FLOOR_SECONDS} of real time have also passed. On an idle machine nothing changes.
 * Use these in a graphical test, not the context's {@code waitFor} or {@code waitForChunksRender} (see {@code GameTestHygieneTest}).
 */
public final class ClientWaits
{
    /** The real time a wait is given before its tick limit may end it. */
    public static final int FLOOR_SECONDS = 60;
    private static final String TIMED_OUT = "Timed out waiting for predicate";

    public static int waitFor(ClientGameTestContext context, Predicate<Minecraft> predicate)
    {
        return waitFor(context, predicate, ClientGameTestContext.DEFAULT_TIMEOUT);
    }

    public static int waitFor(ClientGameTestContext context, Predicate<Minecraft> predicate, int ticks)
    {
        // The banner over the window says where the test is, so a stuck wait can be found by line.
        StackWalker.getInstance().walk(frames -> frames.filter(f -> !f.getClassName().equals(ClientWaits.class.getName())).findFirst()).ifPresent(f -> com.nullandkale.nullspace.dev.TestBanner.step("waiting at " + f.getFileName() + ":" + f.getLineNumber()));
        try
        {
            return untilFloor(() -> context.waitFor(predicate, ticks), ticks);
        }
        catch (AssertionError timeout)
        {
            if (!TIMED_OUT.equals(timeout.getMessage()))
                throw timeout;
            // Say what the client showed when the wait gave up: a bare "timed out" leaves the next run to find out.
            AssertionError described = new AssertionError(TIMED_OUT + " after " + FLOOR_SECONDS + " s; the client showed " + describe(context), timeout);
            throw described;
        }
    }

    /** The screen, a terminal's status and rows, any overlay, and the player's position. */
    private static String describe(ClientGameTestContext context)
    {
        try
        {
            return context.computeOnClient(mc ->
            {
                var out = new StringBuilder();
                var screen = mc.gui.screen();
                out.append("screen ").append(screen == null ? "none" : screen.getClass().getSimpleName());
                if (screen instanceof com.nullandkale.nullspace.ui.screen.TerminalScreen terminal)
                {
                    out.append(", status \"").append(terminal.status()).append("\", rows");
                    for (int row = 0; row < com.nullandkale.nullspace.ui.terminal.TerminalBuffer.ROWS; row++)
                    {
                        String text = terminal.buffer().row(row).strip();
                        if (!text.isEmpty())
                            out.append(" | ").append(row).append(": ").append(text);
                    }
                }
                if (mc.gui.overlay() != null)
                    out.append(", overlay ").append(mc.gui.overlay().getClass().getSimpleName());
                if (mc.player != null)
                    out.append(String.format(", player at %.2f %.2f %.2f in %s", mc.player.getX(), mc.player.getY(), mc.player.getZ(), mc.player.level().dimension().identifier()));
                return out.toString();
            });
        }
        catch (RuntimeException | AssertionError unreadable)
        {
            return "(the client state could not be read: " + unreadable + ")";
        }
    }

    public static int waitFor(TestServerContext server, Predicate<MinecraftServer> predicate)
    {
        return waitFor(server, predicate, ClientGameTestContext.DEFAULT_TIMEOUT);
    }

    public static int waitFor(TestServerContext server, Predicate<MinecraftServer> predicate, int ticks)
    {
        return untilFloor(() -> server.waitFor(predicate, ticks), ticks);
    }

    /** Waits for the chunks round the player to be built into meshes, as {@link TestServerConnection#waitForChunksRender()} does. */
    public static int chunksRendered(TestServerConnection connection)
    {
        return untilFloor(connection::waitForChunksRender, ClientGameTestContext.DEFAULT_TIMEOUT);
    }

    /**
     * Waits until no overlay covers the screen. The keyboard handler drops typed characters while one does, without a word: text typed with
     * {@code keyboardHandler.textInput} under the loading overlay (which fades out over a second of real time) is simply lost, and the test fails later,
     * somewhere else. Call this before every block that types that way (see {@code GameTestHygieneTest}).
     */
    public static void withoutOverlay(ClientGameTestContext context)
    {
        waitFor(context, mc -> mc.gui.overlay() == null);
    }

    /**
     * After a teleport on the server: waits until the client has the player where the server put it, the chunks round it (two each way) have come, and they
     * are built into meshes. A fixed wait for this raced the server on a busy machine, and a mesh wait straight after the teleport could still see the old
     * place, already drawn.
     */
    public static void arrived(ClientGameTestContext context, TestSingleplayerContext world)
    {
        var connection = world.getConnection();
        // Where the server put the player, read on the server's own thread: the teleport has already run there.
        var at = world.getServer().computeOnServer(server -> connection.getServerPlayer().position());
        var dimension = world.getServer().computeOnServer(server -> connection.getServerPlayer().level().dimension());
        waitFor(context, mc ->
        {
            if (mc.player == null || mc.level == null || !mc.level.dimension().equals(dimension) || mc.player.position().distanceToSqr(at) > 1)
                return false;
            int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    if (!mc.level.hasChunk(cx + dx, cz + dz))
                        return false;
            return true;
        }, 1200);
        chunksRendered(connection);
    }

    /** Fabric's message when a new world has not loaded within its fixed minute. */
    private static final String WORLD_TIMED_OUT = "Timeout loading world";
    /** How many more of Fabric's minutes a new world is given to load. */
    private static final int WORLD_MINUTES = 4;

    /** A new world with the test framework's settings (flat, fixed seed, no time or weather); see {@link #world(ClientGameTestContext, UnaryOperator)}. */
    public static TestSingleplayerContext world(ClientGameTestContext context)
    {
        return world(context, builder -> builder);
    }

    /** A normal generated world (not the framework's flat one) with this seed, for tests that need real terrain. */
    public static TestSingleplayerContext generatedWorld(ClientGameTestContext context, String seed)
    {
        return world(context, builder -> builder.setUseConsistentSettings(false).adjustSettings(settings -> settings.setSeed(seed)));
    }

    /**
     * A new world, made by {@code adjust} from the context's world builder. Fabric gives a new world a fixed minute to load and then fails the test, though
     * the world is still on its way: on a busy machine the player's first 47 chunks can take longer. This keeps waiting, up to {@link #WORLD_MINUTES} more
     * minutes, and then hands back the world Fabric made. Use this, not the builder's {@code create} (see {@code GameTestHygieneTest}).
     */
    public static TestSingleplayerContext world(ClientGameTestContext context, UnaryOperator<TestWorldBuilder> adjust)
    {
        try
        {
            return adjust.apply(context.worldBuilder()).create();
        }
        catch (AssertionError timeout)
        {
            if (!WORLD_TIMED_OUT.equals(timeout.getMessage()))
                throw timeout;
            for (int minute = 1;; minute++)
                try
                {
                    net.fabricmc.fabric.impl.client.gametest.util.ClientGameTestImpl.waitForWorldLoad(context);
                    break;
                }
                catch (AssertionError again)
                {
                    if (!WORLD_TIMED_OUT.equals(again.getMessage()) || minute >= WORLD_MINUTES)
                        throw again;
                }
            var server = context.computeOnClient(Minecraft::getSingleplayerServer);
            var save = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
            return new net.fabricmc.fabric.impl.client.gametest.context.TestSingleplayerContextImpl(context, new net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl(context, save), server);
        }
    }

    private static int untilFloor(IntSupplier wait, int ticks)
    {
        long deadline = System.nanoTime() + FLOOR_SECONDS * 1_000_000_000L;
        int waited = 0;
        while (true)
        {
            try
            {
                return waited + wait.getAsInt();
            }
            catch (AssertionError timeout)
            {
                // A predicate's own failure is not a timeout: it is thrown at once.
                if (!TIMED_OUT.equals(timeout.getMessage()) || System.nanoTime() > deadline)
                    throw timeout;
                waited += ticks;
            }
        }
    }

    private ClientWaits()
    {
    }
}
