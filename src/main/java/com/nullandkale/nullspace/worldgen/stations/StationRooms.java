package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.worldgen.blueprint.NamedPoint;
import com.nullandkale.nullspace.worldgen.shipgen.ShipBlocks;
import com.nullandkale.nullspace.worldgen.stations.StationPlan.*;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The room designs. Each room that has one door and one job is furnished by a design for its use,
 * which scales with the room's size: a small room is one unit of the task, a large one repeats its
 * bays. Designs write blocks, and the entities a room shows (item frames, armor stands, paintings,
 * animals) as marked points. They place nothing in containers and never block the door's approach.
 */
public final class StationRooms
{
    /** A tree farm's bed: the cell of its bottom log, where a sapling is planted again when that log is cut. */
    public static final String TREE_BED = "tree_bed";

    /** A Generator the build fills with coal: the argument is how many. */
    public static final String PROVISION = "provision";

    /** A barrel the build fills once with empty air canisters: the argument is how many. */
    public static final String CANISTERS = "canisters";

    /** True for uses that have a design: rooms with one door and one job. */
    public static boolean furnishes(Use use)
    {
        return switch (use)
        {
            case ARRIVAL, DOCK, CORRIDOR -> false;
            default -> true;
        };
    }

    /** How many variants a use has: stores come as general, seed and spares; growing bays and gardens as two; everything else is one design. */
    public static int variants(Use use)
    {
        return use == Use.STORES ? 3 : use == Use.GROWING_BAY || use == Use.GARDEN ? 2 : 1;
    }

    /**
     * Which variant of a room a generated station gets: stores follow the station's purpose (a seed
     * store for agriculture, spares for industry), and growing bays and gardens follow the seed.
     */
    public static int variantFor(StationSpec spec, Room room)
    {
        return switch (room.use())
        {
            case STORES -> spec.purpose() == StationSpec.Purpose.AGRICULTURE ? 1 : spec.purpose() == StationSpec.Purpose.INDUSTRY ? 2 : 0;
            case GARDEN -> room.levels() > 1 ? 2 : Math.floorMod(spec.seed() + room.id().hashCode(), 2);
            case GROWING_BAY -> Math.floorMod(spec.seed() + room.id().hashCode(), 2);
            default -> 0;
        };
    }

    public static String variantName(Use use, int variant)
    {
        return switch (use)
        {
            case STORES -> new String[]{"general", "seed", "spares"}[Math.floorMod(variant, 3)];
            case GROWING_BAY -> new String[]{"crops", "orchard"}[Math.floorMod(variant, 2)];
            case GARDEN -> variant == 2 ? "central tree" : new String[]{"animal pen", "grove"}[Math.floorMod(variant, 2)];
            default -> "";
        };
    }

    /**
     * Furnishes {@code room}, entered through {@code door}, into {@code out}; entity points go to
     * {@code points}. Returns the cells its frames, stands, paintings and animals take, which lighting must leave alone.
     */
    public static Set<BlockPos> furnish(StationStyle style, ShipBlocks.Palette palette, Map<BlockPos, BlockState> out, List<NamedPoint> points, Room room, Door door, int variant, long seed)
    {
        return furnish(style, palette, out, points, room, door, List.of(), variant, seed);
    }

    /** As above for a room that is passed through (a hab's suites): the cells inside its {@code others} doors stay clear as well. */
    public static Set<BlockPos> furnish(StationStyle style, ShipBlocks.Palette palette, Map<BlockPos, BlockState> out, List<NamedPoint> points, Room room, Door door, List<Door> others, int variant, long seed)
    {
        return furnish(style, palette, out, points, room, door, others, Set.of(), variant, seed);
    }

