package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.mixin.ServerLevelEntitiesAccessor;
import com.nullandkale.nullspace.core.operations.*;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.StationConstruction;
import com.nullandkale.nullspace.gameplay.ship.ShipIntegrity;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.shipyard.RoomEntities;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.RecordJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.worldgen.encounters.EncounterSites;
import com.nullandkale.nullspace.worldgen.encounters.SitePoints;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationRooms;

import java.io.IOException;
import java.util.*;

import net.fabricmc.fabric.api.event.player.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.*;

/** Building station rooms: reserving space, paying with kits, the build queue and expansion. */
public final class StationBuilds
{

    static BlockPos reserve(MinecraftServer server)
    {
        return reserve(server, 32, 32);
    }

    static BlockPos reserve(MinecraftServer server, int width, int depth)
    {
        return reserve(server, width, depth, 0).orElseThrow(() -> new IllegalArgumentException("No free space construction sections remain"));
    }

    static Optional<BlockPos> reserve(MinecraftServer server, int width, int depth, int first)
    {
        return TransferLocks.freeSpace(server, width, depth, first);
    }

    static ListTag encode(StationBlueprint.Plan plan)
    {
        var list = new ListTag();
        for (var e : plan.blocks().entrySet())
        {
            var t = new CompoundTag();
            t.putLong("pos", e.getKey().asLong());
            t.put("state", NbtUtils.writeBlockState(e.getValue()));
            list.add(t);
        }
        return list;
    }

    public static CompoundTag queue(MinecraftServer server, String id, String name, String address, Vec3 position, String owner, StationBlueprint.Plan plan, boolean foundation)
    {
        return queue(server, id, name, address, position, owner, plan, foundation, new CompoundTag());
    }

    /** Ambient places use their own storage range and never consume a player's station quota. */
    public static CompoundTag queueAmbient(MinecraftServer server, String id, String name, String address, Vec3 position, StationBlueprint.Plan plan, CompoundTag metadata)
    {
        return queue(server, id, name, address, position, "", plan, false, metadata);
    }

    static CompoundTag queue(MinecraftServer server, String id, String name, String address, Vec3 position, String owner, StationBlueprint.Plan plan, boolean foundation, CompoundTag metadata)
    {
        boolean ambient = metadata.getBooleanOr("worldGenerated", false);
        var store = WorldStore.get(server);
        var existing = store.repository().find(id);
        if (existing != null)
            return existing;
        // (A placed hab is a registered station with no owner, like an ambient place: it is not one of a player's stations.)
        long count = store.ships().stream().map(t -> (CompoundTag) t).filter(s -> StationAccess.station(s) && !s.getBooleanOr("hab", false) && s.getStringOr("owner", "").equals(owner)).count();
        if (!ambient && count >= 32)
            throw new IllegalArgumentException("Station quota reached for this owner");
        int width = StationSpace.extent(plan, true), depth = StationSpace.extent(plan, false);
        var base = ambient ? reserve(server, width, depth, 6000).orElse(null) : reserve(server, width, depth);
        if (base == null)
            return null;
        var level = server.getLevel(TravelService.SPACE);
        if (level == null)
            throw new IllegalArgumentException("Space dimension unavailable");
        var s = metadata.copy();
        if (!plan.points().isEmpty())
            SitePoints.write(s, plan.points());
        s.putString("id", id);
        s.putString("kind", "station");
        s.putString("home", name);
        s.putString("owner", owner);
        s.putString("dimension", TravelService.SPACE.identifier().toString());
        s.putString("localSpace", address);
        s.putString("access", owner.isEmpty() ? "public" : "private");
        s.putLong("base", base.asLong());
        s.putLong("controller", base.offset(plan.core()).asLong());
        s.putInt("width", width);
        s.putInt("depth", depth);
        s.putInt("height", 32);
        ShipRepository.setPosition(s, position);
        s.put("crew", new ListTag());
        s.put("stationBuild", encode(plan));
        s.putBoolean("foundation", foundation);
        s.putInt("stationVersion", 1);
        s.putBoolean("buildPaid", owner.isEmpty());
        var build = BuildJournal.begin(level, "station-core", List.of(id), plan.blocks().keySet().stream().map(base::offset).toList());
        build.step(() ->
        {
            s.putString("buildJournal", build.fileName());
            store.ships().add(s);
            store.requestSave();
            return null;
        });
        begin(server, s);
        return s;
    }

    static ItemStack kit(ServerPlayer p, Item item)
    {
        for (int i = 0; i < p.getInventory().getContainerSize(); i++)
        {
            var stack = p.getInventory().getItem(i);
            if (stack.is(item))
                return stack;
        }
        throw new IllegalArgumentException("Carry a crafted " + new ItemStack(item).getHoverName().getString() + " first");
    }

