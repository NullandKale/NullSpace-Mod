package com.nullandkale.nullspace.core.operations;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;

import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;

/**
 * Work kept in a saved ship or station record (a course, a journey, a planet approach): an operation exists while the record says the work is active, steps
 * it every {@link #every} ticks, and finishes with the record's outcome once it is not. The record stays the truth: the operation is rebuilt from it when the
 * server starts, and work begun by anything that writes the record is picked up by {@link #begin}. The subject is the record's id.
 */
public abstract class RecordKind extends OperationKind<String>
{
    private final int every;

    protected RecordKind(String name, ServerContext.Phase phase, int every)
    {
        super(name, phase, Integer.MAX_VALUE);
        this.every = every;
    }

    /** Whether the record holds this work, unfinished. */
    protected abstract boolean active(CompoundTag record);

    /** One step of the work, on the record. A blocked step may throw: the kind's {@link #blocked} decides what that means for the record. */
    protected abstract void work(MinecraftServer server, Operation operation, CompoundTag record);

    /** How the work ended, read from the record once it is no longer active: null if it succeeded, or why it did not. */
    protected abstract String failure(MinecraftServer server, CompoundTag record);

    /** The work threw while stepping: mark the record so that it is no longer active (paused, stopped), or rethrow. */
    protected void blocked(MinecraftServer server, CompoundTag record, RuntimeException failure)
    {
        throw failure;
    }

    /** What the operation says while the work runs. */
    protected String doing(CompoundTag record)
    {
        return "running";
    }

    /** Starts the operation for a record that holds this work, or returns the one already running; none if the record holds no such work. */
    public final java.util.Optional<Operation> begin(MinecraftServer server, CompoundTag record)
    {
        if (record == null || !active(record))
            return java.util.Optional.empty();
        String id = record.getStringOr("id", "");
        return java.util.Optional.of(Operations.start(server, this, id, id));
    }

    @Override
    protected final Step step(MinecraftServer server, Operation operation, String id)
    {
        var record = WorldStore.get(server).repository().find(id);
        if (record == null)
        {
            operation.failed("the record is gone");
            return Step.FINISHED;
        }
        if (!active(record))
            return finish(server, operation, record);
        if (server.getTickCount() % every != 0)
            return Step.WAITING;
        try
        {
            work(server, operation, record);
        }
        catch (RuntimeException failure)
        {
            blocked(server, record, failure);
        }
        record = WorldStore.get(server).repository().find(id);
        if (record == null || !active(record))
            return record == null ? gone(operation) : finish(server, operation, record);
        operation.running(doing(record));
        return Step.PROGRESSED;
    }

    private static Step gone(Operation operation)
    {
        operation.failed("the record is gone");
        return Step.FINISHED;
    }

    private Step finish(MinecraftServer server, Operation operation, CompoundTag record)
    {
        String failure = failure(server, record);
        if (failure == null)
            operation.done(doing(record));
        else
            operation.failed(failure);
        return Step.FINISHED;
    }

    @Override
    protected void restore(MinecraftServer server)
    {
        for (var tag : List.copyOf(WorldStore.get(server).ships()))
            begin(server, (CompoundTag) tag);
    }
}
