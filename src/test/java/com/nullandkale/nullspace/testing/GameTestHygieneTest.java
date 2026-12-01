package com.nullandkale.nullspace.testing;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Keeps the native GameTests from failing at random. Every test shares one long-lived server and world with whatever other tests the worker pulled from the queue
 * (testing/QueuedServerTests), in any order and side by side, and each of these patterns passes when a test runs alone and fails now and then in the full run,
 * which costs a whole release check to find, one failure at a time. Each rule scans the sources of {@code src/gametest/java}; a failure here names the test and
 * what to use instead. The rules and the helpers they point to are described in {@code docs/development/test-hygiene.md}.
 *
 * <ul>
 * <li>No test has an environment of its own: there are no separate batches, and a test that only passes alone, or leaves the world unfit for the next one,
 * shows a game bug to fix.</li>
 * <li>A registered pad outlives its test, and {@code PadComputers.register} refuses, and says why only in the text it returns, when an earlier test's pad has the
 * name or overlaps the ring: use {@code TestPads.register}, which removes pads left by finished tests and throws on a refusal.</li>
 * <li>The shared failure and write hooks and a level's saving switch are seen by every test: a test sets one only for a stretch of code that runs within its own
 * tick, with no wait before it puts it back, so no other test's code runs while it is set.</li>
 * <li>A launch takes the first free orbit slot, and another test's launch can take it while this one waits for loading: a test that holds the slot it expects
 * gets it from {@code TestWaits.launchSlot}, which checks again just before the launch.</li>
 * <li>Entities and chunks load on other threads and a test server never sleeps between ticks, so a fixed number of ticks is a few milliseconds: a test file that
 * launches, lands or recovers ships waits with {@code TestWaits.afterLoaded}, which also waits for the chunks the test holds to have their entities, and holds
 * them with {@code TestWaits.hold} so that it knows which they are.</li>
 * </ul>
 */
class GameTestHygieneTest
{
    private static final Path TESTS = Path.of("src/gametest/java");

    /** Run alone in a crash and restart harness (a separate JVM for each stage): they return at once unless a crash mode is set. */
    private static final Set<String> CRASH_HARNESS = Set.of("CrashRecoveryGameTest", "ShipYardCrashGameTest");
    /** Development fixtures and the helpers themselves, not tests: a fixture keeps registrations whose computers are gone, so a generated world keeps its pads, and builds worlds for performance runs. */
    private static final Set<String> FIXTURES_AND_HELPERS = Set.of("PerfWorld", "DevStoryFixture", "TestPads");
    /** Ticks a test that waits for loading must have beyond its fixed waits (a wait for loading pauses 100 ms a tick, so this is about thirty seconds). */
    private static final int LOADING_TICKS = 300;
    /** The calls that launch, land or recover a ship: a request and its ready acknowledgement end in a transfer a few ticks later. */
    private static final List<String> LAUNCHES = List.of("TravelService.transfer(", "TravelService.request(", "TravelService.ready(", "TransferRecovery.recover(");
    /** Static hooks every test on the server sees, and a level's saving switch. */
    private static final Pattern HOOK = Pattern.compile("(TravelService\\.failureInjector|WorldStore\\.writeObserver|ShipYardService\\.placementObserver|ShipYardService\\.deliveryObserver|\\b\\w+\\.noSave)\\s*=(?!=)\\s*([^;]*)");
    /** What lets other tests' code run: a wait or a callback for later. */
    private static final Pattern WAIT = Pattern.compile("runAfterDelay\\(|runAtTickTime\\(|succeedWhen\\(|succeedOnTickWhen\\(|TestWaits\\.|eachTick\\(|onEachTick\\(|whenLoaded\\(|whenPassengersLoaded\\(");
    /** The one test that launches side by side on purpose and reads which slots the launches reserved. */
    private static final Set<String> SLOT_READERS = Set.of("ConcurrentShipActionsGameTest", "TestWaits");

    static boolean launches(String text)
    {
        return LAUNCHES.stream().anyMatch(text::contains);
    }

    /** A test method: the annotation's arguments are optional ({@code @GameTest} alone takes every default). */
    private static final Pattern TEST = Pattern.compile("@GameTest(?:\\(([^)]*)\\))?\\s*(?:@\\w+(?:\\([^)]*\\))?\\s*)*public\\s+(?:static\\s+)?void\\s+(\\w+)\\s*\\(");

    record Source(String name, String text)
    {}

    record TestMethod(String name, String arguments, String body)
    {}