    /** A receipt is stored atomically with player inventory; a redeemed kit cannot create twice. */
    static String receipt(ServerPlayer p, ItemStack stack)
    {
        var data = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        String token = data.getStringOr("stationReceipt", "");
        if (!token.isEmpty() && WorldStore.get(p.level().getServer()).section("stationReceipts").contains(token))
            throw new IllegalArgumentException("That kit was already deployed; its inventory receipt is being settled");
        if (token.isEmpty())
        {
            token = UUID.randomUUID().toString();
            data.putString("stationReceipt", token);
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(data));
        }
        p.level().getServer().getPlayerList().saveAll();
        try
        {
            var file = p.level().getServer().getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(p.getUUID() + ".dat");
            if (!WorldStore.read(file).toString().contains(token))
                throw new IllegalStateException("Could not verify the saved inventory receipt; construction has not been committed");
        }
        catch (IOException unreadable)
        {
            throw new IllegalStateException("Cannot verify the saved construction inventory", unreadable);
        }
        return token;
    }

    static void redeem(ServerPlayer p, ItemStack stack, String token, int cost)
    {
        var ledger = WorldStore.get(p.level().getServer()).section("stationReceipts");
        if (ledger.contains(token))
            throw new IllegalArgumentException("This kit has already been deployed");
        ledger.putInt(token, p.isCreative() ? 0 : cost);
        for (var tag : WorldStore.get(p.level().getServer()).ships())
        {
            var s = (CompoundTag) tag;
            if (StationService.idOf(s).equals(token) || s.getStringOr("buildReceipt", "").equals(token))
                s.putBoolean("buildPaid", true);
        }
        WorldStore.get(p.level().getServer()).requestSave();
        if (!p.isCreative())
            stack.shrink(cost);
        stack.remove(DataComponents.CUSTOM_DATA);
        p.level().getServer().getPlayerList().saveAll();
    }

    /** Grows a station's area to {@code size} by {@code size} from its base, keeping its blocks and systems: refused while anything is in the new area's way. */
    static void grow(ServerPlayer player, CompoundTag station, int size)
    {
        grow(player.level(), station, size, size);
    }

    /** Grows a station's area to {@code width} by {@code depth} from its base, keeping everything in it; refused while the new part is not clear. */
    static void grow(ServerLevel level, CompoundTag station, int width, int depth)
    {
        width = Math.max(width, station.getIntOr("width", 32));
        depth = Math.max(depth, station.getIntOr("depth", 32));
        if (station.getIntOr("width", 32) >= width && station.getIntOr("depth", 32) >= depth)
            return;
        requireRoom(level, station, width, depth);
        int w = width, d = depth;
        RecordJournal.run(level.getServer(), "expand-station", () ->
        {
            SystemsUpgrade.resizeStation(level, station, w, d);
            return null;
        });
    }

    /** Refuses unless a station's area could grow to {@code width} by {@code depth}: no other vessel there, no blocks and nobody in the new part. */
    static void requireRoom(ServerLevel level, CompoundTag station, int width, int depth)
    {
        var base = WorldStore.pos(station, "base");
        var oldBounds = WorldStore.bounds(station);
        var bounds = new HullScan.Bounds(base, base.offset(width - 1, 31, depth - 1));
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var other = (CompoundTag) tag;
            if (other != station && other.getStringOr("dimension", "").equals(station.getStringOr("dimension", "")) && WorldStore.bounds(other).box().intersects(bounds.box()))
                throw new IllegalArgumentException("The station's full area overlaps another registered vessel");
        }
        for (int x = base.getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = base.getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                level.getChunk(x, z);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (!oldBounds.contains(at) && !level.getBlockState(at).isAir())
                throw new IllegalArgumentException("The station's full area is obstructed at " + at.toShortString() + "; existing blocks are preserved");
        if (HullEntities.inBox(level, Entity.class, bounds.box()).stream().anyMatch(e -> !oldBounds.box().contains(e.position())))
            throw new IllegalArgumentException("Move occupants out of the station's full area first");
    }

    /** Whether every chunk of an area has loaded its entities (they load after the chunk, on other threads). */
    static boolean entitiesLoaded(ServerLevel level, HullScan.Bounds bounds)
    {
        var entities = ((ServerLevelEntitiesAccessor) level).nullspace$entities();
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                if (!entities.areEntitiesLoaded(ChunkPos.pack(x, z)))
                    return false;
        return true;
    }

    /**
     * A station's blocks being placed (docs/design/operations.md): an operation from the moment a build is queued until its last block is down. One
     * build places blocks each tick, a player's own work before the world's; a build that is waiting (for payment, for its area's creatures and items to
     * load, for players to leave a station being regenerated) uses no turn, so it never holds up the others. Its subject is the station's id.
     */
    public static final OperationKind<String> BUILD = new OperationKind<>("station-build", ServerContext.Phase.TRAVEL, 1)
    {
        @Override
        protected Step step(MinecraftServer server, Operation operation, String id)
        {
            return StationBuilds.step(server, operation, id);
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var tag : List.copyOf(WorldStore.get(server).ships()))
                if (((CompoundTag) tag).contains("stationBuild"))
                    begin(server, (CompoundTag) tag);
        }

        @Override
        protected boolean gone(MinecraftServer server, Operation operation, String id)
        {
            var s = WorldStore.get(server).repository().find(id);
            return s == null || !s.contains("stationBuild");
        }
    };

    /** The build operation of a station whose record holds blocks to place: started now, or the one already running; none once it is built. */
    public static Optional<Operation> begin(MinecraftServer server, CompoundTag s)
    {
        if (s == null || !s.contains("stationBuild"))
            return Optional.empty();
        String id = s.getStringOr("id", "");
        return Optional.of(Operations.start(server, BUILD, id, id, s.getBooleanOr("worldGenerated", false) ? 0 : 1));
    }

    static OperationKind.Step step(MinecraftServer server, Operation operation, String id)
    {
        var progress = StationService.PROGRESS.state(server);
        var s = WorldStore.get(server).repository().find(id);
        if (!s.getBooleanOr("buildPaid", true))
        {
            operation.waiting("awaiting payment");
            return OperationKind.Step.WAITING;
        }
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        StationSpace.chunks(level, s);
        if (!s.contains("buildJournal"))
        {
            if (TransferLocks.busy(server, s))
            {
                operation.waiting("travel at the station");
                return OperationKind.Step.WAITING;
            }
            var base = WorldStore.pos(s, "base");
            var positions = s.getListOrEmpty("stationBuild").stream().map(t -> base.offset(WorldStore.pos((CompoundTag) t, "pos"))).toList();
            var migrated = BuildJournal.begin(level, "station-legacy-build", List.of(id), positions);
            migrated.step(() ->
            {
                s.putString("buildJournal", migrated.fileName());
                return null;
            });
        }
        var build = BuildJournal.resume(level, s.getStringOr("buildJournal", ""));
        boolean[] progressed = {false};
        String[] waitingFor = {"waiting"};
        {
            build.step(() ->
            {
                var base = WorldStore.pos(s, "base");
                var blocks = s.getListOrEmpty("stationBuild");
                int index = progress.getOrDefault(id, 0);
                boolean regeneration = s.getBooleanOr("stationRegeneration", false);
                if (regeneration && HullEntities.inBox(level, Entity.class, WorldStore.bounds(s).box()).stream().anyMatch(e -> e instanceof ServerPlayer))
                {
                    waitingFor[0] = "players aboard the station being regenerated";
                    return null;
                }
                if (index == 0 && (regeneration || s.getBooleanOr("worldGenerated", false)))
                {
                    // A storage area is used again once a place in it is gone, and the place before may have left entities behind: item frames with their
                    // items, stands, drops. They load after their chunks, so a removal that runs while nobody is near misses them, and they would float in
                    // the new place. Wait until every chunk of the area has its entities, then clear all but players before the first block goes down.
                    if (!entitiesLoaded(level, WorldStore.bounds(s)))
                    {
                        waitingFor[0] = "the area's creatures and items loading";
                        return null;
                    }
                    for (var entity : HullEntities.inBox(level, Entity.class, WorldStore.bounds(s).box()))
                        if (!(entity instanceof Player))
                            entity.discard();
                }

                // An arrival hall is built before the platform it replaces is taken away, and whoever stands on the platform is brought into the hall between.
                int platformFrom = StationPlans.platformFrom(s, blocks.size());
                if (index >= platformFrom)
                    StationPlans.arrive(level, s);
                StationService.PLACING.set(true);
                try
                {
                    int end = Math.min(index < platformFrom ? platformFrom : blocks.size(), index + 384);
                    for (; index < end; index++)
                    {
                        var e = blocks.getCompound(index).orElseThrow();
                        var at = base.offset(WorldStore.pos(e, "pos"));
                        var state = NbtUtils.readBlockState(level.registryAccess().lookupOrThrow(Registries.BLOCK), e.getCompoundOrEmpty("state"));
                        if (s.getBooleanOr("stationRegeneration", false) && state.isAir() && level.getBlockEntity(at) instanceof Container container)
                            container.clearContent();
                        level.setBlock(at, state, 18);
                    }
                }
                finally
                {
                    StationService.PLACING.set(false);
                }
                progressed[0] = true;
                progress.put(id, index);
                if (index < blocks.size())
                    return null;
                // A Generator the plan marked to provision (Sol's tree farm) gets its own coal; the salvage's eight are shared by the rest.
                var provisioned = new HashMap<BlockPos, Integer>();
                for (var point : SitePoints.read(s))
                    if (point.name().equals(StationRooms.PROVISION))
                        provisioned.put(base.offset(point.pos()), Integer.parseInt(point.argument()));
                int salvageGenerators = s.contains("encounterKind") ? (int) blocks.stream().map(t -> base.offset(WorldStore.pos((CompoundTag) t, "pos"))).filter(at -> !provisioned.containsKey(at) && level.getBlockState(at).is(ModBlocks.GENERATOR)).count() : 0;
                int salvageFuel = 8;
                for (var entry : provisioned.entrySet())
                    FuelSystem.provision(level, entry.getKey(), entry.getValue());
                for (var entry : blocks)
                {
                    var block = (CompoundTag) entry;
                    var position = base.offset(WorldStore.pos(block, "pos"));
                    if (provisioned.containsKey(position))
                        continue;
                    if (s.contains("encounterKind") && level.getBlockState(position).is(ModBlocks.GENERATOR))
                    {
                        int share = salvageGenerators == 0 ? 0 : (salvageFuel + salvageGenerators - 1) / salvageGenerators;
                        FuelSystem.provision(level, position, share);
                        salvageFuel -= share;
                        salvageGenerators--;
                    }
                    else if (!s.contains("encounterKind"))
                        FuelSystem.provision(level, position, 64);
                }
                if (!ShipSystems.enabled(s))
                    SystemsUpgrade.upgrade(level, s);
                if (!s.getBooleanOr("stationInitialized", false))
                {
                    for (var device : s.getCompoundOrEmpty("systems").getListOrEmpty("devices"))
                    {
                        var d = (CompoundTag) device;
                        if (d.getStringOr("type", "").equals("nullspace:battery"))
                            d.putInt("energy", 1200);
                    }
                    // Designed rooms keep their containers empty (only a salvage site marks some to stock); their frames, stands, paintings and animals appear once, here.
                    if (s.getBooleanOr("generatedRooms", false))
                        RoomEntities.spawn(level, base, SitePoints.read(s));
                    if (s.contains("encounterKind"))
                        EncounterSites.stock(level, s);
                    else if (!s.getBooleanOr("generatedRooms", false) && s.getStringOr("owner", "").isEmpty())
                    {
                        for (var at : BlockPos.betweenClosed(WorldStore.bounds(s).min(), WorldStore.bounds(s).max()))
                            if ((level.getBlockEntity(at) instanceof BarrelBlockEntity || level.getBlockEntity(at) instanceof ChestBlockEntity) && level.getBlockEntity(at) instanceof Container container)
                            {
                                container.clearContent();
                                container.setItem(0, new ItemStack(Items.QUARTZ_BLOCK, 32));
                                container.setItem(1, new ItemStack(Items.IRON_INGOT, 16));
                                container.setChanged();
                                break;
                            }
                    }
                    // Sol's public air: a barrel of empty canisters beside the arrival hall's Air Supply, filled once.
                    for (var point : SitePoints.read(s))
                        if (point.name().equals(StationRooms.CANISTERS) && level.getBlockEntity(base.offset(point.pos())) instanceof Container barrel)
                        {
                            barrel.clearContent();
                            for (int i = 0; i < Integer.parseInt(point.argument()) && i < barrel.getContainerSize(); i++)
                                barrel.setItem(i, new ItemStack(ModBlocks.AIR_CANISTER));
                            barrel.setChanged();
                        }
                    s.putBoolean("stationInitialized", true);
                }
                ShipSystems.changed(level, base, false);
                s.remove("stationBuild");
                s.remove("buildJournal");
                s.remove("piecesBefore");
                s.remove("stationRegeneration");
                ShipIntegrity.stamp(level, WorldStore.pos(s, "controller"), id);
                progress.remove(id);
                StationPlans.arrive(level, s);
                s.remove("builtBefore");
                if (s.getBooleanOr("foundation", false))
                    StationConstruction.connectConstruction(server, s);
                else
                    StationConstruction.commissionConstruction(server, s);
                return null;
            });
        }
        if (!s.contains("stationBuild"))
        {
            build.commit();
            operation.done("built");
            return OperationKind.Step.FINISHED;
        }
        if (!progressed[0])
        {
            operation.waiting(waitingFor[0]);
            return OperationKind.Step.WAITING;
        }
        operation.running("placing " + progress.getOrDefault(id, 0) + "/" + s.getListOrEmpty("stationBuild").size());
        return OperationKind.Step.PROGRESSED;
    }

    private StationBuilds()
    {
    }
}
