package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.model.power.MachinePower;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/**
 * The helm's Ship Systems page (playtest, December 6: the old engineering page was "programmer art"; this one starts from what a player asks). Its rows,
 * sent as the terminal's catalog and redrawn once a second:
 * <ul>
 * <li>What's wrong? A problem per row, each naming the machine or room, with Locate to mark it in the world ({@code problem_N}).</li>
 * <li>How long can I last? Generator fuel as minutes of power at the present draw, the batteries, and each room's air ({@code endurance},
 * {@code room_N}).</li>
 * <li>What draws power? Each machine by kind with its level, its draw and whether it is on, short or off ({@code machine_<device id>}).</li>
 * <li>Its turrets, each with its switch ({@code turret_<place in hex>}): a security turret of a site nobody has taken cannot be switched.</li>
 * <li>A hab's golden apple tree ({@code tree}): its apples of eight, the time to the next, or why it has stopped. The claim row is the terminal's, since it
 * depends on the reader ({@code HabClaims.row}).</li>
 * <li>An unset ship has one row, {@code setup}, with why it cannot be set up yet or that it can.</li>
 * </ul>
 * Closing or opening every door and setting a machine's level or switch go through the console's existing actions and commands.
 */
public final class SystemsView
{
    /** The most machine rows sent; the catalog holds 256 rows in all. */
    static final int MAX_MACHINES = 160;

    /** The most turret rows sent. */
    static final int MAX_TURRETS = 32;

    /** A problem: what is wrong in words, and the blocks Locate marks. */
    public record Problem(String text, List<BlockPos> where)
    {}

    /** The page's rows for this ship (or station), as the terminal catalog carries them. */
    public static List<Destination> rows(ServerLevel level, CompoundTag ship, BlockPos controller)
    {
        var rows = new ArrayList<Destination>();
        if (!ShipSystems.enabled(ship))
        {
            var check = SystemsUpgrade.upgradeCheck(level, ship, controller);
            rows.add(new Destination("setup", check.ready() ? "Ready to set up" : "Not ready", check.ready() ? "READY" : "BLOCKED", clip(check.message().replace('\n', ' '), 256)));
            return rows;
        }
        var r = ShipSystems.runtime(level, ship);
        if (r.dirty)
            ShipSystems.rebuild(level, ship, r, false);
        ShipSystems.power(level, ship, PowerBus.System.CONTROLS);
        if (com.nullandkale.nullspace.gameplay.habs.HabVessels.is(ship))
            rows.add(tree(level, ship, r));
        else if (com.nullandkale.nullspace.gameplay.station.StationAccess.station(ship) && !com.nullandkale.nullspace.gameplay.ownership.Claims.derelict(ship))
            rows.add(core(level, ship, r));
        var problems = problems(level, ship, r);
        for (int i = 0; i < problems.size() && i < 24; i++)
            rows.add(new Destination("problem_" + i, clip(problems.get(i).text(), 160), "PROBLEM"));
        rows.add(new Destination("endurance", clip(endurance(level, ship, r), 160), "ENDURANCE", clip(supply(level, ship, r), 256)));
        for (var room : ShipAir.rooms(level, ship))
        {
            if (rows.size() >= 256 - MAX_MACHINES - MAX_TURRETS)
                break;
            rows.add(new Destination("room_" + room.number(), "Room " + room.number() + " (" + room.volume() + " blocks)", room.leaks() == 0 ? "SEALED" : "LEAK", room.oxygenPercent() + "|" + room.leaks()));
        }
        var base = WorldStore.pos(ship, "base");
        var machines = machines(level, ship, r);
        for (var m : machines)
        {
            if (rows.size() >= 256)
                break;
            var local = m.at().subtract(base);
            String state = !m.on() ? "OFF" : m.level() == 0 ? "OFF" : ShipSystems.shortOf(r, m.kind().system()) ? "SHORT" : m.inUse() ? "WORKING" : "IDLE";
            rows.add(new Destination("machine_" + m.id(), clip(label(m.kind()) + " at " + local.getX() + " " + local.getY() + " " + local.getZ(), 160), state, m.kind().name() + "|" + m.level() + "|" + m.kind().most() + "|" + m.draw() + "|" + (m.on() ? 1 : 0)));
        }
        boolean powered = ShipSystems.grant(r, PowerBus.System.CONTROLS) >= 1;
        int turrets = 0;
        for (var p : r.turrets)
        {
            if (rows.size() >= 256 || turrets >= MAX_TURRETS)
                break;
            if (!(level.getBlockEntity(p) instanceof com.nullandkale.nullspace.gameplay.defence.TurretBlockEntity turret))
                continue;
            var local = p.subtract(base);
            boolean security = turret.hostile() && com.nullandkale.nullspace.worldgen.encounters.SiteDefences.guarded(ship);
            String state = security ? "SECURITY" : !turret.enabled() ? "OFF" : !powered ? "NO POWER" : "ON";
            String name = (security ? "Security turret" : "Salvage turret") + " at " + local.getX() + " " + local.getY() + " " + local.getZ();
            rows.add(new Destination("turret_" + Long.toHexString(local.asLong()), name, state, (turret.enabled() ? 1 : 0) + "|" + turret.xp()));
            turrets++;
        }
        return rows;
    }

