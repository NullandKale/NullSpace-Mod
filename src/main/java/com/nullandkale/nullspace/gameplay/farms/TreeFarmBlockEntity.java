package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.content.AlienPlants;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.systems.PlantAir;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.Containers;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.MangrovePropaguleBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;
import net.minecraft.world.phys.Vec3;

/**
 * A Tree Farm (docs/design/planet-farms.md#tree-farm): it stands on a cobblestone ring round a dirt or grass floor (on an airless world, or its own ground:
 * sand, snow, basalt, gravel or mud), found as a pad computer finds its pad
 * ({@link PadScanner}), and holds up to eight drones in its one slot. Its drones take saplings from the containers touching it and plant them on a grid
 * ({@link TreeGrid}), four of a giant kind as a 2×2; vanilla grows them; when one has grown a drone flies out, takes the tree from the top down, its logs and
 * the leaves nearest them, and carries what they drop back into the containers. It plants only what would grow there: without air, only the world's own
 * alien saplings ({@code PlantAir}). Each drone out is an entity ({@link Drone}) and burns its generator's fuel;
 * at home it is an item in the slot, so an idle farm has none. It stops, and says why, without a whole ring, air, drones, a chest, fuel or anything to plant.
 * The farm system runs it ({@link FarmMachines}).
 */
public final class TreeFarmBlockEntity extends BaseContainerBlockEntity implements FarmMachine
{
    public static final String KIND = "tree_farm";

    /** Drones the slot holds. */
    public static final int DRONES = 8;

    /** Generator fuel a drone burns each tick it is out: a furnace's rate, so one coal flies a drone for 80 seconds, about a giant tree. */
    public static final int DRONE_FUEL = 8;

    /** How far a drone flies in a tick, and how far it reaches to take a block. */
    static final double SPEED = 0.5, REACH = 3;

    /** How often an idle farm looks over its ring: once a second. */
    static final int SURVEY_TICKS = 20;

    /** What one look over the ring found: whether the ring is whole and free, and how many sites have a grown tree, a sapling, or room for what can be planted. */
    private record Survey(PadScanner.Result ring, boolean padRing, List<TreeGrid.Site> sites, int grown, int growing, int plantable)
    {
        boolean idle()
        {
            return grown == 0 && growing == 0 && plantable == 0;
        }
    }

    private enum Spot
    {
        GROWN, GROWING, EMPTY, BLOCKED
    }

    /** One drone out: where it goes, what it does there, and what it carries. Never saved; a save counts it at home with what it carried in the farm's buffer. */
    private static final class Job
    {
        final Drone drone;
        final TreeGrid.Site site;
        final boolean fell;
        final List<BlockPos> cells;
        final List<ItemStack> carried = new ArrayList<>();
        BlockState sapling;
        List<BlockPos> tree;
        int next;
        boolean home;

        Job(Drone drone, TreeGrid.Site site, boolean fell, List<BlockPos> cells)
        {
            this.drone = drone;
            this.site = site;
            this.fell = fell;
            this.cells = cells;
        }
    }

