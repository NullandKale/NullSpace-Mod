package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.SpaceMaterials;
import com.nullandkale.nullspace.core.ChunkHolds;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.Requests;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.ownership.CrewRelease;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRefresh;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;

/** Server-only delivery authority. Each delivery is one BUILD journal, rolled back whole if the server stops before it commits. */
public final class ShipYardService
{
    public enum DeliveryStage
    {
        PREPARED, HULL_PLACED, SHIP_REGISTERED, ORDER_CLEARED, QUEUED, WORLD_SAVED, COMMITTED
    }

    /** Durability checkpoints for the opt-in, fresh-process crash harness. */
    public static Consumer<DeliveryStage> deliveryObserver = stage ->
    {};

    public static IntConsumer placementObserver = count ->
    {};
    private static final String LOADING = "The delivery area's creatures and items are loading.";

    private static final class AreaLoading extends NotReady
    {
        AreaLoading()
        {
            super(LOADING);
        }
    }

    private static PadRegistry.Pad pad(ServerLevel level, BlockPos beacon)
    {
        if (level.dimension().equals(TravelService.SPACE))
            throw new IllegalArgumentException("Call ships at a surface landing pad, outside the space dimension.");
        if (!level.hasChunkAt(beacon) || !level.getBlockState(beacon).is(ModBlocks.SHIP_BEACON))
            throw new IllegalArgumentException("The ship beacon is missing. Place it on the pad's cobblestone ring.");
        if (TransferLocks.locked(level, beacon))
            throw new IllegalArgumentException("Wait for the ship already using this pad to finish travelling.");
        PadRefresh.near(level, beacon);
        var scanned = PadComputers.inspect(level, beacon);
        if (!scanned.valid())
            throw new IllegalArgumentException(scanned.message());
        var result = PadRepository.get(level.getServer()).dimension(level.dimension().identifier().toString()).stream().filter(p -> p.bounds().equals(scanned.pad())).findFirst().orElseThrow(() -> new IllegalArgumentException("Register this pad at its pad computer first. Keep the beacon on another" + " part of the ring."));
        PadRegistry.validate(level, result);
        var b = result.bounds();
        if (TransferLocks.areaBusy(level, new HullScan.Bounds(new BlockPos(b.minX(), b.y() + 1, b.minZ()), new BlockPos(b.maxX(), b.y() + 32, b.maxZ()))))
            throw new IllegalArgumentException("This pad is reserved by a ship's travel or recall");
        return result;
    }

    public record Preview(String message, int readiness)
    {}

    public static Preview preview(ServerPlayer player, BlockPos beacon, String selected)
    {
        var preset = ShipBlueprints.get(selected.isEmpty() ? ShipBlueprints.PRESETS.getFirst().id() : selected);
        try
        {
            var pad = pad(player.level(), beacon);
            var origin = ShipBlueprints.origin(preset, pad.bounds(), PadRegistry.buildHeight(player.level(), pad.bounds()));
            String problem = spaceProblem(player.level(), pad, preset, origin, player);
            if (!problem.isEmpty())
                return new Preview(problem, 0);
            int shortBy = shortfall(player, preset);
            if (shortBy > 0)
                return new Preview(price(player, preset) + "\nBring " + shortBy + " more to call it.\n" + preset.description(), 0);
            return new Preview("Ready to deliver at " + pad.name() + ". " + price(player, preset) + "\n" + preset.description() + "\nIncludes fuel, controller and a compact door + docking base.", 1);
        }
        catch (IllegalArgumentException invalid)
        {
            return new Preview(invalid.getMessage(), 0);
        }
    }

    public static void open(ServerPlayer player, BlockPos beacon, String selected, String notice)
    {
        var preset = ShipBlueprints.get(selected.isEmpty() ? ShipBlueprints.PRESETS.getFirst().id() : selected);
        var preview = preview(player, beacon, preset.id());
        String message = (notice.isEmpty() ? "" : notice + "\n") + preview.message();
        var issued = ComputerTerminal.issue(player, beacon, message, "shipyard", preset.id());
        var rows = issued.destinations().stream().map(d -> new TerminalPackets.Destination(d.id(), d.name(), d.id().equals(preset.id()) ? Integer.toString(preview.readiness()) : d.state())).toList();
        if (player.containerMenu != player.inventoryMenu)
            player.closeContainer();
        ServerPlayNetworking.send(player, new TerminalPackets.Open(issued.position(), issued.message(), issued.mode(), issued.value(), issued.session(), rows));
    }

