package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.model.air.SpatialAir;
import com.nullandkale.nullspace.model.power.MachinePower;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

import static com.nullandkale.nullspace.gameplay.systems.ShipSystems.*;

final class PowerSystem
{
    private static List<CompoundTag> batteries(CompoundTag ship, ShipRuntime r)
    {
        return r.batteryDevices.stream().filter(d -> d.getBooleanOr("enabled", true)).toList();
    }

    record Allocation(PowerBus.Result result, List<CompoundTag> batteries, int stored, int demand, int capacity)
    {}

    /** The kind of machine a block is, for power; null for one that draws none (a generator, a battery). */
    static MachinePower.Kind kind(BlockState state)
    {
        if (state.getBlock() instanceof DoorBlock || state.getBlock() instanceof TrapDoorBlock)
            return MachinePower.Kind.DOORS;
        if (state.is(ModBlocks.COMPUTER) || state.is(ModBlocks.TERMINAL) || state.is(ModBlocks.STATION_CORE))
            return MachinePower.Kind.CONTROLS;
        if (state.is(ModBlocks.AIR_SUPPLY))
            return MachinePower.Kind.AIR;
        if (state.is(ModBlocks.ENGINE))
            return MachinePower.Kind.ENGINES;
        if (state.is(ModBlocks.CAMERA) || state.is(ModBlocks.MONITOR) || state.is(ModBlocks.LOCAL_SCANNER))
            return MachinePower.Kind.CAMERAS;
        // A Cargo Scoop counts as a weapon (docs/design/planet-farms.md#asteroid-mining): no new kind of power for it.
        if (state.is(ModBlocks.WEAPON) || state.is(com.nullandkale.nullspace.gameplay.farms.FarmBlocks.CARGO_SCOOP))
            return MachinePower.Kind.WEAPONS;
        return null;
    }

    /** A machine's own level (0 to 8), set on its screen; one never set runs at its kind's normal level. */
    static int level(ShipRuntime r, BlockPos pos, MachinePower.Kind kind)
    {
        var d = r.devices.get(BlockPos.asLong(pos.getX() - r.base.getX(), pos.getY() - r.base.getY(), pos.getZ() - r.base.getZ()));
        return d == null ? kind.normal : Math.clamp(d.getIntOr("level", kind.normal), 0, MachinePower.MAX_LEVEL);
    }

    /** True while the ship flies: a jump, a course, docking, an approach or manual flight. The helm is then in use. */
    static boolean flying(ServerLevel level, CompoundTag ship)
    {
        if (ship.getIntOr("thrustDemand", 0) > 0)
            return true;
        String id = ship.getStringOr("id", "");
        return com.nullandkale.nullspace.gameplay.navigation.NavigationService.pending(level.getServer(), id) || com.nullandkale.nullspace.gameplay.navigation.CourseService.active(ship) || com.nullandkale.nullspace.gameplay.docking.DockingService.engaged(ship);
    }

    /** True while an Air Supply is filling: the room at its outlet is below full air, or a canister in it is not yet full. */
    static boolean filling(ServerLevel level, CompoundTag ship, ShipRuntime r, BlockPos pos)
    {
        if (level.getBlockEntity(pos) instanceof com.nullandkale.nullspace.content.machine.MachineBlockEntity machine && machine.canisterFilling())
            return true;
        if (r.air == null || r.atmosphere == null)
            return true;
        var outlet = pos.relative(level.getBlockState(pos).getValue(HorizontalDirectionalBlock.FACING));
        if (!WorldStore.bounds(ship).contains(outlet))
            return false;
        // The room's air, not the outlet cell's: that cell holds more than full while the room fills.
        return ShipAir.roomPercent(r, local(ship, outlet)) < ShipAir.FULL_ENOUGH;
    }

    /** True while someone looks through a camera, monitor or scanner: a camera view leased from it, or its screen open. */
    static boolean viewed(ServerLevel level, BlockPos pos)
    {
        if (com.nullandkale.nullspace.gameplay.scene.SceneService.viewing(level.getServer(), level, pos))
            return true;
        for (var player : level.players())
            if (player.containerMenu instanceof com.nullandkale.nullspace.content.machine.MachineMenu menu && menu.at.equals(pos))
                return true;
        return false;
    }

