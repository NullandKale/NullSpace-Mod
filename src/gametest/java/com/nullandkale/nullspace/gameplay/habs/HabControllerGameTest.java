package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.SpaceMaterials;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.ClaimRules;
import com.nullandkale.nullspace.gameplay.claims.HabClaims;
import com.nullandkale.nullspace.gameplay.claims.Power;
import com.nullandkale.nullspace.gameplay.claims.ShipClaims;
import com.nullandkale.nullspace.gameplay.defence.DefenceBlocks;
import com.nullandkale.nullspace.gameplay.defence.TurretBlockEntity;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsConsole;
import com.nullandkale.nullspace.gameplay.systems.SystemsView;
import com.nullandkale.nullspace.gameplay.trees.GoldenTrees;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination;
import com.nullandkale.nullspace.worldgen.encounters.SiteDefences;
import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;
import com.nullandkale.nullspace.worldgen.stations.BuiltHabs;
import com.nullandkale.nullspace.worldgen.stations.StationPlan.Use;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

/**
 * A hab's Station Core as its controller (docs/design/habs-and-rewards.md#the-hab-controller): it opens the Ship Systems page with the tree, the turrets
 * and the claim; players make habs of sealed rooms with a golden apple tree; a hab is taken with its tree alive and its power on, which stands its security
 * down; and a generated hab keeps its core in the controller room and its turrets and leaks on the floors below the lobby. The game tests run on a dedicated
 * server, so claims are on.
 */
