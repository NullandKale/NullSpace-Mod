package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.guide.FieldGuide;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.worldgen.blueprint.ShipRooms;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.AABB;

/**
 * A start's supplies, placed in the ship instead of the player's inventory (docs/design/first-hour.md, placing things in the ship). The suit stands on
 * an armor stand beside the bridge's door, facing into the room. Everything else is spread over the other rooms, one room each where the ship has enough: the bread in the galley (or
 * the crew quarters, or cargo), the field guide in the crew quarters (on a lectern if the room has one), and for the orbit start the pickaxe and axe
 * in the workshop (or engineering) and the cobblestone in cargo. On a planet without air an empty canister hangs by the main exit. A starting ship
 * keeps one canister frame by each exit door. The player starts with an empty inventory and finds the rest by looking around. Coal is only in the
 * generators.
 */
public final class StartSupplies
{
    /** How far from the helm the suit's stand and a lectern for the guide may be. */
    static final int NEAR_HELM = 8;

    /** Eye-height cells on a cabin wall that can hold an item frame, nearest {@code from} first, and the way each frame faces. */
    record WallSpots(List<BlockPos> cells, Map<BlockPos, Direction> faces)
    {}

    /**
     * Places one player's supplies in the ship. Returns false, placing nothing, when the player is not standing in air (a later crash survivor
     * put beside the pad because the wreck has no air left): they keep the suit on and the supplies in hand instead.
     */
    public static boolean stow(ServerPlayer player, ServerLevel level, CompoundTag ship, boolean orbit, boolean canister)
    {
        if (!ShipAir.breathable(level, ship, BlockPos.containing(player.getEyePosition())))
            return false;
        var controller = WorldStore.pos(ship, "controller");
        var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        var spot = standSpot(level, ship, helm);
        if (spot == null)
            return false;
        var stand = spot.cell();
        var suit = EntityTypes.ARMOR_STAND.create(level, EntitySpawnReason.STRUCTURE);
        if (suit == null)
            return false;
        suit.setItemSlot(EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
        suit.setItemSlot(EquipmentSlot.CHEST, new ItemStack(ModBlocks.CHEST));
        suit.setItemSlot(EquipmentSlot.LEGS, new ItemStack(ModBlocks.LEGS));
        suit.setItemSlot(EquipmentSlot.FEET, new ItemStack(ModBlocks.BOOTS));
        suit.snapTo(stand.getX() + .5, stand.getY(), stand.getZ() + .5, spot.facing().toYRot(), 0);
        level.addFreshEntity(suit);
        trimCanisters(level, ship);
        if (canister)
        {
            // By the main exit, where the player goes out.
            var exit = mainExit(level, ship, helm);
            var spots = wallSpots(level, ship, exit != null ? exit : stand);
            var canisterStack = new ItemStack(ModBlocks.AIR_CANISTER);
            if (spots.cells().isEmpty())
                level.addFreshEntity(new ItemEntity(level, stand.getX() + .5, stand.getY() + .5, stand.getZ() + .5, canisterStack));
            else
            {
                var cell = spots.cells().getFirst();
                var frame = new ItemFrame(level, cell, spots.faces().get(cell));
                frame.setItem(canisterStack);
                level.addFreshEntity(frame);
            }
        }
        // Everything else is spread over the other rooms, one room each where the ship has enough, so the player looks around for it.
        var used = new HashSet<ShipRooms.Room>();
        var breadRoom = choose(level, ship, used, List.of(ShipRooms.Use.GALLEY, ShipRooms.Use.CREW, ShipRooms.Use.CARGO));
        put(level, breadRoom == null ? null : breadRoom.chest(), new ItemStack(Items.BREAD, 16), helm);
        var guide = new ItemStack(FieldGuide.ITEM);
        FieldGuide.refresh(guide, level);
        var guideRoom = choose(level, ship, used, List.of(ShipRooms.Use.CREW, ShipRooms.Use.LAB, ShipRooms.Use.CARGO));
        if (guideRoom == null || !onLectern(player, level, ship, guideRoom.walk(), guide))
            put(level, guideRoom == null ? null : guideRoom.chest(), guide, helm);
        if (orbit)
        {
            var toolRoom = choose(level, ship, used, List.of(ShipRooms.Use.WORKSHOP, ShipRooms.Use.ENGINEERING));
            for (var stack : List.of(new ItemStack(Items.IRON_PICKAXE), new ItemStack(Items.IRON_AXE)))
                put(level, toolRoom == null ? null : toolRoom.chest(), stack, helm);
            var stoneRoom = choose(level, ship, used, List.of(ShipRooms.Use.CARGO, ShipRooms.Use.ENGINEERING));
            put(level, stoneRoom == null ? null : stoneRoom.chest(), new ItemStack(Items.COBBLESTONE, 32), helm);
        }
        return true;
    }

    /** Where the suit's stand goes and which way it faces. */
    record StandSpot(BlockPos cell, Direction facing)
    {}

    /**
     * The suit's stand stands beside the bridge's door, inside the room against the wall, facing away from the door into the room, as a suit hung up to
     * be taken off. The door is the one nearest the helm; the doorway itself stays clear. A bridge with no door near the helm puts it in the free cell
     * nearest the helm, with its back to the nearest wall.
     */
    static StandSpot standSpot(ServerLevel level, CompoundTag ship, BlockPos helm)
    {
        var bounds = WorldStore.bounds(ship);
        var seen = new HashSet<BlockPos>(Set.of(helm));
        var queue = new ArrayDeque<BlockPos>(List.of(helm));
        BlockPos inside = null;
        Direction inward = null;
        while (!queue.isEmpty() && seen.size() < 1500 && inside == null)
        {
            var at = queue.poll();
            for (var side : Direction.Plane.HORIZONTAL)
            {
                var door = level.getBlockState(at.relative(side));
                if (door.getBlock() instanceof DoorBlock && door.getValue(DoorBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.LOWER)
                {
                    inside = at;
                    inward = side.getOpposite();
                    break;
                }
            }
            for (var side : Direction.Plane.HORIZONTAL)
            {
                var next = at.relative(side);
                if (bounds.contains(next) && next.distManhattan(helm) <= NEAR_HELM * 2 && level.getBlockState(next).isAir() && seen.add(next))
                    queue.add(next);
            }
        }
        if (inside != null)
            for (var side : new Direction[]{inward.getClockWise(), inward.getCounterClockWise()})
            {
                var cell = inside.relative(side);
                if (standable(level, ship, cell) && !cell.equals(helm))
                    return new StandSpot(cell.immutable(), inward);
            }
        var cell = standCell(level, ship, helm);
        if (cell == null)
            return null;
        // With its back to the nearest wall.
        Direction facing = Direction.NORTH;
        for (var side : Direction.Plane.HORIZONTAL)
            if (level.getBlockState(cell.relative(side)).isCollisionShapeFullBlock(level, cell.relative(side)))
            {
                facing = side.getOpposite();
                break;
            }
        return new StandSpot(cell, facing);
    }

    /** Standing room for a stand: air for two blocks over a solid floor, breathable, and nobody standing there. */
    static boolean standable(ServerLevel level, CompoundTag ship, BlockPos cell)
    {
        return level.getBlockState(cell).isAir() && level.getBlockState(cell.above()).isAir() && level.getBlockState(cell.below()).isFaceSturdy(level, cell.below(), Direction.UP) && ShipAir.breathable(level, ship, cell.above()) && com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.Entity.class, new AABB(cell).expandTowards(0, 1, 0)).isEmpty();
    }

    /** A free cell for the suit's stand by the helm: standing room in air, out of doorways, not the helm's own spot, and not another player's stand. */
    static BlockPos standCell(ServerLevel level, CompoundTag ship, BlockPos helm)
    {
        var bounds = WorldStore.bounds(ship);
        var seen = new HashSet<BlockPos>(Set.of(helm));
        var queue = new ArrayDeque<BlockPos>(List.of(helm));
        BlockPos best = null;
        while (!queue.isEmpty() && seen.size() < 1500)
        {
            var at = queue.poll();
            for (var side : Direction.Plane.HORIZONTAL)
            {
                var next = at.relative(side);
                if (bounds.contains(next) && next.distManhattan(helm) <= NEAR_HELM && level.getBlockState(next).isAir() && seen.add(next))
                    queue.add(next);
            }
            if (at.distManhattan(helm) < 2 || !level.getBlockState(at).isAir() || !level.getBlockState(at.above()).isAir() || !level.getBlockState(at.below()).isFaceSturdy(level, at.below(), Direction.UP) || nearWay(level, at.above()))
                continue;
            if (!ShipAir.breathable(level, ship, at.above()) || !com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.Entity.class, new AABB(at).expandTowards(0, 1, 0)).isEmpty())
                continue;
            if (best == null || at.distSqr(helm) < best.distSqr(helm) || at.distSqr(helm) == best.distSqr(helm) && at.asLong() < best.asLong())
                best = at.immutable();
        }
        return best;
    }

