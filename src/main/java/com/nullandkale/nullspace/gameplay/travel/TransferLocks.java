package com.nullandkale.nullspace.gameplay.travel;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.docking.Boarding;
import com.nullandkale.nullspace.gameplay.habs.NaturalHabs;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorage;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.travel.TravelService.Pending;

import java.nio.file.*;
import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.resources.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.level.*;
import net.minecraft.world.level.block.BasePressurePlateBlock;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.levelgen.structure.templatesystem.*;
import net.minecraft.world.level.storage.*;
import net.minecraft.world.phys.AABB;

/** Which ships, players and areas are busy with a transfer, so two moves never overlap. */
public final class TransferLocks
{

    /** The areas around every ship and pending move in space, read once per tick instead of once per slot asked about. */
    private record Occupancy(int tick, int ships, int pending, long generation, List<AABB> areas)
    {}

    private static final ServerSystem<Occupancy[]> OCCUPANCY = ServerSystems.register(ServerSystem.holding("space-occupancy", server -> new Occupancy[1]));

    private static Occupancy occupancy(MinecraftServer server)
    {
        var store = WorldStore.get(server);
        var pending = TravelService.pending(server);
        var holder = OCCUPANCY.state(server);
        var known = holder[0];
        int tick = server.getTickCount(), ships = store.ships().size();
        long generation = store.repository().generation();
        // A reservation or a new ship changes a count, a move changes the generation: the cache then reads again.
        if (known != null && known.tick() == tick && known.ships() == ships && known.pending() == pending.size() && known.generation() == generation)
            return known;
        String space = TravelService.SPACE.identifier().toString();
        var areas = new ArrayList<AABB>();
        for (var p : pending.values())
        {
            if (p.sourceDimension.equals(space))
                areas.add(p.sourceBounds.box().inflate(128));
            if (p.targetDimension.equals(space))
                areas.add(p.targetBounds.box().inflate(128));
        }
        for (var tag : store.ships())
        {
            var ship = (CompoundTag) tag;
            if (ship.getStringOr("dimension", "").equals(space))
                areas.add(WorldStore.bounds(ship).box().inflate(128));
        }
        var built = new Occupancy(tick, ships, pending.size(), generation, areas);
        holder[0] = built;
        return built;
    }

    /**
     * The first free place in space for a vessel this size, from slot {@code first} on: a slot no record, move or lock is near, whose blocks and entities are
     * clear. It is taken once the vessel's record is added in the same tick (the occupancy is read again when the records change). Stations being built,
     * launches and test fixtures all place vessels in space this way.
     */
    public static Optional<BlockPos> freeSpace(MinecraftServer server, int width, int depth, int first)
    {
        var level = server.getLevel(TravelService.SPACE);
        if (level == null)
            return Optional.empty();
        int candidates = 0;
        for (int slot = first; slot <= 7000; slot++)
            if (spaceSlotFree(server, slot))
            {
                if (++candidates > 16)
                    break;
                var base = new BlockPos(slot * TravelService.SPACE_SPACING, 96, 0);
                for (int x = 0; x < width; x += 16)
                    for (int z = 0; z < depth; z += 16)
                        level.getChunk(base.offset(x, 0, z));
                boolean clear = true;
                for (var p : BlockPos.betweenClosed(base, base.offset(width - 1, 31, depth - 1)))
                    if (!level.getBlockState(p).isAir())
                    {
                        clear = false;
                        break;
                    }
                if (clear && HullEntities.inBox(level, Entity.class, new HullScan.Bounds(base, base.offset(width - 1, 31, depth - 1)).box()).isEmpty())
                    return Optional.of(base);
            }
        return Optional.empty();
    }

    /** The slot a place in space belongs to. */
    public static int slotOf(BlockPos base)
    {
        return Math.floorDiv(base.getX(), TravelService.SPACE_SPACING);
    }

    public static boolean spaceSlotFree(MinecraftServer server, int slot)
    {
        if (slot < 0 || slot > 7000)
            return false;
        var base = new BlockPos(slot * TravelService.SPACE_SPACING, 96, 0);
        var area = new AABB(base.getX() - 128, -32, -128, base.getX() + 160, 256, 160);
        var space = server.getLevel(TravelService.SPACE);
        if (space != null && UnresolvedJournals.areaBusy(space, new HullScan.Bounds(base.offset(-128, -128, -128), base.offset(159, 159, 159))))
            return false;
        for (var occupied : occupancy(server).areas())
            if (area.intersects(occupied))
                return false;
        // The records say the slot is free; its blocks must agree. A hull left behind without a record (an interrupted operation, a removed record) made
        // every launch into the first "free" slot fail with "The destination area is occupied" until someone cleared it by hand.
        return space == null || physicallyClear(space, base);
    }

