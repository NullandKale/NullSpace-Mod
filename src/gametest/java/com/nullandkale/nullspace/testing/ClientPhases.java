package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.dev.TestBanner;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;

/**
 * The steps of a long graphical test, each from a state of its own (docs/development/test-hygiene.md). A test that flew to a station, docked, boarded,
 * claimed and undocked as one chain stopped at the first broken step and hid every step after it, so each run showed one more failure. Here each phase
 * first makes the state it starts from (with a fixture when the phase before it did not leave it there), a failure is recorded with a screenshot and what
 * the client showed, and the next phase still runs. {@link #finish} fails the test with every failed phase.
 */
public final class ClientPhases
{
    private final ClientGameTestContext context;
    private final String test;
    private final List<String> failures = new ArrayList<>();

    public ClientPhases(ClientGameTestContext context, Class<?> test)
    {
        this.context = context;
        this.test = test.getSimpleName();
    }

    /** Runs one phase. Its failure is recorded, the screen it left is closed, and the test goes on to the next phase. */
    public void run(String name, Runnable phase)
    {
        TestBanner.step(test + ": " + name);
        try
        {
            phase.run();
        }
        catch (AssertionError | RuntimeException failure)
        {
            String described = name + ": " + failure.getMessage();
            failures.add(described);
            NullSpace.LOGGER.error("NULLSPACE_PHASE_FAILED {} {}", test, described, failure);
            try
            {
                context.takeScreenshot("nullspace-phase-failed-" + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-"));
                context.runOnClient(mc ->
                {
                    if (mc.gui.screen() != null)
                        mc.gui.screen().onClose();
                });
            }
            catch (RuntimeException | AssertionError unrecorded)
            {
                NullSpace.LOGGER.warn("The failed phase {} left the client unreadable: {}", name, unrecorded.toString());
            }
        }
    }

    /** Whether every phase so far passed. */
    public boolean passed()
    {
        return failures.isEmpty();
    }

    /** Fails the test with every phase that failed, or returns if none did. */
    public void finish()
    {
        if (!failures.isEmpty())
            throw new AssertionError(failures.size() + " phase(s) of " + test + " failed: " + String.join(" | ", failures));
    }
}