    /** A hab's tree row: its kind, its apples of eight and the time to the next, or why it has stopped; and NONE when it has no tree. */
    static Destination tree(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        if (r.trees.isEmpty())
            return new Destination("tree", "No golden apple tree: plant a golden apple sapling where the hab holds air", "NONE");
        var heart = ship.contains("heart") ? WorldStore.pos(ship, "heart") : null;
        var core = heart != null && r.trees.contains(heart) ? heart : r.trees.getFirst();
        if (!(level.getBlockEntity(core) instanceof com.nullandkale.nullspace.gameplay.trees.TreeBlockEntity tree))
            return new Destination("tree", "The tree is out of reach: come closer to read it", "NONE");
        var kind = com.nullandkale.nullspace.gameplay.trees.GoldenTrees.kindOf(level.getBlockState(core).getBlock());
        String name = kind == com.nullandkale.nullspace.gameplay.trees.GoldenTrees.Kind.ENCHANTED ? "Enchanted golden apple tree" : "Golden apple tree";
        String more = r.trees.size() > 1 ? " (and " + (r.trees.size() - 1) + " more)" : "";
        int apples = tree.apples(), most = com.nullandkale.nullspace.gameplay.trees.TreeGrowth.MAX_APPLES;
        if (apples >= most)
            return new Destination("tree", name + more + ": " + most + " of " + most + " apples. Full: pick one and the next starts growing", "FULL");
        if (!PlantAir.canGrow(level, core))
            return new Destination("tree", name + more + ": " + apples + " of " + most + " apples. Stopped: no air reaches it", "STOPPED");
        long day = com.nullandkale.nullspace.gameplay.trees.TreeGrowth.DAY;
        long left = tree.seen() == com.nullandkale.nullspace.gameplay.trees.TreeGrowth.NEVER ? day : day - Math.clamp(level.getGameTime() - tree.seen(), 0, day - 1);
        long minutes = Math.max(1, (left + 1199) / 1200);
        return new Destination("tree", name + more + ": " + apples + " of " + most + " apples, the next in " + minutes + (minutes == 1 ? " minute" : " minutes"), "GROWING");
    }