    private NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);
    /** What came home with nowhere to go; while it holds anything the farm is full. Saved. */
    private final List<ItemStack> buffer = new ArrayList<>();
    private final List<Job> jobs = new ArrayList<>();
    private FarmStop status = FarmStop.READY;
    private int felled;
    private UUID ownerId;
    private String ownerName = "";
    private Survey survey;
    private long surveyedAt = Long.MIN_VALUE, surveyKey, nextLook, fuelAt = Long.MIN_VALUE;

    public TreeFarmBlockEntity(BlockPos pos, BlockState state)
    {
        super(FarmBlocks.TREE_FARM_ENTITY, pos, state);
    }

    @Override
    public String kind()
    {
        return KIND;
    }

    @Override
    public TicketType ticket()
    {
        return FarmMachines.SIMULATION;
    }

    /** Its ring and floor, as last found; only its own block before it has looked. */
    @Override
    public int[] reach()
    {
        if (survey != null && survey.ring.valid())
        {
            var pad = survey.ring.pad();
            return new int[]{pad.minX() - 1, pad.minZ() - 1, pad.maxX() + 1, pad.maxZ() + 1};
        }
        return new int[]{worldPosition.getX(), worldPosition.getZ(), worldPosition.getX(), worldPosition.getZ()};
    }

    /** What its last look at its ring found, in the pad scanner's words (which block to fix when it is broken); empty before it has looked. */
    public String ringReport()
    {
        return survey == null ? "" : survey.ring.message();
    }

    /** Trees felled since it was placed. */
    public int felled()
    {
        return felled;
    }

    /** Drones out working now. */
    public int out()
    {
        return jobs.size();
    }

    /** The drones out now, for the farm tests. */
    public List<Drone> drones()
    {
        return jobs.stream().map(job -> job.drone).toList();
    }

    /** What came home with nowhere to go, for the farm tests. */
    public List<ItemStack> buffer()
    {
        return Collections.unmodifiableList(buffer);
    }

    boolean flies(Drone drone)
    {
        for (var job : jobs)
            if (job.drone == drone)
                return true;
        return false;
    }

    @Override
    public FarmStop problem(ServerLevel level)
    {
        if (FarmMachines.aboard(level, worldPosition))
            return FarmStop.ABOARD;
        var containers = containers(level);
        var survey = survey(level, containers, false);
        if (!survey.ring.valid())
            return FarmStop.RING_BROKEN;
        if (survey.padRing)
            return FarmStop.PAD_RING;
        // Without air only this world's own alien saplings grow: with none of them to plant and no tree standing, nothing will.
        if (!PlantAir.canGrow(level, worldPosition) && survey.grown == 0 && survey.growing == 0 && saplings(containers).keySet().stream().noneMatch(item -> ((BlockItem) item).getBlock() instanceof AlienPlants.Alien alien && AlienPlants.atHome(level, alien)))
            return FarmStop.NO_AIR;
        if (items.getFirst().isEmpty() && jobs.isEmpty())
            return FarmStop.NO_DRONES;
        if (containers.isEmpty())
            return FarmStop.NO_CONTAINER;
        if (!buffer.isEmpty())
        {
            flush(containers);
            if (!buffer.isEmpty())
                return FarmStop.OUTPUT_FULL;
        }
        var generator = FarmMachines.generator(level, worldPosition, DRONE_FUEL * 20);
        if (generator == null)
            return FarmStop.NO_GENERATOR;
        if (generator.available() < DRONE_FUEL * 20)
            return FarmStop.NO_FUEL;
        if (jobs.isEmpty() && survey.idle())
            return FarmStop.NO_SAPLINGS;
        return null;
    }

    @Override
    public boolean due(long time)
    {
        return !jobs.isEmpty() || time >= nextLook;
    }

    @Override
    public FarmStop work(ServerLevel level)
    {
        long now = level.getGameTime();
        var containers = containers(level);
        if (!jobs.isEmpty())
        {
            // Fuel for every drone out, for each tick since the last draw (a busy server may step a farm less often than every tick).
            int need = DRONE_FUEL * jobs.size() * (int) Math.clamp(fuelAt == Long.MIN_VALUE ? 1 : now - fuelAt, 1, 20);
            var generator = FarmMachines.generator(level, worldPosition, need);
            if (generator == null)
                return FarmStop.NO_GENERATOR;
            if (generator.available() < need)
                return FarmStop.NO_FUEL;
            generator.draw(need);
        }
        fuelAt = now;
        for (var job : List.copyOf(jobs))
            fly(level, job, containers);
        if (now >= nextLook)
        {
            nextLook = now + SURVEY_TICKS;
            send(level, containers);
        }
        if (!jobs.isEmpty())
            return null;
        // A drone came home with more than the containers take: the farm is full, whatever else there is to do.
        if (!buffer.isEmpty())
            return FarmStop.OUTPUT_FULL;
        var survey = survey(level, containers, false);
        if (survey.growing > 0)
            return FarmStop.GROWING;
        return survey.idle() ? FarmStop.NO_SAPLINGS : null;
    }

    /** Sends drones at home out: to every grown tree first, then to every empty site with saplings for it. */
    private void send(ServerLevel level, List<Container> containers)
    {
        if (items.getFirst().isEmpty())
            return;
        var survey = survey(level, containers, true);
        if (!survey.ring.valid())
            return;
        var busy = new HashSet<TreeGrid.Site>();
        for (var job : jobs)
            busy.add(job.site);
        for (var site : survey.sites)
            if (!items.getFirst().isEmpty() && !busy.contains(site) && spot(level, site) == Spot.GROWN)
                launch(level, new Job(null, site, true, site.cells(site.wide())), List.of());
        var available = saplings(containers);
        for (var site : survey.sites)
        {
            if (items.getFirst().isEmpty())
                break;
            if (busy.contains(site) || spot(level, site) != Spot.EMPTY)
                continue;
            var cells = planting(level, site, available);
            if (cells == null)
                continue;
            var item = cells.getKey();
            if (take(containers, item, cells.getValue().size()) < cells.getValue().size())
                continue;
            available.merge(item, -cells.getValue().size(), Integer::sum);
            var job = launch(level, new Job(null, site, false, cells.getValue()), List.of(new ItemStack(item, cells.getValue().size())));
            if (job != null)
                job.sapling = ((BlockItem) item).getBlock().defaultBlockState();
        }
    }

    /** A drone leaves the slot for a job, carrying what it takes along; null if it could not be sent, and what it would carry goes back. */
    private Job launch(ServerLevel level, Job plan, List<ItemStack> carry)
    {
        var drone = FarmBlocks.DRONE.create(level, EntitySpawnReason.MOB_SUMMONED);
        if (drone == null)
        {
            carry.forEach(stack -> merge(buffer, stack));
            return null;
        }
        drone.setPos(dock());
        drone.workFor(this);
        var job = new Job(drone, plan.site, plan.fell, plan.cells);
        job.carried.addAll(carry);
        jobs.add(job);
        if (!level.addFreshEntity(drone))
        {
            jobs.remove(job);
            carry.forEach(stack -> merge(buffer, stack));
            return null;
        }
        items.getFirst().shrink(1);
        setChanged();
        return job;
    }

    /** One tick of a drone's job: out to its site, planting or felling a block, and home to unload. */
    private void fly(ServerLevel level, Job job, List<Container> containers)
    {
        var drone = job.drone;
        if (lost(drone))
        {
            // Killed: the drone is gone for good, and what it carried falls where it died.
            for (var stack : job.carried)
                Containers.dropItemStack(level, drone.getX(), drone.getY(), drone.getZ(), stack);
            jobs.remove(job);
            setChanged();
            return;
        }
        if (drone.isRemoved())
        {
            // Unloaded or taken away: it is home at once, with what it carried.
            jobs.remove(job);
            home(job);
            return;
        }
        if (job.home)
        {
            if (drone.fly(dock(), SPEED))
            {
                jobs.remove(job);
                drone.discard();
                deposit(containers, job.carried);
                job.carried.clear();
                home(job);
            }
            return;
        }
        var above = above(job.cells);
        if (!job.fell)
        {
            if (!drone.fly(above, SPEED))
                return;
            boolean room = true;
            for (var cell : job.cells)
                room &= replaceable(level.getBlockState(cell)) && job.sapling.canSurvive(level, cell);
            if (room)
            {
                for (var cell : job.cells)
                    level.setBlock(cell, job.sapling, Block.UPDATE_ALL);
                job.carried.clear();
            }
            job.home = true;
            return;
        }
        if (job.tree == null)
        {
            if (!drone.fly(above, SPEED))
                return;
            job.tree = TreeGrid.tree(cells(level), job.cells);
        }
        if (job.next >= job.tree.size())
        {
            felled++;
            setChanged();
            job.home = true;
            return;
        }
        var block = job.tree.get(job.next);
        var at = Vec3.atCenterOf(block);
        if (drone.position().distanceTo(at) > REACH)
        {
            // It comes at each block from outside the tree (from the farm's side for the trunk), so it works in the open air of what it has cut, not inside the canopy.
            double ox = at.x - above.x, oz = at.z - above.z, length = Math.sqrt(ox * ox + oz * oz);
            if (length < 0.5)
            {
                ox = dock().x - above.x;
                oz = dock().z - above.z;
                length = Math.max(1.0E-3, Math.sqrt(ox * ox + oz * oz));
            }
            drone.fly(at.add(ox / length * 2, 0, oz / length * 2), SPEED);
            return;
        }
        job.next++;
        cut(level, block, job);
    }

    /** Takes one block of a tree, if it is still a log or a leaf that is not a player's, with what it drops. */
    private static void cut(ServerLevel level, BlockPos block, Job job)
    {
        if (!level.hasChunkAt(block))
            return;
        var state = level.getBlockState(block);
        boolean log = state.is(BlockTags.LOGS);
        if (!log && !(state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT)))
            return;
        for (var drop : Block.getDrops(state, level, block, level.getBlockEntity(block)))
            merge(job.carried, drop);
        level.setBlock(block, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        if (log)
            level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, block, Block.getId(state));
    }

    /** What the flood fill sees: logs, and leaves that are not a player's, within six blocks of the ring, never in an unloaded chunk. */
    private TreeGrid.Cells cells(ServerLevel level)
    {
        int[] reach = reach();
        return (x, y, z) ->
        {
            if (x < reach[0] - 6 || x > reach[2] + 6 || z < reach[1] - 6 || z > reach[3] + 6)
                return TreeGrid.OTHER;
            var pos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(pos))
                return TreeGrid.OTHER;
            var state = level.getBlockState(pos);
            if (state.is(BlockTags.LOGS))
                return TreeGrid.LOG;
            if (state.getBlock() instanceof LeavesBlock && !state.getValue(LeavesBlock.PERSISTENT))
                return state.getValue(LeavesBlock.DISTANCE);
            return TreeGrid.OTHER;
        };
    }

    private static boolean lost(Drone drone)
    {
        return drone.isDeadOrDying() || drone.getRemovalReason() == Entity.RemovalReason.KILLED;
    }

    /** A drone is back in the slot, or in the buffer if the slot was filled meanwhile; what it carried goes to the buffer. */
    private void home(Job job)
    {
        var slot = items.getFirst();
        if (slot.isEmpty())
            items.set(0, new ItemStack(FarmBlocks.DRONE_ITEM));
        else if (slot.is(FarmBlocks.DRONE_ITEM) && slot.getCount() < DRONES)
            slot.grow(1);
        else
            merge(buffer, new ItemStack(FarmBlocks.DRONE_ITEM));
        for (var stack : job.carried)
            merge(buffer, stack);
        job.carried.clear();
        setChanged();
    }

    @Override
    public void stopped(ServerLevel level)
    {
        recall();
        flush(containers(level));
    }

    /** Every drone out comes home now, with what it carried; a dead one's load falls where it died. */
    private void recall()
    {
        for (var job : List.copyOf(jobs))
        {
            jobs.remove(job);
            if (lost(job.drone) && level instanceof ServerLevel server)
            {
                for (var stack : job.carried)
                    Containers.dropItemStack(server, job.drone.getX(), job.drone.getY(), job.drone.getZ(), stack);
                continue;
            }
            job.drone.discard();
            home(job);
        }
    }

    /** Where drones leave from and come home to: just above the farm. */
    private Vec3 dock()
    {
        return Vec3.atCenterOf(worldPosition).add(0, 1, 0);
    }

    /** A block above the middle of a site's cells, where a drone plants or starts on its tree. */
    private static Vec3 above(List<BlockPos> cells)
    {
        var sum = Vec3.ZERO;
        for (var cell : cells)
            sum = sum.add(Vec3.atCenterOf(cell));
        return sum.scale(1.0 / cells.size()).add(0, 1, 0);
    }

    /** Looks over the ring, at most once a second unless what the containers hold has changed, or now when {@code fresh}. */
    private Survey survey(ServerLevel level, List<Container> containers, boolean fresh)
    {
        long now = level.getGameTime();
        long key = items.getFirst().getCount();
        for (var container : containers)
            key = key * 31 + MiningLaserBlockEntity.signature(container);
        if (!fresh && survey != null && key == surveyKey && now >= surveyedAt && now < surveyedAt + SURVEY_TICKS)
            return survey;
        var ground = ground(level);
        var ring = PadScanner.scan((x, y, z) ->
        {
            var pos = new BlockPos(x, y, z);
            if (!level.hasChunkAt(pos))
                return PadScanner.Cell.UNLOADED;
            // A pad's floor (grass, which is not in the dirt tag, and dirt), anything else of the dirt tag a tree turns its floor into (podzol, rooted dirt),
            // and on an airless world its own ground, which its alien saplings grow on.
            var state = level.getBlockState(pos);
            if (com.nullandkale.nullspace.gameplay.pads.PadFloor.cell(state) != null || state.is(BlockTags.DIRT) || ground != null && state.is(ground))
                return PadScanner.Cell.DIRT;
            return state.is(Blocks.COBBLESTONE) ? PadScanner.Cell.BORDER : PadScanner.Cell.OTHER;
        }, worldPosition.getX(), worldPosition.getY(), worldPosition.getZ(), 1, 0);
        boolean padRing = false;
        List<TreeGrid.Site> sites = List.of();
        int grown = 0, growing = 0, plantable = 0;
        if (ring.valid())
        {
            String dimension = level.dimension().identifier().toString();
            padRing = PadRegistry.read(level.getServer()).stream().anyMatch(pad -> pad.dimension().equals(dimension) && pad.bounds().overlaps(ring.pad()));
            sites = TreeGrid.sites(ring.pad());
            var available = saplings(containers);
            for (var site : sites)
                switch (spot(level, site))
                {
                    case GROWN -> grown++;
                    case GROWING -> growing++;
                    case EMPTY -> plantable += planting(level, site, available) == null ? 0 : 1;
                    case BLOCKED ->
                        {
                        }
                }
        }
        survey = new Survey(ring, padRing, sites, grown, growing, plantable);
        surveyedAt = now;
        surveyKey = key;
        return survey;
    }

    /** What stands on a site: a grown tree (a log on its cells), a sapling, room to plant, or something else. */
    private static Spot spot(ServerLevel level, TreeGrid.Site site)
    {
        var cells = site.cells(site.wide());
        boolean sapling = false;
        for (var cell : cells)
        {
            if (!level.hasChunkAt(cell))
                return Spot.BLOCKED;
            var state = level.getBlockState(cell);
            if (state.is(BlockTags.LOGS))
                return Spot.GROWN;
            sapling |= state.getBlock() instanceof SaplingBlock;
        }
        if (sapling)
            return Spot.GROWING;
        return replaceable(level.getBlockState(site.at())) && floor(level, site.at()) ? Spot.EMPTY : Spot.BLOCKED;
    }

    /** The airless world's own ground a farm's floor may be made of here (sand, snow, basalt, gravel, mud), or null on any other world. */
    private static Block ground(ServerLevel level)
    {
        var type = AlienPlants.type(level);
        return type == null ? null : AlienPlants.GROUND.get(type);
    }

    /** Whether a sapling could be planted at {@code cell}: on the farm's floor, dirt or this world's own ground. */
    private static boolean floor(ServerLevel level, BlockPos cell)
    {
        if (Blocks.OAK_SAPLING.defaultBlockState().canSurvive(level, cell))
            return true;
        var ground = ground(level);
        return ground != null && level.getBlockState(cell.below()).is(ground);
    }

    /** Whether a sapling planted at {@code cell} would stand and grow there: an alien one only on its own world, any other only with air. */
    private static boolean grows(ServerLevel level, Item item, BlockPos cell)
    {
        var state = ((BlockItem) item).getBlock().defaultBlockState();
        return replaceable(level.getBlockState(cell)) && state.canSurvive(level, cell) && !PlantAir.starved(level, cell, state);
    }

    /** What to plant on an empty site from the saplings available that would grow there: four of a giant kind as a 2×2 where it fits, otherwise one that grows alone; null for none. */
    private static Map.Entry<Item, List<BlockPos>> planting(ServerLevel level, TreeGrid.Site site, Map<Item, Integer> available)
    {
        if (site.wide())
        {
            var wide = site.cells(true);
            boolean room = true;
            for (var cell : wide)
                room &= replaceable(level.getBlockState(cell)) && floor(level, cell);
            if (room)
                for (var entry : available.entrySet())
                    if (giant(entry.getKey()) && entry.getValue() >= 4 && wide.stream().allMatch(cell -> grows(level, entry.getKey(), cell)))
                        return Map.entry(entry.getKey(), wide);
        }
        for (var entry : available.entrySet())
            if (!giantOnly(entry.getKey()) && entry.getValue() >= 1 && grows(level, entry.getKey(), site.at()))
                return Map.entry(entry.getKey(), List.of(site.at()));
        return null;
    }

    /** Saplings that grow a giant tree from a 2×2. */
    static boolean giant(Item item)
    {
        return item == net.minecraft.world.item.Items.JUNGLE_SAPLING || item == net.minecraft.world.item.Items.SPRUCE_SAPLING || giantOnly(item);
    }

    /** Saplings that grow only as a 2×2. */
    static boolean giantOnly(Item item)
    {
        return item == net.minecraft.world.item.Items.DARK_OAK_SAPLING || item == net.minecraft.world.item.Items.PALE_OAK_SAPLING;
    }

    /** A sapling a farm plants: a sapling block that grows from a random tick (a mangrove's propagule grows roots the farm cannot fell, so it is not one, and a cinder fungus grows only with bone meal). */
    static boolean plantable(ItemStack stack)
    {
        return stack.getItem() instanceof BlockItem block && block.getBlock() instanceof SaplingBlock && !(block.getBlock() instanceof MangrovePropaguleBlock);
    }

    private static boolean replaceable(BlockState state)
    {
        return state.canBeReplaced() && !(state.getBlock() instanceof SaplingBlock);
    }

    /** The containers touching the farm: chests and the like, not machines (a generator's fuel slots or another farm machine's slot). */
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

    /** The saplings in the containers, by kind, in the order found. */
    private static Map<Item, Integer> saplings(List<Container> containers)
    {
        var found = new LinkedHashMap<Item, Integer>();
        for (var container : containers)
            for (int i = 0; i < container.getContainerSize(); i++)
            {
                var stack = container.getItem(i);
                if (plantable(stack))
                    found.merge(stack.getItem(), stack.getCount(), Integer::sum);
            }
        return found;
    }

    /** Takes up to {@code count} of an item out of the containers; how many it took. */
    private static int take(List<Container> containers, Item item, int count)
    {
        int taken = 0;
        for (var container : containers)
            for (int i = 0; i < container.getContainerSize() && taken < count; i++)
            {
                var stack = container.getItem(i);
                if (stack.is(item))
                {
                    int n = Math.min(count - taken, stack.getCount());
                    container.removeItem(i, n);
                    taken += n;
                    container.setChanged();
                }
            }
        return taken;
    }

    /** Puts stacks into the containers; what does not fit goes to the buffer. */
    private void deposit(List<Container> containers, List<ItemStack> stacks)
    {
        for (var stack : stacks)
        {
            var left = stack.copy();
            for (var container : containers)
            {
                if (left.isEmpty())
                    break;
                left = HopperBlockEntity.addItem(null, container, left, null);
                container.setChanged();
            }
            if (!left.isEmpty())
                merge(buffer, left);
        }
        setChanged();
    }

    /** Tries the buffer again in the containers. */
    private void flush(List<Container> containers)
    {
        if (buffer.isEmpty() || containers.isEmpty())
            return;
        var held = new ArrayList<>(buffer);
        buffer.clear();
        deposit(containers, held);
    }

    /** Adds a stack to a list of stacks, topping up those of the same item first. */
    private static void merge(List<ItemStack> stacks, ItemStack stack)
    {
        var left = stack.copy();
        for (var held : stacks)
        {
            if (left.isEmpty())
                return;
            if (ItemStack.isSameItemSameComponents(held, left) && held.getCount() < held.getMaxStackSize())
            {
                int n = Math.min(left.getCount(), held.getMaxStackSize() - held.getCount());
                held.grow(n);
                left.shrink(n);
            }
        }
        if (!left.isEmpty())
            stacks.add(left);
    }

    @Override
    public int[] readings(ServerLevel level)
    {
        var generator = FarmMachines.generator(level, worldPosition, DRONE_FUEL);
        int drones = Math.max(1, items.getFirst().getCount() + jobs.size());
        return new int[]{generator == null ? -1 : Math.min(9999, generator.available() / (DRONE_FUEL * 1200 * drones)), jobs.size()};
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

    public UUID ownerId()
    {
        return ownerId;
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
        return Component.translatable("block.nullspace.tree_farm");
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
            // Its drones come home and drop with it, and so does everything it held.
            recall();
            for (var stack : buffer)
                Containers.dropItemStack(server, pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5, stack);
            buffer.clear();
            FarmMachines.removed(server, pos);
        }
        super.preRemoveSideEffects(pos, state);
    }

    @Override
    protected void loadAdditional(ValueInput input)
    {
        super.loadAdditional(input);
        items = NonNullList.withSize(1, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, items);
        buffer.clear();
        input.listOrEmpty("Buffer", ItemStack.CODEC).stream().forEach(buffer::add);
        status = FarmStop.of(input.getIntOr("Status", 0));
        felled = Math.max(0, input.getIntOr("Felled", 0));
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

    /** Saved as if every drone out were home: in the slot (the rest in the buffer if it is full), with what it carried in the buffer. Drones are never saved. */
    @Override
    protected void saveAdditional(ValueOutput output)
    {
        super.saveAdditional(output);
        var slot = items.getFirst().copy();
        var held = new ArrayList<ItemStack>();
        buffer.forEach(stack -> held.add(stack.copy()));
        for (var job : jobs)
        {
            job.carried.forEach(stack -> merge(held, stack));
            if (lost(job.drone))
                continue;
            if (slot.isEmpty())
                slot = new ItemStack(FarmBlocks.DRONE_ITEM);
            else if (slot.is(FarmBlocks.DRONE_ITEM) && slot.getCount() < DRONES)
                slot.grow(1);
            else
                merge(held, new ItemStack(FarmBlocks.DRONE_ITEM));
        }
        ContainerHelper.saveAllItems(output, NonNullList.of(ItemStack.EMPTY, slot));
        var list = output.list("Buffer", ItemStack.CODEC);
        held.forEach(list::add);
        output.putInt("Status", status.ordinal());
        output.putInt("Felled", felled);
        output.putString("OwnerName", ownerName);
        if (ownerId != null)
            output.putString("Owner", ownerId.toString());
    }
}