    static List<Source> sources() throws IOException
    {
        try (var files = Files.walk(TESTS))
        {
            var out = new ArrayList<Source>();
            for (var file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
            {
                String name = file.getFileName().toString().replace(".java", "");
                out.add(new Source(name, withoutComments(Files.readString(file))));
            }
            return out;
        }
    }

    static String withoutComments(String text)
    {
        return text.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("(?m)//[^\\n]*", "");
    }

    static List<TestMethod> tests(String text)
    {
        var out = new ArrayList<TestMethod>();
        var matcher = TEST.matcher(text);
        while (matcher.find())
        {
            int open = text.indexOf('{', matcher.end());
            int depth = 0, at = open;
            for (; at < text.length(); at++)
            {
                if (text.charAt(at) == '{')
                    depth++;
                else if (text.charAt(at) == '}' && --depth == 0)
                    break;
            }
            out.add(new TestMethod(matcher.group(2), matcher.group(1) == null ? "" : matcher.group(1), text.substring(open, Math.min(at + 1, text.length()))));
        }
        return out;
    }

    /** A wait of a number of ticks, outside the wait helpers. */
    private static final Pattern FIXED_WAIT = Pattern.compile("\\.waitTicks\\(|\\.runAfterDelay\\(|TestWaits\\.afterLoaded\\(");
    private static final Set<String> WAIT_HELPERS = Set.of("TestWaits", "ClientWaits");

    /**
     * A wait of a fixed number of ticks (docs/design/operations.md). A test waits for what the ticks stood in for: the operation that does the work
     * ({@code TestWaits.on}, {@code ClientWaits.operation}), the load ({@code TestWaits.loaded}), or the client state ({@code ClientWaits.waitFor},
     * {@code ClientWaits.rendered}). A wait that is about time itself says why: {@code TestWaits.afterTicks(ctx, ticks, why, then)} or
     * {@code ClientWaits.forTime(context, ticks, why)}.
     */
    static List<String> fixedTickWaits(Source source)
    {
        if (WAIT_HELPERS.contains(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        var text = source.text();
        var matcher = FIXED_WAIT.matcher(text);
        while (matcher.find())
        {
            int start = text.lastIndexOf('\n', matcher.start()) + 1, end = text.indexOf('\n', matcher.start());
            out.add(source.name() + ": waits a fixed number of ticks: " + text.substring(start, end < 0 ? text.length() : end).strip());
        }
        return out;
    }

    /** A statement that calls {@code PadComputers.register} and throws its answer away. */
    static List<String> droppedRegistrations(Source source)
    {
        if (FIXTURES_AND_HELPERS.contains(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        var matcher = Pattern.compile("(?m)^\\s*(?:[a-z]\\w*\\.)*PadComputers\\.register\\(").matcher(source.text());
        while (matcher.find())
            out.add(source.name() + ": drops the result of PadComputers.register (at character " + matcher.start() + "); use TestPads.register");
        return out;
    }

    /** A test that names an environment: every test shares the one world, so there is nothing to name. */
    static List<String> declaredEnvironments(Source source)
    {
        var out = new ArrayList<String>();
        for (var test : tests(source.text()))
            if (Pattern.compile("\\benvironment\\s*=").matcher(test.arguments()).find())
                out.add(source.name() + "." + test.name() + ": names an environment; tests share one world, so remove it and make the test and the feature cope with what other tests leave");
        return out;
    }

    /**
     * A shared hook set for longer than the code that runs within the test's own tick. The server runs every test's code on one thread, so a hook set and put back
     * with nothing in between that waits is seen by this test alone; a wait or a callback for later in that stretch lets other tests' code run while it is set.
     * Graphical tests are exempt (each has a world of its own and runs alone in its client), as are the crash harness and the performance run (their own JVMs).
     */
    static List<String> hooksHeldAcrossWaits(Source source)
    {
        if (CRASH_HARNESS.contains(source.name()) || source.name().endsWith("ClientGameTest") || source.name().startsWith("Perf"))
            return List.of();
        var out = new ArrayList<String>();
        var text = source.text();
        var assignment = HOOK.matcher(text);
        while (assignment.find())
        {
            String value = assignment.group(2).trim();
            // Putting a hook back: a saved value, or the empty hook.
            boolean sets = value.equals("true") || (value.contains("->") && !value.matches("(?s)\\w+\\s*->\\s*\\{\\s*}"));
            if (!sets)
                continue;
            String field = assignment.group(1);
            var restore = Pattern.compile(Pattern.quote(field) + "\\s*=(?!=)").matcher(text);
            int end = restore.find(assignment.end()) ? restore.start() : -1;
            if (end < 0)
            {
                out.add(source.name() + ": sets " + field + " (at character " + assignment.start() + ") and never puts it back");
                continue;
            }
            var wait = WAIT.matcher(text.substring(assignment.end(), end));
            if (wait.find())
                out.add(source.name() + ": sets " + field + " (at character " + assignment.start() + ") and waits (" + wait.group() + ") before putting it back; set it only around code that runs within the tick");
        }
        // Server-wide switches set by a call: on, then off again with nothing in between that waits.
        var switchedOn = SWITCH_ON.matcher(text);
        while (switchedOn.find())
        {
            var off = Pattern.compile(Pattern.quote(switchedOn.group(1)) + "\\(").matcher(text);
            int end = off.find(switchedOn.end()) ? off.start() : -1;
            if (end < 0)
            {
                out.add(source.name() + ": switches on " + switchedOn.group(1) + " (at character " + switchedOn.start() + ") and never switches it off");
                continue;
            }
            var wait = WAIT.matcher(text.substring(switchedOn.end(), end));
            if (wait.find())
                out.add(source.name() + ": switches on " + switchedOn.group(1) + " (at character " + switchedOn.start() + ") and waits (" + wait.group() + ") before switching it off; switch it on only around code that runs within the tick");
        }
        return out;
    }

    /** Server-wide switches a test may turn on: claiming, which the game keeps off. */
    private static final Pattern SWITCH_ON = Pattern.compile("(Claims\\.enable)\\(true\\)");

    /**
     * A ship storage fixture index used by two tests. The index places the fixture's ship, pad and player, so two tests with one index build on the same
     * ground and register the same pad when they run side by side (JourneyGameTest's encounter save test and station flow both used 44).
     */
    static List<String> sharedFixtureIndices(List<Source> all)
    {
        var users = new HashMap<Integer, List<String>>();
        var call = Pattern.compile("(?:new\\s+(?:ShipStorageGameTest\\.)?Fixture|ConcurrentShipActionsGameTest\\.client|(?<![\\w.])client|journeyFlow)\\(ctx,\\s*(?:[^,()]+,\\s*)?(\\d+)\\)");
        for (var source : all)
        {
            var matcher = call.matcher(source.text());
            while (matcher.find())
                users.computeIfAbsent(Integer.parseInt(matcher.group(1)), key -> new ArrayList<>()).add(source.name() + " (at character " + matcher.start() + ")");
        }
        var out = new ArrayList<String>();
        users.forEach((index, places) ->
        {
            if (places.size() > 1)
                out.add("fixture index " + index + " is used " + places.size() + " times: " + String.join(", ", places) + "; give each its own");
        });
        return out;
    }

    /**
     * The first entry of a list the whole server shares, taken as this test's: other tests add to the same list meanwhile (a station test boarded with
     * another test's boarding token and never moved). Find the entry that is this test's (its player, its ship).
     */
    static List<String> firstOfSharedLists(Source source)
    {
        var out = new ArrayList<String>();
        var call = Pattern.compile("\\.list\\(\"\\w+\"\\)\\s*\\.(?:getFirst\\(\\)|get\\(0\\))").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": takes the first entry of a shared store list (at character " + call.start() + "); find the entry that belongs to this test");
        return out;
    }

    /** A test that drops the running store to simulate a restart: every test beside it keeps the dropped store and writes to it unread. */
    static List<String> forgottenStores(Source source)
    {
        var out = new ArrayList<String>();
        var call = Pattern.compile("WorldStore\\.forget\\(").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": drops the running store with WorldStore.forget (at character " + call.start() + "); reload it in place with WorldStore.get(server).reload()");
        return out;
    }

    /** A test that picks the free orbit slot itself and holds it: another test's launch can take it during the wait. */
    static List<String> slotPickers(Source source)
    {
        if (SLOT_READERS.contains(source.name()) || CRASH_HARNESS.contains(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("spaceSlotFree\\(").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": picks a free orbit slot itself (at character " + call.start() + "); use TestWaits.launchSlot, which checks again just before the launch");
        return out;
    }

    /** A file that launches, lands or recovers ships and still waits a fixed number of ticks. */
    static List<String> fixedWaits(Source source)
    {
        if (CRASH_HARNESS.contains(source.name()) || source.name().equals("TestWaits"))
            return List.of();
        if (!launches(source.text()))
            return List.of();
        var out = new ArrayList<String>();
        var matcher = Pattern.compile("\\.runAfterDelay\\(").matcher(source.text());
        while (matcher.find())
            out.add(source.name() + ": waits with runAfterDelay (at character " + matcher.start() + ") in a file that launches, lands or recovers ships; use TestWaits.afterLoaded");
        return out;
    }

    /** A file that launches, lands or recovers ships and forces a chunk loaded without telling {@code TestWaits}, so that the wait cannot know to wait for it. */
    static List<String> untrackedHolds(Source source)
    {
        if (CRASH_HARNESS.contains(source.name()) || FIXTURES_AND_HELPERS.contains(source.name()) || source.name().equals("TestWaits"))
            return List.of();
        if (!launches(source.text()))
            return List.of();
        var out = new ArrayList<String>();
        // Any flag but a literal false forces it: a helper that passes its own flag through hid a hold from the waits (0.9.0).
        var matcher = Pattern.compile("\\.setChunkForced\\([^;]*,\\s*+(?!false\\s*\\))[^,;()]*\\)").matcher(source.text());
        while (matcher.find())
            out.add(source.name() + ": forces a chunk loaded with setChunkForced (at character " + matcher.start() + ") in a file that launches, lands or recovers ships; use TestWaits.hold");
        return out;
    }

    /**
     * A test in a file that holds chunks and waits for them to load whose tick limit leaves no room for the loading. A wait for loading pauses 100 ms a tick, so
     * 300 ticks is about thirty seconds on top of the fixed waits; a limit of a hundred ticks ran out on a busy machine before the entities were loaded.
     */
    static List<String> tightBudgets(Source source)
    {
        if (!(source.text().contains("TestWaits.hold(") || source.text().contains("TestWaits.until(")) || CRASH_HARNESS.contains(source.name()) || FIXTURES_AND_HELPERS.contains(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        for (var test : tests(source.text()))
        {
            if (!test.body().contains("TestWaits.afterLoaded(") && !test.body().contains("TestWaits.until(") && !test.body().contains("whenLoaded(") && !test.body().contains("whenPassengersLoaded("))
                continue;
            int fixed = 0;
            var waits = Pattern.compile("TestWaits\\.after(?:Loaded|Ticks)\\(\\s*\\w+\\s*,\\s*(\\d+)\\s*,").matcher(test.body());
            while (waits.find())
                fixed += Integer.parseInt(waits.group(1));
            var limit = Pattern.compile("maxTicks\\s*=\\s*(\\d+)").matcher(test.arguments());
            int budget = limit.find() ? Integer.parseInt(limit.group(1)) : 100;
            if (budget < fixed + LOADING_TICKS)
                out.add(source.name() + "." + test.name() + ": maxTicks = " + budget + " leaves less than " + LOADING_TICKS + " ticks for loading beyond its " + fixed + " ticks of waits; use at least " + (fixed + LOADING_TICKS));
        }
        return out;
    }

    /**
     * A wait that gives up after a number of ticks and carries on as if it had what it waited for: {@code if (ready || waited >= 150) then.run()}. Ticks pass
     * at no fixed speed in a test server, so on a slow machine the count runs out first and the test fails later with a message about something else (mobs
     * spawned on Ares dropped no salvage because their chunk had not yet tagged them as crew). Wait with {@code TestWaits.until}, which never carries on
     * without it, or fail at once with a message that says what never came.
     */
    static List<String> waitsThatCarryOnWithout(Source source)
    {
        var out = new ArrayList<String>();
        var matcher = CARRY_ON.matcher(source.text());
        while (matcher.find())
            out.add(source.name() + ": a wait that carries on after a tick count without what it waited for (at character " + matcher.start() + ", \"" + matcher.group().trim() + "\"); use TestWaits.until, or fail with a message");
        return out;
    }

    /** {@code if (ready || waited >= 150) then.run()}: a condition, or a count of ticks or tries that has reached a number, and then the rest of the test runs. */
    private static final Pattern CARRY_ON = Pattern.compile("if\\s*\\([^;{}]*\\|\\|\\s*(?:\\w*(?:waited|tries|attempts|ticks|elapsed|polls|looks)\\w*(?:\\[0\\])?|ctx\\.getTick\\(\\))\\s*>=?\\s*[\\w.]+\\s*\\)\\s*\\{?\\s*\\w+(?:\\[0\\])?\\.run\\(\\)", Pattern.CASE_INSENSITIVE);

    /**
     * A callback that schedules itself again with {@code runAfterDelay(n, name[0])}. The framework keeps its scheduled callbacks in a map keyed by the Runnable and
     * removes the entry of the one it has just run, so a callback that hands itself back is dropped and a poll silently stops after its first look. Schedule a new
     * lambda each time: {@code runAfterDelay(n, () -> name[0].run())}.
     */
    static List<String> selfSchedulingCallbacks(Source source)
    {
        var out = new ArrayList<String>();
        var assignment = Pattern.compile("(\\w+)\\[0\\]\\s*=\\s*\\(\\)\\s*->").matcher(source.text());
        while (assignment.find())
        {
            int open = source.text().indexOf('{', assignment.end());
            if (open < 0 || !source.text().substring(assignment.end(), open).isBlank())
                continue;
            int depth = 0, at = open;
            for (; at < source.text().length(); at++)
            {
                if (source.text().charAt(at) == '{')
                    depth++;
                else if (source.text().charAt(at) == '}' && --depth == 0)
                    break;
            }
            String body = source.text().substring(open, Math.min(at + 1, source.text().length()));
            if (Pattern.compile("runAfterDelay\\([^;]*,\\s*" + Pattern.quote(assignment.group(1)) + "\\[0\\]\\s*\\)").matcher(body).find())
                out.add(source.name() + ": " + assignment.group(1) + "[0] schedules itself again; use runAfterDelay(n, () -> " + assignment.group(1) + "[0].run()), a new callback each time");
        }
        return out;
    }

    /**
     * A graphical test's wait through the context itself. Fabric's waits count ticks, and a client's ticks pass as fast as frames are drawn, so on a busy
     * machine a wait for work on other threads (chunks, meshes, terrain, the sky) times out though nothing is wrong. {@code ClientWaits} waits the same way
     * but accepts a timeout only after a floor of real time.
     */
    static List<String> directClientWaits(Source source)
    {
        if (source.name().equals("ClientWaits"))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("(\\w+)(?:\\(\\))?\\.(waitFor|waitForChunksRender)\\(").matcher(source.text());
        while (call.find())
            if (!call.group(1).equals("ClientWaits"))
                out.add(source.name() + ": waits with " + call.group(1) + "." + call.group(2) + " (at character " + call.start() + "); use ClientWaits." + (call.group(2).equals("waitFor") ? "waitFor" : "chunksRendered"));
        return out;
    }

    /**
     * Typing through the keyboard handler with no wait for the screen to be free of overlays. The handler drops typed characters under an overlay without a
     * word (the loading overlay fades out over a second of real time), and a test that typed a name there failed later, waiting for a save that never came.
     * Each block that types needs {@code ClientWaits.withoutOverlay} before it; a file is checked by counting the two.
     */
    static List<String> typingUnderOverlays(Source source)
    {
        int typed = count(source.text(), "keyboardHandler.textInput(");
        int cleared = count(source.text(), "ClientWaits.withoutOverlay(");
        if (typed > cleared)
            return List.of(source.name() + ": types with keyboardHandler.textInput " + typed + " time(s) but waits with ClientWaits.withoutOverlay only " + cleared + "; wait before every block that types");
        return List.of();
    }

    private static int count(String text, String token)
    {
        int n = 0;
        for (int at = text.indexOf(token); at >= 0; at = text.indexOf(token, at + token.length()))
            n++;
        return n;
    }

    /**
     * A graphical test's world made with the builder's own {@code create}. Fabric gives a new world a fixed minute to load and then fails the test, and on a
     * busy machine the player's first chunks take longer; {@code ClientWaits.world} keeps waiting for the world Fabric made. A dedicated server is exempt.
     */
    static List<String> directWorlds(Source source)
    {
        if (source.name().equals("ClientWaits"))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("\\.worldBuilder\\(\\)(?![^;]*\\.createServer\\()").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": makes a world with worldBuilder() (at character " + call.start() + "); use ClientWaits.world or ClientWaits.generatedWorld");
        return out;
    }

    /**
     * A test that delivers a ship without waiting for the pad to load. The delivery needs the area's creatures and items, which load on other threads and are
     * only taken up between ticks: a delivery at a fixed tick, or one that retried within the tick, failed on a busy machine.
     */
    static List<String> deliveriesWithoutLoading(Source source)
    {
        if (!source.text().contains("@GameTest") || !source.text().contains("ShipYardService.deliver(") || source.text().contains("TestWaits.until(") || source.text().contains("TestWaits.loaded("))
            return List.of();
        return List.of(source.name() + ": delivers ships without waiting for the pad to load; wait with TestWaits.loaded(ctx, level, padArea, ...)");
    }

    /**
     * A per-tick loop that does not pace itself to real time. A server that has fallen behind runs its ticks back to back, and a loop that counts its budget in
     * ticks burned it while the work it watched still took real time: a journey test spent its 1,600 ticks in 32 seconds and stopped one phase short. Use
     * {@code TestWaits.eachTick}. The performance test, which measures tick times, is exempt.
     */
    static List<String> unpacedTickLoops(Source source)
    {
        if (source.name().equals("TestWaits") || source.name().equals("PerformanceGameTest"))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("\\.onEachTick\\(").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": a per-tick loop with onEachTick (at character " + call.start() + "); use TestWaits.eachTick, which never runs faster than real time");
        return out;
    }

    /** A wait whose condition is real time passing: it is a different length on every machine. Wait for the thing itself, or for game ticks. */
    static List<String> wallClockWaits(Source source)
    {
        var out = new ArrayList<String>();
        var wait = Pattern.compile("waitFor\\([^;]*(nanoTime|currentTimeMillis)\\(\\)").matcher(source.text());
        while (wait.find())
            out.add(source.name() + ": a wait for real time to pass (at character " + wait.start() + "); wait for what it is waiting for, or use waitTicks");
        return out;
    }

    /**
     * A loop that calls a server tick step until something is done, all in one tick: what the step waits for (entities and chunks loading on other threads)
     * cannot arrive in between, so the loop runs out on a busy machine. Let the server's own tick do the work and wait with {@code TestWaits.until}.
     */
    static List<String> sameTickWaits(Source source)
    {
        var out = new ArrayList<String>();
        var loop = Pattern.compile("(?:for\\s*\\([^;\\n]*;[^;\\n]*![^;\\n]*;|while\\s*\\([^\\n]*!)[^\\n]*\\)\\s*\\{?\\s*(?:[a-z]\\w*\\.)*(StationBuilds\\.tickBuilds)\\(").matcher(source.text());
        while (loop.find())
            out.add(source.name() + ": loops " + loop.group(1) + " until it is done within one tick (at character " + loop.start() + "); wait for the server's own tick with TestWaits.until");
        return out;
    }

    private static void none(List<String> problems)
    {
        assertTrue(problems.isEmpty(), () -> "\n" + String.join("\n", problems) + "\n(see docs/development/test-hygiene.md)");
    }

    @Test
    void testsWaitForWorkNotForTicks() throws IOException
    {
        none(sources().stream().flatMap(s -> fixedTickWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void theFixedWaitRuleSeesFixedWaits()
    {
        assertEquals(1, fixedTickWaits(new Source("SomeClientGameTest", "void f() {\n    context.waitTicks(20);\n}")).size());
        assertEquals(1, fixedTickWaits(new Source("SomeGameTest", "void f() {\n    ctx.runAfterDelay(5, () -> {});\n}")).size());
        assertEquals(0, fixedTickWaits(new Source("SomeGameTest", "void f() {\n    TestWaits.afterTicks(ctx, 5, \"a timeout running out\", () -> {});\n}")).size());
        assertEquals(0, fixedTickWaits(new Source("TestWaits", "void f() {\n    ctx.runAfterDelay(1, then);\n}")).size());
    }

    @Test
    void registrationResultsAreNeverDropped() throws IOException
    {
        none(sources().stream().flatMap(s -> droppedRegistrations(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void noTestHasAnEnvironmentOfItsOwn() throws IOException
    {
        none(sources().stream().flatMap(s -> declaredEnvironments(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void sharedHooksAreSetOnlyWithinOneTick() throws IOException
    {
        none(sources().stream().flatMap(s -> hooksHeldAcrossWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void shipLaunchingTestsWaitForLoadingNotForTicks() throws IOException
    {
        none(sources().stream().flatMap(s -> fixedWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void shipLaunchingTestsTellTheWaitWhichChunksTheyHold() throws IOException
    {
        none(sources().stream().flatMap(s -> untrackedHolds(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void testsThatWaitForLoadingHaveTicksToSpareForIt() throws IOException
    {
        none(sources().stream().flatMap(s -> tightBudgets(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void waitsNeverCarryOnWithoutWhatTheyWaitedFor() throws IOException
    {
        none(sources().stream().flatMap(s -> waitsThatCarryOnWithout(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void pollingCallbacksNeverRescheduleThemselves() throws IOException
    {
        none(sources().stream().flatMap(s -> selfSchedulingCallbacks(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void everyShipStorageFixtureHasItsOwnIndex() throws IOException
    {
        none(sharedFixtureIndices(sources()));
    }

    @Test
    void testsFindTheirOwnEntryInSharedLists() throws IOException
    {
        none(sources().stream().flatMap(s -> firstOfSharedLists(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void restartsReloadTheStoreInPlace() throws IOException
    {
        none(sources().stream().flatMap(s -> forgottenStores(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void testsGetTheirOrbitSlotFromTheHelper() throws IOException
    {
        none(sources().stream().flatMap(s -> slotPickers(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void graphicalTestsWaitThroughClientWaits() throws IOException
    {
        none(sources().stream().flatMap(s -> directClientWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void graphicalTestsTypeOnlyWithNoOverlayUp() throws IOException
    {
        none(sources().stream().flatMap(s -> typingUnderOverlays(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void graphicalTestsMakeWorldsThroughClientWaits() throws IOException
    {
        none(sources().stream().flatMap(s -> directWorlds(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void testsThatDeliverShipsWaitForThePad() throws IOException
    {
        none(sources().stream().flatMap(s -> deliveriesWithoutLoading(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void perTickLoopsArePacedToRealTime() throws IOException
    {
        none(sources().stream().flatMap(s -> unpacedTickLoops(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void noTestWaitsForRealTimeToPass() throws IOException
    {
        none(sources().stream().flatMap(s -> wallClockWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void noTestWaitsForTickWorkWithinOneTick() throws IOException
    {
        none(sources().stream().flatMap(s -> sameTickWaits(s).stream()).collect(Collectors.toList()));
    }

    // The rules above are only worth their name while they find what they are for.

    @Test
    void theRulesFindWhatTheyAreFor()
    {
        var dropped = new Source("SomeGameTest", withoutComments("void f() {\n    PadComputers.register(level, at, pad, \"x\");\n}"));
        assertEquals(1, droppedRegistrations(dropped).size());
        var used = new Source("SomeGameTest", withoutComments("void f() {\n    var text = PadComputers.register(level, at, pad, \"x\");\n}"));
        assertEquals(0, droppedRegistrations(used).size());
        assertEquals(1, droppedRegistrations(new Source("SomeGameTest", withoutComments("void f() {\n    com.nullandkale.nullspace.gameplay.pads.PadComputers.register(level, at, pad, \"x\", false);\n}"))).size());
        var helper = new Source("TestPads", withoutComments("PadComputers.register(level, at, pad, \"x\");"));
        assertEquals(0, droppedRegistrations(helper).size());

        assertEquals(1, declaredEnvironments(new Source("SomeGameTest", withoutComments("@GameTest(environment = \"nullspace:x\", maxTicks = 100)\npublic void alone(GameTestHelper ctx)\n{\n}"))).size());
        assertEquals(0, declaredEnvironments(new Source("SomeGameTest", withoutComments("@GameTest\npublic void shares(GameTestHelper ctx)\n{\n}\n@GameTest(maxTicks = 100)\npublic void too(GameTestHelper ctx)\n{\n}"))).size());
        assertEquals(2, tests(withoutComments("@GameTest\npublic void a(GameTestHelper ctx)\n{\n}\n@GameTest(maxTicks = 100)\npublic void b(GameTestHelper ctx)\n{\n}")).size());

        String within = "void f() {\n    var previous = TravelService.failureInjector;\n    try\n    {\n        TravelService.failureInjector = stage -> { throw new TravelService.SimulatedCrash(); };\n        TravelService.transfer(a, b, c, d);\n    }\n    finally\n    {\n        TravelService.failureInjector = previous;\n    }\n}";
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments(within))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments(within.replace("        TravelService.transfer(a, b, c, d);\n", "        TestWaits.afterLoaded(ctx, 2, () -> TravelService.transfer(a, b, c, d));\n")))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    WorldStore.writeObserver = progress -> count[0]++;\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.failureInjector = stage -> {};\n    ctx.runAfterDelay(5, () -> {});\n}"))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    level.noSave = true;\n    ctx.runAfterDelay(5, () -> level.noSave = false);\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    WorldStore.writeObserver = progress -> count[0]++;\n}"))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    Claims.enable(true);\n    ctx.runAfterDelay(1000, () -> Claims.enable(false));\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    Claims.enable(true);\n    try\n    {\n        claimed = Claims.claim(p, found);\n    }\n    finally\n    {\n        Claims.enable(false);\n    }\n}"))).size());

        var waits = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    ctx.runAfterDelay(10, () -> {});\n}"));
        assertEquals(1, fixedWaits(waits).size());
        var polls = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    TestWaits.afterLoaded(ctx, 10, () -> {});\n}"));
        assertEquals(0, fixedWaits(polls).size());
        var unrelated = new Source("SomeGameTest", withoutComments("void f() {\n    ctx.runAfterDelay(10, () -> {});\n}"));
        assertEquals(0, fixedWaits(unrelated).size());

        var forced = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    level.setChunkForced(x, z, true);\n}"));
        assertEquals(1, untrackedHolds(forced).size());
        assertEquals(1, untrackedHolds(new Source("SomeGameTest", withoutComments("void f(boolean on) {\n    TravelService.transfer(a, b, c, d);\n    level.setChunkForced(x, z, on);\n}"))).size());
        var held = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    TestWaits.hold(ctx, level, x, z);\n    level.setChunkForced(x, z, false);\n}"));
        assertEquals(0, untrackedHolds(held).size());
        var elsewhere = new Source("SomeGameTest", withoutComments("void f() {\n    level.setChunkForced(x, z, true);\n}"));
        assertEquals(0, untrackedHolds(elsewhere).size());

        String tight = "@GameTest(maxTicks = 100)\npublic void waits(GameTestHelper ctx)\n{\n    TestWaits.hold(ctx, level, 1, 1);\n    TestWaits.afterLoaded(ctx, 10, () -> {});\n}";
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(tight))).size());
        assertEquals(0, tightBudgets(new Source("SomeGameTest", withoutComments(tight.replace("maxTicks = 100", "maxTicks = 310")))).size());
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(tight.replace("(maxTicks = 100)", "")))).size());
        var noHolds = tight.replace("    TestWaits.hold(ctx, level, 1, 1);\n", "");
        assertEquals(0, tightBudgets(new Source("SomeGameTest", withoutComments(noHolds))).size());

        var itself = new Source("SomeGameTest", withoutComments("void f() {\n    Runnable[] poll = {null};\n    poll[0] = () ->\n    {\n        if (!ready())\n        {\n            ctx.runAfterDelay(5, poll[0]);\n            return;\n        }\n    };\n    ctx.runAfterDelay(5, poll[0]);\n}"));
        assertEquals(1, selfSchedulingCallbacks(itself).size());
        assertEquals(2, directClientWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    context.waitFor(c -> c.level != null, 200);\n    world.getConnection().waitForChunksRender();\n}"))).size());
        assertEquals(0, directClientWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    ClientWaits.waitFor(context, c -> c.level != null, 200);\n    ClientWaits.chunksRendered(world.getConnection());\n}"))).size());
        assertEquals(1, wallClockWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    long now = System.nanoTime();\n    ClientWaits.waitFor(context, c -> System.nanoTime() - now > 600_000_000L);\n}"))).size());
        assertEquals(0, wallClockWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    long seed = System.nanoTime();\n    ClientWaits.waitFor(context, c -> c.level != null);\n}"))).size());
        assertEquals(1, typingUnderOverlays(new Source("SomeClientGameTest", withoutComments("void f() {\n    c.runOnClient(mc -> mc.keyboardHandler.textInput(mc.getWindow().handle(), \"name\"));\n}"))).size());
        assertEquals(0, typingUnderOverlays(new Source("SomeClientGameTest", withoutComments("void f() {\n    ClientWaits.withoutOverlay(c);\n    c.runOnClient(mc -> mc.keyboardHandler.textInput(mc.getWindow().handle(), \"name\"));\n}"))).size());
        var observed = new Source("SomeGameTest", withoutComments("void f() {\n    ShipYardService.placementObserver = count -> placed[0] = count;\n    ctx.runAtTickTime(20, () -> ShipYardService.placementObserver = old);\n}"));
        assertEquals(1, hooksHeldAcrossWaits(observed).size());
        String picker = "void f() {\n    while (!TransferLocks.spaceSlotFree(server, slot))\n        slot++;\n}";
        assertEquals(1, slotPickers(new Source("SomeGameTest", withoutComments(picker))).size());
        assertEquals(0, slotPickers(new Source("ConcurrentShipActionsGameTest", withoutComments(picker))).size());
        assertEquals(1, sharedFixtureIndices(List.of(new Source("AGameTest", withoutComments("void f() {\n    var c = ConcurrentShipActionsGameTest.client(ctx, 44);\n}")), new Source("BGameTest", withoutComments("void g() {\n    journeyFlow(ctx, EncounterKind.ABANDONED_STATION.id, 44);\n}")))).size());
        assertEquals(0, sharedFixtureIndices(List.of(new Source("AGameTest", withoutComments("void f() {\n    var f = new ShipStorageGameTest.Fixture(ctx, 44);\n}")), new Source("BGameTest", withoutComments("void g() {\n    var f = new Fixture(ctx, 45);\n}")))).size());
        assertEquals(1, firstOfSharedLists(new Source("SomeGameTest", withoutComments("void f() {\n    var intent = (CompoundTag) WorldStore.get(server).list(\"stationBoarding\").getFirst();\n}"))).size());
        assertEquals(0, firstOfSharedLists(new Source("SomeGameTest", withoutComments("void f() {\n    var intent = WorldStore.get(server).list(\"stationBoarding\").stream().filter(t -> mine(t)).findFirst().orElseThrow();\n}"))).size());
        assertEquals(1, forgottenStores(new Source("SomeGameTest", withoutComments("void f() {\n    store.save();\n    WorldStore.forget(server);\n}"))).size());
        assertEquals(0, forgottenStores(new Source("SomeGameTest", withoutComments("void f() {\n    store.save();\n    WorldStore.get(server).reload();\n}"))).size());
        var fresh = new Source("SomeGameTest", withoutComments("void f() {\n    Runnable[] poll = {null};\n    poll[0] = () ->\n    {\n        if (!ready())\n        {\n            ctx.runAfterDelay(5, () -> poll[0].run());\n            return;\n        }\n    };\n    ctx.runAfterDelay(5, poll[0]);\n}"));
        assertEquals(0, selfSchedulingCallbacks(fresh).size());

        assertEquals(1, sameTickWaits(new Source("SomeGameTest", withoutComments("void f() {\n    for (int i = 0; i < 100 && !StationAccess.ready(station); i++)\n        StationBuilds.tickBuilds(server);\n}"))).size());
        assertEquals(0, sameTickWaits(new Source("SomeGameTest", withoutComments("void f() {\n    for (int pause = 0; pause < 3; pause++)\n        StationBuilds.tickBuilds(server);\n}"))).size());
        assertEquals(1, waitsThatCarryOnWithout(new Source("SomeGameTest", withoutComments("void w(int waited) {\n    if (ready || waited >= 150)\n        then.run();\n}"))).size());
        assertEquals(1, waitsThatCarryOnWithout(new Source("SomeGameTest", withoutComments("void w() {\n    if (crews.values().stream().allMatch(m -> m.tagged()) || tries[0] > 40)\n        then.run();\n}"))).size());
        assertEquals(0, waitsThatCarryOnWithout(new Source("SomeGameTest", withoutComments("void w() {\n    TestWaits.until(ctx, () -> ready, then);\n    if (++tries[0] > 40)\n        ctx.fail(\"never came\");\n}"))).size());
        assertEquals(0, waitsThatCarryOnWithout(new Source("SomeGameTest", withoutComments("void w() {\n    if (distance < 384 || distance > 1280)\n        continue;\n    if (count < 8 || count > 300)\n        ctx.fail(\"out of range\");\n}"))).size());
        String untilBudget = "@GameTest(maxTicks = 100)\npublic void waits(GameTestHelper ctx)\n{\n    TestWaits.until(ctx, () -> ready, () -> {});\n}";
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(untilBudget))).size());
        assertEquals(0, tightBudgets(new Source("SomeGameTest", withoutComments(untilBudget.replace("maxTicks = 100", "maxTicks = 300")))).size());

        assertEquals(1, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var world = c.worldBuilder().create())\n    {\n    }\n}"))).size());
        assertEquals(0, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var world = ClientWaits.world(c))\n    {\n    }\n}"))).size());
        assertEquals(0, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var server = c.worldBuilder().createServer(properties))\n    {\n    }\n}"))).size());
        String delivery = "@GameTest(maxTicks = 300)\npublic void delivers(GameTestHelper ctx)\n{\n    ctx.runAtTickTime(25, () -> ShipYardService.deliver(player, beacon, \"rivet_bolt\"));\n}";
        assertEquals(1, deliveriesWithoutLoading(new Source("SomeGameTest", withoutComments(delivery))).size());
        assertEquals(0, deliveriesWithoutLoading(new Source("SomeGameTest", withoutComments(delivery.replace("ctx.runAtTickTime(25, () ->", "TestWaits.until(ctx, () -> TestWaits.areaLoaded(level, pad), () ->")))).size());
        assertEquals(1, unpacedTickLoops(new Source("SomeGameTest", withoutComments("void f() {\n    ctx.onEachTick(() -> step());\n}"))).size());
        assertEquals(0, unpacedTickLoops(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.eachTick(ctx, () -> step());\n}"))).size());
    }

    @Test
    void theScanSeesTheTests() throws IOException
    {
        var all = sources();
        long methods = all.stream().mapToLong(s -> tests(s.text()).size()).sum();
        assertTrue(all.size() > 100 && methods > 200, "The scan found " + all.size() + " files and " + methods + " tests: the source folder or the test pattern moved");
    }
}
