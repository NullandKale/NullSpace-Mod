package com.nullandkale.nullspace.worldgen.ships;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.worldgen.blueprint.BlueprintOrientation;
import com.nullandkale.nullspace.worldgen.blueprint.NamedPoint;
import com.nullandkale.nullspace.worldgen.blueprint.ShipRooms;
import com.nullandkale.nullspace.worldgen.shipgen.*;
import com.nullandkale.nullspace.worldgen.stations.ShipPlanner;
import com.nullandkale.nullspace.worldgen.stations.ShipSpec;
import com.nullandkale.nullspace.worldgen.stations.ShipStructure;
import com.nullandkale.nullspace.worldgen.stations.StationPlan;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import net.minecraft.core.*;
import net.minecraft.world.level.block.state.BlockState;

import com.google.gson.*;

/** The catalog designs (catalog/ships.json), each built by a generator: the tiny two-room ships by {@link TinyShipGenerator}, the rest planned by {@link ShipPlanner}. */
public final class ShipBlueprints
{
    public record Preset(String id, String name, int width, int height, int depth, int decks, String description, String color, boolean armed, boolean cargo, String manufacturer, String role, int price)
    {
        public String size()
        {
            return width + " x " + height + " x " + depth;
        }

        public BlockPos helm()
        {
            return HELMS.computeIfAbsent(id, key ->
            {
                var made = GENERATED.get(id);
                if (made.data().helm() != null)
                    return made.data().helm();
                var computers = blocks(this).entrySet().stream().filter(e -> e.getValue().is(ModBlocks.COMPUTER)).map(Map.Entry::getKey).toList();
                if (computers.size() != 1)
                    throw new IllegalStateException(id + " needs exactly one computer for its helm; found " + computers.size());
                return computers.getFirst();
            });
        }

        /** True for a ship planned from its rooms: the room designs, their entities and a power plant that serves doors before air. */
        public boolean planned()
        {
            var made = GENERATED.get(id);
            return made.planned;
        }

        public boolean tiny()
        {
            return TINY.contains(id);
        }
    }

    private static final Map<String, BlockPos> HELMS = new ConcurrentHashMap<>();

    /** How each design is built, by id. */
    private static final Map<String, Made> GENERATED = new HashMap<>();

    /** A generated design's blocks, helm, size, room landmarks and the points its entities are spawned from. */
    private static final class Made
    {
        final int width, height, depth, decks;
        final boolean planned;
        private final Supplier<Data> source;
        private Data data;

        Made(int width, int height, int depth, int decks, boolean planned, Supplier<Data> source)
        {
            this.width = width;
            this.height = height;
            this.depth = depth;
            this.decks = decks;
            this.planned = planned;
            this.source = source;
        }

        /** The blocks and landmarks need the game's block registry, so they are built on first use, not when the catalog loads. */
        synchronized Data data()
        {
            if (data == null)
                data = source.get();
            return data;
        }
    }

    private record Data(Map<BlockPos, BlockState> blocks, BlockPos helm, List<ShipRooms.Room> rooms, List<NamedPoint> points, StationPlan layout)
    {}

    private static final Set<String> TINY = new HashSet<>();
    public static final String DEFAULT_STARTER = "rivet_spark";

    public static final List<Preset> PRESETS = load();

