package com.nullandkale.nullspace.gameplay.travel;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.Journals;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.StoreRecords;
import com.nullandkale.nullspace.core.save.WorldStore;

import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.function.Supplier;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;

/** One task's metadata changes, committed without forcing a world save. Nested edits share their caller's journal. */
public final class RecordJournal
{
    /** Whether a journal is open on a server right now, so nested edits join it (docs/design/lifecycle.md). */
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<boolean[]> ACTIVE = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("record-journal", server -> new boolean[1]));

    /** A MOVE or BUILD already owns its nested metadata edits. */
    static <T> T withinOperation(MinecraftServer server, Supplier<T> edit)
    {
        var active = ACTIVE.state(server);
        boolean previous = active[0];
        active[0] = true;
        try
        {
            return edit.get();
        }
        finally
        {
            active[0] = previous;
        }
    }

    public static <T> T run(MinecraftServer server, String operation, Supplier<T> edit)
    {
        var active = ACTIVE.state(server);
        if (active[0])
            return edit.get();
        var store = WorldStore.get(server);
        var before = store.before();
        active[0] = true;
        try
        {
            T result = edit.get();
            write(store, operation, before);
            return result;
        }
        catch (java.io.IOException error)
        {
            throw new UncheckedIOException(error);
        }
        finally
        {
            active[0] = false;
        }
    }

    /** A caller that took the store as it was before its edit ({@link WorldStore#before}) commits the edit with it, without nesting another. */
    public static void commit(MinecraftServer server, String operation, CompoundTag before)
    {
        if (ACTIVE.state(server)[0])
            return;
        try
        {
            write(WorldStore.get(server), operation, before);
        }
        catch (java.io.IOException error)
        {
            throw new UncheckedIOException(error);
        }
    }

    private static void write(WorldStore store, String operation, CompoundTag before) throws java.io.IOException
    {
        var entries = StoreRecords.diff(before, store.repository().current());
        if (entries.isEmpty())
            return;
        Path file = null;
        try
        {
            var journal = Journals.create(store.directory, Journals.Kind.RECORD, operation, StoreRecords.shipIds(entries));
            journal.put("records", StoreRecords.encode(entries));
            store.requestSave();
            journal.putLong("saveNumber", store.saveNumberCovering());
            file = Journals.file(store.directory, journal);
            TransferRecovery.checkpoint(file, journal, "COMMITTED");
            TransferRecovery.finish(file, journal, "COMMITTED");
        }
        catch (java.io.IOException | RuntimeException | Error failure)
        {
            boolean committed = false;
            if (file != null && Files.exists(file))
                try
                {
                    committed = WorldStore.read(file).getStringOr("stage", "").equals("COMMITTED");
                }
                catch (java.io.IOException unreadable)
                {
                    failure.addSuppressed(unreadable);
                }
            if (!committed)
                store.repository().apply(entries, false, ShipRepository.Mutation.RECOVERY);
            else
                store.repository().changed();
            throw failure;
        }
        store.repository().changed();
    }

    private RecordJournal()
    {
    }
}
