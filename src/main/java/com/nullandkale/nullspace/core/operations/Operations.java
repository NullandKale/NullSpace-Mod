package com.nullandkale.nullspace.core.operations;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.Jitter;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import net.minecraft.server.MinecraftServer;

/**
 * The one scheduler for work that takes more than one tick (docs/design/operations.md). Each tick it steps every unfinished operation of each kind,
 * in the order they started and higher priority first, until the kind's turns for the tick are used; an operation that is only waiting uses no turn.
 * What depends on an operation attaches to it with {@link #whenFinished} or {@link #whenPhase} and runs the moment it gets there.
 */
public final class Operations
{
    private static final List<OperationKind<?>> KINDS = new ArrayList<>();
    private static final EnumSet<ServerContext.Phase> SCHEDULED = EnumSet.noneOf(ServerContext.Phase.class);
    /** The live operations of a server (docs/design/lifecycle.md): rebuilt from the saved records when it starts, dropped when it stops. */
    private static final ServerSystem<Live> SYSTEM = ServerSystems.register(ServerSystem.holding("operations", server -> new Live())).onStarted(server ->
    {
        for (var kind : List.copyOf(KINDS))
            kind.restore(server);
    });

    /** The live operations of one server. */
    private static final class Live
    {
        final Map<OperationKind<?>, List<Operation>> byKind = new LinkedHashMap<>();
        final Map<String, Operation> unfinished = new HashMap<>();
    }

    /** Adds a kind; its operations are stepped in the kind's tick phase, after the phase's other handlers registered before it. */
    public static synchronized void register(OperationKind<?> kind)
    {
        if (KINDS.stream().anyMatch(k -> k.name().equals(kind.name())))
            throw new IllegalStateException("Operation kind " + kind.name() + " is registered twice");
        KINDS.add(kind);
        // One scheduler system per tick phase that has kinds, so each kind still runs where its old tick ran among the continuous systems.
        if (SCHEDULED.add(kind.phase()))
        {
            var phase = kind.phase();
            ServerSystem.ticking("operations-" + phase.name().toLowerCase(Locale.ROOT), phase, server -> tick(server, phase));
        }
    }

    private static Live live(MinecraftServer server)
    {
        return SYSTEM.state(server);
    }

    private static String key(OperationKind<?> kind, String subject)
    {
        return kind.name() + "\u0000" + subject;
    }

    /** Starts a kind of work on a subject, or returns the unfinished operation of that kind already working on it. */
    public static <J> Operation start(MinecraftServer server, OperationKind<J> kind, String subject, J job)
    {
        return start(server, kind, subject, job, 0);
    }

    /** As {@link #start}, with a priority: a higher one is stepped first within its kind (a player's own build before the world's). */
    public static <J> Operation start(MinecraftServer server, OperationKind<J> kind, String subject, J job, int priority)
    {
        var live = live(server);
        var existing = live.unfinished.get(key(kind, subject));
        if (existing != null && !existing.finished())
        {
            // Starting the same work again returns it. Different work on the same subject (a recall cancelled and asked for again within one tick) replaces
            // it: the old operation would otherwise go on with the old job, and the new one would never be stepped.
            if (Objects.equals(existing.job(), job))
                return existing;
            existing.failed("replaced by a new " + kind.name());
        }
        var operation = new Operation(server, kind, subject, job, server.getTickCount());
        operation.priority = priority;
        var list = live.byKind.computeIfAbsent(kind, k -> new ArrayList<>());
        list.add(operation);
        list.sort(Comparator.comparingInt((Operation o) -> -o.priority).thenComparingLong(o -> o.serial));
        live.unfinished.put(key(kind, subject), operation);
        return operation;
    }

    /** The unfinished operation of a kind on a subject, if there is one. */
    public static Optional<Operation> current(MinecraftServer server, OperationKind<?> kind, String subject)
    {
        var live = SYSTEM.existing(server);
        if (live == null)
            return Optional.empty();
        var operation = live.unfinished.get(key(kind, subject));
        return operation == null || operation.finished() ? Optional.empty() : Optional.of(operation);
    }

    /** Every unfinished operation on a subject, of any kind. */
    public static List<Operation> on(MinecraftServer server, String subject)
    {
        return live(server).unfinished.values().stream().filter(o -> !o.finished() && o.subject().equals(subject)).toList();
    }

    /** The unfinished operations of one kind, in the order they are stepped: for the event that wakes the ones asleep. */
    public static List<Operation> unfinished(MinecraftServer server, OperationKind<?> kind)
    {
        var live = SYSTEM.existing(server);
        if (live == null)
            return List.of();
        return live.byKind.getOrDefault(kind, List.of()).stream().filter(o -> !o.finished()).toList();
    }

