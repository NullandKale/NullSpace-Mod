package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.travel.TravelService;

import java.util.ArrayList;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/**
 * The docking destinations list every berth before it is cut to its size, those in the ship's own region first (the release check of November 28): cut
 * while gathering, in save order, a world with many stations left out the newest, and dropping out at a signal's station chose no dock. Four hundred
 * public stations elsewhere, and one here saved after them: the one here is listed.
 */
public final class DockingTargetsGameTest
{
    @GameTest(environment = "nullspace:docking_targets", maxTicks = 100)
    public void aBerthHereIsListedHoweverManyStationsAreElsewhere(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var ships = WorldStore.get(server).ships();
        var added = new ArrayList<CompoundTag>();
        var own = record("test-own", "ship", "docking-targets-here", 0, "");
        added.add(own);
        for (int i = 0; i < 400; i++)
            added.add(record("test-far-" + i, "station", "docking-targets-far", i + 1, "A berth " + i));
        // Saved last and last by name: before the fix the list was full before it was reached.
        var here = record("test-here", "station", "docking-targets-here", 402, "Zz berth here");
        added.add(here);
        ships.addAll(added);
        try
        {
            var player = ctx.makeMockServerPlayerInLevel();
            var choices = DockingTargets.destinations(player, own, true);
            ctx.assertTrue(choices.stream().anyMatch(c -> c.vessel().equals(DockingService.id(here))), "A berth in the ship's own region is listed among " + choices.size() + " choices");
            ctx.assertTrue(choices.getFirst().vessel().equals(DockingService.id(here)), "Berths here come first: " + choices.getFirst().label());
        }
        finally
        {
            ships.removeAll(added);
        }
        ctx.succeed();
    }

    /** A vessel record far out in space, in unloaded chunks, with one docking base when it has a label. */
    private static CompoundTag record(String name, String kind, String region, int index, String berth)
    {
        var s = new CompoundTag();
        s.putString("id", UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString());
        s.putString("kind", kind);
        s.putString("access", "public");
        s.putString("dimension", TravelService.SPACE.identifier().toString());
        s.putString("localSpace", region);
        s.putLong("base", new BlockPos(5_000_000 + index * 64, 100, 5_000_000).asLong());
        s.putInt("width", 32);
        s.putInt("height", 32);
        s.putInt("depth", 32);
        if (!berth.isEmpty())
        {
            var device = new CompoundTag();
            device.putString("type", "nullspace:docking_base");
            device.putLong("position", new BlockPos(1, 1, 1).asLong());
            device.putString("label", berth);
            var devices = new ListTag();
            devices.add(device);
            var systems = new CompoundTag();
            systems.put("devices", devices);
            s.put("systems", systems);
        }
        return s;
    }
}
