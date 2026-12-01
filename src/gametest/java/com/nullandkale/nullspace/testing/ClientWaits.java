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

    /**
     * Waits for the server's operation that {@code find} names (docs/design/operations.md) to finish, and fails if it did not end done. {@code find} runs on
     * the server thread; when it names none (the work already finished, or never had to run), this returns at once. A timeout names the operation's state and
     * note.
     */
    public static void operation(TestServerContext server, java.util.function.Function<MinecraftServer, java.util.Optional<com.nullandkale.nullspace.core.operations.Operation>> find)
    {
        var operation = server.computeOnServer(s -> find.apply(s).orElse(null));
        if (operation == null)
            return;
        try
        {
            waitFor(server, s -> operation.finished());
        }
        catch (AssertionError timeout)
        {
            throw new AssertionError("Timed out waiting for " + server.computeOnServer(s -> operation.toString()), timeout);
        }
        if (operation.state() != com.nullandkale.nullspace.core.operations.Operation.State.DONE)
            throw new AssertionError("Operation " + operation + " did not finish");
    }

    /**
     * Waits until the server would take the player's next action: pad computers and ships take one every half second, terminals and machine screens one every
     * two ticks, and an action sent sooner is refused ("Please wait a moment"). Every helper that sends an action calls this first, so a test acts as fast as
     * the game allows and never at a guessed pace. Only for a singleplayer world: a dedicated server's limits are its own.
     */
    public static void actionsReady(ClientGameTestContext context)
    {
        var server = context.computeOnClient(Minecraft::getSingleplayerServer);
        var player = context.computeOnClient(mc -> mc.player == null ? null : mc.player.getUUID());
        if (player == null)
            return;
        // Asked on the server thread through Fabric's server context, from the test thread: the integrated server ticks in step with the client, so a client
        // thread that blocked waiting for a server task would stop both (the first version of this froze every graphical client).
        if (server != null)
            waitFor(new net.fabricmc.fabric.impl.client.gametest.context.TestServerContextImpl(server), s -> actionsReady(s, player), 200);
        else if (dedicated != null)
            waitFor(dedicated, s -> actionsReady(s, player), 200);
    }

    /** The dedicated server a multiplayer test started, so that its actions wait for that server's limits too; null when it has none. */
    private static volatile TestServerContext dedicated;

    public static void dedicated(TestServerContext server)
    {
        dedicated = server;
    }

    private static boolean actionsReady(MinecraftServer server, java.util.UUID player)
    {
        var p = server.getPlayerList().getPlayer(player);
        return p == null || com.nullandkale.nullspace.gameplay.pads.PadComputers.ready(server, player) && com.nullandkale.nullspace.gameplay.ship.ShipService.ready(server, player) && com.nullandkale.nullspace.ui.terminal.ComputerTerminal.ready(server, player) && com.nullandkale.nullspace.gameplay.navigation.ShipControl.ready(server, player) && com.nullandkale.nullspace.content.machine.MachineMenu.ready(p);
    }

    /**
     * Waits until the client shows a terminal the server serves: its session is the player's live controller or terminal session. A server that opens a
     * terminal replaces the player's session, and the screen still showing from before (or a second open on its way, such as the controller the server
     * reopens when a pilot or camera view closes) would take the test's next action under a session the server no longer knows ("Reopen this
     * controller"). Wait with this after anything that opens a terminal, never for "any terminal screen".
     */
    public static void terminal(ClientGameTestContext context)
    {
        servedTerminal(context, false);
    }

    /** As {@link #terminal}, for the ship controller. */
    public static void controller(ClientGameTestContext context)
    {
        servedTerminal(context, true);
    }

    private static void servedTerminal(ClientGameTestContext context, boolean controller)
    {
        var server = context.computeOnClient(Minecraft::getSingleplayerServer);
        var player = context.computeOnClient(mc -> mc.player == null ? null : mc.player.getUUID());
        if (server == null || player == null)
        {
            waitFor(context, mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.TerminalScreen t && (!controller || t.shipController()));
            return;
        }
        var serverContext = new net.fabricmc.fabric.impl.client.gametest.context.TestServerContextImpl(server);
        long deadline = System.nanoTime() + FLOOR_SECONDS * 1_000_000_000L;
        while (true)
        {
            // Read from the test thread, one side at a time: neither thread waits for the other (see actionsReady).
            var shown = context.computeOnClient(mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.TerminalScreen t && (!controller || t.shipController()) ? t.sessionId() : null);
            if (shown != null)
            {
                var live = serverContext.computeOnServer(s -> java.util.Arrays.asList(com.nullandkale.nullspace.gameplay.navigation.ShipControl.sessionOf(s, player), com.nullandkale.nullspace.ui.terminal.ComputerTerminal.sessionOf(s, player)));
                if (live.contains(shown))
                    return;
            }
            if (System.nanoTime() > deadline)
                throw new AssertionError("Timed out waiting for a terminal the server serves after " + FLOOR_SECONDS + " s; the client showed " + describe(context));
            context.waitTick();
        }
    }

    /**
     * After a test closes a screen on the client: waits until the server has closed the player's container too. The close travels as a packet, and a server
     * that opens the next screen before it arrives has that new screen closed by it: the client shows the screen, and the server no longer serves it.
     */
    public static void serverClosed(ClientGameTestContext context)
    {
        var server = context.computeOnClient(Minecraft::getSingleplayerServer);
        var player = context.computeOnClient(mc -> mc.player == null ? null : mc.player.getUUID());
        if (player == null)
            return;
        java.util.function.Predicate<MinecraftServer> closed = s ->
        {
            var p = s.getPlayerList().getPlayer(player);
            return p == null || p.containerMenu == p.inventoryMenu;
        };
        if (server != null)
            waitFor(new net.fabricmc.fabric.impl.client.gametest.context.TestServerContextImpl(server), closed, 200);
        else if (dedicated != null)
            waitFor(dedicated, closed, 200);
    }

    /**
     * Waits a number of ticks for something that takes time on screen, not for anything to load or finish: an effect developing (the FTL stars streaking, a
     * fade), a sound playing out, a camera turning. Say why: a wait for work or loading is {@link #operation} or {@link #waitFor}.
     */
    public static void forTime(ClientGameTestContext context, int ticks, String why)
    {
        if (why == null || why.isBlank())
            throw new IllegalArgumentException("Say what the time is for");
        context.waitTicks(ticks);
    }

    /**
     * Before a screenshot: no overlay, and every section the camera sees built into meshes. A camera turned or a screen changed this tick shows from the next
     * frame, so one frame is drawn first.
     */
    public static void rendered(ClientGameTestContext context)
    {
        context.waitTick();
        withoutOverlay(context);
        waitFor(context, mc -> mc.levelRenderer.hasRenderedAllSections(), 1200);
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
