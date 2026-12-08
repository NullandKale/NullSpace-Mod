package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.ClaimRules;
import com.nullandkale.nullspace.gameplay.claims.Crews;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsConsole;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.gameplay.trees.GoldenTrees;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.worldgen.encounters.SiteDefences;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/**
 * A hab a player makes (docs/design/habs-and-rewards.md#habs): a sealed space dug anywhere off a ship (on Terra, in the Nether or the End, on a planet), a
 * Station Core in it and a golden apple sapling or tree. Using the core finds the space, the air its walls hold, and registers it as a hab vessel whose
 * own blocks are its walls, floor, ceiling and what stands in it; the core is its controller and opens the Ship Systems page. The space is found again each
 * time the core is used, so a hab grows as its maker digs.
 *
 * <p>The maker owns it. With claims on, a hab that already has its tree is claimed for the maker's crew at once, as a new ship is; one with only a sapling
 * is claimed at the core once the tree has grown ({@link com.nullandkale.nullspace.gameplay.claims.HabClaims}).
 */
public final class MadeHabs
{
    /** The most air cells a made hab holds; a space that floods further is not closed in. */
    public static final int MOST_CELLS = 32768;

    /** The most blocks a made hab's frame spans across and from top to bottom (the air grid's height). */
    public static final int MOST_ACROSS = 128, MOST_HIGH = Atmosphere.MAX_HEIGHT;

    /** What finding the space gave: the air cells, the hab's own blocks, and its tree or sapling; or why it is not a hab. */
    record Space(Set<BlockPos> air, Set<BlockPos> own, BlockPos tree, BlockPos min, BlockPos max, String problem)
    {
        static Space refused(String problem)
        {
            return new Space(Set.of(), Set.of(), null, null, null, problem);
        }
    }

    /**
     * The use of a Station Core off a ship: a hab's core opens its Ship Systems page, and an unregistered one in a sealed space with a golden apple sapling
     * or tree makes a hab. False when this is no business of habs (a core in space, or on a station), for the station screens to open.
     */
    public static boolean use(ServerPlayer p, BlockPos core)
    {
        var level = p.level();
        var store = WorldStore.get(level.getServer());
        var vessel = store.at(level, core);
        if (vessel != null)
        {
            if (!HabVessels.is(vessel))
                return false;
            if (vessel.getBooleanOr("madeHab", false))
            {
                var space = find(level, core);
                if (space.problem().isEmpty())
                    refresh(level, vessel, core, space);
            }
            SystemsConsole.action(p, core, ComputerTerminal.Action.SYSTEMS);
            return true;
        }
        if (level.dimension().equals(TravelService.SPACE))
            return false;
        var space = find(level, core);
        if (!space.problem().isEmpty())
            throw new IllegalArgumentException(space.problem());
        make(p, level, core, space);
        SystemsConsole.action(p, core, ComputerTerminal.Action.SYSTEMS);
        return true;
    }

    /** Finds the sealed space round a Station Core: the air its walls close in, those walls, and the golden apple sapling or tree in it. */
    static Space find(ServerLevel level, BlockPos core)
    {
        var air = new HashSet<BlockPos>();
        var queue = new ArrayDeque<BlockPos>();
        for (var d : Direction.values())
            queue.add(core.relative(d));
        int minX = core.getX(), minY = core.getY(), minZ = core.getZ(), maxX = minX, maxY = minY, maxZ = minZ;
        while (!queue.isEmpty())
        {
            var at = queue.removeFirst();
            if (air.contains(at) || at.equals(core))
                continue;
            if (!level.isInsideBuildHeight(at) || !level.hasChunkAt(at))
                return Space.refused("This space is not closed in: air would escape at " + at.toShortString() + ". Seal it with solid blocks and shut doors");
            if (HullScan.seals(level, at))
                continue;
            air.add(at);
            minX = Math.min(minX, at.getX());
            minY = Math.min(minY, at.getY());
            minZ = Math.min(minZ, at.getZ());
            maxX = Math.max(maxX, at.getX());
            maxY = Math.max(maxY, at.getY());
            maxZ = Math.max(maxZ, at.getZ());
            if (air.size() > MOST_CELLS || maxX - minX + 3 > MOST_ACROSS || maxZ - minZ + 3 > MOST_ACROSS || maxY - minY + 3 > MOST_HIGH)
                return Space.refused("This space is not closed in, or is larger than a hab can be (" + MOST_ACROSS + " across, " + MOST_HIGH + " high): seal it with solid blocks and shut doors");
            for (var d : Direction.values())
                queue.add(at.relative(d));
        }
        if (air.isEmpty())
            return Space.refused("The Station Core is buried: dig out a room round it");
        var min = new BlockPos(minX - 1, minY - 1, minZ - 1);
        var max = new BlockPos(maxX + 1, maxY + 1, maxZ + 1);
        var cells = (long) (max.getX() - min.getX() + 1) * Math.clamp(max.getY() - min.getY() + 1, 32, MOST_HIGH) * (max.getZ() - min.getZ() + 1);
        // Kept an ordinary vessel, never a large one (AirStore): a made hab knows its own blocks and adds those placed against them (HabVessels.placed).
        if (cells > 128L * 32 * 128)
            return Space.refused("This space is larger than a hab can be: keep it within 128 by 128 blocks, or 64 by 64 if it is more than 32 high");
        var own = new HashSet<BlockPos>();
        own.add(core);
        BlockPos tree = null, sapling = null;
        for (var at : air)
        {
            var state = level.getBlockState(at);
            if (!state.isAir())
                own.add(at);
            if (state.is(GoldenTrees.SAPLING) || state.is(GoldenTrees.ENCHANTED_SAPLING))
                sapling = at;
            for (var d : Direction.values())
            {
                var wall = at.relative(d);
                if (air.contains(wall))
                    continue;
                own.add(wall);
                if (GoldenTrees.isTrunk(level.getBlockState(wall).getBlock()))
                    tree = wall;
            }
        }
        if (tree != null)
            growTree(level, tree, own);
        if (tree == null && sapling == null)
            return Space.refused("A hab needs a golden apple sapling or tree in it: plant one, then use the core again");
        return new Space(air, own, tree != null ? tree : sapling, min, max, "");
    }

