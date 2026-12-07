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
 * A Drone Bay (docs/design/planet-farms.md#asteroid-mining; the Cargo Scoop until the playtest of December 6, and still {@code cargo_scoop} in the registry so
 * older worlds keep theirs). A ship block that must open onto space: one of its sides has a clear way out of the hull, as an engine's exhaust does, and its
 * drones launch through it. Its slot holds up to {@link #DRONES} drones. While its ship is parked in a zone with rocks and someone is aboard (a station needs
 * nobody), each drone flies to a rock within {@link Rocks#REACH} at {@link #SPEED} blocks a second, mines it for {@link #MINE_TICKS} ticks with a beam, and
 * flies back with what it held, which goes into the containers touching the bay; so a parked ship clears much of a field, the far rocks slower. Drones also
 * fetch what the ship's cannon breaks within reach. It draws power only while drones are out (its own kind, {@code DRONES}). The drones are a picture, not
 * entities: the server keeps each trip's times and target and sends them to players near the bay ({@link DroneTrips}), who draw the flight and the beam.
 * Drone mining is a farm machine's work ({@link FarmMachines}): on a server a station's bay is kept loaded by its switch.
 */
public final class CargoScoopBlockEntity extends BaseContainerBlockEntity implements FarmMachine
{
    public static final String KIND = "cargo_scoop";

    /** Drones the slot holds, as many as a Tree Farm's. */
    public static final int DRONES = 8;

    /** Ticks a drone spends mining one rock: 20 seconds. */
    public static final int MINE_TICKS = 400;

    /** Ticks a drone spends picking up what the cannon broke. */
    public static final int FETCH_TICKS = 20;

    /** How fast a drone flies, in blocks a second. */
    public static final double SPEED = 10;

    /** Ticks between two drones leaving, so they go out one after another rather than all at once. */
    public static final int LAUNCH_GAP = 10;

    /** How far the ship may drift while drones are out before they are called home: a parked ship does not move. */
    static final double DRIFT = 1.5;

    /**
     * One drone's trip: the rock it mines (-1 for a fetch), the point it flies to in world coordinates (the rock's surface facing the bay, as the ship sees it
     * now), when it left, its flight each way and its time at the rock, and what it carries home once the rock broke.
     */
    static final class Trip
    {
        int rock;
        double x, y, z;
        long start;
        int out, work;
        boolean broken;
        List<ItemStack> cargo = new ArrayList<>();

        long arrives()
        {
            return start + out;
        }

        long mined()
        {
            return start + out + work;
        }

        long home()
        {
            return start + 2L * out + work;
        }
    }

    private NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);
    private final List<Trip> trips = new ArrayList<>();
    /** What the cannon broke within reach, waiting for a drone to fetch it: where it broke (world coordinates) and what it held. */
    private final List<Trip> fetches = new ArrayList<>();
    /** What drones brought home that found no room yet: it goes into the containers first, and no drone leaves while any waits. */
    private final List<ItemStack> held = new ArrayList<>();
    private FarmStop status = FarmStop.READY;
    private int mined;
    private long nextMine, nextLaunch, nextSync;
    /** Where the bay was among the rocks when its drones left (its region's frame); null with none out. */
    private Vec3 anchor;
    private UUID ownerId;
    private String ownerName = "";

    public CargoScoopBlockEntity(BlockPos pos, BlockState state)
    {
        super(FarmBlocks.CARGO_SCOOP_ENTITY, pos, state);
    }

    /** What became of a broken rock's drops: what found no bay or no room (lost), and whether a drone flies out to fetch the rest. */
    public record Collected(List<ItemStack> lost, boolean fetched)
    {}

    /**
     * What a rock the ship's cannon broke held, at {@code rock} (its centre, in its region's frame): the first powered bay aboard with drones that opens onto
     * space sends a drone to fetch it, and it comes home with the next trips; a powered bay without drones takes it straight in. What found no bay or no room is
     * lost; a ship without a bay loses it all.
     */
    public static Collected collect(ServerLevel level, CompoundTag ship, List<ItemStack> drops, Vec3 rock)
    {
        var left = new ArrayList<ItemStack>();
        drops.forEach(stack -> left.add(stack.copy()));
        var bays = ShipTopology.discover(level, ship).stream().sorted(Comparator.comparingLong(BlockPos::asLong)).map(level::getBlockEntity).filter(CargoScoopBlockEntity.class::isInstance).map(CargoScoopBlockEntity.class::cast).filter(bay -> bay.powered(level, ship)).toList();
        for (var bay : bays)
            if (!bay.items.getFirst().isEmpty() && bay.openSide(level, ship) != null)
            {
                bay.fetch(level, ship, rock, left);
                return new Collected(List.of(), true);
            }
        for (var bay : bays)
            bay.deposit(bay.containers(level), left);
        left.removeIf(ItemStack::isEmpty);
        return new Collected(left, false);
    }

    /** Queues a fetch: a drone flies to where the rock broke and brings {@code cargo} home. */
    private void fetch(ServerLevel level, CompoundTag ship, Vec3 rock, List<ItemStack> cargo)
    {
        var trip = new Trip();
        trip.rock = -1;
        var at = world(ship, rock);
        trip.x = at.x;
        trip.y = at.y;
        trip.z = at.z;
        trip.work = FETCH_TICKS;
        trip.broken = true;
        cargo.forEach(stack -> trip.cargo.add(stack.copy()));
        fetches.add(trip);
        nextMine = Math.min(nextMine, level.getGameTime());
        setChanged();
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

    /** Switched on aboard a ship whose pool has power for its drones (a ship without systems powers everything). */
    boolean powered(ServerLevel level, CompoundTag vessel)
    {
        return ShipSystems.active(vessel, worldPosition) && ShipSystems.power(level, vessel, PowerBus.System.DRONES) >= 1;
    }

    /** Drones out on trips now: while there are any, the bay draws power. */
    public int dronesOut()
    {
        return trips.size();
    }

    /** Whether one of its sides opens onto space, so its drones can launch. */
    public boolean facesSpace()
    {
        if (!(level instanceof ServerLevel server))
            return false;
        var vessel = vessel(server);
        return vessel != null && openSide(server, vessel) != null;
    }

    /**
     * The side its drones launch through: one whose way out of the hull is clear, every block from the bay to the edge of the vessel's area air, as an engine's
     * exhaust needs. The sides are tried in a fixed order, so the same one is found each time.
     */
    Direction openSide(ServerLevel level, CompoundTag vessel)
    {
        var bounds = WorldStore.bounds(vessel);
        for (var side : new Direction[]{Direction.NORTH, Direction.SOUTH, Direction.WEST, Direction.EAST, Direction.UP, Direction.DOWN})
        {
            var at = worldPosition.relative(side);
            boolean clear = true;
            while (bounds.contains(at))
            {
                if (!level.hasChunkAt(at) || !level.getBlockState(at).isAir())
                {
                    clear = false;
                    break;
                }
                at = at.relative(side);
            }
            if (clear)
                return side;
        }
        return null;
    }

    /** A point among the rocks (its region's frame) where the ship sees it now, in world coordinates. */
    private static Vec3 world(CompoundTag vessel, Vec3 universe)
    {
        var base = WorldStore.pos(vessel, "base");
        return SceneService.pose(vessel).toLocal(universe).add(base.getX(), base.getY(), base.getZ());
    }

    /** Where the bay is among the rocks: its block's centre, in its region's frame. */
    private Vec3 universe(CompoundTag vessel)
    {
        var base = WorldStore.pos(vessel, "base");
        return SceneService.pose(vessel).toUniverse(Vec3.atCenterOf(worldPosition).subtract(base.getX(), base.getY(), base.getZ()));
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
        if (openSide(level, vessel) == null)
            return FarmStop.SEALED_IN;
        if (!StationAccess.station(vessel) && !manned(level, vessel))
            return FarmStop.NOBODY_ABOARD;
        if (!powered(level, vessel))
            return FarmStop.NO_POWER;
        if (items.getFirst().isEmpty())
            return FarmStop.NO_MINERS;
        var containers = containers(level);
        if (containers.isEmpty())
            return FarmStop.NO_HOLD;
        if (trips.isEmpty() && fetches.isEmpty())
        {
            if (room(level) == 0 || !held.isEmpty() && !fits(containers, held))
                return FarmStop.OUTPUT_FULL;
            if (Rocks.nearest(level.getServer(), LocalSpaces.address(vessel), universe(vessel), Rocks.REACH, index -> false).isEmpty())
                return FarmStop.NO_ROCKS;
        }
        return null;
    }

    @Override
    public boolean due(long time)
    {
        return time >= nextMine;
    }

    /**
     * Its drones' work up to now: rocks mined at the end of their time break and go into the drones' holds, drones home empty their holds into the containers,
     * and a free drone leaves for the next fetch or the nearest unclaimed rock in reach whose yield fits. The ship drifting away calls every drone home.
     */
    @Override
    public FarmStop work(ServerLevel level)
    {
        var vessel = vessel(level);
        var server = level.getServer();
        String address = LocalSpaces.address(vessel);
        long now = level.getGameTime();
        var here = universe(vessel);
        boolean changed = false;
        if (anchor != null && here.distanceTo(anchor) > DRIFT)
        {
            recall(level);
            changed = true;
        }
        var containers = containers(level);
        if (!held.isEmpty())
        {
            deposit(containers, held);
            held.removeIf(ItemStack::isEmpty);
        }
        for (var trip : trips)
            if (!trip.broken)
            {
                Rocks.claim(server, address, trip.rock, trip.mined() + 200);
                if (now >= trip.mined())
                {
                    trip.cargo = new ArrayList<>(Rocks.breakRock(server, address, trip.rock));
                    trip.broken = true;
                    Rocks.release(server, address, trip.rock);
                    if (!trip.cargo.isEmpty())
                        mined++;
                    changed = true;
                }
            }
        for (var iterator = trips.iterator(); iterator.hasNext();)
        {
            var trip = iterator.next();
            if (!trip.broken || now < trip.home())
                continue;
            deposit(containers, trip.cargo);
            trip.cargo.stream().filter(stack -> !stack.isEmpty()).forEach(held::add);
            iterator.remove();
            changed = true;
        }
        int drones = items.getFirst().getCount();
        if (now >= nextLaunch && trips.size() < drones && held.isEmpty())
        {
            var side = openSide(level, vessel);
            var launch = Vec3.atCenterOf(worldPosition.relative(side));
            Trip next = null;
            if (!fetches.isEmpty())
                next = fetches.removeFirst();
            else
            {
                var carried = new ArrayList<ItemStack>();
                for (var trip : trips)
                    carried.addAll(trip.broken ? trip.cargo : Rocks.held(server, address, trip.rock));
                var rock = Rocks.nearest(server, address, here, Rocks.REACH, index -> Rocks.claimed(server, address, index, now));
                if (rock.isPresent())
                {
                    var wanted = new ArrayList<>(carried);
                    wanted.addAll(Rocks.held(server, address, rock.getAsInt()));
                    if (fits(containers, wanted))
                    {
                        var body = Rocks.body(server, address, rock.getAsInt());
                        var centre = world(vessel, body.center());
                        var toward = launch.subtract(centre);
                        var surface = centre.add(toward.lengthSqr() < 1.0E-6 ? Vec3.ZERO : toward.normalize().scale(body.radius()));
                        next = new Trip();
                        next.rock = rock.getAsInt();
                        next.x = surface.x;
                        next.y = surface.y;
                        next.z = surface.z;
                        next.work = MINE_TICKS;
                    }
                }
            }
            if (next != null)
            {
                next.start = now;
                next.out = Math.max(20, (int) Math.ceil(launch.distanceTo(new Vec3(next.x, next.y, next.z)) / SPEED * 20));
                if (next.rock >= 0)
                    Rocks.claim(server, address, next.rock, next.mined() + 200);
                if (trips.isEmpty())
                    anchor = here;
                trips.add(next);
                nextLaunch = now + LAUNCH_GAP;
                changed = true;
            }
        }
        if (trips.isEmpty())
            anchor = null;
        long next = now + 20;
        for (var trip : trips)
            next = Math.min(next, trip.broken ? trip.home() : trip.mined());
        if (trips.size() < drones && (!fetches.isEmpty() || held.isEmpty()))
            next = Math.min(next, Math.max(nextLaunch, now + 1));
        nextMine = Math.max(now + 1, next);
        if (changed || now >= nextSync)
            sync(level);
        setChanged();
        if (trips.isEmpty() && !held.isEmpty())
            return FarmStop.OUTPUT_FULL;
        return null;
    }

    /** Every drone comes home at once: what a drone that broke its rock carries waits for room in the containers; a rock not yet broken stays. */
    private void recall(ServerLevel level)
    {
        var vessel = vessel(level);
        String address = vessel == null ? "" : LocalSpaces.address(vessel);
        for (var trip : trips)
            if (trip.broken)
                trip.cargo.stream().filter(stack -> !stack.isEmpty()).forEach(held::add);
            else if (vessel != null)
                Rocks.release(level.getServer(), address, trip.rock);
        for (var fetch : fetches)
            fetch.cargo.stream().filter(stack -> !stack.isEmpty()).forEach(held::add);
        trips.clear();
        fetches.clear();
        anchor = null;
        deposit(containers(level), held);
        held.removeIf(ItemStack::isEmpty);
        sync(level);
        setChanged();
    }

    @Override
    public void stopped(ServerLevel level)
    {
        if (!trips.isEmpty() || !fetches.isEmpty())
            recall(level);
    }

    /** Sends the trips out now to the players near the bay, who draw them; an empty list clears its picture. */
    private void sync(ServerLevel level)
    {
        nextSync = level.getGameTime() + 100;
        var side = trips.isEmpty() ? Direction.UP : java.util.Objects.requireNonNullElse(vessel(level) == null ? null : openSide(level, vessel(level)), Direction.UP);
        var views = trips.stream().map(t -> new DroneTrips.Flight(t.x, t.y, t.z, t.start, t.out, t.work, t.rock < 0)).toList();
        DroneTrips.send(level, worldPosition, side, views);
    }

    /** The drones out on trips, and the empty slots left in the containers touching it. */
    @Override
    public int[] readings(ServerLevel level)
    {
        return new int[]{trips.size(), room(level)};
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
        {
            for (var trip : trips)
                if (!trip.broken && vessel(server) != null)
                    Rocks.release(server.getServer(), LocalSpaces.address(vessel(server)), trip.rock);
            trips.clear();
            DroneTrips.send(server, pos, Direction.UP, List.of());
            // What drones carried home and found no room for falls out with the bay's slot.
            held.forEach(stack -> net.minecraft.world.Containers.dropItemStack(server, pos.getX(), pos.getY(), pos.getZ(), stack));
            held.clear();
            FarmMachines.removed(server, pos);
        }
        super.preRemoveSideEffects(pos, state);
    }

    /** A trip as it is saved, with what its drone carries; read and written through the block entity's own registry-aware storage. */
    private static final com.mojang.serialization.Codec<Trip> TRIP = com.mojang.serialization.codecs.RecordCodecBuilder.create(i -> i.group(com.mojang.serialization.Codec.INT.fieldOf("rock").forGetter(t -> t.rock), com.mojang.serialization.Codec.DOUBLE.fieldOf("x").forGetter(t -> t.x), com.mojang.serialization.Codec.DOUBLE.fieldOf("y").forGetter(t -> t.y), com.mojang.serialization.Codec.DOUBLE.fieldOf("z").forGetter(t -> t.z), com.mojang.serialization.Codec.LONG.fieldOf("start").forGetter(t -> t.start), com.mojang.serialization.Codec.INT.fieldOf("out").forGetter(t -> t.out), com.mojang.serialization.Codec.INT.fieldOf("work").forGetter(t -> t.work), com.mojang.serialization.Codec.BOOL.fieldOf("broken").forGetter(t -> t.broken), ItemStack.CODEC.listOf().optionalFieldOf("cargo", List.of()).forGetter(t -> t.cargo.stream().filter(stack -> !stack.isEmpty()).toList())).apply(i, (rock, x, y, z, start, out, work, broken, cargo) ->
    {
        var trip = new Trip();
        trip.rock = rock;
        trip.x = x;
        trip.y = y;
        trip.z = z;
        trip.start = start;
        trip.out = out;
        trip.work = work;
        trip.broken = broken;
        trip.cargo = new ArrayList<>(cargo);
        return trip;
    }));

    @Override
    protected void loadAdditional(ValueInput input)
    {
        super.loadAdditional(input);
        items = NonNullList.withSize(1, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, items);
        status = FarmStop.of(input.getIntOr("Status", 0));
        mined = Math.max(0, input.getIntOr("Mined", 0));
        nextMine = input.getLongOr("NextMine", 0);
        trips.clear();
        fetches.clear();
        held.clear();
        anchor = null;
        input.read("Trips", TRIP.listOf()).ifPresent(trips::addAll);
        input.read("Fetches", TRIP.listOf()).ifPresent(fetches::addAll);
        input.read("Held", ItemStack.CODEC.listOf()).ifPresent(held::addAll);
        if (input.getBooleanOr("Anchored", false))
            anchor = new Vec3(input.getDoubleOr("AnchorX", 0), input.getDoubleOr("AnchorY", 0), input.getDoubleOr("AnchorZ", 0));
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
        output.store("Trips", TRIP.listOf(), List.copyOf(trips));
        output.store("Fetches", TRIP.listOf(), List.copyOf(fetches));
        output.store("Held", ItemStack.CODEC.listOf(), held.stream().filter(stack -> !stack.isEmpty()).toList());
        if (anchor != null)
        {
            output.putBoolean("Anchored", true);
            output.putDouble("AnchorX", anchor.x);
            output.putDouble("AnchorY", anchor.y);
            output.putDouble("AnchorZ", anchor.z);
        }
        output.putString("OwnerName", ownerName);
        if (ownerId != null)
            output.putString("Owner", ownerId.toString());
    }
}
