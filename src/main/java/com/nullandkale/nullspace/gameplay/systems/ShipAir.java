package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.air.SpatialAir;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

/**
 * Air aboard a ship as players and screens read it: rooms, breathability, pressure and Air Supply
 * output.
 */
public final class ShipAir
{

    public static boolean breathable(ServerLevel level, CompoundTag ship, BlockPos pos)
    {
        if (DockingPorts.sealedMate(level, pos))
        {
            var state = level.getBlockState(pos);
            var inside = pos.relative(state.getValue(DoorBlock.FACING).getOpposite());
            return breathable(level, ship, inside);
        }
        if (!WorldStore.bounds(ship).contains(pos))
            return false;
        // A closed door seals the simulation grid, but occupies only part of its block.
        // A passenger standing in that block breathes the adjacent room, without opening a leak.
        var state = level.getBlockState(pos);
        if (ShipDoors.isDoor(state) && !ShipDoors.open(state))
            return oxygen(level, ship, pos) >= SpatialAir.percent(Atmosphere.BREATHABLE);
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        return r.air[ShipSystems.local(ship, pos)] >= Atmosphere.BREATHABLE;
    }

    /** Oxygen at a block, 0-100 as players see it; 0 outside the vessel's air volume. */
    public static int oxygen(ServerLevel level, CompoundTag ship, BlockPos pos)
    {
        if (DockingPorts.sealedMate(level, pos))
        {
            var state = level.getBlockState(pos);
            return oxygen(level, ship, pos.relative(state.getValue(DoorBlock.FACING).getOpposite()));
        }
        if (!WorldStore.bounds(ship).contains(pos))
            return 0;
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        int cell = ShipSystems.local(ship, pos);
        if (r.atmosphere.roomAt()[cell] >= 0)
            return SpatialAir.percent(r.air[cell]);
        // A doorway (or any cell between rooms) belongs to no room: breathe the best adjoining room.
        int best = SpatialAir.percent(r.air[cell]);
        for (var d : Direction.values())
        {
            var next = pos.relative(d);
            if (!WorldStore.bounds(ship).contains(next))
                continue;
            int neighbour = ShipSystems.local(ship, next);
            if (r.atmosphere.roomAt()[neighbour] >= 0)
                best = Math.max(best, SpatialAir.percent(r.air[neighbour]));
        }
        return best;
    }

    /** The share of its air an explosion of this power takes from every cell within {@link #BLAST_REACH} times its radius. */
    public static double blastShare(float power)
    {
        return Math.min(0.95, 0.2 * power);
    }

    /** How many radii out from an explosion air is taken. */
    public static final double BLAST_REACH = 2.0;