    public static void action(ServerPlayer player, BlockPos beacon, String preset, boolean purchase)
    {
        if (!purchase)
        {
            open(player, beacon, preset, "");
            return;
        }
        // A delivery area still loading is waited for, never refused: the call runs again the moment it has loaded.
        Requests.whenReady(player, buyer ->
        {
            var delivered = deliver(buyer, beacon, preset);
            CrewRelease.authorize(delivered, buyer);
            WorldStore.get(buyer.level().getServer()).requestSave();
            open(buyer, beacon, preset, "DELIVERED: " + ShipBlueprints.get(preset).name() + ". Walk in, close the door, inspect and launch at the ship controller.");
        }, buyer -> open(buyer, beacon, preset, "Loading the delivery area; the ship is called as soon as it has loaded."), (buyer, refused) -> open(buyer, beacon, preset, ShipMessages.failure(refused)));
    }

    public static CompoundTag deliver(ServerPlayer player, BlockPos beacon, String presetId)
    {
        if (!player.isAlive() || player.distanceToSqr(beacon.getX() + .5, beacon.getY() + .5, beacon.getZ() + .5) > 64 || !player.mayInteract(player.level(), beacon) || TransferLocks.busy(player))
            throw new IllegalArgumentException("Move within 8 blocks of the beacon and wait for travel to finish.");
        var level = player.level();
        var selected = pad(level, beacon);
        var preset = ShipBlueprints.get(presetId);
        var origin = ShipBlueprints.origin(preset, selected.bounds(), PadRegistry.buildHeight(level, selected.bounds()));
        var store = WorldStore.get(level.getServer());
        String order = UUID.randomUUID().toString();
        checkSpace(level, selected, preset, origin, player);
        // Payment is checked before anything is built and taken only once the ship stands: a refused delivery takes nothing.
        int missing = shortfall(player, preset);
        if (missing > 0)
            throw new IllegalArgumentException("The " + preset.name() + " costs " + preset.price() + " green gem blocks. Bring " + missing + " more.");
        // Preview is read-only. Retire empty allocations only inside the owning BUILD.
        var retired = emptyAssignments(level, origin, preset);
        var footprint = ShipBlueprints.blocks(preset).keySet().stream().map(origin::offset).toList();
        var build = BuildJournal.begin(level, "shipyard-delivery", retired, footprint);
        build.onWorldSaved(() -> deliveryObserver.accept(DeliveryStage.WORLD_SAVED));
        build.onCommitted(() -> deliveryObserver.accept(DeliveryStage.COMMITTED));
        var delivered = build.step(() ->
        {
            if (!retired.isEmpty())
                store.ships().removeIf(tag -> retired.contains(((CompoundTag) tag).getStringOr("id", "")));
            deliveryObserver.accept(DeliveryStage.PREPARED);
            return complete(level, selected, preset, origin, order, player.getPlainTextName());
        });
        pay(player, preset);
        build.commit();
        deliveryObserver.accept(DeliveryStage.QUEUED);
        return delivered;
    }

    /** What the design costs and what the buyer carries, as the beacon shows it. */
    private static String price(ServerPlayer player, ShipBlueprints.Preset preset)
    {
        if (player.isCreative())
            return "Price: " + preset.price() + " green gem blocks (free in creative).";
        return "Price: " + preset.price() + " green gem blocks (you carry " + carried(player) + ").";
    }

    /** How many more green gem blocks the buyer needs; a creative player needs none. */
    public static int shortfall(ServerPlayer player, ShipBlueprints.Preset preset)
    {
        return player.isCreative() ? 0 : Math.max(0, preset.price() - carried(player));
    }