    /** Whether a ship-sized region (32 blocks each way from {@code base}) holds no blocks; empty chunk sections are passed without looking inside. */
    static boolean physicallyClear(ServerLevel level, BlockPos base)
    {
        var max = base.offset(31, 31, 31);
        for (int chunkX = base.getX() >> 4; chunkX <= max.getX() >> 4; chunkX++)
            for (int chunkZ = base.getZ() >> 4; chunkZ <= max.getZ() >> 4; chunkZ++)
            {
                var chunk = level.getChunk(chunkX, chunkZ);
                for (int sectionY = base.getY() >> 4; sectionY <= max.getY() >> 4; sectionY++)
                {
                    int index = level.getSectionIndexFromSectionY(sectionY);
                    if (index < 0 || index >= chunk.getSections().length || chunk.getSections()[index].hasOnlyAir())
                        continue;
                    int fromX = Math.max(base.getX(), chunkX << 4), toX = Math.min(max.getX(), (chunkX << 4) + 15);
                    int fromZ = Math.max(base.getZ(), chunkZ << 4), toZ = Math.min(max.getZ(), (chunkZ << 4) + 15);
                    int fromY = Math.max(base.getY(), sectionY << 4), toY = Math.min(max.getY(), (sectionY << 4) + 15);
                    for (var at : BlockPos.betweenClosed(fromX, fromY, fromZ, toX, toY, toZ))
                        if (!chunk.getBlockState(at).isAir())
                            return false;
                }
            }
        return true;
    }

    public static boolean locked(ServerLevel level, BlockPos pos)
    {
        if (TravelService.worldMutation())
            return false;
        // Terra Harbor is not a transit area: its shell has its own player protection.
        return ShipStorage.locked(level, pos) || StationAccess.buildingAt(level, pos) || NavigationService.locked(level, pos) || physicalAreaBusy(level, new HullScan.Bounds(pos, pos), null);
    }

    /** How long a held-down plate or button waits before it tries to come up again. */
    static final int RELEASE_RETRY_TICKS = 10;

    /**
     * Called when a lock refuses a block change: a pressure plate or button that the lock keeps down tries again later. Its own tick reschedules only while
     * something presses it, so a plate stepped off during a jump, a move or a dock stayed down for good, and so did its door (0.9.0).
     */
    public static void retryRelease(ServerLevel level, BlockPos pos)
    {
        var state = level.getBlockState(pos);
        if ((state.getBlock() instanceof BasePressurePlateBlock || state.getBlock() instanceof ButtonBlock) && state.getSignal(level, pos, Direction.UP) > 0)
            level.scheduleTick(pos, state.getBlock(), RELEASE_RETRY_TICKS);
    }

    static boolean physicalAreaBusy(ServerLevel level, HullScan.Bounds bounds, Pending ignored)
    {
        String dimension = level.dimension().identifier().toString();
        if (UnresolvedJournals.areaBusy(level, bounds) || NaturalHabs.areaBusy(level, bounds))
            return true;
        return TravelService.pending(level.getServer()).values().stream().anyMatch(p -> p != ignored && (p.sourceDimension.equals(dimension) && p.sourceBounds.box().intersects(bounds.box()) || p.targetDimension.equals(dimension) && p.targetBounds.box().intersects(bounds.box())));
    }

    public static boolean areaBusy(ServerLevel level, HullScan.Bounds bounds)
    {
        return areaBusy(level, bounds, null, null);
    }

    public static boolean areaBusy(ServerLevel level, HullScan.Bounds bounds, UUID recallOwner)
    {
        return areaBusy(level, bounds, null, recallOwner);
    }

    static boolean areaBusy(ServerLevel level, HullScan.Bounds bounds, Pending ignored, UUID recallOwner)
    {
        return physicalAreaBusy(level, bounds, ignored) || ShipStorage.areaBusy(level, bounds, recallOwner) || NavigationService.areaBusy(level, bounds);
    }

    public static boolean inTransit(MinecraftServer server, CompoundTag ship)
    {
        if (ship == null)
            return false;
        String id = ship.getStringOr("id", "");
        return physicalBusy(server, ship) || ShipStorage.active(server, id) || NavigationService.pending(server, id);
    }

    public static boolean physicalBusy(MinecraftServer server, CompoundTag ship)
    {
        if (ship == null)
            return false;
        String id = ship.getStringOr("id", ""), dimension = ship.getStringOr("dimension", "");
        if (UnresolvedJournals.shipBusy(server, id))
            return true;
        var bounds = WorldStore.bounds(ship);
        return TravelService.pending(server).values().stream().anyMatch(p -> !id.isEmpty() && p.ship.equals(id) || p.sourceDimension.equals(dimension) && p.sourceBounds.box().intersects(bounds.box()) || p.targetDimension.equals(dimension) && p.targetBounds.box().intersects(bounds.box()));
    }

    public static boolean busy(MinecraftServer server, CompoundTag ship)
    {
        return inTransit(server, ship) || ship != null && Boarding.boarding(server, ship.getStringOr("id", ""));
    }

    public static boolean active(MinecraftServer server)
    {
        return ShipStorage.active(server) || physicalTransferActive(server);
    }

    static boolean physicalTransferActive(MinecraftServer server)
    {
        return StationAccess.exclusiveConstruction(server) || !WorldStore.get(server).list("stationBoarding").isEmpty() || !TravelService.pending(server).isEmpty();
    }

    public static boolean physicalBusy(ServerPlayer player)
    {
        return TravelService.pending(player.level().getServer()).values().stream().anyMatch(p -> p.crew.containsKey(player.getUUID()));
    }

    public static boolean busy(ServerPlayer player)
    {
        return Boarding.busy(player) || NavigationService.busy(player) || physicalBusy(player);
    }

    private TransferLocks()
    {
    }
}