public final class HabControllerGameTest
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

    /** A sealed stone room dug out of nothing: 11 by 12 by 11 inside, a golden apple tree grown in its middle, a Station Core on its floor by a wall. */
    private record Room(BlockPos corner, BlockPos core, BlockPos trunk, BlockPos stand)
    {
        BlockPos wall()
        {
            return corner.offset(0, 5, 5);
        }
    }

    private static Room room(GameTestHelper ctx, boolean tree)
    {
        var level = ctx.getLevel();
        var corner = TestPlaces.ground(ctx, 100);
        for (int cx = 0; cx <= 1; cx++)
            for (int cz = 0; cz <= 1; cz++)
            {
                TestWaits.forced(ctx, level, (corner.getX() >> 4) + cx, (corner.getZ() >> 4) + cz, true);
                level.getChunk((corner.getX() >> 4) + cx, (corner.getZ() >> 4) + cz);
            }
        for (int x = 0; x <= 12; x++)
            for (int y = 0; y <= 13; y++)
                for (int z = 0; z <= 12; z++)
                {
                    boolean shell = x == 0 || x == 12 || y == 0 || y == 13 || z == 0 || z == 12;
                    level.setBlock(corner.offset(x, y, z), shell ? Blocks.STONE.defaultBlockState() : Blocks.AIR.defaultBlockState(), 2);
                }
        var trunk = corner.offset(6, 1, 6);
        level.setBlock(trunk.below(), Blocks.DIRT.defaultBlockState(), 2);
        level.setBlock(trunk, GoldenTrees.SAPLING.defaultBlockState(), 3);
        if (tree)
            ctx.assertTrue(GoldenTrees.grow(level, trunk, GoldenTrees.Kind.PLAIN), "The sapling grows into its tree");
        var core = corner.offset(1, 1, 6);
        level.setBlock(core, ModBlocks.STATION_CORE.defaultBlockState(), 3);
        return new Room(corner, core, trunk, corner.offset(2, 1, 3));
    }

    private static void into(ServerPlayer p, ServerLevel level, BlockPos at)
    {
        p.teleportTo(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, Set.of(), 0, 0, true);
    }

    private static Destination row(List<Destination> rows, String prefix)
    {
        return rows.stream().filter(r -> r.id().startsWith(prefix)).findFirst().orElse(null);
    }

    /** A generator against the room's wall with coal in it, for power. */
    private static void generator(ServerLevel level, Room room)
    {
        var at = room.corner().offset(1, 1, 10);
        level.setBlock(at, ModBlocks.GENERATOR.defaultBlockState(), 3);
        FuelSystem.provision(level, at, 32);
    }

    /**
     * Using a Station Core in a sealed room with a golden apple tree makes a hab: its walls are its blocks, the maker owns it, and with claims on it is
     * claimed with the tree as its heart. Its page shows the tree and the turrets, each turret with a switch; a turret placed against its wall joins it;
     * an explosion in it takes its air; and cutting the tree down ends the claim.
     */
    @GameTest(maxTicks = 1200)
    public void aSealedRoomWithATreeAndAStationCoreIsAHabItsMakerHolds(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var room = room(ctx, true);
        var maker = player(ctx, "maker");
        into(maker, level, room.stand());
        ctx.assertTrue(MadeHabs.use(maker, room.core()), "The core of a sealed room with a tree makes a hab");
        var vessel = WorldStore.get(server).at(level, room.core());
        ctx.assertTrue(vessel != null && HabVessels.is(vessel) && vessel.getBooleanOr("madeHab", false), "The room is a registered hab");
        ctx.assertTrue(maker.getUUID().toString().equals(vessel.getStringOr("owner", "")) && ClaimRules.on(server) && ShipClaims.claimed(server, vessel), "The maker holds it, claimed for their crew");
        ctx.assertTrue(WorldStore.pos(vessel, "heart").equals(room.trunk()), "Its heart is its tree");
        var connected = ShipSystems.connected(level, vessel);
        ctx.assertTrue(connected.contains(room.core()) && connected.contains(room.trunk()) && connected.contains(room.wall()), "Its blocks are its walls, its tree and its core");
        var rows = SystemsView.rows(level, vessel, room.core());
        var tree = row(rows, "tree");
        ctx.assertTrue(tree != null && tree.name().startsWith("Golden apple tree: ") && tree.state().equals("GROWING"), "The page shows the tree growing: " + tree);
        ctx.assertTrue(HabClaims.row(maker, vessel).state().equals("UNCLAIM"), "Its owner may unclaim it");
        // A turret placed against its wall joins it and is listed with a switch.
        var turretAt = room.corner().offset(11, 1, 1);
        level.setBlock(turretAt, DefenceBlocks.SALVAGE_TURRET.defaultBlockState(), 3);
        generator(level, room);
        ctx.assertTrue(ShipSystems.connected(level, vessel).contains(turretAt), "A turret placed against the hab's wall is the hab's");
        var turret = row(SystemsView.rows(level, vessel, room.core()), "turret_");
        ctx.assertTrue(turret != null && turret.name().startsWith("Salvage turret at "), "The page lists the turret: " + turret);
        TestWaits.describing(ctx, () -> "the hab's generator giving its controls power, and air from its tree filling it");
        TestWaits.until(ctx, () -> ShipSystems.power(level, vessel, PowerBus.System.CONTROLS) > 0 && air(level, vessel) > 0, () ->
        {
            String id = turret.id().substring("turret_".length());
            SystemsConsole.action(maker, room.core(), ComputerTerminal.Action.CONFIGURE, "turret " + id + " off");
            var entity = (TurretBlockEntity) level.getBlockEntity(turretAt);
            ctx.assertTrue(!entity.enabled(), "The page's switch turns the turret off");
            ctx.assertTrue(row(SystemsView.rows(level, vessel, room.core()), "turret_").state().equals("OFF"), "and the page shows it off");
            // An explosion in the hab takes its air, as in a ship or station.
            long before = air(level, vessel);
            level.explode(null, room.corner().getX() + 6.5, room.corner().getY() + 3.5, room.corner().getZ() + 3.5, 2.0F, Level.ExplosionInteraction.NONE);
            long after = air(level, vessel);
            ctx.assertTrue(after < before, "A blast in the hab takes its air: " + before + " then " + after);
            // Cutting the tree down ends the claim.
            into(maker, level, room.trunk().offset(1, 0, -2));
            maker.gameMode.destroyBlock(room.trunk());
            ctx.assertTrue(!ShipClaims.claimed(server, vessel) && vessel.getStringOr("owner", "").isEmpty() && !vessel.contains("heart"), "Cutting its tree down ends the hab's claim");
            ctx.succeed();
        });
    }

    /**
     * A generated hab is taken at its core with its tree alive and its power running: then its security turrets stand down, it is claimed for the taker's
     * crew, an outsider may no longer build in it and a security turret may be switched. Before, the switch of a security turret is refused.
     */
    @GameTest(maxTicks = 1200)
    public void aGeneratedHabIsTakenWithItsTreeAndPowerAndItsSecurityStandsDown(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var room = room(ctx, true);
        var taker = player(ctx, "taker");
        var outsider = player(ctx, "outsider");
        into(taker, level, room.stand());
        into(outsider, level, room.stand().east());
        MadeHabs.use(taker, room.core());
        var vessel = WorldStore.get(server).at(level, room.core());
        // Made into what a generated hab is: nobody's, defended by a hostile turret, open to everyone.
        ShipClaims.end(server, vessel, "");
        vessel.putBoolean("madeHab", false);
        vessel.putBoolean("worldGenerated", true);
        vessel.putBoolean(SiteDefences.DEFENDED, true);
        vessel.putBoolean(SiteDefences.SECURED, false);
        var turretAt = room.corner().offset(11, 1, 1);
        level.setBlock(turretAt, DefenceBlocks.SALVAGE_TURRET.defaultBlockState(), 3);
        ((TurretBlockEntity) level.getBlockEntity(turretAt)).hostile(true);
        ctx.assertTrue(StationAccess.mayEdit(outsider, room.wall()), "An unclaimed hab is open to everyone");
        ctx.assertTrue(HabClaims.claimReason(taker, vessel).startsWith("Its power is off"), "It is taken only with its power on: " + HabClaims.claimReason(taker, vessel));
        var security = row(SystemsView.rows(level, vessel, room.core()), "turret_");
        ctx.assertTrue(security != null && security.state().equals("SECURITY") && security.name().startsWith("Security turret"), "The page shows the security turret, hostile: " + security);
        generator(level, room);
        TestWaits.describing(ctx, () -> "the hab's generator giving its controls power");
        TestWaits.until(ctx, () -> ShipSystems.power(level, vessel, PowerBus.System.CONTROLS) > 0, () ->
        {
            String id = security.id().substring("turret_".length());
            String refused = "";
            try
            {
                SystemsConsole.action(taker, room.core(), ComputerTerminal.Action.CONFIGURE, "turret " + id + " off");
            }
            catch (com.nullandkale.nullspace.core.operations.NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException e)
            {
                refused = e.getMessage();
            }
            ctx.assertTrue(refused.startsWith("A security turret answers only to whoever takes control"), "A security turret is not switched before the hab is taken: " + refused);
            ctx.assertTrue(HabClaims.claimReason(taker, vessel).isEmpty(), "With its tree alive and its power on it can be taken: " + HabClaims.claimReason(taker, vessel));
            SystemsConsole.action(taker, room.core(), ComputerTerminal.Action.CLAIM, "");
            ctx.assertTrue(ShipClaims.claimed(server, vessel) && taker.getUUID().toString().equals(vessel.getStringOr("owner", "")), "Taking it claims it for the taker's crew");
            ctx.assertTrue(!SiteDefences.guarded(vessel), "and its security stands down");
            ctx.assertTrue(!StationAccess.mayEdit(outsider, room.wall()) && StationAccess.mayEdit(taker, room.wall()), "An outsider may no longer build in it; its crew may");
            ctx.assertTrue(row(SystemsView.rows(level, vessel, room.core()), "turret_").state().equals("ON"), "Its turret is the crew's now");
            SystemsConsole.action(taker, room.core(), ComputerTerminal.Action.CONFIGURE, "turret " + id + " off");
            ctx.assertTrue(!((TurretBlockEntity) level.getBlockEntity(turretAt)).enabled(), "and its switch works");
            ctx.assertTrue(HabClaims.unclaimReason(outsider, vessel).startsWith("Only its owner"), "Only its owner unclaims it");
            SystemsConsole.action(taker, room.core(), ComputerTerminal.Action.UNCLAIM, "");
            ctx.assertTrue(!ShipClaims.claimed(server, vessel) && StationAccess.mayEdit(outsider, room.wall()), "Unclaimed, it is open to everyone again");
            ctx.succeed();
        });
    }

    /** A Station Core makes no hab of a room open to the outside, nor of one without a golden apple sapling or tree; a sapling is enough to make one. */
    @GameTest(maxTicks = 200)
    public void aHabIsMadeOnlyOfASealedRoomWithAGoldenSaplingOrTree(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var room = room(ctx, false);
        var maker = player(ctx, "digger");
        into(maker, level, room.stand());
        level.setBlock(room.wall(), Blocks.AIR.defaultBlockState(), 3);
        ctx.assertTrue(refusal(maker, room).startsWith("This space is not closed in"), "An open room is no hab: " + refusal(maker, room));
        level.setBlock(room.wall(), Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(room.trunk(), Blocks.AIR.defaultBlockState(), 3);
        ctx.assertTrue(refusal(maker, room).startsWith("A hab needs a golden apple sapling or tree"), "A room without a tree is no hab: " + refusal(maker, room));
        level.setBlock(room.trunk(), GoldenTrees.SAPLING.defaultBlockState(), 3);
        ctx.assertTrue(MadeHabs.use(maker, room.core()), "A sapling is enough to make a hab");
        var vessel = WorldStore.get(level.getServer()).at(level, room.core());
        ctx.assertTrue(vessel != null && vessel.getStringOr("owner", "").isEmpty(), "but with claims on it is claimed only once its tree has grown");
        ctx.assertTrue(HabClaims.claimReason(maker, vessel).startsWith("A hab is taken with a living golden apple tree"), "Its page says so: " + HabClaims.claimReason(maker, vessel));
        ctx.assertTrue(row(SystemsView.rows(level, vessel, room.core()), "tree").state().equals("NONE"), "and shows no tree yet");
        ctx.succeed();
    }

    private static String refusal(ServerPlayer p, Room room)
    {
        try
        {
            MadeHabs.use(p, room.core());
            return "";
        }
        catch (com.nullandkale.nullspace.core.operations.NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException e)
        {
            return e.getMessage();
        }
    }

    private static long air(ServerLevel level, CompoundTag vessel)
    {
        return ShipAir.rooms(level, vessel).stream().mapToLong(ShipAir.RoomReading::quantity).sum();
    }

    /**
     * A generated hab keeps one Station Core, in its controller room, and none in its entry hall. Each floor below the lobby has no more security turrets
     * than a site of its danger, each beside a doorway, none in the grove; the lobby has none; and the leaks of green fluid are in none of the rooms kept
     * clear of them.
     */
    @GameTest(maxTicks = 600)
    public void aGeneratedHabsCoreIsInItsControllerRoomAndItsTurretsAndLeaksFollowTheFloors(GameTestHelper ctx)
    {
        int turrets = 0, leaks = 0;
        for (var maker : Maker.values())
            for (long seed = 1; seed <= 2; seed++)
            {
                var cached = BuiltHabs.get(maker, StationSpec.Purpose.RESEARCH, StationSpec.Size.STANDARD, seed);
                var hab = cached.hab();
                var plan = hab.plan();
                var blocks = cached.build().plan().blocks();
                String label = maker + " " + seed;
                var cores = blocks.entrySet().stream().filter(e -> e.getValue().is(ModBlocks.STATION_CORE)).map(java.util.Map.Entry::getKey).toList();
                ctx.assertTrue(cores.size() == 1, label + ": a hab has one Station Core: " + cores);
                var controller = plan.rooms(Use.CONTROLLER_ROOM).getFirst();
                ctx.assertTrue(plan.rooms().stream().filter(r -> inside(r, cores.getFirst())).allMatch(r -> r == controller), label + ": its core is in the controller room");
                int[] perFloor = new int[4];
                for (var point : cached.build().plan().points())
                {
                    if (!point.name().equals("turret"))
                        continue;
                    ctx.assertTrue(blocks.get(point.pos()) != null && blocks.get(point.pos()).is(DefenceBlocks.SALVAGE_TURRET), label + ": a turret stands where it is marked");
                    var in = plan.rooms().stream().filter(r -> inside(r, point.pos())).findFirst().orElse(null);
                    ctx.assertTrue(in != null && !in.id().equals(hab.grove()), label + ": a turret stands in a room, not the grove");
                    int danger = HabDepth.dangerOf(hab, in);
                    ctx.assertTrue(danger >= 1, label + ": the lobby has no turrets");
                    perFloor[danger]++;
                    turrets++;
                }
                for (int danger = 1; danger <= 3; danger++)
                    ctx.assertTrue(perFloor[danger] <= SiteDefences.TURRETS[danger], label + ": danger " + danger + " has " + perFloor[danger] + " turrets, no more than " + SiteDefences.TURRETS[danger]);
                var clear = Set.of(Use.CONTROLLER_ROOM, Use.MACHINE_HALL, Use.CORRIDOR, Use.ARRIVAL);
                for (var e : blocks.entrySet())
                {
                    if (!e.getValue().is(SpaceMaterials.GREEN_FLUID_BLOCK))
                        continue;
                    var in = plan.rooms().stream().filter(r -> inside(r, e.getKey())).findFirst().orElse(null);
                    ctx.assertTrue(in != null && !clear.contains(in.use()) && !in.id().equals(hab.grove()) && HabDepth.dangerOf(hab, in) >= 2, label + ": a leak is in an ordinary room on a floor of danger 2 or more: " + (in == null ? "none" : in.use()));
                    leaks++;
                }
            }
        ctx.assertTrue(turrets > 0 && leaks > 0, "The habs have turrets (" + turrets + ") and leaks (" + leaks + ")");
        ctx.succeed();
    }

    private static boolean inside(com.nullandkale.nullspace.worldgen.stations.StationPlan.Room room, BlockPos at)
    {
        var i = room.interior();
        return at.getX() >= i.x0() && at.getX() <= i.x1() && at.getY() >= i.y0() && at.getY() <= i.y1() && at.getZ() >= i.z0() && at.getZ() <= i.z1();
    }
}