    /** Adds the whole tree to the hab's blocks, its trunk, logs and leaves, though some stand clear of the air. */
    private static void growTree(ServerLevel level, BlockPos trunk, Set<BlockPos> own)
    {
        var queue = new ArrayDeque<BlockPos>();
        var seen = new HashSet<BlockPos>();
        queue.add(trunk);
        while (!queue.isEmpty() && seen.size() < 512)
        {
            var at = queue.removeFirst();
            if (!seen.add(at))
                continue;
            var state = level.getBlockState(at);
            if (!at.equals(trunk) && GoldenTrees.kindOf(state.getBlock()) == null && !state.is(Blocks.OAK_LOG))
                continue;
            own.add(at);
            for (var d : Direction.values())
                queue.add(at.relative(d));
        }
    }

    /** Why this space would run into another vessel, or "". */
    private static String overlap(ServerLevel level, BlockPos min, BlockPos max, String self)
    {
        String dimension = level.dimension().identifier().toString();
        var frame = new HullScan.Bounds(min, new BlockPos(max.getX(), Math.max(max.getY(), min.getY() + 31), max.getZ()));
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var other = (CompoundTag) tag;
            if (!other.getStringOr("dimension", "").equals(dimension) || other.getStringOr("id", "").equals(self))
                continue;
            if (frame.box().intersects(WorldStore.bounds(other).box()))
                return "This space runs into " + other.getStringOr("home", "another ship or station") + ": keep a hab clear of it";
        }
        return "";
    }

    /** Registers the space as a hab of the player's. */
    static CompoundTag make(ServerPlayer p, ServerLevel level, BlockPos core, Space space)
    {
        String problem = overlap(level, space.min(), space.max(), "");
        if (!problem.isEmpty())
            throw new IllegalArgumentException(problem);
        var vessel = register(level, core, space, p.getPlainTextName() + "'s hab");
        var server = level.getServer();
        vessel.putString("owner", p.getUUID().toString());
        // Nothing of the maker's guards it against them: with claims off it is simply theirs.
        vessel.putBoolean(SiteDefences.SECURED, true);
        if (ClaimRules.on(server))
        {
            if (GoldenTrees.isTrunk(level.getBlockState(space.tree()).getBlock()))
            {
                vessel.putLong("heart", space.tree().asLong());
                vessel.putString("access", "private");
                vessel.putDouble("claimCharge", 1);
                Crews.ensure(server, p);
            }
            else
                // A sapling is no heart: the hab is claimed at the core once its tree has grown.
                vessel.putString("owner", "");
        }
        WorldStore.get(server).requestSave();
        return vessel;
    }

    /** The made hab found again: the same frame keeps its vessel and takes its new blocks; a new frame registers it again, keeping who holds it. */
    static CompoundTag refresh(ServerLevel level, CompoundTag vessel, BlockPos core, Space space)
    {
        var server = level.getServer();
        String id = vessel.getStringOr("id", "");
        var base = WorldStore.pos(vessel, "base");
        int width = space.max().getX() - space.min().getX() + 1, depth = space.max().getZ() - space.min().getZ() + 1, height = space.max().getY() - space.min().getY() + 1;
        if (base.equals(space.min()) && vessel.getIntOr("width", 0) == width && vessel.getIntOr("depth", 0) == depth && vessel.getIntOr("height", 0) == Math.clamp(height, 32, MOST_HIGH))
        {
            HabVessels.relist(server, id, space.own().stream().mapToLong(BlockPos::asLong).toArray());
            ShipSystems.loaded(level, vessel);
            return vessel;
        }
        if (!overlap(level, space.min(), space.max(), id).isEmpty())
            return vessel;
        HabVessels.unregister(server, id);
        var again = register(level, core, space, vessel.getStringOr("home", "Hab"));
        for (var key : new String[]{"owner", "heart", "access", "claimCharge", "unclaimed", SiteDefences.SECURED})
            if (vessel.contains(key))
                again.put(key, vessel.get(key).copy());
        WorldStore.get(server).requestSave();
        return again;
    }

    private static CompoundTag register(ServerLevel level, BlockPos core, Space space, String name)
    {
        var origin = space.min();
        Map<BlockPos, BlockState> blocks = new HashMap<>();
        for (var at : space.own())
            blocks.put(at.subtract(origin), level.getBlockState(at));
        int width = space.max().getX() - origin.getX() + 1, height = space.max().getY() - origin.getY() + 1, depth = space.max().getZ() - origin.getZ() + 1;
        var vessel = HabVessels.registerMade(level, origin, blocks, core.subtract(origin), width, height, depth, name);
        vessel.putBoolean("madeHab", true);
        vessel.putBoolean("salvage", false);
        String address = PlanetSurfaces.address(level);
        vessel.putString("localSpace", address == null ? LocalSpaces.HOME : address);
        return vessel;
    }

    private MadeHabs()
    {
    }
}