    private static List<Preset> load()
    {
        JsonArray designs;
        try (var in = ShipBlueprints.class.getResourceAsStream("/data/nullspace/catalog/ships.json"))
        {
            if (in == null)
                throw new IllegalStateException("Missing catalog/ships.json");
            designs = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonArray();
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
        var presets = new ArrayList<Preset>();
        for (var element : designs)
        {
            var d = element.getAsJsonObject();
            String id = d.get("id").getAsString();
            if (!id.matches("[a-z_]{1,32}") || presets.stream().anyMatch(p -> p.id().equals(id)))
                throw new IllegalStateException("Invalid or duplicate ship design id " + id);
            if (!d.has("generate"))
                throw new IllegalStateException("Ship design " + id + " has no generator spec");
            Made made;
            var g = d.getAsJsonObject("generate");
            var maker = Spec.Maker.valueOf(g.get("maker").getAsString());
            var role = Spec.Role.valueOf(g.get("role").getAsString());
            long seed = g.get("seed").getAsLong();
            if (d.has("tiny") && d.get("tiny").getAsBoolean())
            {
                if (role != Spec.Role.SCOUT)
                    throw new IllegalStateException("Tiny designs use the two-room small scout program: " + id);
                TINY.add(id);
                var tiny = TinyShipGenerator.build(maker, seed);
                made = new Made(tiny.width(), tiny.height(), tiny.depth(), tiny.decks(), false, () ->
                {
                    var landmarks = new ArrayList<ShipRooms.Room>();
                    for (var landmark : tiny.rooms())
                        landmarks.add(new ShipRooms.Room(landmark.name(), use(landmark.use()), landmark.walk(), landmark.supplies()));
                    var blocks = new LinkedHashMap<BlockPos, BlockState>(ShipBlocks.blocks(tiny));
                    BlueprintOrientation.fix(blocks);
                    return new Data(Collections.unmodifiableMap(blocks), tiny.helm(), List.copyOf(landmarks), List.of(), null);
                });
            }
            else
            {
                // A design may name its four side rooms (the endgame testbed does), instead of having them drawn from its role.
                var named = new ArrayList<StationPlan.Use>();
                if (g.has("rooms"))
                    for (var room : g.getAsJsonArray("rooms"))
                        named.add(StationPlan.Use.valueOf(room.getAsString()));
                var ship = new ShipSpec(maker, ShipSpec.Size.valueOf(g.get("size").getAsString()), role, seed, List.copyOf(named));
                // The plan is pure geometry, so the catalog knows each ship's size and decks without touching blocks.
                StationPlan plan;
                try
                {
                    plan = ShipPlanner.generate(ship);
                }
                catch (RuntimeException failure)
                {
                    // A design that names its rooms must not take the whole catalog down with it if they do not fit.
                    if (named.isEmpty())
                        throw failure;
                    NullSpace.LOGGER.error("The catalog design {} could not be planned and is left out", id, failure);
                    continue;
                }
                made = new Made(plan.width(), plan.height(), plan.depth() + ShipPlanner.RAMP, plan.levels(), true, () ->
                {
                    var built = ShipStructure.build(ship);
                    var landmarks = new ArrayList<ShipRooms.Room>();
                    for (var landmark : built.rooms())
                        landmarks.add(new ShipRooms.Room(landmark.name(), station(landmark.use()), landmark.walk(), landmark.supplies()));
                    var blocks = new LinkedHashMap<BlockPos, BlockState>(built.blueprint().blocks());
                    BlueprintOrientation.fix(blocks);
                    return new Data(Collections.unmodifiableMap(blocks), built.helm(), List.copyOf(landmarks), List.copyOf(built.blueprint().points()), built.plan());
                });
            }
            GENERATED.put(id, made);
            int decks = d.has("decks") ? d.get("decks").getAsInt() : made.decks;
            presets.add(new Preset(id, d.get("name").getAsString(), made.width, made.height, made.depth, decks, d.get("description").getAsString(), d.get("color").getAsString(), d.get("armed").getAsBoolean(), d.get("cargo").getAsBoolean(), d.get("manufacturer").getAsString(), d.get("role").getAsString(), d.get("price").getAsInt()));
        }
        return List.copyOf(presets);
    }

    private static ShipRooms.Use use(RoomUse use)
    {
        return switch (use)
        {
            case BRIDGE -> ShipRooms.Use.BRIDGE;
            case ENGINEERING -> ShipRooms.Use.ENGINEERING;
            case CARGO, STORAGE, MINING, ENTRY -> ShipRooms.Use.CARGO;
            case CRAFTING, SMELTING, ENCHANTING, BREWING -> ShipRooms.Use.WORKSHOP;
            case GALLEY, HYDROPONICS -> ShipRooms.Use.GALLEY;
            case LAB, VIEWING -> ShipRooms.Use.LAB;
            default -> ShipRooms.Use.CREW;
        };
    }

    private static ShipRooms.Use station(StationPlan.Use use)
    {
        return switch (use)
        {
            case BRIDGE -> ShipRooms.Use.BRIDGE;
            case ENGINEERING -> ShipRooms.Use.ENGINEERING;
            case CARGO_HOLD, STORES, RECEIVING_BAY, MAINTENANCE, EVA_PREP, MINING_BAY -> ShipRooms.Use.CARGO;
            case WORKSHOP, FOUNDRY, ARMORY, VAULT, LAVA_FARM -> ShipRooms.Use.WORKSHOP;
            case KITCHEN, GROWING_BAY, GARDEN, FARM_BAY, PEN -> ShipRooms.Use.GALLEY;
            case LAB, OBSERVATION, ARCHIVE, LOOKOUT, OPERATIONS -> ShipRooms.Use.LAB;
            case INFIRMARY -> ShipRooms.Use.INFIRMARY;
            default -> ShipRooms.Use.CREW;
        };
    }

    /** The entity points (frames, stands, paintings, animals) of a planned design, in ship coordinates; empty for the rest. */
    public static List<NamedPoint> points(Preset preset)
    {
        var made = GENERATED.get(preset.id());
        return made != null && preset.planned() ? made.data().points() : List.of();
    }

    /**
     * The room layout of a planned design, in plan coordinates: the blocks are shifted along z by {@link ShipPlanner#RAMP}.
     * Null for a design that is not planned.
     */
    public static StationPlan layout(Preset preset)
    {
        var made = GENERATED.get(preset.id());
        return made != null && preset.planned() ? made.data().layout() : null;
    }

    /** Room landmarks (walking spot, supply container) for a design; empty for unknown ids. */
    public static List<ShipRooms.Room> rooms(String id)
    {
        var made = GENERATED.get(id);
        return made != null ? made.data().rooms() : List.of();
    }

    public static Preset get(String id)
    {
        return PRESETS.stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Choose a ship from the beacon catalog."));
    }

    /** Sizes are width/height/depth; never rotate a hull or silently use a different pad layer. */
    public static BlockPos origin(Preset ship, PadScanner.Pad pad, int height)
    {
        if (ship.width() > pad.width() || ship.depth() > pad.depth() || ship.height() > height)
            throw new IllegalArgumentException(ship.name() + " needs " + ship.width() + " x " + ship.depth() + " floor space and " + ship.height() + " blocks of height. This pad has " + pad.width() + " x " + pad.depth() + " and " + height + " blocks of height.");
        return new BlockPos(pad.minX() + (pad.width() - ship.width()) / 2, pad.y() + 1, pad.minZ() + (pad.depth() - ship.depth()) / 2);
    }

    /**
     * The design's blocks, without air, with facing and connections settled (see
     * BlueprintOrientation) in case an in-game edit left a block facing a wall.
     */
    public static Map<BlockPos, BlockState> blocks(Preset p)
    {
        return GENERATED.get(p.id()).data().blocks();
    }

    private ShipBlueprints()
    {
    }
}
