package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.ownership.CrewRelease;
import com.nullandkale.nullspace.gameplay.ownership.ShipTitles;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.Turrets;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * Crews, power and claims on player ships (docs/design/crews-and-claims.md). The game tests run on a dedicated server, so claims are on, as on any
 * multiplayer server. Every player here has a name of its own, since the scoreboard keeps a team's members by name.
 */
public final class ClaimsGameTest
{
    private static ServerPlayer player(GameTestHelper ctx, String role)
    {
        var server = ctx.getLevel().getServer();
        String name = (role + UUID.randomUUID().toString().replace("-", "")).substring(0, 14);
        var cookie = net.minecraft.server.network.CommonListenerCookie.createInitial(new com.mojang.authlib.GameProfile(UUID.randomUUID(), name), false);
        var p = new ServerPlayer(server, ctx.getLevel(), cookie.gameProfile(), cookie.clientInformation());
        var connection = new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.SERVERBOUND);
        var channel = new io.netty.channel.embedded.EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, p, cookie);
        TestWaits.onFinish(ctx, () ->
        {
            if (server.getPlayerList().getPlayer(p.getUUID()) == p || p.level().players().contains(p))
                server.getPlayerList().remove(p);
            channel.finishAndReleaseAll();
        });
        p.setGameMode(GameType.SURVIVAL);
        Power.remember(p);
        return p;
    }

    private static CompoundTag ship(GameTestHelper ctx)
    {
        var space = ctx.getLevel().getServer().getLevel(TravelService.SPACE);
        var ship = StationGameTest.fixture(ctx, space, true);
        TestWaits.onFinish(ctx, () -> StationGameTest.cleanup(space, ship));
        return ship;
    }

    private static void aboard(ServerPlayer p, CompoundTag ship)
    {
        var space = p.level().getServer().getLevel(TravelService.SPACE);
        aboard(p, StationGameTest.boardingPoint(space, ship));
    }

    private static void aboard(ServerPlayer p, Vec3 at)
    {
        p.teleportTo(p.level().getServer().getLevel(TravelService.SPACE), at.x, at.y, at.z, Set.of(), 0, 0, true);
    }

    private static void away(ServerPlayer p, CompoundTag ship)
    {
        var space = p.level().getServer().getLevel(TravelService.SPACE);
        var far = WorldStore.bounds(ship).box().getCenter().add(0, 200, 0);
        p.teleportTo(space, far.x, far.y, far.z, Set.of(), 0, 0, true);
    }

    /** A solid block of the ship that is not its controller. */
    private static BlockPos wall(ServerLevel level, CompoundTag ship)
    {
        var controller = WorldStore.pos(ship, "controller");
        for (var at : BlockPos.betweenClosed(WorldStore.bounds(ship).min(), WorldStore.bounds(ship).max()))
            if (!level.getBlockState(at).isAir() && !at.equals(controller))
                return at.immutable();
        throw new AssertionError("The ship has no blocks");
    }

    /** Open cells of the ship standing on its floor, well away from its controller and from each other. */
    private static java.util.List<BlockPos> floorCells(ServerLevel level, CompoundTag ship, int count)
    {
        var controller = WorldStore.pos(ship, "controller");
        var cells = new java.util.ArrayList<BlockPos>();
        var bounds = WorldStore.bounds(ship);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
        {
            if (!level.getBlockState(at).isAir() || level.getBlockState(at.below()).isAir() || !bounds.contains(at.below()) || at.distSqr(controller) < 25)
                continue;
            if (cells.stream().allMatch(c -> c.distSqr(at) >= 25))
                cells.add(at.immutable());
            if (cells.size() == count)
                return cells;
        }
        throw new AssertionError("The ship has only " + cells.size() + " open floor cells apart");
    }

    /** {@code /crew}: create, invite, join, leave and kick, the leader passing to the longest-standing member, and a crew's power as its members' sum. */
    @GameTest(maxTicks = 100)
    public void crewsAreTeamsWithALeaderInvitesAndTheirMembersPower(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var a = player(ctx, "lead");
        var b = player(ctx, "mate");
        var c = player(ctx, "solo");
        Power.set(server, a.getUUID(), 4);
        Power.set(server, b.getUUID(), 6);
        String name = ("crew" + UUID.randomUUID().toString().replace("-", "")).substring(0, 12);
        ctx.assertTrue(CrewCommand.create(a, name).startsWith("You lead the crew " + name), "A player in no crew makes one and leads it");
        var crew = Crews.named(server, name);
        ctx.assertTrue(crew != null && !crew.isAllowFriendlyFire() && crew.getPlayers().contains(a.getScoreboardName()), "The crew is a vanilla team with friendly fire off");
        ctx.assertTrue(CrewCommand.join(b, name).startsWith("You need an invite"), "Joining takes an invite");
        ctx.assertTrue(CrewCommand.invite(b, a.getScoreboardName()).startsWith("Make a crew first"), "A player in no crew invites nobody");
        ctx.assertTrue(CrewCommand.invite(a, b.getScoreboardName()).startsWith("Invited"), "The leader invites");
        ctx.assertTrue(CrewCommand.join(b, name).startsWith("You joined " + name), "The invited player joins");
        ctx.assertTrue(Crews.together(server, a.getUUID(), b.getUUID()), "Both are in the crew");
        ctx.assertTrue(Math.abs(Crews.power(server, crew) - 10) < 1e-9, "The crew's power is its members' sum: " + Crews.power(server, crew));
        var status = String.join("\n", CrewCommand.status(a));
        ctx.assertTrue(status.contains("Crew " + name + ": power 10 of 20") && status.contains(a.getScoreboardName() + ": 4 (leader)") && status.contains(b.getScoreboardName() + ": 6") && status.contains("No claims"), "/crew lists the members, their power and the claims:\n" + status);
        ctx.assertTrue(CrewCommand.invite(b, c.getScoreboardName()).startsWith("Only the leader"), "Only the leader invites");
        ctx.assertTrue(CrewCommand.create(b, "other" + name.substring(4)).startsWith("Leave your crew first"), "A member of a crew of two makes no other");
        ctx.assertTrue(CrewCommand.leave(a).startsWith("You left " + name), "The leader leaves");
        ctx.assertTrue(Crews.of(server, a.getUUID()) == null && b.getUUID().equals(Crews.leader(server, crew).orElse(null)), "The longest-standing member leads now");
        ctx.assertTrue(CrewCommand.invite(b, a.getScoreboardName()).startsWith("Invited") && CrewCommand.join(a, name).startsWith("You joined"), "The old leader comes back");
        ctx.assertTrue(b.getUUID().equals(Crews.leader(server, crew).orElse(null)), "and the new leader keeps leading");
        ctx.assertTrue(CrewCommand.kick(a, b.getScoreboardName()).startsWith("Only the leader"), "Only the leader removes members");
        ctx.assertTrue(CrewCommand.kick(b, a.getScoreboardName()).startsWith("Removed"), "The leader removes a member");
        ctx.assertTrue(Crews.of(server, a.getUUID()) == null, "who is then in no crew");
        var own = Crews.ensure(server, c);
        ctx.assertTrue(own != null && own.getName().startsWith(c.getScoreboardName()) && Crews.members(server, own).equals(java.util.List.of(c.getUUID())), "A player who needs a crew gets a crew of one named after them");
        CrewCommand.leave(b);
        ctx.assertTrue(Crews.named(server, name) == null, "A crew left empty is gone");
        ctx.succeed();
    }

    /**
     * A claimed ship keeps an outsider out; equal power is a stalemate, more power opens it to that crew, and a claim nobody tends runs down. The friends'
     * server rule keeps every claim shut.
     */
    @GameTest(maxTicks = 200)
    public void aClaimedShipKeepsOutsidersOutUntilAStrongerCrewRaidsIt(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var ship = ship(ctx);
        var owner = player(ctx, "own");
        var outsider = player(ctx, "out");
        var helper = player(ctx, "help");
        var wall = wall(space, ship);
        // Outside the ship in space, where the ship is: access is decided in the player's own dimension.
        away(outsider, ship);
        away(helper, ship);
        away(owner, ship);
        ctx.assertTrue(ShipClaims.header(outsider, ship).startsWith("Unclaimed: open to everyone") && StationAccess.mayEdit(outsider, wall), "An unclaimed ship is open to everyone: " + ShipClaims.header(outsider, ship));
        ctx.assertTrue(ShipClaims.claim(owner, ship).startsWith("Step aboard"), "A ship is claimed from aboard");
        aboard(owner, ship);
        String claimed = ShipClaims.claim(owner, ship);
        ctx.assertTrue(claimed.startsWith("You claimed"), "Claim from aboard: " + claimed);
        ctx.assertTrue(ShipTitles.owner(owner, ship) && ShipTitles.holds(owner, ship) && Crews.of(server, owner.getUUID()) != null, "The claimant owns it, carries its title and has a crew of one");
        Power.set(server, owner.getUUID(), 10);
        Power.set(server, outsider.getUUID(), 10);
        Power.set(server, helper.getUUID(), 0);
        var found = WorldStore.get(server).at(space, wall);
        String state = "wall " + wall.toShortString() + " in " + (found == null ? "nothing" : found.getStringOr("id", "?") + (found == ship ? " (this ship)" : " (another vessel)")) + ", outsider " + ShipClaims.access(outsider, ship) + " with " + Crews.powerOf(server, outsider.getUUID()) + ", claim holds at " + ShipClaims.holds(server, ship) + ", owner " + ShipClaims.access(owner, ship) + "; edit " + StationAccess.mayEdit(outsider, wall) + ", use " + StationAccess.mayUse(outsider, wall) + ", owner edits " + StationAccess.mayEdit(owner, wall) + ", access " + ship.getStringOr("access", "?") + ", block " + space.getBlockState(wall);
        ctx.assertTrue(!StationAccess.mayEdit(outsider, wall) && !StationAccess.mayUse(outsider, wall) && StationAccess.mayEdit(owner, wall), "An outsider of equal power is kept out, a stalemate: " + state);
        ctx.assertTrue(ShipClaims.header(outsider, ship).contains("holds at 10 (charge 100%) | Your crew: 10") && !ShipClaims.header(outsider, ship).contains("raid"), "The header says who holds it and at what: " + ShipClaims.header(outsider, ship));
        ctx.assertTrue(ShipClaims.claimReason(outsider, ship).startsWith("Already claimed by"), "Nobody claims a claimed ship");
        ctx.assertTrue(StationAccess.mayAttack(outsider, owner), "Players aboard are PvP's to decide, not the claim's");
        String raiders = ("raid" + UUID.randomUUID().toString().replace("-", "")).substring(0, 12);
        CrewCommand.create(outsider, raiders);
        CrewCommand.invite(outsider, helper.getScoreboardName());
        CrewCommand.join(helper, raiders);
        ctx.assertTrue(!StationAccess.mayEdit(outsider, wall), "A crew of equal power still cannot raid");
        Power.set(server, helper.getUUID(), 1);
        ctx.assertTrue(StationAccess.mayEdit(outsider, wall) && StationAccess.mayEdit(helper, wall) && ShipClaims.header(outsider, ship).endsWith("You can raid it"), "A crew with more power may raid: " + ShipClaims.header(outsider, ship));
        Power.set(server, helper.getUUID(), 0);
        ship.putDouble("claimCharge", 0.5);
        ctx.assertTrue(Math.abs(ShipClaims.holds(server, ship) - 5) < 1e-9 && StationAccess.mayEdit(outsider, wall), "A half-charged claim holds at half its crew's most, and opens to less");
        ShipClaims.advance(server, ship, 1);
        ctx.assertTrue(Math.abs(ShipClaims.charge(ship) - 1) < 1e-9, "An hour with its crew aboard fills the charge from half: " + ShipClaims.charge(ship));
        away(owner, ship);
        ShipClaims.advance(server, ship, 24);
        ctx.assertTrue(Math.abs(ShipClaims.charge(ship) - 0.5) < 1e-9, "A day with nobody of its crew aboard halves it: " + ShipClaims.charge(ship));
        server.getGameRules().set(ClaimRules.Rule.FULL_POWER, true, server);
        boolean shut = !StationAccess.mayEdit(outsider, wall) && Power.of(server, helper.getUUID()) == ClaimRules.MAX;
        server.getGameRules().set(ClaimRules.Rule.FULL_POWER, false, server);
        ctx.assertTrue(shut, "On a friends' server every player has full power and nothing opens");
        ctx.assertTrue(ShipClaims.unclaim(outsider, ship).startsWith("Only its owner"), "Only the owner unclaims");
        ctx.succeed();
    }

    /**
     * A mob's or an outsider's explosion breaks none of a claim's blocks; its crew's does, and so does the world's own. A TNT lit with no igniter is
     * charged to the claim it was lit in. Breaking the controller ends the claim and voids the title, and the next to claim it owns it.
     */
    @GameTest(maxTicks = 200)
    public void explosionsBreakAClaimOnlyForItsCrewAndBreakingTheControllerEndsIt(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var ship = ship(ctx);
        var owner = player(ctx, "own");
        var outsider = player(ctx, "out");
        aboard(owner, ship);
        ctx.assertTrue(ShipClaims.claim(owner, ship).startsWith("You claimed"), "Claimed");
        Power.set(server, owner.getUUID(), 10);
        Power.set(server, outsider.getUUID(), 0);
        away(owner, ship);
        away(outsider, ship);
        var cells = floorCells(space, ship, 5);
        for (var cell : cells)
            space.setBlock(cell, Blocks.DIRT.defaultBlockState(), 3);
        var zombie = EntityTypes.ZOMBIE.create(space, EntitySpawnReason.COMMAND);
        Vec3[] at = cells.stream().map(Vec3::atCenterOf).toArray(Vec3[]::new);
        space.explode(zombie, at[0].x, at[0].y, at[0].z, 1.2f, Level.ExplosionInteraction.TNT);
        space.explode(outsider, at[1].x, at[1].y, at[1].z, 1.2f, Level.ExplosionInteraction.TNT);
        ctx.assertTrue(space.getBlockState(cells.get(0)).is(Blocks.DIRT), "A mob's explosion breaks no claimed block");
        ctx.assertTrue(space.getBlockState(cells.get(1)).is(Blocks.DIRT), "An outsider's explosion breaks no claimed block");
        space.explode(owner, at[2].x, at[2].y, at[2].z, 1.2f, Level.ExplosionInteraction.TNT);
        space.explode(null, at[3].x, at[3].y, at[3].z, 1.2f, Level.ExplosionInteraction.TNT);
        ctx.assertTrue(!space.getBlockState(cells.get(2)).is(Blocks.DIRT), "Its crew's explosion breaks its blocks");
        ctx.assertTrue(!space.getBlockState(cells.get(3)).is(Blocks.DIRT), "The world's own explosion breaks what it breaks");
        var tnt = new PrimedTnt(space, at[4].x, at[4].y - 0.5, at[4].z, null);
        tnt.setFuse(400);
        space.addFreshEntity(tnt);
        ctx.assertTrue(owner.getUUID().equals(ShipClaims.primedBy(server, tnt.getUUID())), "A TNT lit with no igniter aboard a claim is charged to its owner");
        tnt.discard();
        var controller = WorldStore.pos(ship, "controller");
        var helm = space.getBlockState(controller);
        int auth = ship.getIntOr("titleAuth", 0);
        var boarding = StationGameTest.boardingPoint(space, ship);
        aboard(owner, boarding);
        ctx.assertTrue(owner.gameMode.destroyBlock(controller), "Its owner breaks the controller");
        ctx.assertTrue(!ShipClaims.claimed(server, ship) && ship.getStringOr("owner", "x").isEmpty() && ship.getIntOr("titleAuth", 0) == auth + 1 && !ShipTitles.holds(owner, ship), "The claim ends and the title is void");
        CrewRelease.authorize(ship, outsider);
        ctx.assertTrue(ship.getStringOr("owner", "").isEmpty(), "Flying it does not claim a ship whose claim ended");
        aboard(outsider, boarding);
        ctx.assertTrue(ShipClaims.claimReason(outsider, ship).startsWith("Its Ship Controller is destroyed"), "No claim without a heart");
        space.setBlock(controller, helm, 3);
        ctx.assertTrue(ModBlocks.navigation(space.getBlockState(controller)) && ShipClaims.claim(outsider, ship).startsWith("You claimed"), "With a controller again, the next to claim it owns it");
        ctx.assertTrue(ShipTitles.owner(outsider, ship) && ShipTitles.holds(outsider, ship) && !ship.getBooleanOr("unclaimed", false), "It is the outsider's now, with a new title");
        ctx.succeed();
    }

    /** A player's turret on a claimed ship shoots players outside its crew when the server has PvP on; on an unclaimed ship it shoots no player. */
    @GameTest(maxTicks = 100)
    public void turretsOnAClaimShootOutsidersOnlyWithPvpOn(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var ship = ship(ctx);
        var owner = player(ctx, "own");
        var outsider = player(ctx, "out");
        ctx.assertTrue(!Turrets.intruders(space, ship).test(outsider), "An unclaimed ship's turrets shoot no players");
        aboard(owner, ship);
        ShipClaims.claim(owner, ship);
        boolean pvp = server.getGameRules().get(GameRules.PVP);
        ctx.assertTrue(Turrets.intruders(space, ship).test(outsider) == pvp, "With PvP " + (pvp ? "on" : "off") + ", an outsider is " + (pvp ? "" : "not ") + "a target");
        ctx.assertTrue(!Turrets.intruders(space, ship).test(owner), "Its crew never is");
        ctx.assertTrue(ShipClaims.unclaim(owner, ship).startsWith("Unclaimed"), "The owner unclaims");
        ctx.assertTrue(!Turrets.intruders(space, ship).test(outsider) && ship.getStringOr("access", "").equals("public"), "and it is open again, its turrets shooting no players");
        ctx.succeed();
    }
}