    /**
     * A station's warp core for the page ({@code core}): its heart's, or the first one's, state. LIT gives its power and the crew's Haste and Regeneration;
     * BREACH has air in its beam; BURNT is out until a nether star relights it; NONE has no core. Cracked sockets are told after it (CRACKED).
     */
    static Destination core(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var cracks = com.nullandkale.nullspace.gameplay.warpcore.WarpCores.cracks(ship).size();
        String cracked = cracks == 0 ? "" : ". " + cracks + (cracks == 1 ? " cracked socket lets" : " cracked sockets let") + " monsters through: put a block in it";
        if (r.cores.isEmpty())
            return new Destination("core", clip("No warp core: a lit one gives " + com.nullandkale.nullspace.gameplay.warpcore.WarpCores.POWER + " power and claims the station" + cracked, 160), cracks > 0 ? "CRACKED" : "NONE");
        var heart = ship.contains("heart") && r.cores.contains(WorldStore.pos(ship, "heart")) ? WorldStore.pos(ship, "heart") : r.cores.getFirst();
        String more = r.cores.size() > 1 ? " (and " + (r.cores.size() - 1) + " more)" : "";
        if (!level.hasChunkAt(heart))
            return new Destination("core", "The warp core is out of reach: come closer to read it", "NONE");
        if (!com.nullandkale.nullspace.gameplay.warpcore.WarpCores.lit(level.getBlockState(heart)))
            return new Destination("core", clip("Warp core" + more + " burnt out: use a nether star on it to relight it" + cracked, 160), cracks > 0 ? "CRACKED" : "BURNT");
        var leak = level.getBlockEntity(heart) instanceof com.nullandkale.nullspace.gameplay.warpcore.WarpCoreBlockEntity be && !com.nullandkale.nullspace.gameplay.warpcore.WarpCores.neutral(ship) ? com.nullandkale.nullspace.gameplay.warpcore.WarpCores.leak(level, ship, be) : null;
        if (leak != null)
            return new Destination("core", clip("Warp core" + more + ": CONTAINMENT FAILED, air in its beam lets monsters through. Seal the beam with glass" + cracked, 160), "BREACH");
        return new Destination("core", clip("Warp core" + more + " lit: " + com.nullandkale.nullspace.gameplay.warpcore.WarpCores.power(level, ship, r.cores) + " power, Haste and Regeneration for the crew" + cracked, 160), cracks > 0 ? "CRACKED" : "LIT");
    }

    /** One machine for the page: its device id (8 characters), place, kind, switch, level, and what it draws now. */
    record Machine(String id, BlockPos at, MachinePower.Kind kind, boolean on, int level, int draw, boolean inUse)
    {}

    static List<Machine> machines(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var out = new ArrayList<Machine>();
        boolean flying = PowerSystem.flying(level, ship), thrusting = ship.getIntOr("thrustDemand", 0) > 0;
        for (var p : r.equipment)
        {
            var state = level.getBlockState(p);
            var kind = PowerSystem.kind(state);
            if (kind == null || kind == MachinePower.Kind.DOORS)
                continue;
            var device = r.devices.get(BlockPos.asLong(p.getX() - r.base.getX(), p.getY() - r.base.getY(), p.getZ() - r.base.getZ()));
            if (device == null || device.getStringOr("id", "").length() < 8)
                continue;
            boolean on = device.getBooleanOr("enabled", true);
            int machineLevel = PowerSystem.level(r, p, kind);
            boolean inUse = on && PowerSystem.inUse(level, ship, r, p, state, kind, flying, thrusting);
            out.add(new Machine(device.getStringOr("id", "").substring(0, 8), p.immutable(), kind, on, machineLevel, on ? MachinePower.draw(kind, machineLevel, inUse) : 0, inUse));
        }
        out.sort(Comparator.comparing((Machine m) -> m.kind().ordinal()).thenComparing(m -> m.at().asLong()));
        return out.size() > MAX_MACHINES ? out.subList(0, MAX_MACHINES) : out;
    }

