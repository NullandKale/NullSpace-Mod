package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.dev.TestBanner;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.render.scene.SceneViewport;
import com.nullandkale.nullspace.testing.mixin.TeleportAwaitAccessor;
import com.nullandkale.nullspace.ui.screen.ShipPilotScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;

import java.util.Arrays;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldBuilder;
import net.fabricmc.fabric.impl.client.gametest.context.TestServerContextImpl;
import net.fabricmc.fabric.impl.client.gametest.context.TestSingleplayerContextImpl;
import net.fabricmc.fabric.impl.client.gametest.world.TestWorldSaveImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The waits of a graphical test. Each waits for the thing itself and has no limit of its own: a client test's ticks pass as fast as frames are drawn, and on
 * a busy machine the threads that load chunks, build meshes, generate terrain or work out the sky are starved while the ticks race on, so a limit counted in
 * ticks is a guess. Every wait here ends only at {@link TestWaits#LIMIT_MINUTES} of real time, the one limit, which says the wait would never have ended.
 * Use these in a graphical test, not the context's {@code waitFor} or {@code waitForChunksRender} (see {@code GameTestHygieneTest}).
 */
public final class ClientWaits
{
    private static final String TIMED_OUT = "Timed out waiting for predicate";

    private static long deadline()
    {
        return System.nanoTime() + TestWaits.LIMIT_MINUTES * 60_000_000_000L;
    }

    /** Waits until {@code predicate} holds on the client, looking once a tick. */
    public static void waitFor(ClientGameTestContext context, Predicate<Minecraft> predicate)
    {
        // The banner over the window says where the test is, so a stuck wait can be found by line.
        StackWalker.getInstance().walk(frames -> frames.filter(f -> !f.getClassName().equals(ClientWaits.class.getName())).findFirst()).ifPresent(f -> TestBanner.step("waiting at " + f.getFileName() + ":" + f.getLineNumber()));
        long deadline = deadline();
        while (!context.computeOnClient(predicate::test))
        {
            // Say what the client showed when the wait gave up: a bare "timed out" leaves the next run to find out.
            if (System.nanoTime() > deadline)
                throw new AssertionError(TIMED_OUT + " after " + TestWaits.LIMIT_MINUTES + " minutes; the client showed " + describe(context));
            context.waitTick();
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
                if (screen instanceof TerminalScreen terminal)
                {
                    out.append(", status \"").append(terminal.status()).append("\", rows");
                    for (int row = 0; row < TerminalBuffer.ROWS; row++)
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

    /** Waits until {@code predicate} holds on the server, looking once a tick (Fabric's server wait, run until the one limit). */
    public static void waitFor(TestServerContext server, Predicate<MinecraftServer> predicate)
    {
        untilLimit(() -> server.waitFor(predicate, ClientGameTestContext.DEFAULT_TIMEOUT));
    }

    /** Waits for the chunks round the player to be built into meshes, as {@link TestServerConnection#waitForChunksRender()} does, until the one limit. */
    public static void chunksRendered(TestServerConnection connection)
    {
        untilLimit(connection::waitForChunksRender);
    }

    /**
     * Closes the world the client is in and waits until it is closed: the disconnect has returned ({@link ClientClosing}), with no level and no integrated
     * server, and the title screen is up. A test's own "closed" test (no level, no server, the server shut down) is true while the client is still inside its
     * disconnect, and the next world opened then was finished off by it.
     */
    public static void closeWorld(ClientGameTestContext context)
    {
        context.runOnClient(Minecraft::disconnectWithSavingScreen);
        waitFor(context, mc -> !ClientClosing.inProgress() && mc.level == null && mc.getSingleplayerServer() == null);
        context.setScreen(TitleScreen::new);
    }

    /**
     * Waits until the client has joined a world and is in {@code dimension} (any dimension when null): a level and a player in it, vanilla's terrain screen
     * gone, and the client's report that it has loaded sent. A level alone is there while the client is still joining, and until the report the server
     * ignores the player's item use and interactions (or takes them only after its own sixty-tick timeout), so a use straight after the join was lost.
     */
    public static void joined(ClientGameTestContext context, ResourceKey<Level> dimension)
    {
        waitFor(context, mc -> mc.level != null && mc.player != null && mc.player.level() == mc.level && (dimension == null || mc.level.dimension().equals(dimension)) && !(mc.gui.screen() instanceof LevelLoadingScreen) && mc.getConnection() != null && mc.getConnection().hasClientLoaded());
    }

    /**
     * The resolve pass keeps three quarters of a view's history each frame ({@code resolve.comp}): seventeen frames after the history last started over,
     * what came before is under a hundredth of the picture.
     */
    public static final int SETTLED_FRAMES = 17;

    /**
     * Waits until the view {@code view} names (read on the client) has drawn {@link #SETTLED_FRAMES} frames on one history, so its picture no longer shows
     * where the camera was: after a move, a cut or a change of settings, before a screenshot or a measurement. A history that starts over meanwhile starts
     * the count again.
     */
    public static void settled(ClientGameTestContext context, Function<Minecraft, SceneViewport> view)
    {
        long[] start = {-1, 0};
        waitFor(context, mc ->
        {
            var v = view.apply(mc);
            if (v == null || v.compute() == null)
                return false;
            long resets = v.compute().historyResets(), reuses = v.compute().historyReuses();
            if (resets != start[0])
            {
                start[0] = resets;
                start[1] = reuses;
            }
            return reuses - start[1] >= SETTLED_FRAMES;
        });
    }

    /** Waits until the view {@code view} names has drawn a frame after this call: the next picture after a change. */
    public static void nextFrame(ClientGameTestContext context, Function<Minecraft, SceneViewport> view)
    {
        long before = context.computeOnClient(mc -> view.apply(mc) == null ? -1 : view.apply(mc).renderedFrames());
        waitFor(context, mc -> view.apply(mc) != null && view.apply(mc).renderedFrames() > before);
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
     * After a teleport on the server: waits until the client has taken the teleport (it acknowledges it, and the server clears the position it awaits), the
     * chunks round it (two each way) have come, and they are built into meshes. A fixed wait for this raced the server on a busy machine, a mesh wait straight
     * after the teleport could still see the old place, already drawn, and a wait for the client within a block of the new place passed on the old one when
     * the move was a block (the next device along), so the camera turned there was turned back by the teleport arriving after it.
     */
    public static void arrived(ClientGameTestContext context, TestSingleplayerContext world)
    {
        var connection = world.getConnection();
        teleported(world);
        var dimension = world.getServer().computeOnServer(server -> connection.getServerPlayer().level().dimension());
        waitFor(context, mc ->
        {
            if (mc.player == null || mc.level == null || !mc.level.dimension().equals(dimension))
                return false;
            int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
            for (int dx = -2; dx <= 2; dx++)
                for (int dz = -2; dz <= 2; dz++)
                    if (!mc.level.hasChunk(cx + dx, cz + dz))
                        return false;
            return true;
        });
        chunksRendered(connection);
    }

    /**
     * After a teleport on the server: waits until the client has taken it. The client acknowledges a teleport as it applies it, position and facing together,
     * and the server clears the position it awaits then. Until it has, the camera a test turns or the screenshot it takes is still at the old place, and the
     * teleport arriving afterwards turns the camera back to the facing it carries: a click aimed at the next device or door along went somewhere else.
     * {@link #arrived} also waits for the chunks round the new place and their meshes; a test that waits for its own chunks (a gallery) calls this alone.
     * Every teleport of the player in a graphical test is followed by one of the two (GameTestHygieneTest).
     */
    public static void teleported(TestSingleplayerContext world)
    {
        var connection = world.getConnection();
        waitFor(world.getServer(), server -> ((TeleportAwaitAccessor) connection.getServerPlayer().connection).nullspace$awaitingPosition() == null);
    }

    /**
     * After the server turns the player in place: waits until the client faces the way the server set. {@link #arrived} compares the position, which a turn
     * leaves where it was.
     */
    public static void faced(ClientGameTestContext context, TestSingleplayerContext world)
    {
        var connection = world.getConnection();
        float[] facing = world.getServer().computeOnServer(server -> new float[]{connection.getServerPlayer().getYRot(), connection.getServerPlayer().getXRot()});
        waitFor(context, mc -> mc.player != null && Math.abs(Mth.wrapDegrees(mc.player.getYRot() - facing[0])) < .5f && Math.abs(mc.player.getXRot() - facing[1]) < .5f);
    }

    /**
     * Waits for the server's operation that {@code find} names (docs/design/operations.md) to finish, and fails if it did not end done. {@code find} runs on
     * the server thread; when it names none (the work already finished, or never had to run), this returns at once. A timeout names the operation's state and
     * note.
     */
    public static void operation(TestServerContext server, Function<MinecraftServer, Optional<Operation>> find)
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
        if (operation.state() != Operation.State.DONE)
            throw new AssertionError("Operation " + operation + " did not finish");
    }

    /** The dedicated server a multiplayer test started, so that its terminal waits ask that server which session it serves; null when it has none. */
    private static volatile TestServerContext dedicated;

    public static void dedicated(TestServerContext server)
    {
        dedicated = server;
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

    /**
     * After a pilot or camera view is closed: waits for the ship controller the server reopens on its own ("Returned to ship controls"). A test that opened
     * the controller itself straight after closing a view raced that reopening, and the late one replaced the camera view the test opened next
     * (NavigationClientGameTest in the release check of December 6). Every close of a view in a graphical test is followed by this (GameTestHygieneTest).
     */
    public static void returnedToControls(ClientGameTestContext context)
    {
        controller(context);
        waitFor(context, mc -> mc.gui.screen() instanceof TerminalScreen t && t.status().startsWith("Returned to ship controls"));
    }

    /** Closes the pilot or camera view on screen and waits for the controller the server reopens ({@link #returnedToControls}). */
    public static void viewClosed(ClientGameTestContext context)
    {
        context.runOnClient(mc ->
        {
            if (!(mc.gui.screen() instanceof ShipPilotScreen view))
                throw new AssertionError("No pilot or camera view is open to close: " + mc.gui.screen());
            view.onClose();
        });
        returnedToControls(context);
    }

    private static void servedTerminal(ClientGameTestContext context, boolean controller)
    {
        var server = context.computeOnClient(Minecraft::getSingleplayerServer);
        var player = context.computeOnClient(mc -> mc.player == null ? null : mc.player.getUUID());
        TestServerContext serverContext = server != null ? new TestServerContextImpl(server) : dedicated;
        if (serverContext == null || player == null)
        {
            waitFor(context, mc -> mc.gui.screen() instanceof TerminalScreen t && (!controller || t.shipController()));
            return;
        }
        long deadline = deadline();
        while (true)
        {
            // Read from the test thread, one side at a time: neither thread waits for the other (a client thread blocked on the integrated server, which
            // ticks in step with it, would stop both).
            var shown = context.computeOnClient(mc -> mc.gui.screen() instanceof TerminalScreen t && (!controller || t.shipController()) ? t.sessionId() : null);
            if (shown != null)
            {
                var live = serverContext.computeOnServer(s -> Arrays.asList(ShipControl.sessionOf(s, player), ComputerTerminal.sessionOf(s, player)));
                if (live.contains(shown))
                    return;
            }
            if (System.nanoTime() > deadline)
                throw new AssertionError("Timed out waiting for a terminal the server serves after " + TestWaits.LIMIT_MINUTES + " minutes; the client showed " + describe(context));
            context.waitTick();
        }
    }

    /**
     * Waits until {@code done} holds, running {@code look} once a tick to find out (a read of the server, a pass of a search): a graphical test's wait for
     * what the server works out at its own pace, with no count of looks or ticks of its own. It fails after {@link TestWaits#LIMIT_MINUTES} of real time,
     * saying what it waited for and what the client showed.
     */
    public static void until(ClientGameTestContext context, BooleanSupplier done, String what, Runnable look)
    {
        long deadline = deadline();
        while (true)
        {
            look.run();
            if (done.getAsBoolean())
                return;
            if (System.nanoTime() > deadline)
                throw new AssertionError("Gave up after " + TestWaits.LIMIT_MINUTES + " minutes waiting for " + what + "; the client showed " + describe(context));
            context.waitTick();
        }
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
     * One step of a scripted timeline that a test films or measures tick by tick: a fall whose gravity and camera are set each step, a video's next frame.
     * The steps are the script, not a wait for anything, so a loop may count them (GameTestHygieneTest); waits for a state go through {@link #waitFor} and
     * {@link #arrived}. Say what the step is.
     */
    public static void timeline(ClientGameTestContext context, int ticks, String step)
    {
        if (step == null || step.isBlank())
            throw new IllegalArgumentException("Say what the step is");
        context.waitTicks(ticks);
    }

    /**
     * Before a screenshot: no overlay, and every section the camera sees built into meshes. A camera turned or a screen changed this tick shows from the next
     * frame, so one frame is drawn first.
     */
    /**
     * Waits until every chunk within {@code chunks} of the player (a circle, short of the edge the server may round either way) has reached the client, then
     * until all of them are drawn: the terrain out to the render distance, which the server sends a few chunks at a time.
     */
    public static void chunksAround(ClientGameTestContext context, int chunks)
    {
        int reach = chunks - 1;
        waitFor(context, mc ->
        {
            if (mc.player == null || mc.level == null)
                return false;
            int cx = mc.player.getBlockX() >> 4, cz = mc.player.getBlockZ() >> 4;
            for (int dx = -reach; dx <= reach; dx++)
                for (int dz = -reach; dz <= reach; dz++)
                    if (dx * dx + dz * dz <= reach * reach && !mc.level.hasChunk(cx + dx, cz + dz))
                        return false;
            return true;
        });
        rendered(context);
    }

    public static void rendered(ClientGameTestContext context)
    {
        context.waitTick();
        withoutOverlay(context);
        waitFor(context, mc -> mc.levelRenderer.hasRenderedAllSections());
    }

    /** Fabric's message when a new world has not loaded within its fixed minute. */
    private static final String WORLD_TIMED_OUT = "Timeout loading world";

    /**
     * A world with the test framework's settings (flat, fixed seed, no time or weather); see {@link #world(ClientGameTestContext, UnaryOperator)}. A class
     * marked {@link SharedClientWorld.Shares} gets the shared world, with its player put back as a new world leaves them.
     */
    public static TestSingleplayerContext world(ClientGameTestContext context)
    {
        if (SharedClientWorld.sharing())
            return SharedClientWorld.lend(context);
        return world(context, builder -> builder);
    }

    /** A normal generated world (not the framework's flat one) with this seed, for tests that need real terrain. */
    public static TestSingleplayerContext generatedWorld(ClientGameTestContext context, String seed)
    {
        return world(context, builder -> builder.setUseConsistentSettings(false).adjustSettings(settings -> settings.setSeed(seed)));
    }

    /**
     * A new world, made by {@code adjust} from the context's world builder. Fabric gives a new world a fixed minute to load and then fails the test, though
     * the world is still on its way: on a busy machine the player's first 47 chunks can take longer. This goes on waiting for the world itself, as
     * {@link #until} does, and then hands back the world Fabric made. Use this, not the builder's {@code create} (see {@code GameTestHygieneTest}).
     */
    public static TestSingleplayerContext world(ClientGameTestContext context, UnaryOperator<TestWorldBuilder> adjust)
    {
        SharedClientWorld.close(context);
        return newWorld(context, adjust);
    }

    /** A new world, made by {@code adjust} from the context's world builder, waiting for it past Fabric's minute. */
    static TestSingleplayerContext newWorld(ClientGameTestContext context, UnaryOperator<TestWorldBuilder> adjust)
    {
        try
        {
            return adjust.apply(context.worldBuilder()).create();
        }
        catch (AssertionError timeout)
        {
            if (!WORLD_TIMED_OUT.equals(timeout.getMessage()))
                throw timeout;
            // Fabric's own test for a loaded world: a level, and vanilla's terrain screen gone.
            boolean[] loaded = {false};
            until(context, () -> loaded[0], "the new world loading", () -> loaded[0] = context.computeOnClient(mc -> mc.level != null && !(mc.gui.screen() instanceof LevelLoadingScreen)));
            var server = context.computeOnClient(Minecraft::getSingleplayerServer);
            var save = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            return new TestSingleplayerContextImpl(context, new TestWorldSaveImpl(context, save), server);
        }
    }

    /** Runs one of Fabric's waits again each time it times out, until the one limit: its own tick count is only how often it reports back. */
    private static void untilLimit(IntSupplier wait)
    {
        long deadline = deadline();
        while (true)
        {
            try
            {
                wait.getAsInt();
                return;
            }
            catch (AssertionError timeout)
            {
                // A predicate's own failure is not a timeout: it is thrown at once.
                if (!TIMED_OUT.equals(timeout.getMessage()) || System.nanoTime() > deadline)
                    throw timeout;
            }
        }
    }

    private ClientWaits()
    {
    }
}
