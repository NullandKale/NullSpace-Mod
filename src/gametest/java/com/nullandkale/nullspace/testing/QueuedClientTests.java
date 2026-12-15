package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;

import java.util.*;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner;
import net.fabricmc.fabric.impl.client.gametest.TestInputImpl;
import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;
import net.fabricmc.fabric.impl.client.gametest.util.WindowHooks;
import net.fabricmc.loader.api.ModContainer;
import net.fabricmc.loader.api.entrypoint.EntrypointContainer;
import net.minecraft.client.gui.screens.TitleScreen;

/**
 * Runs the graphical tests from the {@link TestQueue}: one client keeps pulling the next class nobody has taken until the bag is empty. Fabric runs
 * its client test entrypoints as a fixed list and the first failure ends the JVM, hiding every class after it; here a failed class is recorded and
 * the client goes on to the next one, as long as the failure left it on the title screen with no world open (a test closes its world with
 * try-with-resources). When it did not, this client stops, and the runner starts a fresh one that pulls the rest. The client exits with a failure
 * when any class failed. Classes marked {@link SharedClientWorld.Shares} run in one world one after another and finish in it: the queue closes that world
 * before a class that is not marked, after a marked class that failed, and at the end.
 * <p>
 * Installed by {@link com.nullandkale.nullspace.testing.mixin.ClientGameTestQueueMixin} as the only entrypoint Fabric runs.
 */
public final class QueuedClientTests implements FabricClientGameTest
{
    private final List<EntrypointContainer<FabricClientGameTest>> registered;

    private QueuedClientTests(List<EntrypointContainer<FabricClientGameTest>> registered)
    {
        this.registered = registered;
    }

    /** The one entrypoint Fabric runs in place of the registered list. */
    public static List<EntrypointContainer<FabricClientGameTest>> replace(List<EntrypointContainer<FabricClientGameTest>> registered)
    {
        if (registered.isEmpty())
            return registered;
        var queued = new QueuedClientTests(registered);
        ModContainer provider = registered.getFirst().getProvider();
        return List.of(new EntrypointContainer<>()
        {
            @Override
            public FabricClientGameTest getEntrypoint()
            {
                return queued;
            }

            @Override
            public ModContainer getProvider()
            {
                return provider;
            }

            @Override
            public String getDefinition()
            {
                return QueuedClientTests.class.getName();
            }
        });
    }

    @Override
    public void runTest(ClientGameTestContext context)
    {
        var byName = new LinkedHashMap<String, EntrypointContainer<FabricClientGameTest>>();
        for (var container : registered)
            byName.put(container.getDefinition(), container);
        var queue = TestQueue.open("client", List.copyOf(byName.keySet()));
        var self = FabricClientGameTestRunner.currentlyRunningGameTest;
        var failed = new ArrayList<String>();
        for (String name = queue.claim(); name != null; name = queue.claim())
        {
            var container = byName.get(name);
            if (container == null)
            {
                NullSpace.LOGGER.error("Client test class {} was claimed but is not registered in this client", name);
                failed.add(name);
                queue.finish(name, false);
                continue;
            }
            Throwable failure = null;
            FabricClientGameTestRunner.currentlyRunningGameTest = container;
            try
            {
                if (!(container.getEntrypoint() instanceof SharedClientWorld.Shares))
                    SharedClientWorld.close(context);
                context.restoreDefaultGameOptions();
                container.getEntrypoint().runTest(context);
            }
            catch (Throwable error)
            {
                failure = error;
            }
            finally
            {
                FabricClientGameTestRunner.currentlyRunningGameTest = self;
            }
            if (failure != null || SharedClientWorld.lentOut())
                failure = closeShared(context, name, failure);
            String leftover = resetAndCheck(context);
            if (failure == null && leftover != null)
                failure = new AssertionError("Client test " + name + " " + leftover);
            queue.finish(name, failure == null);
            if (failure == null)
                continue;
            failed.add(name);
            NullSpace.LOGGER.error("NULLSPACE_CLIENT_TEST_FAILED {}", name, failure);
            if (leftover != null)
                throw new AssertionError("Client test " + name + " failed and " + leftover + ", so this client cannot start the next test; a new client pulls the rest", failure);
        }
        SharedClientWorld.close(context);
        if (!failed.isEmpty())
            throw new AssertionError(failed.size() + " client test class(es) failed: " + String.join(", ", failed));
    }

    /**
     * Closes the shared world after a class that failed, so its leftovers are not the next class's, or one that kept it (it did not close what it opened).
     * Returns the class's failure, with any found here.
     */
    private static Throwable closeShared(ClientGameTestContext context, String name, Throwable failure)
    {
        Throwable found = failure;
        if (SharedClientWorld.lentOut() && found == null)
            found = new AssertionError("Client test " + name + " did not give the shared world back (open it with try-with-resources)");
        try
        {
            SharedClientWorld.close(context);
        }
        catch (Throwable error)
        {
            if (found == null)
                found = error;
            else
                found.addSuppressed(error);
        }
        return found;
    }

    /** Fabric's end-of-test reset and checks (FabricClientGameTestRunner.setupAndCheckFinalGameTestState): what is wrong, or null. */
    private static String resetAndCheck(ClientGameTestContext context)
    {
        try
        {
            ((TestInputImpl) context.getInput()).clearKeysDown();
            context.runOnClient(client -> ((WindowHooks) (Object) client.getWindow()).fabric_resetSize());
            context.getInput().setCursorPos(context.computeOnClient(client -> client.getWindow().getScreenWidth()) * 0.5, context.computeOnClient(client -> client.getWindow().getScreenHeight()) * 0.5);
        }
        catch (Throwable error)
        {
            return "broke the client's input reset (" + error + ")";
        }
        // A sharing class finishes in the shared world, which the queue closes before the next class that is not marked.
        if (SharedClientWorld.isOpen())
            return null;
        if (ThreadingImpl.isServerRunning)
            return "finished while a server is still running";
        String leftover = context.computeOnClient(client ->
        {
            if (client.level != null)
                return "finished while still connected to a server";
            if (!(client.gui.screen() instanceof TitleScreen))
                return "did not finish on the title screen (" + (client.gui.screen() == null ? "no screen" : client.gui.screen().getClass().getName()) + ")";
            return null;
        });
        // A test can see its world closed (no level, no server) while the client is still inside the disconnect that closes it (ClientClosing). The next
        // class starts once that disconnect has returned; its last step shows its saving screen again over the title screen the test finished on.
        if (leftover == null && context.computeOnClient(client -> ClientClosing.inProgress()))
        {
            ClientWaits.waitFor(context, client -> !ClientClosing.inProgress());
            context.setScreen(TitleScreen::new);
        }
        return leftover;
    }
}