    /** What is wrong with the ship now, the most urgent first. Each names its machine or room so Locate can mark it. */
    public static List<Problem> problems(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var out = new ArrayList<Problem>();
        var generators = r.equipment.stream().filter(p -> level.getBlockState(p).is(ModBlocks.GENERATOR)).toList();
        int fuel = FuelSystem.available(level, ship), stored = r.batteryDevices.stream().mapToInt(b -> b.getIntOr("energy", 0)).sum();
        // A lit warp core powers a station with no fuel at all.
        int cores = com.nullandkale.nullspace.gameplay.warpcore.WarpCores.power(level, ship, r.cores);
        if (ShipSystems.state(ship).getBooleanOr("supplyDisabled", false))
            out.add(new Problem("The ship's supply is off: no generator or battery feeds the machines. Restart it at a generator.", generators));
        else if (cores == 0 && fuel == 0 && stored == 0)
            out.add(new Problem("No power: the generators have no fuel and the batteries are empty. Load fuel into a generator.", generators));
        else if (cores == 0 && fuel == 0)
            out.add(new Problem("The generators have no fuel: the ship runs on its batteries until they empty.", generators));
        if (!com.nullandkale.nullspace.gameplay.warpcore.WarpCores.neutral(ship))
            for (var at : r.cores)
                if (level.getBlockEntity(at) instanceof com.nullandkale.nullspace.gameplay.warpcore.WarpCoreBlockEntity be && com.nullandkale.nullspace.gameplay.warpcore.WarpCores.lit(be.getBlockState()))
                {
                    var leak = com.nullandkale.nullspace.gameplay.warpcore.WarpCores.leak(level, ship, be);
                    if (leak != null)
                        out.add(new Problem("Warp core containment failed: its beam holds air, and monsters come through it. Seal the beam with glass.", List.of(leak)));
                }
        for (var crack : com.nullandkale.nullspace.gameplay.warpcore.WarpCores.cracks(ship))
            out.add(new Problem("A cracked warp core socket lets monsters through until a block is put in it.", List.of(crack)));
        var rooms = ShipAir.rooms(level, ship);
        for (var room : rooms)
            if (room.leaks() > 0)
                out.add(new Problem("Room " + room.number() + " leaks through " + room.leaks() + (room.leaks() == 1 ? " hole" : " holes") + " and is at " + room.oxygenPercent() + "% air.", leaks(ship, r, room.number() - 1)));
            else if (room.oxygenPercent() < 50)
                out.add(new Problem("Room " + room.number() + " is at " + room.oxygenPercent() + "% air.", List.of()));
        for (var system : PowerBus.System.values())
            if (system != PowerBus.System.DOORS && ShipSystems.shortOf(r, system))
                out.add(new Problem("Short of power: " + label(MachinePower.Kind.values()[system.ordinal()]).toLowerCase(Locale.ROOT) + "s get " + ShipSystems.grant(r, system) + " of the " + Math.min(r.demand[system.ordinal()], r.allowance[system.ordinal()]) + " they draw. Turn other machines down or add a generator.", r.equipment.stream().filter(p -> PowerSystem.kind(level.getBlockState(p)) == MachinePower.Kind.values()[system.ordinal()]).toList()));
        for (var m : machines(level, ship, r))
            if (!m.on())
                out.add(new Problem(label(m.kind()) + " " + m.id() + " is switched off.", List.of(m.at())));
            else if (m.level() == 0)
                out.add(new Problem(label(m.kind()) + " " + m.id() + " is at level 0, so it does nothing.", List.of(m.at())));
        for (var p : r.equipment)
        {
            var state = level.getBlockState(p);
            if (state.is(ModBlocks.ENGINE) && ShipSystems.active(r, p))
            {
                var exhaust = p.relative(state.getValue(HorizontalDirectionalBlock.FACING));
                if (!level.getBlockState(exhaust).isAir())
                    out.add(new Problem("An engine's exhaust is blocked at " + exhaust.subtract(r.base).toShortString() + ".", List.of(p, exhaust)));
            }
            if (state.is(com.nullandkale.nullspace.gameplay.farms.FarmBlocks.CARGO_SCOOP) && level.getBlockEntity(p) instanceof com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity bay && !bay.facesSpace())
                out.add(new Problem("A Drone Bay's door does not open onto space: its front must face out of the hull.", List.of(p)));
        }
        return out;
    }

