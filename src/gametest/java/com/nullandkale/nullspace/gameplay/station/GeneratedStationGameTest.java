package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingManeuver;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.docking.DockingService;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;
import com.nullandkale.nullspace.worldgen.stations.*;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/**
 * A planned, furnished station built through the real construction queue in space: it is published
 * ready, its docking ports work, its item frames and armor stands appear once, and every chest and
 * barrel in it is empty.
 */
public final class GeneratedStationGameTest
{
    @GameTest(maxTicks = 900)
    public void aPlannedStationIsBuiltFurnishedAndItsDisplaysAppear(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var spec = new StationSpec(Maker.HALCYON, StationSpec.Purpose.RESEARCH, StationSpec.Size.COMPACT, StationSpec.Condition.OPERATIONAL, 91);
        var blueprint = StationStructure.build(StationPlanner.generate(spec));
        var metadata = new CompoundTag();
        metadata.putBoolean("generatedRooms", true);
        metadata.put("stationSpec", spec.save());
        var station = StationBuilds.queue(server, UUID.randomUUID().toString(), "Planned station", "sol_luna", new Vec3(-2000, 0, -2000), "", blueprint, false, metadata);
        ctx.assertTrue(station != null, "Space is reserved for the planned station");
        long frames = blueprint.points().stream().filter(p -> p.name().equals("frame")).count();
        long stands = blueprint.points().stream().filter(p -> p.name().equals("stand")).count();
        ctx.assertTrue(frames > 0, "The furnished rooms ask for item frames");
        var poll = new Runnable[1];
        poll[0] = () ->
        {
            // The build's journal commits after the station is ready; cleaning up before it does lets the commit put blocks back.
            if (!StationAccess.ready(station) || com.nullandkale.nullspace.gameplay.travel.BuildJournal.pending(server, station.getStringOr("id", "")))
            {
                TestWaits.after(ctx, () -> poll[0].run(), () -> StationBuilds.begin(server, station), () -> com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, station.getStringOr("id", "")));
                return;
            }
            var level = server.getLevel(TravelService.SPACE);
            try
            {
                var box = WorldStore.bounds(station).box().inflate(4);
                ctx.assertTrue(DockingPorts.ports(level, station).size() >= 1, "The planned station has a working docking port");
                int placed = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box).size();
                ctx.assertTrue(placed >= frames * 8 / 10, "Item frames appear once the build is done: " + placed + " of " + frames);
                int standing = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ArmorStand.class, box).size();
                ctx.assertTrue(standing >= stands * 8 / 10, "Armor stands appear once the build is done: " + standing + " of " + stands);
                int stocked = 0;
                for (var at : BlockPos.betweenClosed(WorldStore.bounds(station).min(), WorldStore.bounds(station).max()))
                    if ((level.getBlockEntity(at) instanceof BarrelBlockEntity || level.getBlockEntity(at) instanceof ChestBlockEntity) && level.getBlockEntity(at) instanceof net.minecraft.world.Container container && !container.isEmpty())
                        stocked++;
                ctx.assertTrue(stocked == 0, "Designed rooms leave every container empty, found " + stocked + " stocked");
                ctx.succeed();
            }
            finally
            {
                StationGameTest.cleanup(level, station);
            }
        };
        TestWaits.loaded(ctx, () -> poll[0].run());
    }

    /** A visiting ship asks to dock at a planned, operational station: its ports have power and the capture completes. */
    @GameTest(maxTicks = 3000)
    public void aShipCanDockAtAPlannedStation(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var spec = new StationSpec(Maker.HALCYON, StationSpec.Purpose.RESEARCH, StationSpec.Size.COMPACT, StationSpec.Condition.OPERATIONAL, 91);
        var blueprint = StationStructure.build(StationPlanner.generate(spec));
        var metadata = new CompoundTag();
        metadata.putBoolean("generatedRooms", true);
        metadata.putBoolean("worldGenerated", true);
        metadata.put("stationSpec", spec.save());
        var station = StationBuilds.queue(server, UUID.randomUUID().toString(), "Dock station", "sol_terra", new Vec3(-3000, StationGameTest.lane(ctx, new CompoundTag()).getDoubleOr("simY", 0), -2800), "", blueprint, false, metadata);
        ctx.assertTrue(station != null, "Space is reserved for the planned station");
        var ship = StationGameTest.fixture(ctx, space, true);
        var player = ctx.makeMockServerPlayerInLevel();
        var at = StationGameTest.boardingPoint(space, ship);
        player.teleportTo(space, at.x, at.y, at.z, Set.of(), 0, 0, true);
        var poll = new Runnable[1];
        var requested = new boolean[1];
        poll[0] = () ->
        {
            try
            {
                if (!StationAccess.ready(station) || com.nullandkale.nullspace.gameplay.travel.BuildJournal.pending(server, station.getStringOr("id", "")))
                {
                    TestWaits.after(ctx, () -> poll[0].run(), () -> StationBuilds.begin(server, station), () -> com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, station.getStringOr("id", "")));
                    return;
                }
                var ports = DockingPorts.ports(space, station);
                ctx.assertTrue(!ports.isEmpty(), "The station has berths");
                ctx.assertTrue(ShipSystems.power(space, station, PowerBus.System.CONTROLS) > 0, "The station has controller power");
                ctx.assertTrue(ShipSystems.power(space, station, PowerBus.System.DOORS) > 0, "The station has door power");
                for (var port : ports)
                    DockingPorts.readPort(space, station, port.controller(), true);
                // The ship asks to dock once it can (its systems powered, its cabin's air filled): a request refused for that makes no dock at all.
                if (!requested[0] && !DockingManeuver.readiness(player, ship).ready())
                {
                    // Ready once the ship's systems have powered it and filled its cabin's air: step them until it is, each step changing the ship.
                    TestWaits.stepUntil(ctx, () -> ShipSystems.stepNow(space, ship), () -> DockingManeuver.readiness(player, ship).ready(), ship::copy, "the ship ready to dock: " + DockingManeuver.readiness(player, ship).message());
                }
                if (!requested[0])
                {
                    requested[0] = true;
                    var found = WorldStore.get(server).repository().find(station.getStringOr("id", ""));
                    ctx.assertTrue(found != null, "The station is found by id");
                    ctx.assertTrue(com.nullandkale.nullspace.model.galaxy.LocalSpaces.together(ship, found), "Ship and station share a space: " + ship.getStringOr("localSpace", "") + " / " + found.getStringOr("localSpace", ""));
                    ctx.assertTrue(StationAccess.allowed(player, found), "A visitor is allowed: access " + found.getStringOr("access", ""));
                    ctx.assertTrue(StationAccess.ready(found) && !found.contains("dock"), "The station is idle: " + found.getCompoundOrEmpty("dock"));
                    var asked = DockingManeuver.request(player, ship, station.getStringOr("id", ""), ports.getFirst().controller().subtract(WorldStore.pos(station, "base")));
                    ctx.assertTrue(asked.ready(), "The station accepts the visit: " + asked.message());
                }
                var current = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
                if (current == null || !current.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED") || !current.getCompoundOrEmpty("dock").getBooleanOr("joined", false) || com.nullandkale.nullspace.gameplay.travel.TransferLocks.busy(server, current))
                {
                    com.nullandkale.nullspace.testing.TestWaits.describing(ctx, () -> "the ship capturing and joining the berth: " + (current == null ? "record missing" : current.getStringOr("flightStatus", "") + " " + current.getCompoundOrEmpty("dock")));
                    TestWaits.after(ctx, () -> poll[0].run(), () -> current == null ? java.util.Optional.empty() : DockingManeuver.begin(server, current), () -> com.nullandkale.nullspace.gameplay.travel.TravelService.transferOf(server, ship.getStringOr("id", "")));
                    return;
                }
                // The ship's blocks stand beside the generated station's berth, just outside its area, joined by a walkable arm.
                var host = WorldStore.get(server).repository().find(station.getStringOr("id", ""));
                var area = WorldStore.bounds(current).box();
                ctx.assertTrue(!area.intersects(WorldStore.bounds(host).box()) && area.inflate(.5).intersects(WorldStore.bounds(host).box()), "The ship stands beside the generated station: " + area + " / " + WorldStore.bounds(host).box());
                var berth = WorldStore.pos(host, "base").offset(WorldStore.pos(current.getCompoundOrEmpty("dock"), "targetPort"));
                var facing = space.getBlockState(berth).getValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING);
                int arm = (int) Math.round(current.getCompoundOrEmpty("dock").getDoubleOr("gap", 0));
                ctx.assertTrue(arm == 0 || com.nullandkale.nullspace.gameplay.docking.DockingTunnel.walkway(space, berth.above().relative(facing)), "The docking arm leads from the berth door: " + arm + " blocks");
                visitorUsesAnUnownedStation(ctx, space, player, host);
                ship.putLong("base", current.getLongOr("base", 0));
                ship.putInt("width", current.getIntOr("width", 32));
                ship.putInt("depth", current.getIntOr("depth", 32));
                ctx.succeed();
            }
            catch (RuntimeException failure)
            {
                StationGameTest.cleanup(space, ship);
                StationGameTest.cleanup(space, station);
                throw failure;
            }
            StationGameTest.cleanup(space, ship);
            StationGameTest.cleanup(space, station);
        };
        TestWaits.loaded(ctx, () -> poll[0].run());
    }

    /**
     * Nobody owns a station the world generated: a visitor (no operator) opens its containers and breaks its blocks, as at a derelict. Once a crew claims
     * it with a lit warp core, the same visitor, without the power to raid it, is refused both. Orbital stations used to refuse every visitor, silently, so nothing in one seemed to work (0.9.0).
     */
    private static void visitorUsesAnUnownedStation(GameTestHelper ctx, ServerLevel space, ServerPlayer visitor, CompoundTag station)
    {
        ctx.assertTrue(!visitor.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER), "The visitor is not an operator");
        var containers = new ArrayList<BlockPos>();
        for (var at : BlockPos.betweenClosed(WorldStore.bounds(station).min(), WorldStore.bounds(station).max()))
            if (space.getBlockEntity(at) instanceof BaseContainerBlockEntity container && BuiltInRegistries.BLOCK_ENTITY_TYPE.getKey(container.getType()).getNamespace().equals("minecraft") && !(container instanceof ShulkerBoxBlockEntity) && !(container instanceof ChestBlockEntity && ChestBlock.isChestBlockedAt(space, at)))
                containers.add(at.immutable());
        ctx.assertTrue(containers.size() >= 2, "The station has containers to open: " + containers.size());
        var owned = containers.getFirst();
        var unowned = containers.getLast();
        var owner = UUID.randomUUID();
        var bounds = WorldStore.bounds(station);
        BlockPos heart = null;
        for (int y = bounds.max().getY() - 1; heart == null && y > bounds.min().getY(); y--)
        {
            var at = new BlockPos(bounds.min().getX() + 1, y, bounds.min().getZ() + 1);
            if (space.getBlockState(at).isAir())
                heart = at;
        }
        ctx.assertTrue(heart != null, "The station has room for a warp core");
        space.setBlock(heart, com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE.defaultBlockState(), 18);
        station.putString("owner", owner.toString());
        station.putLong("heart", heart.asLong());
        com.nullandkale.nullspace.gameplay.claims.Power.set(space.getServer(), owner, 10);
        com.nullandkale.nullspace.gameplay.claims.Power.set(space.getServer(), visitor.getUUID(), 0);
        try
        {
            ctx.assertTrue(!opens(space, visitor, owned), "A player's station keeps its containers closed to a visitor: " + space.getBlockState(owned));
            ctx.assertTrue(!visitor.gameMode.destroyBlock(owned) && !space.getBlockState(owned).isAir(), "A visitor cannot break a player's station: " + space.getBlockState(owned));
        }
        finally
        {
            station.putString("owner", "");
            station.remove("heart");
            // Burnt out first: taking out a lit core would crack its socket.
            space.setBlock(heart, com.nullandkale.nullspace.gameplay.warpcore.WarpCores.WARP_CORE.defaultBlockState().setValue(com.nullandkale.nullspace.gameplay.warpcore.WarpCores.LIT, false), 18);
            space.setBlock(heart, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 18);
        }
        ctx.assertTrue(opens(space, visitor, unowned), "A visitor opens a container in an unowned station: " + space.getBlockState(unowned));
        ctx.assertTrue(visitor.gameMode.destroyBlock(unowned) && space.getBlockState(unowned).isAir(), "A visitor breaks a block in an unowned station");
    }

    /** Right-clicks the block as the player would, and says whether a container screen opened. */
    private static boolean opens(ServerLevel level, ServerPlayer player, BlockPos at)
    {
        player.closeContainer();
        player.gameMode.useItemOn(player, level, ItemStack.EMPTY, InteractionHand.MAIN_HAND, new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false));
        boolean open = player.containerMenu != player.inventoryMenu;
        player.closeContainer();
        return open;
    }
}