    /**
     * The engines' thrust at their levels: each engine (1 + its tier) x 2 at its normal level, more when overclocked ({@code MachinePower.output}). Read
     * live, so installing an upgrade module shows at once.
     */
    static double engineThrust(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var engines = MachinePower.Kind.ENGINES;
        int ceiling = state(ship).getIntArray("requests").filter(a -> a.length == 6).orElse(ShipSystems.defaultRequests())[engines.ordinal()];
        double thrust = 0;
        for (var p : r.equipment)
            if (active(r, p) && kind(level.getBlockState(p)) == engines)
                thrust += (1 + FuelSystem.tier(level, p)) * 2 * MachinePower.output(MachinePower.effective(engines, level(r, p, engines), ceiling), engines.normal) / engines.normal;
        return thrust;
    }

    static Allocation allocate(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var s = state(ship);
        int[] requests = s.getIntArray("requests").orElse(ShipSystems.defaultRequests());
        if (requests.length != 6)
            throw new IllegalStateException("Invalid saved allocations");
        // Each machine: what its level allows (the bus grants up to that), what it could take, and what it draws now (idle or in use).
        int kinds = MachinePower.Kind.values().length;
        int[] allowance = new int[kinds], caps = new int[kinds], demand = new int[kinds];
        boolean flying = flying(level, ship), thrusting = ship.getIntOr("thrustDemand", 0) > 0, doorsMoving = !r.doors.isEmpty();
        boolean doors = false;
        var filling = new HashSet<Long>();
        for (var p : r.equipment)
        {
            if (!active(r, p))
                continue;
            var state = level.getBlockState(p);
            var kind = kind(state);
            if (kind == null)
                continue;
            if (kind == MachinePower.Kind.DOORS)
            {
                doors = true;
                continue;
            }
            int machineLevel = level(r, p, kind), ceiling = requests[kind.ordinal()];
            int at = MachinePower.effective(kind, machineLevel, ceiling);
            boolean inUse = switch (kind)
            {
                case CONTROLS -> flying && state.is(ModBlocks.COMPUTER);
                case AIR -> filling(level, ship, r, p);
                case ENGINES -> thrusting;
                case CAMERAS -> viewed(level, p);
                default -> false;
            };
            if (kind == MachinePower.Kind.AIR && inUse)
                filling.add(p.asLong());
            allowance[kind.ordinal()] += at;
            caps[kind.ordinal()] += kind.most();
            demand[kind.ordinal()] += MachinePower.draw(kind, machineLevel, ceiling, inUse);
        }
        // Doors are one load: they draw only while a door moves.
        if (doors)
        {
            int at = MachinePower.effective(MachinePower.Kind.DOORS, MachinePower.Kind.DOORS.normal, requests[MachinePower.Kind.DOORS.ordinal()]);
            allowance[MachinePower.Kind.DOORS.ordinal()] = at;
            caps[MachinePower.Kind.DOORS.ordinal()] = MachinePower.Kind.DOORS.normal;
            demand[MachinePower.Kind.DOORS.ordinal()] = doorsMoving ? at : 0;
        }
        // The tether: each suited player breathing from it in space adds to the air.
        int tether = level.getServer().getTickCount() - r.tetherAt <= 2 ? r.tetherUsers : 0;
        if (tether > 0 && allowance[MachinePower.Kind.AIR.ordinal()] > 0)
        {
            allowance[MachinePower.Kind.AIR.ordinal()] += tether * MachinePower.TETHER_DRAW;
            caps[MachinePower.Kind.AIR.ordinal()] += tether * MachinePower.TETHER_DRAW;
            demand[MachinePower.Kind.AIR.ordinal()] += tether * MachinePower.TETHER_DRAW;
        }
        r.filling = filling;
        r.demand = demand.clone();
        r.airAllowance = allowance[MachinePower.Kind.AIR.ordinal()];
        r.engineAllowance = allowance[MachinePower.Kind.ENGINES.ordinal()];
        var batteries = batteries(ship, r);
        int energy = batteries.stream().mapToInt(b -> b.getIntOr("energy", 0)).sum();
        var loads = new ArrayList<PowerBus.Load>();
        int[] order = s.getIntArray("order").orElse(s.getBooleanOr("airFirst", false) ? new int[]{1, 0, 2, 4, 3, 5} : ship.getBooleanOr("generatedRooms", false) ? new int[]{0, 2, 1, 4, 3, 5} : new int[]{0, 1, 2, 4, 3, 5});
        for (int i : order)
            loads.add(new PowerBus.Load(PowerBus.System.values()[i], allowance[i], caps[i], demand[i]));
        int capacity = batteries.stream().mapToInt(b -> FuelSystem.capacity(level, batteryPos(ship, b))).sum();
        int chargeRate = batteries.stream().mapToInt(b -> Math.min(chargeStep(level, ship, b), FuelSystem.capacity(level, batteryPos(ship, b)) - b.getIntOr("energy", 0))).sum();
        int dischargeRate = batteries.stream().mapToInt(b -> Math.min(chargeStep(level, ship, b), b.getIntOr("energy", 0))).sum();
        int output = r.equipment.stream().filter(p -> level.getBlockState(p).is(ModBlocks.GENERATOR) && active(r, p)).mapToInt(p -> FuelSystem.generatorOutput(FuelSystem.tier(level, p))).sum();
        int supply = s.getBooleanOr("supplyDisabled", false) ? 0 : Math.min(output, FuelSystem.available(level, ship));
        int served = loads.stream().mapToInt(l -> Math.min(l.requested(), Math.min(l.capacity(), l.demand()))).sum();
        return new Allocation(PowerBus.tick(supply, energy, Math.max(capacity, energy), chargeRate, dischargeRate, loads), batteries, energy, served, output);
    }