    /** The cells a room leaks from, for Locate: those with air flowing out of the hull. */
    static List<BlockPos> leaks(CompoundTag ship, ShipRuntime r, int room)
    {
        if (r.atmosphere == null)
            return List.of();
        var grid = ShipSystems.grid(ship);
        var base = WorldStore.pos(ship, "base");
        return r.flows.stream().filter(f -> f.exterior() && r.atmosphere.roomAt()[f.cell()] == room).map(f -> base.offset(grid.x(f.cell()), grid.y(f.cell()), grid.z(f.cell()))).distinct().limit(64).toList();
    }

    /** "Power for about 52 minutes at this draw (fuel 120, batteries 800 of 1200)". */
    static String endurance(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        int fuel = FuelSystem.available(level, ship);
        int stored = r.batteryDevices.stream().mapToInt(b -> b.getIntOr("energy", 0)).sum();
        int capacity = r.batteryDevices.stream().mapToInt(b -> FuelSystem.capacity(level, WorldStore.pos(ship, "base").offset(BlockPos.of(b.getLongOr("position", 0))))).sum();
        int draw = r.power == null ? 0 : r.power.consumed();
        String batteries = capacity > 0 ? ", batteries " + stored + " of " + capacity : "";
        if (draw == 0)
            return "Power: nothing draws now (fuel " + fuel + batteries + ")";
        // A lit warp core's power burns nothing and never runs out: only the draw beyond it is the fuel's and the batteries'.
        int cores = com.nullandkale.nullspace.gameplay.warpcore.WarpCores.power(level, ship, r.cores);
        if (cores >= draw)
            return "Power without end: the warp core gives " + cores + ", machines draw " + draw + " (fuel " + fuel + batteries + ")";
        int burned = draw - cores;
        // A generator burns one fuel unit per POWER_PER_FUEL_UNIT x (4 + tier) / 4 power (PowerSystem.tick); the batteries add what they hold.
        double tier = r.equipment.stream().filter(p -> level.getBlockState(p).is(ModBlocks.GENERATOR)).mapToInt(p -> FuelSystem.tier(level, p)).average().orElse(0);
        double ticks = fuel * FuelSystem.POWER_PER_FUEL_UNIT * (4 + tier) / 4 / burned + stored / (double) burned;
        long minutes = Math.round(ticks / 20 / 60);
        return "Power for " + (minutes >= 120 ? "about " + minutes / 60 + " hours" : minutes < 1 ? "under a minute" : "about " + minutes + " minutes") + " at this draw (fuel " + fuel + batteries + ")";
    }

    /** "Generators give 16, machines draw 7". */
    static String supply(ServerLevel level, CompoundTag ship, ShipRuntime r)
    {
        var p = r.power;
        if (p == null)
            return "";
        return "Generators can give " + p.generated() + ", machines draw " + p.consumed() + (p.charged() > 0 ? ", charging " + p.charged() : "") + (p.discharged() > 0 ? ", from batteries " + p.discharged() : "");
    }

    /** A machine kind's name as the player sees it. */
    public static String label(MachinePower.Kind kind)
    {
        return switch (kind)
        {
            case CONTROLS -> "Controller";
            case AIR -> "Air Supply";
            case DOORS -> "Door";
            case ENGINES -> "Engine";
            case CAMERAS -> "Camera";
            case WEAPONS -> "Weapon";
            case DRONES -> "Drone Bay";
        };
    }

    /** Marks a problem's blocks in the world for the player, as the helm's Locate problem does. */
    static String locate(net.minecraft.server.level.ServerPlayer player, CompoundTag ship, int index)
    {
        var level = player.level();
        var r = ShipSystems.runtime(level, ship);
        var problems = problems(level, ship, r);
        if (index < 0 || index >= problems.size())
            return "That problem has cleared.";
        var problem = problems.get(index);
        if (problem.where().isEmpty())
            return problem.text() + " Nothing to mark.";
        com.nullandkale.nullspace.gameplay.ship.ShipDiagnostics.highlight(player, problem.where());
        return "Marked: " + problem.text();
    }

    static String clip(String text, int most)
    {
        return text.length() > most ? text.substring(0, most) : text;
    }

    private SystemsView()
    {
    }
}