    /** Every unfinished operation, for the operations command. */
    public static List<Operation> running(MinecraftServer server)
    {
        return live(server).byKind.values().stream().flatMap(List::stream).filter(o -> !o.finished()).toList();
    }

    /** Where the work running now reports what it needs (see {@link #needs}): the operation being stepped, a request's {@link Needs}, or nowhere. */
    private static Consumer<Operation> needing;

    /**
     * Says that the work running now cannot go on until {@code other} has finished: an area it reads still loading, a save it depends on. Called from an
     * operation's step, that operation waits for {@code other} and is not stepped meanwhile ({@link Operation#await}); called within a request's
     * {@link #collect}, the request learns what to wait for before it runs again. True if {@code other} is already over (or there is none). Server thread
     * only.
     */
    public static boolean needs(Operation other)
    {
        if (other == null || other.finished())
            return true;
        if (needing != null)
            needing.accept(other);
        return false;
    }

    /** What a request needed that was not finished: collected while it is open, by {@link #needs}. */
    public static final class Needs implements AutoCloseable
    {
        private final List<Operation> needed = new ArrayList<>();
        private final Consumer<Operation> outer = needing;

        private Needs()
        {
            // What a request inside another needs, the outer one needs too: a command that waits for its own areas, run by a test or an operation, still
            // tells them what it waits for.
            var forward = outer;
            needing = other ->
            {
                needed.add(other);
                if (forward != null)
                    forward.accept(other);
            };
        }

        /** The operations the request said it needs that have not finished. */
        public List<Operation> needed()
        {
            return needed.stream().filter(o -> !o.finished()).distinct().toList();
        }

        @Override
        public void close()
        {
            needing = outer;
        }
    }

    /** Collects what a request needs, for one that cannot go on yet to run again when it has it (see {@link #whenAllFinished}). */
    public static Needs collect()
    {
        return new Needs();
    }

    /** Runs {@code then} once every one of the operations has finished, done or failed; at once if they all have. */
    public static void whenAllFinished(List<Operation> operations, Runnable then)
    {
        var left = new AtomicInteger(operations.size());
        if (operations.isEmpty())
        {
            then.run();
            return;
        }
        for (var operation : operations)
            operation.whenFinished(finished ->
            {
                if (left.decrementAndGet() == 0)
                    then.run();
            });
    }

    /** Runs {@code then} when the operation is done or failed; at once if it already is. */
    public static void whenFinished(Operation operation, Consumer<Operation> then)
    {
        operation.whenFinished(then);
    }

    /** Runs {@code then} when the operation passes a phase; at once if it already has. Never, if it finishes without passing it. */
    public static void whenPhase(Operation operation, String phase, Consumer<Operation> then)
    {
        operation.whenPhase(phase, then);
    }

    static void tick(MinecraftServer server, ServerContext.Phase phase)
    {
        var live = live(server);
        for (var kind : List.copyOf(KINDS))
            if (kind.phase() == phase)
                step(server, live, kind);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void step(MinecraftServer server, Live live, OperationKind kind)
    {
        var list = live.byKind.get(kind);
        if (list == null || list.isEmpty())
            return;
        int turns = kind.turns();
        for (var operation : List.copyOf(list))
        {
            if (!operation.finished() && kind.gone(server, operation, operation.job()))
                operation.failed("its work is gone");
            if (operation.finished())
            {
                drop(live, list, operation);
                continue;
            }
            // Asleep until an event, or waiting for work it started: passed over, using no turn, until that ends.
            if (turns <= 0 || operation.held())
                continue;
            // Jitter mode (a focused test run that shakes out hidden timing): now and then an operation is held back a tick, as a busy server would.
            if (Jitter.skip())
                continue;
            OperationKind.Step result;
            // What the step needs that is not finished (an area loading, a save), it waits for: see needs().
            var outer = needing;
            needing = operation::await;
            try
            {
                result = kind.step(server, operation, operation.job());
            }
            catch (RuntimeException failure)
            {
                NullSpace.LOGGER.error("Operation {} failed", operation, failure);
                operation.failed(failure.getMessage() == null ? failure.toString() : failure.getMessage());
                drop(live, list, operation);
                continue;
            }
            finally
            {
                needing = outer;
            }
            switch (result)
            {
                case PROGRESSED -> turns--;
                case FINISHED ->
                {
                    if (!operation.finished())
                        operation.done("done");
                    drop(live, list, operation);
                    turns--;
                }
                case WAITING ->
                    {
                    }
            }
        }
    }

    private static void drop(Live live, List<Operation> list, Operation operation)
    {
        list.remove(operation);
        live.unfinished.remove(key(operation.kind, operation.subject), operation);
    }

    private Operations()
    {
    }
}
