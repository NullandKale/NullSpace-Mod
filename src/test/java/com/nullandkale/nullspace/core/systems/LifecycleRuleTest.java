package com.nullandkale.nullspace.core.systems;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A server's life has one owner (docs/design/lifecycle.md): only {@link ServerSystems} listens to the server starting, ticking and stopping, and only the
 * systems hold per-server state. Anything else that hooks those events or keeps its own state on the server is invisible to the systems command, has no
 * defined start or stop order, and can outlive its server.
 */
class LifecycleRuleTest
{
    private static final Path MAIN = Path.of("src/main/java");
    /** The owners: the systems package and the context it keeps state in. */
    private static final Set<String> OWNERS = Set.of("com/nullandkale/nullspace/core/systems/", "com/nullandkale/nullspace/core/ServerContext.java");
    /** Hooks on the server's life, state kept on it directly, and threads or pools of one's own (or the JVM's common pool) for work off the server thread. */
    private static final Pattern FORBIDDEN = Pattern.compile("ServerLifecycleEvents\\.SERVER_(STARTING|STARTED|STOPPING|STOPPED)|ServerTickEvents\\.|ServerContext\\.(get|isActive|Key)\\b" + "|Executors\\.|new Thread\\(|ForkJoinPool|CompletableFuture\\.(supplyAsync|runAsync)\\(|parallelStream\\(\\)|ExecutorService\\b");

    static List<String> offences(String path, String source)
    {
        var out = new ArrayList<String>();
        if (OWNERS.stream().anyMatch(path::startsWith))
            return out;
        var lines = source.split("\n", -1);
        for (int i = 0; i < lines.length; i++)
        {
            String line = lines[i].strip();
            if (line.startsWith("import ") || line.startsWith("*") || line.startsWith("//"))
                continue;
            var m = FORBIDDEN.matcher(line);
            if (m.find())
                out.add(path + ":" + (i + 1) + ": " + m.group() + "; give the work to a ServerSystem (ticking, onStarted, onStopping, onStopped), keep the state in one, or run the work on its workers (workers, async)");
        }
        return out;
    }

    @Test
    void onlyTheSystemsOwnTheServersLife() throws IOException
    {
        var out = new ArrayList<String>();
        try (var files = Files.walk(MAIN))
        {
            for (var file : files.filter(f -> f.toString().endsWith(".java")).toList())
                out.addAll(offences(MAIN.relativize(file).toString().replace('\\', '/'), Files.readString(file)));
        }
        assertEquals(List.of(), out);
    }

    @Test
    void theRuleSeesTheHooks()
    {
        assertEquals(1, offences("com/example/A.java", "class A {\n    static void init() {\n        ServerLifecycleEvents.SERVER_STOPPED.register(s -> {});\n    }\n}").size());
        assertEquals(1, offences("com/example/A.java", "class A {\n    static final ServerContext.Key<Object> KEY = null;\n}").size());
        assertEquals(1, offences("com/example/A.java", "class A {\n    void f() { ServerTickEvents.END_SERVER_TICK.register(s -> {}); }\n}").size());
        assertEquals(0, offences("com/nullandkale/nullspace/core/systems/ServerSystems.java", "ServerTickEvents.END_SERVER_TICK.register(s -> {});").size());
        assertEquals(0, offences("com/example/A.java", "import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;\n// ServerTickEvents.END_SERVER_TICK").size());
        assertEquals(1, offences("com/example/A.java", "class A {\n    static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor();\n}").size());
        assertEquals(1, offences("com/example/A.java", "class A {\n    void f() { java.util.concurrent.CompletableFuture.supplyAsync(() -> 1); }\n}").size());
        assertEquals(1, offences("com/example/A.java", "class A {\n    void f() { new Thread(() -> {}).start(); }\n}").size());
    }

    /**
     * A system that keeps state and is given its tick afterwards must tick: the made-from-functions systems once overrode the tick with an empty one, and every
     * such system (computers, combat, flight, ship systems, pads) stood still while the operations went on.
     */
    @Test
    void aHoldingSystemGivenATickTicks()
    {
        int[] ticks = {0};
        var system = ServerSystems.register(ServerSystem.holding("tick-check", server -> Boolean.TRUE));
        system.ticking(com.nullandkale.nullspace.core.ServerContext.Phase.FIXTURES, server -> ticks[0]++);
        system.tick(null, Boolean.TRUE);
        assertEquals(1, ticks[0]);
    }
}
