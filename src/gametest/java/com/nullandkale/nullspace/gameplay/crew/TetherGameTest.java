package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.core.save.WorldStore;

import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;

/**
 * The tether after the playtest of November 26: it is the player's own ship's, never a vessel they boarded (a boarded freighter's air line held a
 * player's suit until it ran dry), and it is off while that ship is docked. A tethered suit rests at 90% air.
 */
public final class TetherGameTest
{
    private static CompoundTag ship(String id)
    {
        var ship = new CompoundTag();
        ship.putString("id", id);
        ship.put("crew", new ListTag());
        return ship;
    }

    @GameTest
    public void theTetherIsTheOwnShipsAndOffWhileItIsDocked(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var store = WorldStore.get(server);
        var player = ctx.makeMockServerPlayerInLevel();
        var own = ship(UUID.randomUUID().toString());
        var boarded = ship(UUID.randomUUID().toString());
        com.nullandkale.nullspace.testing.TestVessels.add(store, own);
        com.nullandkale.nullspace.testing.TestVessels.add(store, boarded);
        try
        {
            ctx.assertTrue(LifeSupport.home(store, player, own) == own, "A player aboard their own ship breathes from its tether");
            // Boarding another vessel makes the player its crew, with the ship they came from recorded.
            var member = new CompoundTag();
            member.putString("id", player.getUUID().toString());
            member.putString("returnShip", own.getStringOr("id", ""));
            boarded.getListOrEmpty("crew").add(member);
            ctx.assertTrue(LifeSupport.home(store, player, boarded) == own, "Crew of a boarded vessel still breathe from their own ship's tether, never the boarded vessel's");
            ctx.assertTrue(!LifeSupport.docked(own), "A free ship's tether works");
            var dock = new CompoundTag();
            com.nullandkale.nullspace.gameplay.docking.DockingFixtures.stage(dock, "CLAMPED");
            own.put("dock", dock);
            ctx.assertTrue(LifeSupport.docked(own), "A docked ship's tether is off");
            ctx.succeed();
        }
        finally
        {
            com.nullandkale.nullspace.testing.TestVessels.remove(store, own);
            com.nullandkale.nullspace.testing.TestVessels.remove(store, boarded);
        }
    }
}
