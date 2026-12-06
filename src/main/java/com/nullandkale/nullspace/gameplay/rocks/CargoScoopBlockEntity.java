package com.nullandkale.nullspace.gameplay.rocks;

import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmMachine;
import com.nullandkale.nullspace.gameplay.farms.FarmMachines;
import com.nullandkale.nullspace.gameplay.farms.FarmMenu;
import com.nullandkale.nullspace.gameplay.farms.FarmStop;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * A Cargo Scoop (docs/design/planet-farms.md#asteroid-mining): a ship block, powered by the ship as a weapon is. When its ship's cannon breaks a rock within
 * {@link Rocks#REACH}, what the rock held goes straight into the containers touching it ({@link #collect}). Its slot holds drones: while its ship is in a zone
 * with rocks and someone is aboard (a station needs nobody), they break the nearest rock in reach one at a time, slower than flying and shooting, and bring what
 * it held into the same containers. Drone mining is a farm machine's work ({@link FarmMachines}): on a server a station's scoop is kept loaded by its switch.
 */
public final class CargoScoopBlockEntity extends BaseContainerBlockEntity implements FarmMachine
{
    public static final String KIND = "cargo_scoop";

    /** Drones the slot holds, as many as a Tree Farm's. */
    public static final int DRONES = 8;

    /** Ticks for one drone to break a rock; drones share the work, so a full slot breaks one every 100 ticks, a little faster than a field comes back. */
    public static final int MINE_TICKS = 800;

    private NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);
    private FarmStop status = FarmStop.READY;
    private int mined;
    private long nextMine;
    private UUID ownerId;
    private String ownerName = "";

    public CargoScoopBlockEntity(BlockPos pos, BlockState state)
    {
        super(FarmBlocks.CARGO_SCOOP_ENTITY, pos, state);
    }

    /**
     * Gathers what a rock the ship's cannon broke held into its scoops' containers: those of each powered scoop aboard, in order, until it is all in. Returns
     * what found no room, which is lost; a ship without a scoop loses it all.
     */
    public static List<ItemStack> collect(ServerLevel level, CompoundTag ship, List<ItemStack> drops)
    {
        var left = new ArrayList<ItemStack>();
        drops.forEach(stack -> left.add(stack.copy()));
        for (var pos : ShipTopology.discover(level, ship).stream().sorted(Comparator.comparingLong(BlockPos::asLong)).toList())
            if (level.getBlockEntity(pos) instanceof CargoScoopBlockEntity scoop && scoop.powered(level, ship))
                scoop.deposit(scoop.containers(level), left);
        left.removeIf(ItemStack::isEmpty);
        return left;
    }

    @Override
    public String kind()
    {
        return KIND;
    }

    /** Rocks are scene data and the scoop's work moves items, so loading its own chunk is all it needs. */
    @Override
    public TicketType ticket()
    {
        return FarmMachines.LOADING;
    }

    @Override
    public int[] reach()
    {
        return new int[]{worldPosition.getX(), worldPosition.getZ(), worldPosition.getX(), worldPosition.getZ()};
    }

    /** Rocks its drones have broken since it was placed. */
    public int mined()
    {
        return mined;
    }

    private CompoundTag vessel(ServerLevel level)
    {
        var vessel = WorldStore.get(level.getServer()).at(level, worldPosition);
        return vessel == null || vessel.getBooleanOr("hab", false) ? null : vessel;
    }

    /** Switched on aboard a ship whose systems give weapons power (a ship without systems powers everything). */
    boolean powered(ServerLevel level, CompoundTag vessel)
    {
        return ShipSystems.active(vessel, worldPosition) && ShipSystems.power(level, vessel, PowerBus.System.WEAPONS) >= 1;
    }

    private static boolean manned(ServerLevel level, CompoundTag vessel)
    {
        var store = WorldStore.get(level.getServer());
        String id = vessel.getStringOr("id", "");
        for (var player : level.players())
        {
            var aboard = store.at(level, player.blockPosition());
            if (aboard != null && aboard.getStringOr("id", "").equals(id))
                return true;
        }
        return false;
    }

    /** Where the vessel is among the rocks: its middle, in its region's frame. */
    private static Vec3 middle(CompoundTag vessel)
    {
        return SceneService.pose(vessel).toUniverse(new Vec3(vessel.getIntOr("width", 32) / 2., vessel.getIntOr("height", 32) / 2., vessel.getIntOr("depth", 32) / 2.));
    }

    /** The containers touching the scoop: chests and the like, not machines. */
    private List<Container> containers(ServerLevel level)
    {
        var found = new ArrayList<Container>();
        for (var direction : Direction.values())
        {
            var at = worldPosition.relative(direction);
            if (!level.hasChunkAt(at) || level.getBlockEntity(at) instanceof MachineBlockEntity || level.getBlockEntity(at) instanceof FarmMachine)
                continue;
            var container = HopperBlockEntity.getContainerAt(level, at);
            if (container != null)
                found.add(container);
        }
        return found;
    }

    /** Puts what it can of {@code stacks} into the containers, shrinking each stack by what went in. */
    private void deposit(List<Container> containers, List<ItemStack> stacks)
    {
        for (int i = 0; i < stacks.size(); i++)
            for (var container : containers)
            {
                if (stacks.get(i).isEmpty())
                    break;
                stacks.set(i, HopperBlockEntity.addItem(null, container, stacks.get(i), null));
                container.setChanged();
            }
    }

    /** Whether all of {@code stacks} would go into the containers. */
    private static boolean fits(List<Container> containers, List<ItemStack> stacks)
    {
        var copies = new ArrayList<Container>();
        for (var container : containers)
        {
            var copy = new SimpleContainer(container.getContainerSize());
            for (int i = 0; i < container.getContainerSize(); i++)
                copy.setItem(i, container.getItem(i).copy());
            copies.add(copy);
        }
        for (var stack : stacks)
        {
            var left = stack.copy();
            for (var copy : copies)
                if (!left.isEmpty())
                    left = HopperBlockEntity.addItem(null, copy, left, null);
            if (!left.isEmpty())
                return false;
        }
        return true;
    }

    /** Empty slots across the containers touching it: the room its screen shows. */
    private int room(ServerLevel level)
    {
        int free = 0;
        for (var container : containers(level))
            for (int i = 0; i < container.getContainerSize(); i++)
                if (container.getItem(i).isEmpty())
                    free++;
        return free;
    }

    @Override
    public FarmStop problem(ServerLevel level)
    {
        var vessel = vessel(level);
        if (vessel == null)
            return FarmStop.NOT_ABOARD;
        if (!level.dimension().equals(TravelService.SPACE))
            return FarmStop.NO_ROCKS;
        if (!StationAccess.station(vessel) && !manned(level, vessel))
            return FarmStop.NOBODY_ABOARD;
        if (!powered(level, vessel))
            return FarmStop.NO_POWER;
        if (items.getFirst().isEmpty())
            return FarmStop.NO_MINERS;
        var containers = containers(level);
        if (containers.isEmpty())
            return FarmStop.NO_HOLD;
        if (room(level) == 0)
            return FarmStop.OUTPUT_FULL;
        if (Rocks.nearest(level.getServer(), LocalSpaces.address(vessel), middle(vessel), Rocks.REACH).isEmpty())
            return FarmStop.NO_ROCKS;
        return null;
    }

    @Override
    public boolean due(long time)
    {
        return time >= nextMine;
    }

    /** One rock: the nearest in reach, broken if what it holds fits, then the next one due when the drones have had time to break it. */
    @Override
    public FarmStop work(ServerLevel level)
    {
        var vessel = vessel(level);
        var server = level.getServer();
        String address = LocalSpaces.address(vessel);
        var rock = Rocks.nearest(server, address, middle(vessel), Rocks.REACH);
        if (rock.isEmpty())
            return FarmStop.NO_ROCKS;
        var containers = containers(level);
        var held = Rocks.held(server, address, rock.getAsInt());
        if (!fits(containers, held))
            return FarmStop.OUTPUT_FULL;
        var drops = new ArrayList<>(Rocks.breakRock(server, address, rock.getAsInt()));
        deposit(containers, drops);
        mined++;
        nextMine = level.getGameTime() + MINE_TICKS / Math.max(1, items.getFirst().getCount());
        setChanged();
        return null;
    }

    /** The drones in its slot, and the empty slots left in the containers touching it. */
    @Override
    public int[] readings(ServerLevel level)
    {
        return new int[]{items.getFirst().getCount(), room(level)};
    }

    @Override
    public FarmStop status()
    {
        return status;
    }

    @Override
    public void status(FarmStop status)
    {
        if (this.status != status)
        {
            this.status = status;
            setChanged();
        }
    }

    @Override
    public String ownerName()
    {
        return ownerName;
    }

    @Override
    public void owner(UUID id, String name)
    {
        ownerId = id;
        ownerName = name == null ? "" : name;
        setChanged();
    }

    @Override
    public int getContainerSize()
    {
        return 1;
    }

    @Override
    public int getMaxStackSize()
    {
        return DRONES;
    }

    @Override
    protected NonNullList<ItemStack> getItems()
    {
        return items;
    }

    @Override
    protected void setItems(NonNullList<ItemStack> items)
    {
        this.items = items;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack)
    {
        return stack.is(FarmBlocks.DRONE_ITEM);
    }

    @Override
    protected Component getDefaultName()
    {
        return Component.translatable("block.nullspace.cargo_scoop");
    }

    @Override
    protected AbstractContainerMenu createMenu(int id, Inventory inventory)
    {
        return new FarmMenu(id, inventory, this);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state)
    {
        if (level instanceof ServerLevel server)
            FarmMachines.removed(server, pos);
        super.preRemoveSideEffects(pos, state);
    }

    @Override
    protected void loadAdditional(ValueInput input)
    {
        super.loadAdditional(input);
        items = NonNullList.withSize(1, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, items);
        status = FarmStop.of(input.getIntOr("Status", 0));
        mined = Math.max(0, input.getIntOr("Mined", 0));
        nextMine = input.getLongOr("NextMine", 0);
        ownerName = input.getStringOr("OwnerName", "");
        ownerId = input.getString("Owner").map(text ->
        {
            try
            {
                return UUID.fromString(text);
            }
            catch (IllegalArgumentException bad)
            {
                return null;
            }
        }).orElse(null);
    }

    @Override
    protected void saveAdditional(ValueOutput output)
    {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output, items);
        output.putInt("Status", status.ordinal());
        output.putInt("Mined", mined);
        output.putLong("NextMine", nextMine);
        output.putString("OwnerName", ownerName);
        if (ownerId != null)
            output.putString("Owner", ownerId.toString());
    }
}
