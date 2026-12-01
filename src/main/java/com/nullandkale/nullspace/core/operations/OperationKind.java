package com.nullandkale.nullspace.core.operations;

import com.nullandkale.nullspace.core.ServerContext;

import net.minecraft.server.MinecraftServer;

/**
 * One kind of work that takes more than one tick (docs/design/operations.md). The scheduler calls {@link #step} once a tick for each unfinished
 * operation of the kind, in the order they started (higher priority first), until {@link #turns} of them have made progress. A step that only waits
 * returns {@link Step#WAITING} and uses no turn, so a stalled operation never holds up the others.
 *
 * @param <J> what one operation carries: the kind's own job, or the id it works on
 */
public abstract class OperationKind<J>
{
    public enum Step
    {
        /** It did work this tick: it used one of the kind's turns. */
        PROGRESSED,
        /** It could not go on yet (see the operation's note). */
        WAITING,
        /** It is over: the step has already called done or failed, or it is done now. */
        FINISHED
    }

    private final String name;
    private final ServerContext.Phase phase;
    private final int turns;

    protected OperationKind(String name, ServerContext.Phase phase, int turns)
    {
        this.name = name;
        this.phase = phase;
        this.turns = turns;
    }

    public final String name()
    {
        return name;
    }

    public final ServerContext.Phase phase()
    {
        return phase;
    }

    /** How many operations of this kind may make progress in one tick. */
    public final int turns()
    {
        return turns;
    }

    /** One tick of work. */
    protected abstract Step step(MinecraftServer server, Operation operation, J job);

    /** Starts the unfinished operations the saved records hold, when a server starts: the records are the truth, operations are never saved. */
    protected void restore(MinecraftServer server)
    {
    }

    /** When an operation's work vanished from under it (its record was removed): whether to drop it. Checked each tick before its step. */
    protected boolean gone(MinecraftServer server, Operation operation, J job)
    {
        return false;
    }
}
