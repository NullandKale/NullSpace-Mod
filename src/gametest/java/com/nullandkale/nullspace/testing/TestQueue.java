package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.NullSpace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;

/**
 * The bag of test classes that test workers pull from. Every worker of a run (scripts/test/parallel-test.ps1) registers every test class and points
 * {@code nullspace.test.queue} at the same folder: each worker claims the next class nobody has claimed yet, runs it in its own long-lived world
 * alongside whatever else it is running, and pulls again when it has room. No worker is given a fixed list, so no test may depend on which tests
 * share its world or in what order they ran (docs/development/test-hygiene.md).
 * <p>
 * The folder holds {@code order.txt} (class names, costliest first, written by the runner), {@code claims/<class>} (created atomically by the worker
 * that takes a class, holding its name) and {@code done/<class>} ("passed" or "failed", then the worker). A claim with no done file after the run
 * means the worker died while running that class. Without the property the queue is this JVM's own registered classes, in registration order:
 * a single Gradle run or one CI job takes the same path as a worker of the parallel run.
 */
public final class TestQueue
{
    public static final String DIRECTORY = "nullspace.test.queue";
    public static final String WORKER = "nullspace.test.worker";

    private final Path directory;
    private final List<String> order;
    private final Set<String> registered;
    private final String worker;
    private int cursor;

    private TestQueue(Path directory, List<String> order, Set<String> registered)
    {
        this.directory = directory;
        this.order = order;
        this.registered = registered;
        this.worker = System.getProperty(WORKER, "worker-" + ProcessHandle.current().pid());
    }

    /** The queue of a kind of test ("server" or "client"), over the classes this JVM registered. */
    public static TestQueue open(String kind, List<String> registered)
    {
        var known = new LinkedHashSet<>(registered);
        String root = System.getProperty(DIRECTORY);
        if (root == null || root.isBlank())
            return new TestQueue(null, List.copyOf(known), known);
        Path directory = Path.of(root).resolve(kind);
        try
        {
            Files.createDirectories(directory.resolve("claims"));
            Files.createDirectories(directory.resolve("done"));
            Path order = directory.resolve("order.txt");
            if (!Files.exists(order))
            {
                // The first worker without a runner-written order publishes its own; a worker that loses the race reads the winner's.
                Path temporary = Files.createTempFile(directory, "order", ".tmp");
                Files.write(temporary, known);
                try
                {
                    Files.move(temporary, order, StandardCopyOption.ATOMIC_MOVE);
                }
                catch (FileAlreadyExistsException | AccessDeniedException taken)
                {
                    Files.deleteIfExists(temporary);
                }
            }
            var classes = Files.readAllLines(order).stream().map(String::trim).filter(line -> !line.isEmpty()).toList();
            return new TestQueue(directory, classes, known);
        }
        catch (IOException error)
        {
            throw new UncheckedIOException("Cannot open the test queue at " + directory, error);
        }
    }

    /** Takes the next class nobody has taken, or returns null when every class is taken. */
    public String claim()
    {
        while (cursor < order.size())
        {
            String name = order.get(cursor++);
            if (directory == null)
                return started(name);
            try
            {
                Path claim = Files.createFile(directory.resolve("claims").resolve(name));
                Files.writeString(claim, worker);
                return started(name);
            }
            catch (FileAlreadyExistsException taken)
            {
                // Another worker has it.
            }
            catch (IOException error)
            {
                throw new UncheckedIOException("Cannot claim " + name, error);
            }
        }
        return null;
    }

    private String started(String name)
    {
        NullSpace.LOGGER.info("NULLSPACE_CLASS_STARTED {} ({})", name, worker);
        return name;
    }

    /** Whether this JVM registered the class: a claimed class that is not registered here fails, since nothing else will run it. */
    public boolean registered(String name)
    {
        return registered.contains(name);
    }

    public void finish(String name, boolean passed)
    {
        NullSpace.LOGGER.info("NULLSPACE_CLASS_{} {} ({})", passed ? "PASSED" : "FAILED", name, worker);
        if (directory == null)
            return;
        try
        {
            ClientTestEvidence.publishReceipt(directory.resolve("done").resolve(name), (passed ? "passed" : "failed") + "\n" + worker + "\n");
        }
        catch (IOException error)
        {
            throw new UncheckedIOException("Cannot record the result of " + name, error);
        }
    }
}