    static void tick(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var allocation = allocate(level, ship, r);
        r.power = allocation.result();
        int used = r.power.generated() - r.power.curtailed();
        for (var position : r.equipment)
            if (used > 0 && level.getBlockState(position).is(ModBlocks.GENERATOR) && active(r, position))
            {
                int efficiency = FuelSystem.tier(level, position), work = Math.min(used, FuelSystem.generatorOutput(efficiency));
                // P7 balance: POWER_PER_FUEL_UNIT power units per fuel unit, upgrades cheaper still.
                // Fractions carry over per generator so small steady loads are charged exactly.
                var s = ShipSystems.state(ship);
                var debts = s.getCompoundOrEmpty("powerDebt");
                String key = Long.toString(position.asLong());
                long debt = debts.getLongOr(key, 0) + work * 4L;
                long divisor = FuelSystem.POWER_PER_FUEL_UNIT * (4L + efficiency);
                int units = (int) (debt / divisor);
                if (units > 0)
                    FuelSystem.spend(level, ship, units);
                debts.putLong(key, debt % divisor);
                s.put("powerDebt", debts);
                used -= work;
            }
        int difference = r.power.energy() - allocation.stored();
        for (var b : allocation.batteries())
        {
            int old = b.getIntOr("energy", 0);
            int step = chargeStep(level, ship, b);
            int change = difference >= 0 ? Math.min(step, Math.min(FuelSystem.capacity(level, batteryPos(ship, b)) - old, difference)) : -Math.min(step, Math.min(old, -difference));
            b.putInt("energy", old + change);
            b.putInt("flow", change);
            difference -= change;
        }
    }

    /** The block of a battery record, in world coordinates. */
    private static BlockPos batteryPos(CompoundTag ship, CompoundTag battery)
    {
        return WorldStore.pos(ship, "base").offset(BlockPos.of(battery.getLongOr("position", 0)));
    }

    /** What a battery can move in or out in one tick: four units for the first tier, four more for each tier above it. */
    private static int chargeStep(ServerLevel level, CompoundTag ship, CompoundTag battery)
    {
        return 4 * (1 + FuelSystem.tier(level, batteryPos(ship, battery)));
    }
}
