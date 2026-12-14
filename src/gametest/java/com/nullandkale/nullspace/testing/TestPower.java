package com.nullandkale.nullspace.testing;

import java.util.List;

import net.minecraft.nbt.CompoundTag;

/**
 * How a test cuts a vessel's power now that nothing at the helm limits it (the machine power model): the supply switched off, as the computers' {@code supply off}
 * does, and its batteries emptied, so the pool has nothing to give. {@link #restore} puts both back.
 */
public final class TestPower
{
    /** Cuts the power and returns the energy each battery held, in device order, for {@link #restore}. */
    public static int[] blackout(CompoundTag vessel)
    {
        var system = vessel.getCompoundOrEmpty("systems");
        system.putBoolean("supplyDisabled", true);
        var batteries = batteries(system);
        var held = new int[batteries.size()];
        for (int i = 0; i < held.length; i++)
        {
            held[i] = batteries.get(i).getIntOr("energy", 0);
            batteries.get(i).putInt("energy", 0);
        }
        return held;
    }

    /** Switches the supply back on and refills the batteries to what {@link #blackout} found. */
    public static void restore(CompoundTag vessel, int[] held)
    {
        var system = vessel.getCompoundOrEmpty("systems");
        system.putBoolean("supplyDisabled", false);
        var batteries = batteries(system);
        for (int i = 0; i < Math.min(held.length, batteries.size()); i++)
            batteries.get(i).putInt("energy", held[i]);
    }

    private static List<CompoundTag> batteries(CompoundTag system)
    {
        return system.getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:battery")).toList();
    }

    private TestPower()
    {
    }
}