    public static int carried(ServerPlayer player)
    {
        return player.getInventory().countItem(SpaceMaterials.GREEN_GEM_BLOCK.asItem());
    }

    private static void pay(ServerPlayer player, ShipBlueprints.Preset preset)
    {
        if (player.isCreative())
            return;
        var inventory = player.getInventory();
        int owed = preset.price();
        for (int slot = 0; slot < inventory.getContainerSize() && owed > 0; slot++)
        {
            var stack = inventory.getItem(slot);
            if (!stack.is(SpaceMaterials.GREEN_GEM_BLOCK.asItem()))
                continue;
            int taken = Math.min(owed, stack.getCount());
            stack.shrink(taken);
            owed -= taken;
        }
        inventory.setChanged();
    }

    private static void checkSpace(ServerLevel level, PadRegistry.Pad pad, ShipBlueprints.Preset preset, BlockPos origin, ServerPlayer buyer)
    {
        String problem = spaceProblem(level, pad, preset, origin, buyer);
        if (problem.equals(LOADING))
            throw new AreaLoading();
        if (!problem.isEmpty())
            throw new IllegalArgumentException(problem);
    }

    private static String spaceProblem(ServerLevel level, PadRegistry.Pad pad, ShipBlueprints.Preset preset, BlockPos origin, ServerPlayer buyer)
    {
        var plan = ShipBlueprints.blocks(preset);
        var b = pad.bounds();
        if (origin.getY() < level.getMinY() || origin.getY() + preset.height() - 1 > level.getMaxY() || !level.getWorldBorder().isWithinBounds(origin) || !level.getWorldBorder().isWithinBounds(origin.offset(preset.width() - 1, 0, preset.depth() - 1)))
            return "This delivery would cross the world's height or border. Choose another pad.";
        if (!HullEntities.ready(level, new HullScan.Bounds(new BlockPos(b.minX(), b.y(), b.minZ()), new BlockPos(b.maxX(), level.getMaxY(), b.maxZ()))))
            return LOADING;
        for (int x = b.minX(); x <= b.maxX(); x++)
            for (int z = b.minZ(); z <= b.maxZ(); z++)
            {
                for (int y = b.y() + 1; y <= level.getMaxY(); y++)
                {
                    var at = new BlockPos(x, y, z);
                    if (y <= b.y() + 32 && TransferLocks.locked(level, at))
                        return "A ship is travelling through this pad. Wait for it to finish.";
                    var current = level.getBlockState(at);
                    if (!current.isAir())
                        return "Clear the pad and the sky above it first. " + ShipMessages.block(level, at) + " is in the delivery area at " + x + ", " + y + ", " + z + ". Existing blocks are kept.";
                    if (buyer != null && plan.containsKey(at.subtract(origin)) && !buyer.mayInteract(level, at))
                        return "You cannot build in part of this pad. Choose a pad you can use.";
                }
            }
        var bounds = new HullScan.Bounds(origin, origin.offset(preset.width() - 1, preset.height() - 1, preset.depth() - 1));
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                ChunkHolds.hold(level, x, z);
        if (!HullEntities.ready(level, bounds))
            return LOADING;
        var volume = bounds.box();
        var entities = HullEntities.inBounds(level, bounds);
        if (!entities.isEmpty())
            return "Move " + ShipMessages.entity(entities.getFirst()) + " out of the delivery area before calling a ship. Stand beside the ring.";
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var ship = (CompoundTag) tag;
            if (!ship.getStringOr("dimension", "").equals(pad.dimension()) || !WorldStore.bounds(ship).box().intersects(volume))
                continue;
            String problem = assignmentProblem(level, ship);
            if (!problem.isEmpty())
                return problem;
        }
        return "";
    }

    private static String assignmentProblem(ServerLevel level, CompoundTag ship)
    {
        String assigned = "This pad is assigned to another ship. Launch it or completely dismantle it.";
        if (ship.getStringOr("kind", "").equals("station") || ship.contains("dock") || !ship.getCompoundOrEmpty("dockLinks").isEmpty() || ship.contains("stationBuild"))
            return assigned;
        for (var tag : ship.getListOrEmpty("crew"))
        {
            String id = ((CompoundTag) tag).getStringOr("id", "");
            if (level.getServer().getPlayerList().getPlayers().stream().noneMatch(p -> p.getUUID().toString().equals(id)))
                return "The previous ship still has offline players aboard. Have them log in before" + " replacing it.";
        }
        var bounds = WorldStore.bounds(ship);
        if (bounds.max().getX() - bounds.min().getX() < 0 || bounds.max().getX() - bounds.min().getX() > 31 || bounds.max().getZ() - bounds.min().getZ() < 0 || bounds.max().getZ() - bounds.min().getZ() > 31 || bounds.max().getY() < bounds.min().getY())
            return assigned;
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
                ChunkHolds.hold(level, x, z);
        if (!HullEntities.ready(level, bounds))
            return LOADING;
        for (var pos : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (!level.getBlockState(pos).isAir())
                return "The previous ship still has " + ShipMessages.block(level, pos) + " at " + pos.toShortString() + ". Clear its whole area before replacing it.";
        var occupants = HullEntities.inBounds(level, bounds);
        if (!occupants.isEmpty())
            return "Move " + ShipMessages.entity(occupants.getFirst()) + " out of the previous ship's area before calling another ship.";
        return "";
    }

    private static Set<String> emptyAssignments(ServerLevel level, BlockPos origin, ShipBlueprints.Preset preset)
    {
        var volume = new HullScan.Bounds(origin, origin.offset(preset.width() - 1, preset.height() - 1, preset.depth() - 1)).box();
        var ids = new HashSet<String>();
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var ship = (CompoundTag) tag;
            if (ship.getStringOr("dimension", "").equals(level.dimension().identifier().toString()) && WorldStore.bounds(ship).box().intersects(volume) && assignmentProblem(level, ship).isEmpty())
                ids.add(ship.getStringOr("id", ""));
        }
        return ids;
    }

    private static CompoundTag complete(ServerLevel level, PadRegistry.Pad pad, ShipBlueprints.Preset preset, BlockPos origin, String order, String buyer)
    {
        int count = 0;
        for (var entry : ShipBlueprints.blocks(preset).entrySet())
        {
            var at = origin.offset(entry.getKey());
            if (level.getBlockState(at).isAir() && !level.setBlock(at, entry.getValue(), 18))
                throw new IllegalStateException("Could not place ship block at " + at);
            placementObserver.accept(++count);
        }
        deliveryObserver.accept(DeliveryStage.HULL_PLACED);
        for (var entry : ShipBlueprints.blocks(preset).entrySet())
            if (entry.getValue().is(ModBlocks.GENERATOR))
                FuelSystem.provision(level, origin.offset(entry.getKey()), FuelSystem.STARTING_COAL);
        var helm = origin.offset(preset.helm());
        HullScan.inspect(level, helm, pad.bounds(), true);
        var ship = ShipTopology.resolve(level, helm);
        ship.putString("shipyardOrder", order);
        ship.putString("blueprint", preset.id());
        ship.putString("name", preset.name());
        // Named for its buyer and design: the pad it stands on is only where it is (two ships on one pad were both called after it, December 12).
        ship.putString("home", buyer + "'s " + preset.name());
        if (preset.planned())
        {
            // Every room has its own Air Supply, so the doors are served before the air; the rooms show their frames and stands once.
            ship.putBoolean("generatedRooms", true);
            if (!ship.getBooleanOr("roomEntities", false))
            {
                RoomEntities.spawn(level, origin, ShipBlueprints.points(preset));
                ship.putBoolean("roomEntities", true);
            }
        }
        SystemsUpgrade.upgrade(level, ship);
        WorldStore.get(level.getServer()).requestSave();
        deliveryObserver.accept(DeliveryStage.SHIP_REGISTERED);
        deliveryObserver.accept(DeliveryStage.ORDER_CLEARED);
        return ship;
    }

    private ShipYardService()
    {
    }
}