    /**
     * An explosion uses up air (chunk A2 of docs/design/rewards-work-plan.md): every room cell within twice the blast's radius loses
     * a share of its air, and the rooms then share what is left evenly, so a blast in a small room empties it and the same blast in
     * a big hall takes a bite. A creeper (power 3) takes 60 percent of what is near it and TNT (power 4) takes 80.
     */
    public static void blast(ServerLevel level, Vec3 center, float power)
    {
        if (power <= 0)
            return;
        double reach = power * BLAST_REACH;
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var ship = (CompoundTag) tag;
            if (!ShipSystems.enabled(ship) || !ship.getStringOr("dimension", "").equals(level.dimension().identifier().toString()))
                continue;
            var box = WorldStore.bounds(ship).box();
            if (!box.inflate(reach).contains(center))
                continue;
            var r = ShipSystems.runtime(level, ship);
            if (r.dirty)
                ShipSystems.rebuild(level, ship, r, false);
            // A large hab asleep has let go of its air (it is in its record), and nobody is near enough to be hurt by what a blast takes from it.
            if (r.atmosphere == null || r.air == null)
                continue;
            double share = blastShare(power);
            for (var p : BlockPos.betweenClosed(BlockPos.containing(center.x - reach, center.y - reach, center.z - reach), BlockPos.containing(center.x + reach, center.y + reach, center.z + reach)))
            {
                if (!WorldStore.bounds(ship).contains(p) || Vec3.atCenterOf(p).distanceToSqr(center) > reach * reach)
                    continue;
                int cell = ShipSystems.local(ship, p);
                if (r.atmosphere.roomAt()[cell] >= 0 && r.air[cell] > 0)
                    r.air[cell] -= (int) (r.air[cell] * share);
            }
            AirStore.tick(ShipSystems.state(ship), r.air, ShipSystems.grid(ship));
        }
    }

    public static int pressure(ServerLevel level, CompoundTag ship, int x, int y, int z)
    {
        if (!ShipSystems.grid(ship).contains(x, y, z))
            throw new IllegalArgumentException("Cell coordinates are outside this vessel");
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        return Math.max(0, r.air[ShipSystems.grid(ship).index(x, y, z)]);
    }

    public static int[] interiorMask(ServerLevel level, CompoundTag ship, BlockPos offset)
    {
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        var grid = ShipSystems.grid(ship);
        var result = new int[1024];
        for (var room : r.rooms)
            if (room.leaks() == 0)
                for (int cell : room.cells())
                {
                    int x = grid.x(cell) - offset.getX(), y = grid.y(cell) - offset.getY(), z = grid.z(cell) - offset.getZ();
                    if (x >= 0 && x < 32 && y >= 0 && y < 32 && z >= 0 && z < 32)
                    {
                        int index = Atmosphere.index(x, y, z);
                        result[index >>> 5] |= 1 << (index & 31);
                    }
                }
        return result;
    }

    /** The number of the air room a cell is in, as the vessel's systems see it; -1 outside every room. */
    public static int roomNumber(ServerLevel level, CompoundTag ship, BlockPos pos)
    {
        if (!ShipSystems.enabled(ship) || !WorldStore.bounds(ship).contains(pos))
            return -1;
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        return r.atmosphere == null ? -1 : r.atmosphere.roomAt()[ShipSystems.local(ship, pos)];
    }

    public static RoomReading roomAt(ServerLevel level, CompoundTag ship, BlockPos pos)
    {
        if (!ShipSystems.enabled(ship) || !WorldStore.bounds(ship).contains(pos))
            return null;
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        int number = r.atmosphere.roomAt()[ShipSystems.local(ship, pos)];
        return number < 0 ? null : rooms(level, ship).get(number);
    }

    /** How many block levels a room spans: an open stairwell joins floors into one room. */
    public static int roomFloors(ServerLevel level, CompoundTag ship, int room)
    {
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        var grid = ShipSystems.grid(ship);
        var standing = new HashMap<Integer, Integer>();
        var rooms = r.atmosphere.roomAt();
        // Room numbers shown to players start at 1; the room map counts from 0. A level is a height
        // where at least six of the room's cells stand on a floor outside the room (so single stair
        // steps do not count as levels).
        int index = room - 1, below = grid.offsets()[2]; // offsets follow SpatialAir: [2] is one down
        for (int c = 0; c < rooms.length; c++)
            if (rooms[c] == index)
            {
                int y = grid.y(c);
                if (y == 0 || rooms[c + below] != index)
                    standing.merge(y, 1, Integer::sum);
            }
        return (int) Math.max(1, standing.values().stream().filter(n -> n >= 6).count());
    }

    public record RoomReading(int number, int volume, int oxygenPercent, int leaks, long quantity)
    {
        public String description()
        {
            return String.format(Locale.ROOT, "R%02d Oxygen %d%% | %d cells | %s", number, oxygenPercent, volume, leaks == 0 ? "SEALED" : "LEAK " + leaks);
        }
    }

    public static List<RoomReading> rooms(ServerLevel level, CompoundTag ship)
    {
        if (!ShipSystems.enabled(ship))
            return List.of();
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        var result = new ArrayList<RoomReading>();
        for (var room : r.rooms)
        {
            long quantity = 0;
            for (int cell : room.cells())
                quantity += Math.max(0, r.air[cell]);
            result.add(new RoomReading(result.size() + 1, room.cells().length, (int) Math.min(Integer.MAX_VALUE, quantity * 100 / (room.cells().length * 1000L)), room.leaks(), quantity));
        }
        return List.copyOf(result);
    }

    /**
     * The air of the room a cell belongs to, as a percent of full (100 for a cell in no room: outside the hull or solid). The cell in front of an Air
     * Supply holds more than full while the room around it fills, so whether a room still takes air is read from the whole room, never that cell.
     */
    /** A room at this percent of full air or more counts as full: its Air Supplies idle, and their idle output tops it up against breathing and seepage. */
    static final int FULL_ENOUGH = 95;

    static int roomPercent(ShipRuntime r, int cell)
    {
        if (r.atmosphere == null || r.air == null || cell < 0 || cell >= r.atmosphere.roomAt().length)
            return 100;
        int number = r.atmosphere.roomAt()[cell];
        if (number < 0 || number >= r.rooms.size())
            return 100;
        // Every room at once, once per air step (the air only changes then), not once per supply per tick: a station has many of both.
        if (r.roomPercents == null || r.roomPercentsRooms != r.rooms || r.roomPercentsStep != r.airStep)
        {
            var percents = new int[r.rooms.size()];
            for (int i = 0; i < percents.length; i++)
            {
                var room = r.rooms.get(i);
                long quantity = 0;
                for (int c : room.cells())
                    quantity += Math.max(0, r.air[c]);
                percents[i] = room.cells().length == 0 ? 100 : (int) Math.min(100, quantity * 100 / (room.cells().length * (long) com.nullandkale.nullspace.model.air.Atmosphere.FULL));
            }
            r.roomPercents = percents;
            r.roomPercentsRooms = r.rooms;
            r.roomPercentsStep = r.airStep;
        }
        return r.roomPercents[number];
    }

    /** Air Supplies that feed a room, in the order the air bus is shared between them. */
    static List<BlockPos> airOutlets(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var outlets = new ArrayList<BlockPos>();
        for (var p : r.equipment)
            if (level.getBlockState(p).is(ModBlocks.AIR_SUPPLY) && ShipSystems.active(r, p))
            {
                var front = p.relative(level.getBlockState(p).getValue(HorizontalDirectionalBlock.FACING));
                if (WorldStore.bounds(ship).contains(front))
                    outlets.add(p.immutable());
            }
        return outlets;
    }

    /**
     * Power one Air Supply receives: what it draws now (its level while it fills a room or a canister, its idle draw otherwise; see
     * {@link com.nullandkale.nullspace.model.power.MachinePower}), scaled down when the bus grants the air less than its machines allow.
     */
    static int supplyShare(ServerLevel level, CompoundTag ship, ShipRuntime r, BlockPos supply, int bus)
    {
        if (!airOutlets(level, ship, r).contains(supply) || r.airAllowance == 0)
            return 0;
        var kind = com.nullandkale.nullspace.model.power.MachinePower.Kind.AIR;
        int draw = com.nullandkale.nullspace.model.power.MachinePower.draw(kind, PowerSystem.level(r, supply, kind), r.filling.contains(supply.asLong()));
        return (int) Math.round(draw * Math.min(1.0, bus / (double) r.airAllowance));
    }

    /**
     * For the Air Supply screen: this pump's output as a percent of normal, and the share of its
     * room's leak that all pumps feeding the room cover (-1 when the room does not leak). One hole
     * needs two pumps at normal output.
     */
    public static int[] airSupplyReading(ServerLevel level, CompoundTag ship, BlockPos supply)
    {
        if (!ShipSystems.enabled(ship))
            return new int[]{0, -1};
        var r = ShipSystems.runtime(level, ship);
        int bus = ShipSystems.grant(r, PowerBus.System.AIR);
        var outlets = airOutlets(level, ship, r);
        int index = outlets.indexOf(supply);
        if (index < 0)
            return new int[]{0, -1};
        int own = SpatialAir.output(supplyShare(level, ship, r, supply, bus));
        var front = supply.relative(level.getBlockState(supply).getValue(HorizontalDirectionalBlock.FACING));
        var room = roomAt(level, ship, front);
        if (room == null || room.leaks() == 0)
            return new int[]{own * 100 / SpatialAir.FULL_OUTPUT, -1};
        long total = 0;
        for (var other : outlets)
        {
            var out = other.relative(level.getBlockState(other).getValue(HorizontalDirectionalBlock.FACING));
            var otherRoom = roomAt(level, ship, out);
            if (otherRoom != null && otherRoom.number() == room.number())
                total += SpatialAir.output(supplyShare(level, ship, r, other, bus));
        }
        long need = (long) room.leaks() * 2 * SpatialAir.FULL_OUTPUT;
        return new int[]{own * 100 / SpatialAir.FULL_OUTPUT, (int) Math.min(999, total * 100 / need)};
    }

    public static boolean tether(ServerLevel level, CompoundTag ship)
    {
        var r = ShipSystems.runtime(level, ship);
        if (ShipSystems.grant(r, PowerBus.System.AIR) == 0)
            return false;
        var base = WorldStore.pos(ship, "base");
        for (var p : r.equipment)
            if (level.getBlockState(p).is(ModBlocks.AIR_SUPPLY) && ShipSystems.active(r, p))
            {
                var at = p.relative(level.getBlockState(p).getValue(HorizontalDirectionalBlock.FACING));
                if (breathable(level, ship, at))
                {
                    int i = ShipSystems.local(ship, at);
                    r.air[i] = Math.max(0, r.air[i] - 10);
                    AirStore.tick(ShipSystems.state(ship), r.air, ShipSystems.grid(ship));
                    return true;
                }
            }
        return false;
    }

    private ShipAir()
    {
    }
}