    /** Eye-height wall cells reachable through the cabin's air from {@code from}, nearest first, that hold no frame yet and are out of doorways. */
    static WallSpots wallSpots(ServerLevel level, CompoundTag ship, BlockPos from)
    {
        var bounds = WorldStore.bounds(ship);
        var seen = new HashSet<BlockPos>(Set.of(from));
        var queue = new ArrayDeque<BlockPos>(List.of(from));
        var spots = new ArrayList<BlockPos>();
        var faces = new HashMap<BlockPos, Direction>();
        while (!queue.isEmpty() && seen.size() < 1500)
        {
            var at = queue.poll();
            for (var side : Direction.values())
            {
                var next = at.relative(side);
                if (bounds.contains(next) && level.getBlockState(next).isAir() && seen.add(next))
                    queue.add(next);
            }
            // Eye height: the second block above a floor you can stand on, against a wall that can hold the frame.
            if (!level.getBlockState(at.below()).isAir() && level.getBlockState(at.above()).isAir() && level.getBlockState(at).isAir() && !nearWay(level, at.above()) && ShipAir.breathable(level, ship, at.above()))
            {
                var frameCell = at.above();
                for (var wall : Direction.Plane.HORIZONTAL)
                {
                    var behind = frameCell.relative(wall);
                    if (level.getBlockState(behind).isFaceSturdy(level, behind, wall.getOpposite()) && com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, HangingEntity.class, new AABB(frameCell)).isEmpty())
                    {
                        spots.add(frameCell);
                        faces.put(frameCell, wall.getOpposite());
                        break;
                    }
                }
            }
        }
        spots.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(from)).thenComparingLong(BlockPos::asLong));
        return new WallSpots(spots, faces);
    }

    /** True when a door or a docking base is within a block of the cell sideways, or at its height: something placed there would be in the way. */
    static boolean nearWay(ServerLevel level, BlockPos cell)
    {
        for (var near : BlockPos.betweenClosed(cell.offset(-1, -2, -1), cell.offset(1, 1, 1)))
        {
            var state = level.getBlockState(near);
            if (state.getBlock() instanceof DoorBlock || state.is(ModBlocks.DOCKING_BASE) || state.getBlock() instanceof TrapDoorBlock)
                return true;
        }
        return false;
    }

    /** A room chosen for an item: where to stand in it (world position) and its chest. */
    record Placed(BlockPos walk, Container chest)
    {}

    /**
     * The room for an item: the first room of the wanted uses, in order, that no other item has taken and that has a chest; failing that, any other
     * room but the bridge; failing that, a room already used, and the bridge last. Null when the ship has no chest at all.
     */
    static Placed choose(ServerLevel level, CompoundTag ship, Set<ShipRooms.Room> used, List<ShipRooms.Use> wanted)
    {
        var rooms = ShipRooms.rooms(ship.getStringOr("blueprint", ""));
        var order = new ArrayList<ShipRooms.Room>();
        for (var use : wanted)
            rooms.stream().filter(r -> r.use() == use).forEach(order::add);
        rooms.stream().filter(r -> r.use() != ShipRooms.Use.BRIDGE && !order.contains(r)).forEach(order::add);
        rooms.stream().filter(r -> r.use() == ShipRooms.Use.BRIDGE).forEach(order::add);
        var base = WorldStore.pos(ship, "base");
        for (boolean fresh : new boolean[]{true, false})
            for (var room : order)
            {
                if (fresh && used.contains(room))
                    continue;
                var chest = chest(level, ship, base, room);
                if (chest != null)
                {
                    used.add(room);
                    return new Placed(base.offset(room.walk()), chest);
                }
            }
        return null;
    }

    /** A room's own supply chest when it survived, otherwise the chest or barrel nearest the room's walking spot within six blocks; null if none. */
    static Container chest(ServerLevel level, CompoundTag ship, BlockPos base, ShipRooms.Room room)
    {
        if (room.supplies() != null && level.getBlockEntity(base.offset(room.supplies())) instanceof Container c)
            return c;
        var walk = base.offset(room.walk());
        var bounds = WorldStore.bounds(ship);
        Container nearest = null;
        double best = Double.MAX_VALUE;
        for (var at : BlockPos.betweenClosed(walk.offset(-6, -2, -6), walk.offset(6, 2, 6)))
            if (bounds.contains(at) && (level.getBlockState(at).is(Blocks.CHEST) || level.getBlockState(at).is(Blocks.BARREL)) && level.getBlockEntity(at) instanceof Container c && at.distSqr(walk) < best)
            {
                best = at.distSqr(walk);
                nearest = c;
            }
        return nearest;
    }

    /** The inside of the exit door nearest the helm, or null for a ship without a docking door. */
    static BlockPos mainExit(ServerLevel level, CompoundTag ship, BlockPos helm)
    {
        return com.nullandkale.nullspace.gameplay.docking.DockingPorts.ports(level, ship).stream().map(com.nullandkale.nullspace.gameplay.docking.DockingPorts.Port::inner).min(Comparator.comparingDouble((BlockPos p) -> p.distSqr(helm)).thenComparingLong(BlockPos::asLong)).orElse(null);
    }

    /** Marks a starting ship whose canister frames have been trimmed, so a later survivor's start does not trim them again. */
    static final String TRIMMED = "startCanistersTrimmed";

    /**
     * A starting ship keeps one Air Canister in a frame by each exit door and loses the others its rooms hung, so a crash survivor has one or two,
     * not eight (the canister trade-off: each one carried is more time outside and less room for the haul). Once per ship.
     */
    static void trimCanisters(ServerLevel level, CompoundTag ship)
    {
        if (ship.getBooleanOr(TRIMMED, false))
            return;
        ship.putBoolean(TRIMMED, true);
        var frames = new ArrayList<>(com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, WorldStore.bounds(ship).box().inflate(1)).stream().filter(f -> f.getItem().is(ModBlocks.AIR_CANISTER)).toList());
        var keep = new HashSet<ItemFrame>();
        for (var port : com.nullandkale.nullspace.gameplay.docking.DockingPorts.ports(level, ship))
            frames.stream().filter(f -> !keep.contains(f) && f.blockPosition().distManhattan(port.inner()) <= NEAR_HELM).min(Comparator.comparingDouble((ItemFrame f) -> f.blockPosition().distSqr(port.inner())).thenComparingInt(ItemFrame::getId)).ifPresent(keep::add);
        for (var frame : frames)
            if (!keep.contains(frame))
                frame.discard();
    }

    /** Puts the stack into the container, or drops what does not fit at the helm so nothing is lost. */
    static void put(ServerLevel level, Container container, ItemStack stack, BlockPos helm)
    {
        if (container != null)
            for (int i = 0; i < container.getContainerSize() && !stack.isEmpty(); i++)
                if (container.getItem(i).isEmpty())
                {
                    container.setItem(i, stack.copy());
                    stack.setCount(0);
                }
        if (!stack.isEmpty())
            level.addFreshEntity(new ItemEntity(level, helm.getX() + .5, helm.getY() + .5, helm.getZ() + .5, stack));
        if (container != null)
            container.setChanged();
    }

    /** Lays the guide on an empty lectern near {@code helm} (the chosen room's walking spot), if the room has one. */
    static boolean onLectern(ServerPlayer player, ServerLevel level, CompoundTag ship, BlockPos helm, ItemStack guide)
    {
        var bounds = WorldStore.bounds(ship);
        var lecterns = new ArrayList<BlockPos>();
        for (var at : BlockPos.betweenClosed(helm.offset(-NEAR_HELM, -2, -NEAR_HELM), helm.offset(NEAR_HELM, 2, NEAR_HELM)))
            if (bounds.contains(at) && level.getBlockState(at).is(Blocks.LECTERN) && !level.getBlockState(at).getValue(LecternBlock.HAS_BOOK))
                lecterns.add(at.immutable());
        lecterns.sort(Comparator.comparingDouble((BlockPos p) -> p.distSqr(helm)).thenComparingLong(BlockPos::asLong));
        return !lecterns.isEmpty() && LecternBlock.tryPlaceBook(player, level, lecterns.getFirst(), level.getBlockState(lecterns.getFirst()), guide);
    }

    private StartSupplies()
    {
    }
}
