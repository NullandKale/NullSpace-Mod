package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.core.save.WorldStore;

import java.util.function.Predicate;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;

/**
 * How a test adds and removes vessel records (docs/development/test-hygiene.md): through the store, which is told each time that its records changed, so
 * what reads them by generation (the space occupancy that decides which slots are free, the repository's listeners) sees the change in the same tick. A
 * record written into the list directly was invisible to them until something else changed the store.
 */
public final class TestVessels
{
    public static CompoundTag add(WorldStore store, CompoundTag vessel)
    {
        store.ships().add(vessel);
        store.repository().changed();
        return vessel;
    }

    public static CompoundTag add(MinecraftServer server, CompoundTag vessel)
    {
        return add(WorldStore.get(server), vessel);
    }

    public static boolean remove(WorldStore store, Object vessel)
    {
        boolean removed = store.ships().remove(vessel);
        if (removed)
            store.repository().changed();
        return removed;
    }

    public static boolean remove(MinecraftServer server, Object vessel)
    {
        return remove(WorldStore.get(server), vessel);
    }

    public static boolean removeIf(WorldStore store, Predicate<? super Tag> which)
    {
        boolean removed = store.ships().removeIf(which);
        if (removed)
            store.repository().changed();
        return removed;
    }

    public static boolean removeIf(MinecraftServer server, Predicate<? super Tag> which)
    {
        return removeIf(WorldStore.get(server), which);
    }

    private TestVessels()
    {
    }
}
