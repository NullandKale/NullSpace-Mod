package com.nullandkale.nullspace.core.operations;

import java.util.*;
import java.util.function.Consumer;

import net.minecraft.server.MinecraftServer;

/**
 * One piece of work that takes more than one tick: a build, a dock, a transfer, an inspection (see docs/design/operations.md). It says what it is
 * waiting for, reports named phases as it passes them, and runs what was attached to it when it finishes. Its kind does the work and keeps the
 * saved records; this object is the live view others wait on.
 */
public final class Operation
{
    public enum State
    {
        WAITING, RUNNING, DONE, FAILED
    }

    private static long next;

    final long serial = next++;
    final MinecraftServer server;
    final OperationKind<?> kind;
    final String subject;
    final Object job;
    final long startedTick;
    int priority;
    private State state = State.WAITING;
    private String note = "queued";
    private String phase = "";
    private long finishedTick = -1;
    private final List<Consumer<Operation>> finished = new ArrayList<>();
    private final Map<String, List<Consumer<Operation>>> phases = new HashMap<>();
    private final Set<String> passed = new HashSet<>();
    /** The operations this one started and waits for: it is not stepped until each has finished. */
    private final List<Operation> awaited = new ArrayList<>();
    /** Asleep until an event wakes it ({@link #sleep}): not stepped meanwhile. */
    private boolean asleep;

    Operation(MinecraftServer server, OperationKind<?> kind, String subject, Object job, long startedTick)
    {
        this.server = server;
        this.kind = kind;
        this.subject = subject;
        this.job = job;
        this.startedTick = startedTick;
    }

    public String kind()
    {
        return kind.name();
    }

    public String subject()
    {
        return subject;
    }

    public State state()
    {
        return state;
    }

    /** What it is waiting for, what it is doing, or why it failed. */
    public String note()
    {
        return note;
    }

    public String phase()
    {
        return phase;
    }

    public boolean finished()
    {
        return state == State.DONE || state == State.FAILED;
    }

    public boolean passed(String name)
    {
        return passed.contains(name);
    }

    /** What it carries: its kind's job. */
    @SuppressWarnings("unchecked")
    public <J> J job()
    {
        return (J) job;
    }

    /**
     * Waits for work this operation started (a dock's join, the save of an arm it built): it is not stepped until {@code other} has finished, done or failed,
     * and its next step sees how that ended in the records. Its note names what it waits for. Waiting for a finished operation does nothing.
     */
    public Operation await(Operation other)
    {
        if (finished() || other == null || other == this || other.finished())
            return this;
        if (!awaited.contains(other))
            awaited.add(other);
        state = State.WAITING;
        note = "waiting for " + other.kind.name() + " " + other.subject;
        return this;
    }

    /**
     * It cannot go on until something happens that an event reports (an area's entities loading): it is not stepped until {@link #wake} is called. The
     * one that sleeps an operation must wake it from that event, or it sleeps for ever.
     */
    public void sleep(String why)
    {
        if (finished())
            return;
        asleep = true;
        state = State.WAITING;
        note = why;
    }

    /** Ends a {@link #sleep}: it is stepped again from the next turn of its kind. */
    public void wake()
    {
        asleep = false;
    }

    public boolean asleep()
    {
        return asleep;
    }

    /** Whether the scheduler passes it over this tick: asleep, or waiting for work it started that is not finished. */
    boolean held()
    {
        awaited.removeIf(Operation::finished);
        return asleep || !awaited.isEmpty();
    }

    /**
     * Whether it waits on something outside the server's ticks: asleep until an event (an area's entities loading on the loader threads), or waiting for an
     * operation that is. A test's tick clock stands still meanwhile (see the test's TestWaits).
     */
    public boolean waitingOffTick()
    {
        if (finished())
            return false;
        if (asleep)
            return true;
        for (var other : awaited())
            if (other.waitingOffTick())
                return true;
        return false;
    }

    /** The unfinished operations it waits for. */
    public List<Operation> awaited()
    {
        awaited.removeIf(Operation::finished);
        return List.copyOf(awaited);
    }

    /** It cannot go on yet: it uses no turn this tick. */
    public void waiting(String why)
    {
        if (finished())
            return;
        state = State.WAITING;
        note = why;
    }

    public void running(String doing)
    {
        if (finished())
            return;
        state = State.RUNNING;
        note = doing;
    }

    /** A named milestone (CLAMPED, COMMITTED): what waits for it runs now. */
    public void phase(String name)
    {
        if (finished())
            return;
        phase = name;
        state = State.RUNNING;
        if (passed.add(name))
            for (var then : List.copyOf(phases.getOrDefault(name, List.of())))
                then.accept(this);
    }

    public void done(String outcome)
    {
        finish(State.DONE, outcome);
    }

    public void failed(String why)
    {
        finish(State.FAILED, why);
    }

    private void finish(State end, String why)
    {
        if (finished())
            return;
        state = end;
        note = why;
        finishedTick = server.getTickCount();
        for (var then : List.copyOf(finished))
            then.accept(this);
        finished.clear();
        phases.clear();
        awaited.clear();
        asleep = false;
    }

    void whenFinished(Consumer<Operation> then)
    {
        if (finished())
            then.accept(this);
        else
            finished.add(then);
    }

    void whenPhase(String name, Consumer<Operation> then)
    {
        if (passed.contains(name))
            then.accept(this);
        else if (!finished())
            phases.computeIfAbsent(name, key -> new ArrayList<>()).add(then);
    }

    public long finishedTick()
    {
        return finishedTick;
    }

    @Override
    public String toString()
    {
        return kind.name() + " " + subject + ": " + state.name().toLowerCase(Locale.ROOT) + (phase.isEmpty() ? "" : " at " + phase) + ", " + note + (asleep ? " (asleep until woken)" : "");
    }
}
