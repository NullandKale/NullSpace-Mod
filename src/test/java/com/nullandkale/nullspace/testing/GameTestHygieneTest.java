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
 * launches, lands or recovers ships waits with {@code TestWaits.loaded}, an area-load operation for each chunk the test holds, and holds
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
    /** Ticks a test that waits with TestWaits.until must have beyond its fixed waits (until pauses 100 ms a tick, so this is about thirty seconds). */
    private static final int LOADING_TICKS = 300;
    /** The calls that launch, land or recover a ship: a request and its ready acknowledgement end in a transfer a few ticks later. */
    private static final List<String> LAUNCHES = List.of("TravelService.transfer(", "TravelService.request(", "TravelService.ready(", "TransferRecovery.recover(");
    /** Static hooks every test on the server sees, and a level's saving switch. */
    private static final Pattern HOOK = Pattern.compile("(TravelService\\.failureInjector|WorldStore\\.writeObserver|ShipYardService\\.placementObserver|ShipYardService\\.deliveryObserver|\\b\\w+\\.noSave)\\s*=(?!=)\\s*([^;]*)");
    /** What lets other tests' code run: a wait or a callback for later. */
    private static final Pattern WAIT = Pattern.compile("runAfterDelay\\(|runAtTickTime\\(|succeedWhen\\(|succeedOnTickWhen\\(|TestWaits\\.(?![A-Z])|eachTick\\(|onEachTick\\(|whenLoaded\\(|whenPassengersLoaded\\(");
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
    private static final Pattern FIXED_WAIT = Pattern.compile("\\.waitTicks\\(|\\.runAfterDelay\\(|\\.runAtTickTime\\(");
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
    private static final Pattern SWITCH_ON = Pattern.compile("(Claims\\.enable)\\([^;]*?,\\s*true\\)");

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
            out.add(source.name() + ": waits with runAfterDelay (at character " + matcher.start() + ") in a file that launches, lands or recovers ships; use TestWaits.loaded");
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
     * A test that waits for the simulated world with {@code TestWaits.until} whose tick limit leaves no room for it. The state it waits for comes with the
     * world's ticks, and part of that world's work runs on workers in real time (operations, saves, the light engine), so on a busy machine it takes more
     * ticks than on an idle one; a limit sized to the quick case (a hundred ticks) ran out. The limit only ends a test that never gets there, so leave 300.
     * (A wait for loading or for light holds the test's clock instead, so it never uses up the limit.)
     */
    static List<String> tightBudgets(Source source)
    {
        if (!source.text().contains("TestWaits.until(") || CRASH_HARNESS.contains(source.name()) || FIXTURES_AND_HELPERS.contains(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        for (var test : tests(source.text()))
        {
            if (!test.body().contains("TestWaits.until("))
                continue;
            int fixed = 0;
            var waits = Pattern.compile("TestWaits\\.afterTicks\\(\\s*\\w+\\s*,\\s*(\\d+)\\s*,").matcher(test.body());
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

    /**
     * A test that counts its own ticks, tries or looks to decide when to stop or go on: {@code if (++tries[0] > 160) fail}, {@code if (++ticks[0] < 20)
     * return}, {@code ctx.getTick() > 1000}, a loop of at most so many waits. Each count is a guess at how long the work takes, and the journey test's ran out
     * while its docking was still flying in from where the game really puts an arriving ship. A server test's one limit is its tick limit (with its clock held
     * while it waits for loading or light, and its failure naming what it waited for); a graphical test's is ClientWaits.until or waitFor. A test that measures
     * how long a game rule takes (a death without air) counts that, and compares it with the rule; it does not stop on it. Every source is checked: owning a
     * world excuses choosing places, not counting waits. A scripted timeline (a filmed fall, a video's shots) steps with {@code ClientWaits.timeline}, which
     * names each step and is the one tick step a loop may count; a loop of other waits is a count of tries. A count handed down through a method's parameters
     * ({@code waitUntil(ctx, done, ticks - 1, then)}) is the same count.
     */
    static List<String> countedWaits(Source source)
    {
        var out = new ArrayList<String>();
        var text = source.text();
        var matcher = COUNTED.matcher(text);
        while (matcher.find())
            out.add(counted(source, matcher.start(), matcher.group()));
        var parameter = COUNT_PARAMETER.matcher(text);
        while (parameter.find())
        {
            int open = text.indexOf('{', parameter.end());
            if (open < 0)
                continue;
            String body = text.substring(open, closing(text, open, '{', '}') + 1);
            String name = parameter.group(1);
            if (Pattern.compile("\\b" + name + "\\s*(?:-\\s*1\\b|--|<=?\\s*0\\b|==\\s*0\\b|>\\s*0\\b)|--\\s*" + name + "\\b").matcher(body).find() && CALLBACK_WAITS.matcher(body).find())
                out.add(counted(source, parameter.start(), parameter.group()));
        }
        var loop = COUNTING_LOOP.matcher(text);
        while (loop.find())
        {
            int open = text.indexOf('(', loop.start());
            int close = closing(text, open, '(', ')');
            String[] head = text.substring(open + 1, close).split(";", -1);
            String body = statement(text, close + 1);
            // A loop that steps something a set number of times within one tick (a fuse, a breath, a render pass) measures, and one over things (worlds,
            // shots, rooms) waits once for each. One that waits and can end before its count, or whose counter is named for its waits, counts its tries.
            if (head.length != 3 || !WAITS_INSIDE.matcher(body).find())
                continue;
            boolean endsEarly = head[1].isBlank() || head[1].contains("&&") || head[1].contains("||") || LOOP_EXIT.matcher(withoutLambdas(body)).find();
            if (endsEarly || WAIT_COUNTER.matcher(head[0]).find())
                out.add(counted(source, loop.start(), text.substring(loop.start(), close + 1)));
        }
        return out;
    }

    private static String counted(Source source, int at, String found)
    {
        return source.name() + ": counts its own ticks or tries to decide when to stop or go on (at character " + at + ", \"" + found.trim() + "\"); wait for the thing itself, and let the test's limit end it";
    }

    /** The index of the bracket that closes the one at {@code open}. */
    private static int closing(String text, int open, char opening, char closer)
    {
        int depth = 0;
        for (int at = open; at < text.length(); at++)
        {
            char c = text.charAt(at);
            if (c == opening)
                depth++;
            else if (c == closer && --depth == 0)
                return at;
        }
        return text.length() - 1;
    }

    /** The statement that starts after {@code from}: a block, or one statement (a nested loop's block ends it). */
    private static String statement(String text, int from)
    {
        int start = from;
        while (start < text.length() && Character.isWhitespace(text.charAt(start)))
            start++;
        if (start < text.length() && text.charAt(start) == '{')
            return text.substring(start, closing(text, start, '{', '}') + 1);
        int depth = 0;
        for (int at = start; at < text.length(); at++)
        {
            char c = text.charAt(at);
            if (c == '(' || c == '{')
                depth++;
            else if ((c == ')' || c == '}') && --depth == 0 && c == '}')
                return text.substring(start, at + 1);
            else if (c == ';' && depth == 0)
                return text.substring(start, at + 1);
        }
        return text.substring(start);
    }

    /** {@code body} without the blocks of its lambdas, whose {@code return} ends the lambda and not the loop. */
    private static String withoutLambdas(String body)
    {
        var out = new StringBuilder();
        int from = 0;
        var lambda = LAMBDA_BLOCK.matcher(body);
        while (lambda.find(from))
        {
            out.append(body, from, lambda.start());
            from = closing(body, lambda.end() - 1, '{', '}') + 1;
        }
        return out.append(body.substring(Math.min(from, body.length()))).toString();
    }

    private static final Pattern WAITS_INSIDE = Pattern.compile("waitTicks?\\(|forTime\\(|waitFor\\(|afterTicks\\(|runAfterDelay\\(|Thread\\.sleep\\(|waitForWorldLoad\\(|waitForChunksRender\\(|chunksRendered\\(|\\brendered\\(|\\barrived\\(");
    /**
     * A count of tries or ticks ({@code ++tries[0] > 160}, {@code ticks[0] += 2) < 40}), the test's own tick ({@code ctx.getTick() > 1000}), or any difference
     * of the server's or a level's tick with a number taken earlier, compared ({@code server.getTickCount() - start >= 40}, {@code level.getGameTime() < at + 20}).
     */
    private static final Pattern COUNTED = Pattern.compile("\\+\\+\\w+\\[0\\]\\s*(?:>|>=|==|<|<=)\\s*\\d|\\w+\\[0\\]\\s*\\+=\\s*\\d+\\)\\s*(?:<|>)|ctx\\.getTick\\(\\)\\s*(?:<|>)|(?:getTickCount|getGameTime)\\(\\)\\s*-\\s*[\\w.\\[\\]]+(?:\\(\\))?\\s*(?:<|>|==|!=)|(?:getTickCount|getGameTime)\\(\\)\\s*(?:<|>)=?\\s*[\\w.\\[\\]]+(?:\\(\\))?\\s*\\+\\s*\\w");
    /** A method that takes a count of ticks or tries: {@code int ticks}, {@code int triesLeft}, {@code int remaining}. */
    private static final Pattern COUNT_PARAMETER = Pattern.compile("\\(\\s*[^()]*\\bint\\s+((?:ticks|tries|attempts|polls|remaining|left|budget|limit)\\w*)\\s*[,)]", Pattern.CASE_INSENSITIVE);
    /** Waits that take what comes next as a callback, through which a count is handed on. */
    private static final Pattern CALLBACK_WAITS = Pattern.compile("TestWaits\\.\\w+\\(|runAfterDelay\\(|waitFor\\(|forTime\\(");
    private static final Pattern COUNTING_LOOP = Pattern.compile("\\bfor\\s*\\(\\s*int\\s+\\w+\\s*=");
    private static final Pattern WAIT_COUNTER = Pattern.compile("int\\s+(?:wait|attempt|tick|tries|try|poll|look|pass|minute|second)\\w*\\s*=");
    private static final Pattern LOOP_EXIT = Pattern.compile("\\bbreak\\b|\\breturn\\b");
    private static final Pattern LAMBDA_BLOCK = Pattern.compile("->\\s*\\{");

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
        if (!source.text().contains("@GameTest") || !source.text().contains("ShipYardService.deliver(") || source.text().contains("TestWaits.loaded(") || source.text().contains("HullEntities.load("))
            return List.of();
        return List.of(source.name() + ": delivers ships without waiting for the pad to load; wait with TestWaits.loaded(ctx, level, padArea, ...)");
    }

    /**
     * A per-tick loop not driven by {@code TestWaits.eachTick}, the one driver of per-tick test work, so each such loop is found in one place and read for what
     * it watches. A per-tick loop never counts its ticks to stop (see {@link #countedWaits}); it steps or measures, and a wait for a state is
     * {@code TestWaits.until}. The performance test, which measures tick times, is exempt.
     */
    static List<String> unpacedTickLoops(Source source)
    {
        // Performance scenarios pace their own ticks to real time, which is what they measure.
        if (source.name().equals("TestWaits") || source.name().equals("PerformanceGameTest") || source.name().startsWith("Perf"))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("\\.onEachTick\\(").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": a per-tick loop with onEachTick (at character " + call.start() + "); drive it with TestWaits.eachTick");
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
        assertEquals(1, fixedTickWaits(new Source("SomeGameTest", "void f() {\n    ctx.runAtTickTime(80, () -> {});\n}")).size());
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
        none(sources().stream().flatMap(s -> countedWaits(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void pollingCallbacksNeverRescheduleThemselves() throws IOException
    {
        none(sources().stream().flatMap(s -> selfSchedulingCallbacks(s).stream()).collect(Collectors.toList()));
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

    @Test
    void testsTakeTheirPlacesFromTheGame() throws IOException
    {
        none(sources().stream().flatMap(s -> literalPlaces(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void testsPutVesselsOnlyInPlacesTheGameHas() throws IOException
    {
        none(sources().stream().flatMap(s -> madeUpAddresses(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void cleanupsReleaseOnlyWhatTheirTestMade() throws IOException
    {
        none(sources().stream().flatMap(s -> sharedResetsInCleanup(s).stream()).collect(Collectors.toList()));
    }

    /** Whole-server resets: each clears or replaces state other tests are using at the same moment. */
    private static final Pattern SHARED_RESET = Pattern.compile("ComputerService\\.replaced\\(|\\.reload\\(\\)|TransferRecovery\\.recover\\(|\\.replace\\(\\w+\\.snapshot\\(\\)");

    /**
     * A test's cleanup (TestWaits.onFinish) that resets a shared service. The hook releases what the test itself made, after success or failure: its mock
     * players and connections, its job, its own ship or pads. A whole-service reset in it (the computer service's recovery reset cleared every other test's
     * terminal sessions) is the test reaching into the others; a leftover that troubles other tests is the game's to handle (test hygiene, shared world).
     */
    static List<String> sharedResetsInCleanup(Source source)
    {
        var out = new ArrayList<String>();
        var text = source.text();
        var call = Pattern.compile("onFinish\\(").matcher(text);
        while (call.find())
        {
            int open = call.end() - 1;
            String body = text.substring(open, closing(text, open, '(', ')') + 1);
            var reset = SHARED_RESET.matcher(body);
            if (reset.find())
                out.add(source.name() + ": a test cleanup resets a shared service (at character " + call.start() + ", \"" + reset.group() + "\"); release only what the test made");
        }
        return out;
    }

    @Test
    void graphicalTestsWaitForTheirTeleports() throws IOException
    {
        none(sources().stream().flatMap(s -> unawaitedTeleports(s).stream()).collect(Collectors.toList()));
    }

    private static final Pattern TELEPORT_WAITED = Pattern.compile("ClientWaits\\.(arrived|teleported|faced)\\(|TeleportAwaitAccessor");
    private static final Pattern CLIENT_STEP = Pattern.compile("getInput\\(\\)|takeScreenshot|MachineTestUi\\.|ShipControlTestUi\\.|runOnClient|ClientWaits\\.(waitFor\\((c|ctx|context|mc)\\b|rendered|terminal|controller|chunksRendered|settled|until)");

    /**
     * A graphical test that teleports the player and goes on before the client has taken the teleport. The teleport reaches the client a tick or more later
     * and carries a facing: a camera turned before it was turned back, so a click aimed at the next device or door along went somewhere else (SystemsClient,
     * ShipYard and StationExpansion, December 2). Wait with {@code ClientWaits.arrived} or {@code teleported}. The local multiplayer test moves both players on a
     * dedicated server and then uses screens alone.
     */
    static List<String> unawaitedTeleports(Source source)
    {
        if (!source.text().contains("ClientGameTestContext") || source.name().equals("LocalMultiplayerTest") || source.name().equals("ClientWaits"))
            return List.of();
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++)
        {
            if (!lines[i].contains("teleportTo("))
                continue;
            int indent = lines[i].length() - lines[i].stripLeading().length();
            int end = -1;
            if (lines[i].matches(".*\\)\\);\\s*$") && (lines[i].contains("runOnServer") || lines[i].contains("computeOnServer")))
                end = i;
            else
                for (int j = i + 1; j < Math.min(i + 60, lines.length) && end < 0; j++)
                    if (lines[j].stripLeading().startsWith("})") && lines[j].length() - lines[j].stripLeading().length() < indent)
                        end = j;
            if (end < 0)
                continue;
            boolean waited = false;
            for (int j = end + 1; j < Math.min(end + 40, lines.length); j++)
            {
                if (TELEPORT_WAITED.matcher(lines[j]).find())
                {
                    waited = true;
                    break;
                }
                if (CLIENT_STEP.matcher(lines[j]).find())
                    break;
            }
            if (!waited && !TELEPORT_WAITED.matcher(lines[end]).find())
                out.add(source.name() + ":" + (i + 1) + ": teleports the player and goes on before the client has taken it; wait with ClientWaits.arrived or teleported");
        }
        return out;
    }

    @Test
    void graphicalTestsWaitForTheControllerAfterClosingAView() throws IOException
    {
        none(sources().stream().flatMap(s -> unawaitedViewCloses(s).stream()).collect(Collectors.toList()));
    }

    /**
     * A graphical test that closes a pilot or camera view and goes on before the server has reopened the ship controller, which it does by itself. A test that
     * opened the controller itself there raced the reopening, and the late one replaced the camera view it opened next (NavigationClientGameTest, December 6).
     * Close with {@code ClientWaits.viewClosed}, or wait with {@code ClientWaits.returnedToControls}. A close is taken for a view's when a pilot screen is
     * named in the 30 lines before it. The local multiplayer test waits for each terminal by its session instead.
     */
    static List<String> unawaitedViewCloses(Source source)
    {
        if (!source.text().contains("ClientGameTestContext") || source.name().equals("LocalMultiplayerTest") || source.name().equals("ClientWaits"))
            return List.of();
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++)
        {
            if (!lines[i].contains(".onClose()"))
                continue;
            boolean view = false;
            for (int j = Math.max(0, i - 30); j < i && !view; j++)
                view = lines[j].contains("ShipPilotScreen");
            if (!view)
                continue;
            boolean waited = false;
            for (int j = i + 1; j < Math.min(i + 20, lines.length); j++)
            {
                if (lines[j].contains("ClientWaits.returnedToControls("))
                {
                    waited = true;
                    break;
                }
                if (CLIENT_STEP.matcher(lines[j]).find())
                    break;
            }
            if (!waited)
                out.add(source.name() + ":" + (i + 1) + ": closes a pilot or camera view and goes on before the server has reopened the controller; use ClientWaits.viewClosed or returnedToControls");
        }
        return out;
    }

    @Test
    void testsThatHoldChunksWaitForTheirEntitiesBeforeAddingAny() throws IOException
    {
        none(sources().stream().flatMap(s -> entitiesBeforeLoading(s).stream()).collect(Collectors.toList()));
    }

    /**
     * A test that holds chunks of its own (TestWaits.hold, or a fixture that holds them) and adds a creature or item there before {@code TestWaits.loaded}. The
     * chunks' entities load on other threads: an item added before that did not move, and SpaceMovementGameTest ran out of its ticks waiting for it to fall
     * (the release check of December 6). {@code loaded} stops the test's clock while the area loads. A test that makes its entities before it holds any
     * chunks and checks them once loading is done (ShipGameTests' round trip) is not this.
     */
    static List<String> entitiesBeforeLoading(Source source)
    {
        var out = new ArrayList<String>();
        for (var test : tests(source.text()))
        {
            String body = test.body();
            int hold = body.indexOf("hold("), fixture = body.indexOf("Fixture(");
            int held = hold < 0 ? fixture : fixture < 0 ? hold : Math.min(hold, fixture);
            int added = held < 0 ? -1 : body.indexOf("addFreshEntity(", held);
            if (added < 0)
                continue;
            int loaded = body.indexOf("loaded(", held);
            int slot = body.indexOf("launchSlot(", held);
            if ((loaded < 0 || loaded > added) && (slot < 0 || slot > added))
                out.add(source.name() + "." + test.name() + ": adds an entity to chunks it holds before they have loaded; wait with TestWaits.loaded first");
        }
        return out;
    }

    @Test
    void testsReachStatesThroughTheSystems() throws IOException
    {
        none(sources().stream().flatMap(s -> bypassedSystems(s).stream()).collect(Collectors.toList()));
    }

    /** Sources that build worlds of their own or measure, not shared-world tests: the performance tools, the crash harness, and the codec checks. */
    private static boolean ownWorld(Source source)
    {
        return CRASH_HARNESS.contains(source.name()) || FIXTURES_AND_HELPERS.contains(source.name()) || source.name().startsWith("Perf") || source.name().equals("SpaceGridClientGameTest") || source.name().equals("PerformanceGameTest") || source.name().equals("ProtocolBoundaryGameTest");
    }

    /** The side of a test's square of ground (TestPlaces.GROUND): a fixed offset this long from a test's place is another test's place. */
    private static final int SQUARE = 1024;

    private static final Pattern LITERAL_PLACE = Pattern.compile("new (?:net\\.minecraft\\.core\\.)?BlockPos\\((-?\\d{3,})\\s*[+,]|new (?:net\\.minecraft\\.core\\.)?BlockPos\\(-?\\d+,\\s*-?\\d+,\\s*(-?\\d{3,})\\)");

    /**
     * A world position a test chose itself. Tests share one world: places in space come from the game's own reservation (TestPlaces.space, the one launches
     * and station builds use), ground from TestPlaces.ground, scene points from TestPlaces.scene in the test's lane. A small offset inside the test's own
     * plot (ctx.absolutePos of a few blocks) is the framework's placement and passes, and so does a vector (a variable named delta or offset). A fixed offset of
     * a whole square of ground or more along x or z from a place the test was given is another test's place: the combat test built its target 8192 blocks east
     * of its square and its isolated hull 8192 beyond, on the squares eight and sixteen along, and the flight test given the sixteenth flew a ship sixty times
     * its weight (release CI, December 14).
     */
    static List<String> literalPlaces(Source source)
    {
        // A graphical test has a world of its own, and the multiplayer test a dedicated server of its own; the shared world is the server tests'.
        if (ownWorld(source) || source.name().equals("TestPlaces") || source.name().equals("LocalMultiplayerTest") || source.text().contains("implements FabricClientGameTest"))
            return List.of();
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++)
        {
            // A vector is no place: a delta or an offset between two places.
            if (lines[i].matches("\\s*var (delta|offset)\\w* = new BlockPos\\(.*"))
                continue;
            var m = LITERAL_PLACE.matcher(lines[i]);
            if (m.find())
                out.add(source.name() + ":" + (i + 1) + ": a world position chosen by the test: " + lines[i].strip() + "; take it from TestPlaces");
            else if (longOffset(lines[i]))
                out.add(source.name() + ":" + (i + 1) + ": a place " + SQUARE + " blocks or more from the test's own, on another test's ground: " + lines[i].strip() + "; take another place from TestPlaces");
        }
        return out;
    }

    /** A vessel's address written out in a test: a record's {@code localSpace}, or the address a station is queued at. */
    private static final Pattern WRITTEN_ADDRESS = Pattern.compile("putString\\(\"localSpace\",\\s*\"([^\"]*)\"|StationBuilds\\.queue(?:Ambient)?\\([^,]+,[^,]+,[^,]+,\\s*\"([^\"]*)\"");
    /** The addresses the game has (LocalSpaces.known): Sol's worlds, the bodies of other systems and the features. */
    private static final Pattern REAL_ADDRESS = Pattern.compile("sol_[a-z0-9_]+|sys_[a-z]_[0-9]+(_[a-z])?|feature_[a-z]");

    /**
     * An address no place of the game has. Every helm in space lists the public stations of every place and asks each one's star system, and a station a
     * test queued at "test_site_leftovers" had none: the helm tests running beside it failed to open (release check, December 14). Use a real place
     * (LocalSpaces.HOME, a planet's id) and keep the vessel apart by its scene point (TestPlaces.farScene).
     */
    static List<String> madeUpAddresses(Source source)
    {
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++)
        {
            var m = WRITTEN_ADDRESS.matcher(lines[i]);
            while (m.find())
            {
                String address = m.group(1) != null ? m.group(1) : m.group(2);
                if (!REAL_ADDRESS.matcher(address).matches())
                    out.add(source.name() + ":" + (i + 1) + ": puts a vessel at \"" + address + "\", a place the game does not have; use a real place such as LocalSpaces.HOME");
            }
        }
        return out;
    }

    /** True if the line offsets a place by a whole square of ground or more along x or z. */
    static boolean longOffset(String line)
    {
        var call = Pattern.compile("\\.offset\\(").matcher(line);
        while (call.find())
        {
            int open = call.end() - 1;
            int close = closing(line, open, '(', ')');
            if (close < 0)
                continue;
            var parts = line.substring(open + 1, close).split(",");
            if (parts.length != 3)
                continue;
            for (var part : new String[]{parts[0], parts[2]})
                if (part.strip().matches("-?\\d+") && Math.abs(Long.parseLong(part.strip())) >= SQUARE)
                    return true;
        }
        return false;
    }

    /** What the systems own, and the one place a test may reach it. */
    private record Owned(Pattern use, Set<String> owners, String instead)
    {}

    private static final List<Owned> OWNED = List.of(new Owned(Pattern.compile("putDouble\\(\"sim[XYZ]\""), Set.of("TestPlaces"), "place it with TestPlaces.scene, sceneAt or sceneXZ (SceneService.setPose)"), new Owned(Pattern.compile("putString\\(\"state\",\\s*\"(CLAMPED|CONNECTING|UNDOCKING|SEPARATING|APPROACHING|ALIGNING|WAITING_CONSENT|EMERGENCY_BACKOFF)\""), Set.of("DockingFixtures"), "reach it through a request (DockingFixtures.atBerth) or say it is a starting stage with DockingFixtures.stage"), new Owned(Pattern.compile("\\.setChunkForced\\("), Set.of("TestWaits", "LocalMultiplayerTest"), "hold it with TestWaits.hold or forced, which the queue lets go when the test is done"), new Owned(Pattern.compile("\\.ships\\(\\)\\s*\\.(add|remove|removeIf)\\("), Set.of("TestVessels"), "add or remove the record with TestVessels, which tells the store it changed"), new Owned(Pattern.compile("ShipSystems\\.tick\\(|\\btickMotion\\("), Set.of(), "step it with ShipSystems.stepNow or DockingManeuver.stepNow, which the system's own tick then passes over"), new Owned(Pattern.compile("putString\\(\"state\",\\s*\"(skipped|planned|building|built|no_site|none)\""), Set.of(), "a hab's or a village port's state is the game's: reach it through NaturalHabs (consider, begin and the build it starts) or VillagePorts.consider, never by writing the record (a hab site one test marked skipped was skipped for every test on that planet)"));

    /**
     * A test doing the work of a system itself: writing a vessel's scene position, a dock's stage, a forced chunk or a record list by hand, or stepping a
     * system's tick while the system steps it too. Each has one entry point a test uses instead.
     */
    static List<String> bypassedSystems(Source source)
    {
        if (ownWorld(source))
            return List.of();
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (var owned : OWNED)
        {
            if (owned.owners().contains(source.name()))
                continue;
            for (int i = 0; i < lines.length; i++)
                if (owned.use().matcher(lines[i]).find())
                    out.add(source.name() + ":" + (i + 1) + ": " + lines[i].strip() + "; " + owned.instead());
        }
        return out;
    }

    private static final Path GAME = Path.of("src/main/java");
    /**
     * Game code that rolls without a seed, and why the roll cannot decide whether something works. A creative system spawn once tried a few hundred random
     * spots and gave up, so it failed one run in twenty though there was room (December 6): luck that decides an outcome makes a test fail at random and
     * cannot be run again the same way.
     */
    private static final Map<String, String> UNSEEDED = Map.of("CreativeSpawns", "a creative spawn's seed picks which system or encounter is made; where a system goes is found by looking at every clear spot", "JourneyService", "a journey signal's nonce only names the signal", "ShipSounds", "a sound's id only names the sound to the clients");
    private static final Pattern UNSEEDED_ROLL = Pattern.compile("new Random\\(\\)|Math\\.random\\(|ThreadLocalRandom");

    /** A roll without a seed in game code that is not listed with the reason luck cannot decide anything there. */
    static List<String> unseededRolls(Source source)
    {
        if (UNSEEDED.containsKey(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        var lines = source.text().split("\n", -1);
        for (int i = 0; i < lines.length; i++)
            if (UNSEEDED_ROLL.matcher(lines[i]).find())
                out.add(source.name() + ":" + (i + 1) + ": " + lines[i].strip() + "; roll from a seed the world or the record keeps, or list the class in UNSEEDED with why the roll decides nothing");
        return out;
    }

    @Test
    void gameCodeRollsOnlyWhereLuckDecidesNothing() throws IOException
    {
        try (var files = Files.walk(GAME))
        {
            var out = new ArrayList<String>();
            for (var file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
                out.addAll(unseededRolls(new Source(file.getFileName().toString().replace(".java", ""), withoutComments(Files.readString(file)))));
            none(out);
        }
    }

    /**
     * Where the ordinary entity getters are right, and why. {@code getEntitiesOfClass}, {@code getEntities}, {@code getEntity} and {@code getAllEntities} see
     * only visible sections: a chunk loaded this tick stays hidden until its promotion runs later on the main thread. The crash start placed a suit stand and
     * its test found none on a CI runner (the release CI of December 7); recovery's "could not register a restored passenger" and its removal of old copies by
     * id had the same blind spot. Everything else looks with {@code HullEntities.inBox}, {@code byId} or {@code registered}.
     */
    static final Map<String, String> VISIBLE_ONLY = Map.of("HullEntities", "it is the lookup that sees every section, built on the getters", "Weightless", "it sets the float of entities that move this tick; a hidden one cannot move and is set once it ticks", "VanillaHearing", "it muffles a sound an entity is making now, found by its network id, which only a visible entity has", "PerfFarms", "it counts the entities that cost tick time, which are the visible ones");

    static List<String> blindLookups(Source source)
    {
        if (VISIBLE_ONLY.containsKey(source.name()))
            return List.of();
        var out = new ArrayList<String>();
        var call = Pattern.compile("\\.(getEntitiesOfClass|getEntities|getEntity|getAllEntities)\\((?=\\s*[^)\\s])|\\.getAllEntities\\(").matcher(source.text());
        while (call.find())
            out.add(source.name() + ": looks for entities with " + call.group() + " (at character " + call.start() + "), which misses chunks loaded this tick; use HullEntities.inBox, byId or registered, or list the class in VISIBLE_ONLY with why");
        return out;
    }

    @Test
    void entityLookupsSeeEveryLoadedSection() throws IOException
    {
        var out = new ArrayList<String>();
        for (var root : List.of(GAME, TESTS, Path.of("src/review/java")))
            try (var files = Files.walk(root))
            {
                for (var file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
                    out.addAll(blindLookups(new Source(file.getFileName().toString().replace(".java", ""), withoutComments(Files.readString(file)))));
            }
        none(out);
    }

    /**
     * A test that expects a refusal and catches {@code IllegalArgumentException} for it. A request refused because an area is still loading throws
     * {@code NotReady}, which is one: the test passed on the loading and never saw the refusal it was written for, and a wait that took any refusal for
     * loading waited out its five minutes on a real one. Catch {@code NotReady} first (rethrown, or waited for), or catch only {@code NotReady}.
     */
    static List<String> loadingTakenForRefusal(Source source)
    {
        var out = new ArrayList<String>();
        var call = Pattern.compile("catch \\(IllegalArgumentException \\w+\\)").matcher(source.text());
        while (call.find())
        {
            String before = source.text().substring(Math.max(0, call.start() - 400), call.start());
            if (!Pattern.compile("catch \\((com\\.nullandkale\\.nullspace\\.core\\.operations\\.)?NotReady \\w+\\)\\s*\\{[^{}]*\\}\\s*$").matcher(before).find())
                out.add(source.name() + ": catches IllegalArgumentException (at character " + call.start() + ") without catching NotReady first, so a loading refusal passes for the refusal it expects");
        }
        return out;
    }

    @Test
    void testsNeverTakeLoadingForARefusal() throws IOException
    {
        var out = new ArrayList<String>();
        for (var root : List.of(TESTS, Path.of("src/review/java")))
            try (var files = Files.walk(root))
            {
                for (var file : files.filter(f -> f.toString().endsWith(".java")).sorted().toList())
                    out.addAll(loadingTakenForRefusal(new Source(file.getFileName().toString().replace(".java", ""), withoutComments(Files.readString(file)))));
            }
        none(out);
    }

    @Test
    void theRefusalRuleSeesLoadingTakenForARefusal()
    {
        assertEquals(1, loadingTakenForRefusal(new Source("SomeGameTest", withoutComments("void f() {\n    try\n    {\n        g();\n    }\n    catch (IllegalArgumentException expected)\n    {\n    }\n}"))).size());
        assertEquals(0, loadingTakenForRefusal(new Source("SomeGameTest", withoutComments("void f() {\n    try\n    {\n        g();\n    }\n    catch (com.nullandkale.nullspace.core.operations.NotReady loading)\n    {\n        throw loading;\n    }\n    catch (IllegalArgumentException expected)\n    {\n    }\n}"))).size());
    }

    @Test
    void theLookupRuleSeesBlindLookups()
    {
        assertEquals(1, blindLookups(new Source("StartSupplies", withoutComments("void f() {\n    level.getEntitiesOfClass(ItemFrame.class, box);\n}"))).size());
        assertEquals(1, blindLookups(new Source("StartSupplies", withoutComments("void f() {\n    level.getEntities(null, box).isEmpty();\n}"))).size());
        assertEquals(1, blindLookups(new Source("TransferRecovery", withoutComments("void f() {\n    var e = level.getEntity(id);\n}"))).size());
        assertEquals(1, blindLookups(new Source("Something", withoutComments("void f() {\n    for (var e : level.getAllEntities()) {}\n}"))).size());
        assertEquals(0, blindLookups(new Source("Something", withoutComments("void f() {\n    var e = hit.getEntity();\n    section.getEntities();\n}"))).size());
        assertEquals(0, blindLookups(new Source("StartSupplies", withoutComments("void f() {\n    HullEntities.inBox(level, ItemFrame.class, box);\n    HullEntities.byId(level, id);\n}"))).size());
        assertEquals(0, blindLookups(new Source("Weightless", withoutComments("void f() {\n    level.getAllEntities();\n}"))).size());
    }

    /**
     * Server-wide state a test cannot own: how many ships or computers the server holds, which chunks are loaded, which journals are unresolved. Other tests
     * and the game change it between any two ticks and inside any server-wide call (a ship's docking list loads the hull of every vessel near it), so a test
     * that counted it, or saw a chunk cold in one tick and judged it in a later one, failed only when the wrong test ran beside it: the release CI of 0.10.2.
     * Find this test's own records by id or owner ({@code ComputerService.running} for a computer), judge what its own code asks to load with
     * {@code ChunkRequests.whoLoads}, and act only on what the test made.
     */
    private static final Pattern SERVER_WIDE = Pattern.compile("\\.ships\\(\\)\\.size\\(\\)|usage\\([^)]*\\)\\.machines\\(\\)|UnresolvedJournals\\.all\\([^;]*startsWith\\(");
    /** A server level's loaded chunks; a client's own level (a graphical test waiting for its view to load) is its own. */
    private static final Pattern LOADED_CHUNK = Pattern.compile("\\.hasChunkAt\\(|\\.hasChunk\\(");
    /** Tests that read server-wide state on purpose, each with why. */
    private static final Map<String, String> SERVER_WIDE_READERS = Map.of("ComputerServiceBoundaryGameTest", "tests the server-wide limit of 256 computers; every count is read within the test's one tick", "PadLifecycleGameTest", "its pad stands on a ground square of its own that only the pad's own inspection reaches, and the check follows that operation", "HabGalleryGameTest", "waits for its own hab's chunks to unload after releasing its own holds; the hab stands on its own ground");

    static List<String> serverWideReads(Source source)
    {
        var out = new ArrayList<String>();
        if (SERVER_WIDE_READERS.containsKey(source.name()) || source.name().startsWith("Perf") || FIXTURES_AND_HELPERS.contains(source.name()))
            return out;
        var call = SERVER_WIDE.matcher(source.text());
        while (call.find())
            out.add(source.name() + ": reads server-wide state (" + call.group() + " at character " + call.start() + ") that other tests change; find this test's own records by id or owner");
        boolean client = source.name().contains("Client") || source.name().contains("Multiplayer");
        var loaded = LOADED_CHUNK.matcher(source.text());
        while (!client && loaded.find())
            out.add(source.name() + ": judges which chunks are loaded (" + loaded.group() + " at character " + loaded.start() + "), which other tests change between ticks; judge what the call asks to load with ChunkRequests.whoLoads");
        return out;
    }

    @Test
    void testsJudgeOnlyWhatTheyOwn() throws IOException
    {
        none(sources().stream().flatMap(s -> serverWideReads(s).stream()).collect(Collectors.toList()));
    }

    /**
     * A player made under a name of the test's choosing. The game keeps crews by player name (a team's members are names), and every vanilla mock player was
     * "test-mock-player", so one test's mock player was in the crew another test's had made. Vanilla mock players are given names of their own on the test
     * server (GameTestMockPlayerNameMixin); a test that builds a player takes its profile from {@code TestPlayers.profile}, which adds a number no other
     * player on the server has.
     */
    private static final Pattern OWN_PROFILE = Pattern.compile("new\\s+(com\\.mojang\\.authlib\\.)?GameProfile\\(");

    static List<String> chosenPlayerNames(Source source)
    {
        var out = new ArrayList<String>();
        if (source.name().equals("TestPlayers"))
            return out;
        var made = OWN_PROFILE.matcher(source.text());
        while (made.find())
            out.add(source.name() + ": makes a player profile itself (at character " + made.start() + "), whose name another test's player may have; take it from TestPlayers.profile");
        return out;
    }

    @Test
    void everyPlayerATestMakesHasANameOfItsOwn() throws IOException
    {
        none(sources().stream().flatMap(s -> chosenPlayerNames(s).stream()).collect(Collectors.toList()));
    }

    @Test
    void theNameRuleSeesChosenNames()
    {
        assertEquals(1, chosenPlayerNames(new Source("SomeGameTest", withoutComments("void f() {\n    var cookie = CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(UUID.randomUUID(), \"visitor\"), false);\n}"))).size());
        assertEquals(1, chosenPlayerNames(new Source("SomeGameTest", withoutComments("void f() {\n    var profile = new GameProfile(id, name);\n}"))).size());
        assertEquals(0, chosenPlayerNames(new Source("SomeGameTest", withoutComments("void f() {\n    var cookie = CommonListenerCookie.createInitial(TestPlayers.profile(\"visitor\"), false);\n}"))).size());
    }

    @Test
    void theOwnershipRuleSeesServerWideReads()
    {
        assertEquals(1, serverWideReads(new Source("SomeGameTest", withoutComments("void f() {\n    int before = WorldStore.get(server).ships().size();\n}"))).size());
        assertEquals(1, serverWideReads(new Source("SomeGameTest", withoutComments("void f() {\n    ctx.assertTrue(ComputerService.usage(server).machines() == 2, \"x\");\n}"))).size());
        assertEquals(1, serverWideReads(new Source("SomeGameTest", withoutComments("void f() {\n    boolean cold = !level.hasChunkAt(corner);\n}"))).size());
        assertEquals(1, serverWideReads(new Source("SomeGameTest", withoutComments("void f() {\n    UnresolvedJournals.all(server).stream().filter(e -> e.ships().stream().anyMatch(s -> s.startsWith(\"ship-\")));\n}"))).size());
        assertEquals(0, serverWideReads(new Source("SomeClientGameTest", withoutComments("void f() {\n    ClientWaits.waitFor(context, c -> c.level.hasChunkAt(base));\n}"))).size());
        assertEquals(0, serverWideReads(new Source("SomeGameTest", withoutComments("void f() {\n    ctx.assertTrue(ChunkRequests.whoLoads(corner, () -> ComputerService.flush(server)).isEmpty(), \"x\");\n}"))).size());
    }

    // The rules above are only worth their name while they find what they are for.

    @Test
    void theCleanupRuleSeesSharedResets()
    {
        assertEquals(1, sharedResetsInCleanup(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.onFinish(ctx, () ->\n    {\n        ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);\n    });\n}"))).size());
        assertEquals(1, sharedResetsInCleanup(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.onFinish(ctx, () -> WorldStore.get(server).reload());\n}"))).size());
        assertEquals(0, sharedResetsInCleanup(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.onFinish(ctx, () -> server.getPlayerList().remove(player));\n    ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);\n}"))).size());
    }

    @Test
    void theTeleportRuleSeesUnawaitedTeleports()
    {
        String moved = "void f(ClientGameTestContext c) {\n    world.getServer().runOnServer(server ->\n    {\n        p.teleportTo(level, 1, 2, 3, Set.of(), 0, 0, true);\n    });\n";
        assertEquals(1, unawaitedTeleports(new Source("SomeClientGameTest", withoutComments(moved + "    c.getInput().lookAt(pos);\n}"))).size());
        assertEquals(0, unawaitedTeleports(new Source("SomeClientGameTest", withoutComments(moved + "    ClientWaits.teleported(world);\n    c.getInput().lookAt(pos);\n}"))).size());
        assertEquals(0, unawaitedTeleports(new Source("SomeClientGameTest", withoutComments(moved + "    ClientWaits.arrived(c, world);\n    c.takeScreenshot(\"x\");\n}"))).size());
        assertEquals(1, unawaitedTeleports(new Source("SomeClientGameTest", withoutComments("void f(ClientGameTestContext c) {\n    world.getServer().runOnServer(server -> p.teleportTo(1, 2, 3));\n    c.takeScreenshot(\"x\");\n}"))).size());
        assertEquals(0, unawaitedTeleports(new Source("SomeGameTest", withoutComments("void f(GameTestHelper ctx) {\n    p.teleportTo(1, 2, 3);\n}"))).size());
    }

    @Test
    void theCountedWaitRuleSeesCounts()
    {
        assertEquals(1, countedWaits(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.until(ctx, () -> server.getTickCount() - start >= 40, then);\n}"))).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.until(ctx, () -> level.getGameTime() > at + 20, then);\n}"))).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", withoutComments("private static void waitUntil(GameTestHelper ctx, BooleanSupplier done, int ticks, Runnable then)\n{\n    if (ticks <= 0) { ctx.fail(\"never\"); return; }\n    TestWaits.loaded(ctx, () -> waitUntil(ctx, done, ticks - 1, then));\n}"))).size());
        assertEquals(1, countedWaits(new Source("PerfThing", withoutComments("void f() {\n    if (++quietTicks[0] < 40) return;\n}"))).size());
        assertEquals(1, countedWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    for (int tick = 0; tick < 3200 && landed < 4; tick += 2)\n    {\n        ClientWaits.forTime(c, 2, \"a frame\");\n    }\n}"))).size());
        assertEquals(0, countedWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    for (int tick = 0; tick < 3200 && landed < 4; tick += 2)\n    {\n        ClientWaits.timeline(c, 2, \"the next frame of the fall\");\n    }\n}"))).size());
        assertEquals(0, countedWaits(new Source("SomeGameTest", withoutComments("void f(int ticks) {\n    for (int i = 0; i < ticks; i++)\n        ShipSystems.stepNow(level, ship);\n}"))).size());
        assertEquals(0, countedWaits(new Source("SomeGameTest", withoutComments("void f() {\n    TestWaits.until(ctx, () -> server.getTickCount() > before, then);\n}"))).size());
    }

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
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments(within.replace("        TravelService.transfer(a, b, c, d);\n", "        TestWaits.loaded(ctx, () -> TravelService.transfer(a, b, c, d));\n")))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    WorldStore.writeObserver = progress -> count[0]++;\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.failureInjector = stage -> {};\n    ctx.runAfterDelay(5, () -> {});\n}"))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    level.noSave = true;\n    ctx.runAfterDelay(5, () -> level.noSave = false);\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeClientGameTest", withoutComments("void f() {\n    WorldStore.writeObserver = progress -> count[0]++;\n}"))).size());
        assertEquals(1, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    Claims.enable(server, true);\n    ctx.runAfterDelay(1000, () -> Claims.enable(server, false));\n}"))).size());
        assertEquals(0, hooksHeldAcrossWaits(new Source("SomeGameTest", withoutComments("void f() {\n    Claims.enable(server, true);\n    try\n    {\n        claimed = Claims.claim(p, found);\n    }\n    finally\n    {\n        Claims.enable(server, false);\n    }\n}"))).size());

        var waits = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    ctx.runAfterDelay(10, () -> {});\n}"));
        assertEquals(1, fixedWaits(waits).size());
        var polls = new Source("SomeGameTest", withoutComments("void f() {\n    TravelService.transfer(a, b, c, d);\n    TestWaits.loaded(ctx, () -> {});\n}"));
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

        String tight = "@GameTest(maxTicks = 100)\npublic void waits(GameTestHelper ctx)\n{\n    TestWaits.afterTicks(ctx, 10, \"a countdown\", () -> TestWaits.until(ctx, () -> ready, () -> {}));\n}";
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(tight))).size());
        assertEquals(0, tightBudgets(new Source("SomeGameTest", withoutComments(tight.replace("maxTicks = 100", "maxTicks = 310")))).size());
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(tight.replace("(maxTicks = 100)", "")))).size());
        var noHolds = tight.replace("TestWaits.until(ctx, () -> ready, () -> {})", "{}");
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
        assertEquals(1, countedWaits(new Source("SomeGameTest", "void w() {\n    if (++tries[0] > 160)\n        ctx.fail(\"never came\");\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", "void w() {\n    if (++ticks[0] < 20)\n        return;\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", "void w() {\n    if (++ticks[0] == 3190)\n        ctx.fail(\"stuck\");\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", "void w() {\n    else if (ctx.getTick() > 1000)\n        ctx.fail(\"never\");\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int wait = 0; wait < 60 && found == 0; wait++)\n        ClientWaits.forTime(c, 20, \"a look\");\n}")).size());
        assertEquals(0, countedWaits(new Source("SomeGameTest", "void w() {\n    for (int tick = 0; tick < 7; tick++)\n        creeper.tick();\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeGameTest", "void w() {\n    if (!air && (waited[0] += 10) < 400)\n        again();\n}")).size());
        assertEquals(0, countedWaits(new Source("SomeGameTest", "void w() {\n    ctx.assertTrue(ticks[0] >= 360 && ticks[0] <= 460, \"death in about 20 s\");\n}")).size());
        assertEquals(0, countedWaits(new Source("SkyFallClientGameTest", "void w() {\n    for (int tick = 0; tick < 3200 && landed < 4; tick += 2)\n        frame();\n}")).size());
        assertEquals(1, countedWaits(new Source("ClientWaits", "void w() {\n    for (int minute = 1;; minute++)\n        try {\n            ClientGameTestImpl.waitForWorldLoad(c);\n            break;\n        } catch (AssertionError e) {\n            if (minute >= MINUTES)\n                throw e;\n        }\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int i = 0; i < 200 && covers() == 0; i++)\n        ClientWaits.waitFor(c, mc -> covers() > 0, 400);\n}")).size());
        assertEquals(1, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int i = 0; i < 30; i++) {\n        ClientWaits.forTime(c, 20, \"a look\");\n        if (found())\n            break;\n    }\n}")).size());
        assertEquals(0, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int i = 0; i < shots.size(); i++) {\n        place(i);\n        ClientWaits.forTime(c, 80, \"the shot\");\n        c.takeScreenshot(\"s\" + i);\n    }\n}")).size());
        assertEquals(0, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int n = 0; n < 3; n++) {\n        server.runOnServer(s -> {\n            if (s == null)\n                return;\n        });\n        ClientWaits.chunksRendered(c);\n    }\n}")).size());
        assertEquals(0, countedWaits(new Source("SomeClientGameTest", "void w() {\n    for (int x = 0; x < 4; x++)\n        for (int z = 0; z < 4; z++) {\n            look(x, z);\n        }\n    ClientWaits.rendered(c);\n    return;\n}")).size());
        assertEquals(0, waitsThatCarryOnWithout(new Source("SomeGameTest", withoutComments("void w() {\n    if (distance < 384 || distance > 1280)\n        continue;\n    if (count < 8 || count > 300)\n        ctx.fail(\"out of range\");\n}"))).size());
        String untilBudget = "@GameTest(maxTicks = 100)\npublic void waits(GameTestHelper ctx)\n{\n    TestWaits.until(ctx, () -> ready, () -> {});\n}";
        assertEquals(1, tightBudgets(new Source("SomeGameTest", withoutComments(untilBudget))).size());
        assertEquals(0, tightBudgets(new Source("SomeGameTest", withoutComments(untilBudget.replace("maxTicks = 100", "maxTicks = 300")))).size());

        assertEquals(1, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var world = c.worldBuilder().create())\n    {\n    }\n}"))).size());
        assertEquals(0, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var world = ClientWaits.world(c))\n    {\n    }\n}"))).size());
        assertEquals(0, directWorlds(new Source("SomeClientGameTest", withoutComments("void f() {\n    try (var server = c.worldBuilder().createServer(properties))\n    {\n    }\n}"))).size());
        String delivery = "@GameTest(maxTicks = 300)\npublic void delivers(GameTestHelper ctx)\n{\n    ctx.runAtTickTime(25, () -> ShipYardService.deliver(player, beacon, \"rivet_bolt\"));\n}";
        assertEquals(1, deliveriesWithoutLoading(new Source("SomeGameTest", withoutComments(delivery))).size());
        assertEquals(0, deliveriesWithoutLoading(new Source("SomeGameTest", withoutComments(delivery.replace("ctx.runAtTickTime(25, () ->", "TestWaits.loaded(ctx, level, pad, () ->")))).size());
        assertEquals(1, unpacedTickLoops(new Source("SomeGameTest", withoutComments("void f() {\n    ctx.onEachTick(() -> step());\n}"))).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "var a = StationGameTest.fixtureAt(ctx, level, new BlockPos(1600000, 96, 1600000), true);")).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "var base = ctx.absolutePos(new BlockPos(640, 64, 640));")).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "var at = new BlockPos(3000 + tested * 64, 150, 3000);")).size());
        assertEquals(0, literalPlaces(new Source("AGameTest", "var at = ctx.absolutePos(new BlockPos(2, 2, 2));")).size());
        assertEquals(0, literalPlaces(new Source("AGameTest", "var delta = new BlockPos(4000, 70, 0);")).size());
        assertEquals(0, literalPlaces(new Source("PerfWorld", "var origin = new BlockPos(4096, 96, 4096);")).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "var target = base.offset(8192, 0, 0);")).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "former.putLong(\"base\", base.offset(4096, 0, 4096).asLong());")).size());
        assertEquals(1, literalPlaces(new Source("AGameTest", "var base = f.base.offset(0, 0, -1024);")).size());
        assertEquals(0, literalPlaces(new Source("AGameTest", "var at = TestPlaces.ground(ctx, 100).offset(500, 0, 500);")).size());
        assertEquals(0, literalPlaces(new Source("AGameTest", "var top = base.offset(0, 1024, 0);")).size());
        assertEquals(1, madeUpAddresses(new Source("AGameTest", "var v = StationBuilds.queueAmbient(server, id, \"Leftovers test\", \"test_site_leftovers\", at, plan, metadata);")).size());
        assertEquals(1, madeUpAddresses(new Source("AGameTest", "ship.putString(\"localSpace\", \"nowhere\");")).size());
        assertEquals(0, madeUpAddresses(new Source("AGameTest", "ship.putString(\"localSpace\", \"sol_luna\");")).size());
        assertEquals(0, madeUpAddresses(new Source("AGameTest", "var v = StationBuilds.queue(server, id, \"Saved station\", \"sol_luna\", Vec3.ZERO, \"\", plan, false);")).size());
        assertEquals(0, madeUpAddresses(new Source("AGameTest", "var v = StationBuilds.queueAmbient(server, id, \"Platform\", LocalSpaces.HOME, at, plan, metadata);")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "ship.putDouble(\"simX\", 40);")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "dock.putString(\"state\", \"CLAMPED\");")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "level.setChunkForced(x, z, true);")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "WorldStore.get(server).ships().add(s);")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "ShipSystems.tick(level, ship);")).size());
        assertEquals(0, bypassedSystems(new Source("DockingFixtures", "dock.putString(\"state\", \"CLAMPED\");")).size());
        assertEquals(1, bypassedSystems(new Source("AGameTest", "record.putString(\"state\", \"skipped\");")).size());
        assertEquals(0, bypassedSystems(new Source("AGameTest", "dock.putString(\"state\", \"IDLE\");")).size());
        String piloted = "void f(ClientGameTestContext c) {\n    ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ShipPilotScreen);\n    c.runOnClient(mc -> mc.gui.screen().onClose());\n";
        assertEquals(1, unawaitedViewCloses(new Source("SomeClientGameTest", withoutComments(piloted + "    world.getServer().runOnServer(server -> ShipService.open(p, helm, \"Ready\"));\n    ClientWaits.terminal(c);\n}"))).size());
        assertEquals(0, unawaitedViewCloses(new Source("SomeClientGameTest", withoutComments(piloted + "    ClientWaits.returnedToControls(c);\n}"))).size());
        assertEquals(0, unawaitedViewCloses(new Source("SomeClientGameTest", withoutComments("void f(ClientGameTestContext c) {\n    c.runOnClient(mc -> mc.gui.screen().onClose());\n    ClientWaits.terminal(c);\n}"))).size());
        String holding = "@GameTest(maxTicks = 400)\npublic void drops(GameTestHelper ctx)\n{\n    var f = new ShipStorageGameTest.Fixture(ctx, 1);\n";
        assertEquals(1, entitiesBeforeLoading(new Source("SomeGameTest", withoutComments(holding + "    space.addFreshEntity(item);\n}"))).size());
        assertEquals(0, entitiesBeforeLoading(new Source("SomeGameTest", withoutComments(holding + "    TestWaits.loaded(ctx, () -> space.addFreshEntity(item));\n}"))).size());
        assertEquals(0, entitiesBeforeLoading(new Source("SomeGameTest", withoutComments("@GameTest\npublic void plot(GameTestHelper ctx)\n{\n    ctx.getLevel().addFreshEntity(item);\n}"))).size());
        assertEquals(0, entitiesBeforeLoading(new Source("SomeGameTest", withoutComments("@GameTest\npublic void first(GameTestHelper ctx)\n{\n    level.addFreshEntity(cow);\n    TestWaits.hold(ctx, level, 0, 0);\n    TestWaits.launchSlot(ctx, slot -> {});\n}"))).size());
        assertEquals(1, unseededRolls(new Source("SomeService", "long seed = new Random().nextLong();")).size());
        assertEquals(1, unseededRolls(new Source("SomeService", "int pick = ThreadLocalRandom.current().nextInt(4);")).size());
        assertEquals(0, unseededRolls(new Source("SomeService", "var random = new Random(seed ^ 7);")).size());
        assertEquals(0, unseededRolls(new Source("ShipSounds", "long id = ThreadLocalRandom.current().nextLong();")).size());
        assertEquals(0, bypassedSystems(new Source("AGameTest", "ShipSystems.stepNow(level, ship);")).size());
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
