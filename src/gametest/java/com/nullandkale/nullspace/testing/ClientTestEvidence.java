package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.save.AtomicFiles;
import com.nullandkale.nullspace.dev.TestBanner;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.*;

import net.fabricmc.loader.api.FabricLoader;

import com.google.gson.*;

/** Test-only receipts. A zero exit is insufficient when requested entrypoints were filtered out. */
public final class ClientTestEvidence
{
    private static final Set<String> COMPLETED = new LinkedHashSet<>();
    private static final Map<String, Long> STARTED = new HashMap<>();
    private static final Map<String, String> START_TIMES = new HashMap<>();
    private static final JsonObject TIMINGS = new JsonObject();
    private static String running = "";

    /**
     * Starts a graphical test: records that it started, and returns false when it should not run here, in a local multiplayer run
     * ({@code nullspace.local.role} set), where the graphical tests are left out. {@code if (!ClientTestEvidence.begin(getClass())) return;}
     */
    public static boolean begin(Class<?> test)
    {
        started(test);
        return System.getProperty("nullspace.local.role") == null;
    }

    public static void started(Class<?> test)
    {
        String name = test.getName();
        if (STARTED.putIfAbsent(name, System.nanoTime()) != null || COMPLETED.contains(name))
            throw new AssertionError("Duplicate graphical entrypoint start: " + name);
        START_TIMES.put(name, Instant.now().toString());
        running = name;
        save();
        TestBanner.test(test.getSimpleName());
        NullSpace.LOGGER.info("NULLSPACE_TEST_STARTED {}", name);
    }

    public static void passed(Class<?> test)
    {
        if (!COMPLETED.add(test.getName()))
            throw new AssertionError("Duplicate graphical entrypoint receipt");
        var start = STARTED.get(test.getName());
        if (start != null)
        {
            var timing = new JsonObject();
            timing.addProperty("startedUtc", START_TIMES.get(test.getName()));
            timing.addProperty("finishedUtc", Instant.now().toString());
            timing.addProperty("milliseconds", Math.max(1, (System.nanoTime() - start) / 1_000_000));
            TIMINGS.add(test.getName(), timing);
        }
        running = "";
        save();
        TestBanner.clear();
        NullSpace.LOGGER.info("NULLSPACE_TEST_PASSED {}", test.getName());
    }

    private static void save()
    {
        var image = new JsonObject();
        image.addProperty("version", 2);
        image.add("completed", new Gson().toJsonTree(COMPLETED));
        image.add("timings", TIMINGS.deepCopy());
        image.addProperty("running", running);
        Path file = FabricLoader.getInstance().getGameDir().resolve("nullspace-test-evidence.json");
        try
        {
            publishReceipt(file, image.toString());
        }
        catch (IOException error)
        {
            throw new UncheckedIOException(error);
        }
    }

    /**
     * Publishes a receipt by moving a complete copy over the old one ({@link com.nullandkale.nullspace.core.save.AtomicFiles#promote}), so a reader sees the
     * last complete receipt or the new one. The scripts read receipts with delete sharing, which the move lets through; a reader without it makes the move fail
     * at once, naming the file.
     */
    public static void publishReceipt(Path file, String contents) throws IOException
    {
        var temporary = file.resolveSibling(file.getFileName() + ".tmp");
        Files.writeString(temporary, contents);
        AtomicFiles.promote(temporary, file);
    }

    private ClientTestEvidence()
    {
    }
}
