package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingFixtures;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestPlayers;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;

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
        TestVessels.add(store, own);
        TestVessels.add(store, boarded);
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
            DockingFixtures.stage(dock, "CLAMPED");
            own.put("dock", dock);
            ctx.assertTrue(LifeSupport.docked(own), "A docked ship's tether is off");
            ctx.succeed();
        }
        finally
        {
            TestVessels.remove(store, own);
            TestVessels.remove(store, boarded);
        }
    }

    /** Whether the player is in the crew list of {@code vessel} (looked up again: the record may be replaced). */
    private static boolean crewOf(MinecraftServer server, CompoundTag vessel, ServerPlayer player)
    {
        var current = WorldStore.get(server).repository().find(vessel.getStringOr("id", ""));
        return current != null && current.getListOrEmpty("crew").stream().anyMatch(t -> ((CompoundTag) t).getStringOr("id", "").equals(player.getUUID().toString()));
    }

    /**
     * A player who arrives inside another vessel beyond the tether (a teleport) becomes its crew, and is not pulled back to the ship they left. In the
     * December 12 playtest a player who teleported to a friend's ship was pulled back to their own each time.
     */
    @GameTest(maxTicks = 400)
    public void aPlayerWhoArrivesInsideAnotherVesselBecomesItsCrew(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.getLevel(TravelService.SPACE);
        var base = TestPlaces.space(server, 96);
        var own = StationGameTest.fixtureAt(ctx, level, base, true);
        var other = StationGameTest.fixtureAt(ctx, level, base.offset(512, 0, 0), true);
        TestWaits.onFinish(ctx, () ->
        {
            StationGameTest.cleanup(level, own);
            StationGameTest.cleanup(level, other);
        });
        var player = TestPlayers.join(ctx, level, "teleporting crew", GameType.CREATIVE);
        var aboard = StationGameTest.boardingPoint(level, own);
        player.teleportTo(level, aboard.x, aboard.y, aboard.z, Set.of(), 0, 0, true);
        TestWaits.until(ctx, () -> crewOf(server, own, player), () ->
        {
            var there = StationGameTest.boardingPoint(level, other);
            ctx.assertTrue(LifeSupport.tetherDistance(own, there) > LifeSupport.TETHER_RANGE, "The other ship is beyond the tether");
            player.teleportTo(level, there.x, there.y, there.z, Set.of(), 0, 0, true);
            TestWaits.until(ctx, () -> crewOf(server, other, player), () ->
            {
                ctx.assertTrue(!crewOf(server, own, player), "They are no longer the crew of the ship they left");
                ctx.assertTrue(player.position().distanceTo(there) < 2, "They stay where they arrived, not pulled back: " + player.position());
                ctx.succeed();
            });
        });
    }
}