    /** As above, where the doors in {@code open} are doorless openings into a neighbouring open room (a hab's gardens and bays run into each other). */
    public static Set<BlockPos> furnish(StationStyle style, ShipBlocks.Palette palette, Map<BlockPos, BlockState> out, List<NamedPoint> points, Room room, Door door, List<Door> others, Set<Door> open, int variant, long seed)
    {
        var rng = new SplittableRandom(seed * 31 + room.id().hashCode());
        var kit = new RoomKit(style, palette, out, points, room, door, others, open, rng, variant);
        switch (room.use())
        {
            case FAMILY_QUARTERS -> RoomsHab.familyQuarters(kit);
            case FARM_BAY -> RoomsTestbed.farm(kit);
            case PEN -> RoomsTestbed.pen(kit);
            case LAVA_FARM -> RoomsTestbed.lavaFarm(kit);
            case VAULT -> RoomsTestbed.vault(kit);
            case CHAPEL -> RoomsHab.chapel(kit);
            case MACHINE_HALL -> RoomsHab.machineHall(kit);
            case MINE_HEAD -> RoomsHab.mineHead(kit);
            case APIARY -> RoomsHab.apiary(kit);
            case CONTROLLER_ROOM -> RoomsHab.controllerRoom(kit);
            case BRIDGE -> RoomsCommand.bridge(kit);
            case ENGINEERING -> RoomsWork.engineering(kit);
            case WORKSHOP -> RoomsWork.workshop(kit);
            case FOUNDRY -> RoomsWork.foundry(kit);
            case MINING_BAY -> RoomsWork.miningBay(kit);
            case CARGO_HOLD ->
            {
                if (kit.variant == 1)
                    RoomsHab.oreStore(kit);
                else
                    RoomsWork.cargoHold(kit);
            }
            case RECEIVING_BAY -> RoomsWork.receivingBay(kit);
            case STORES -> RoomsWork.stores(kit);
            case MAINTENANCE -> RoomsWork.maintenance(kit);
            case COMMONS -> RoomsLiving.commons(kit);
            case KITCHEN -> RoomsLiving.kitchen(kit);
            case CABIN -> RoomsLiving.cabin(kit);
            case BUNK_ROOM -> RoomsLiving.bunkRoom(kit);
            case GROWING_BAY -> RoomsLiving.growingBay(kit);
            case GARDEN -> RoomsLiving.garden(kit);
            case TREE_FARM -> RoomsLiving.treeFarm(kit);
            case INFIRMARY ->
            {
                if (kit.variant == 1)
                    RoomsHab.quarantineWard(kit);
                else
                    RoomsLiving.infirmary(kit);
            }
            case LAB -> RoomsCommand.lab(kit);
            case ARCHIVE -> RoomsCommand.archive(kit);
            case OBSERVATION ->
            {
                if (kit.variant == 1)
                    RoomsHab.gallery(kit);
                else
                    RoomsCommand.observation(kit);
            }
            case LOOKOUT -> RoomsCommand.lookout(kit);
            case OPERATIONS ->
            {
                if (kit.variant == 1)
                    RoomsHab.cameraWall(kit);
                else
                    RoomsCommand.operations(kit);
            }
            case ARMORY -> RoomsCommand.armory(kit);
            case EVA_PREP -> RoomsCommand.evaPrep(kit);
            case BRIG -> RoomsCommand.brig(kit);
            default ->
                {
                }
        }
        return kit.entityCells;
    }

    /** A review brief: one room of {@code use} at the given outer size, behind a small lobby. */
    public static StationPlan single(StationSpec spec, Use use, int outerWidth, int outerDepth)
    {
        var lobby = new Room("lobby", Use.CORRIDOR, (outerWidth - 5) / 2, 0, 0, 5, 5, 1, null);
        var room = new Room("room", use, 0, 0, 4, outerWidth, outerDepth, 1, null);
        var door = StationBuilder.doorBetween(lobby, room);
        return new StationPlan(spec, outerWidth, 4 + outerDepth, StationPlan.PITCH + 2, List.of(lobby, room), List.of(door), List.of(), "lobby");
    }

    private StationRooms()
    {
    }
}
