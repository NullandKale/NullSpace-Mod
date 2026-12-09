package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.docking.StationConstruction;
import com.nullandkale.nullspace.gameplay.ship.ShipDiagnostics;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination;
import com.nullandkale.nullspace.worldgen.shipgen.Spec;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationPlan;
import com.nullandkale.nullspace.worldgen.stations.StationPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;
import com.nullandkale.nullspace.worldgen.stations.StationStructure;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * Building a player's own station on an ordered plan (docs/design/stations.md). A new station stands on the small platform it was deployed on, with its
 * Station Core and its warp core. Its builders choose one of the three harbor designs once ({@link Design}); the whole station is then planned at once,
 * as a large harbor of that maker with its arrival hall clear of the platform, and its area grows to the plan's size, at most 128 by 128. Each Station Module kit builds one planned room
 * that joins what is built, the arrival hall first: one kit for a small room, two for a large room or a long corridor. Building the arrival hall moves
 * the Station Core and the warp core off the platform into the hall, takes the platform away, and brings whoever stood on it into the hall. Hand building
 * stays: a block in a planned room's way holds that room back until it is cleared.
 */
public final class StationPlans
{
    /** The three harbor designs: the maker whose harbor is built, what it is called and the berths it aims for. */
    public enum Design
    {
        RIVET(Spec.Maker.RIVET, "Rivet cargo piers", 4), HALCYON(Spec.Maker.HALCYON, "Halcyon docking ring", 8), BASTION(Spec.Maker.BASTION, "Bastion docking arms", 8);

        public final Spec.Maker maker;
        public final String title;
        public final int berths;

        Design(Spec.Maker maker, String title, int berths)
        {
            this.maker = maker;
            this.title = title;
            this.berths = berths;
        }

        public String id()
        {
            return name().toLowerCase(Locale.ROOT);
        }

        static Optional<Design> of(String id)
        {
            return Arrays.stream(values()).filter(d -> d.id().equals(id.strip().toLowerCase(Locale.ROOT))).findFirst();
        }

        /** The berths a harbor of this maker promises; none for a maker that is not a design. */
        static int berths(Spec.Maker maker)
        {
            return Arrays.stream(values()).filter(d -> d.maker == maker).mapToInt(d -> d.berths).findFirst().orElse(0);
        }
    }

    /** A planned station: its plan, its blocks, and each room's share of them. */
    public record Planned(StationPlan plan, StationBlueprint.Plan blocks, Map<String, Map<BlockPos, BlockState>> rooms)
    {
        StationPlan.Room room(String id)
        {
            return plan.rooms().stream().filter(r -> r.id().equals(id)).findFirst().orElse(null);
        }
    }

    /** The corner of the area the deployment platform stands in; every plan's arrival hall keeps clear of it. */
    static final int PLATFORM = 16;

    /** How many seeds are tried for a plan with its design's berths and its arrival hall clear of the platform. */
    static final int ATTEMPTS = 16;

    /** The full area a planned station grows to. */
    static final int AREA = 128;

    /** Plans being made or made, by station id. */
    private static final ServerSystem<Map<String, CompletableFuture<Planned>>> PLANS = ServerSystems.register(ServerSystem.<Map<String, CompletableFuture<Planned>>>holding("station-plans", server -> new HashMap<>())).workers(1, Thread.MIN_PRIORITY, ServerSystem.Shutdown.CANCEL);

    /**
     * A station's plan being made (docs/design/operations.md): from its design's choice until its plan is ready on a worker thread and settled in its
     * record. It sleeps while the worker plans and is woken when the plan comes back. Its subject is the station's id.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<String> PLAN = new com.nullandkale.nullspace.core.operations.OperationKind<>("station-plan", com.nullandkale.nullspace.core.ServerContext.Phase.TRAVEL, 1)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String id)
        {
            return StationPlans.step(server, operation, id);
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var tag : List.copyOf(WorldStore.get(server).ships()))
                planning(server, (CompoundTag) tag);
        }

        @Override
        protected boolean gone(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String id)
        {
            return WorldStore.get(server).repository().find(id) == null;
        }
    };

    /** The making of a station's plan: started now, or the one already running; none for a station with no design or whose plan is made. */
    public static Optional<com.nullandkale.nullspace.core.operations.Operation> planning(MinecraftServer server, CompoundTag s)
    {
        if (s == null || !own(s) || !s.contains("design"))
            return Optional.empty();
        String id = s.getStringOr("id", "");
        var future = PLANS.state(server).get(id);
        if (future != null && future.isDone() && s.contains("planAttempt"))
            return Optional.empty();
        return Optional.of(com.nullandkale.nullspace.core.operations.Operations.start(server, PLAN, id, id));
    }

    private static com.nullandkale.nullspace.core.operations.OperationKind.Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String id)
    {
        var s = WorldStore.get(server).repository().find(id);
        if (s == null || !s.contains("design"))
        {
            operation.failed(s == null ? "the station is gone" : s.getStringOr("planFailure", "the design was dropped"));
            return com.nullandkale.nullspace.core.operations.OperationKind.Step.FINISHED;
        }
        var future = future(server, s);
        // Settled once its record has the attempt that worked; the plan's return wakes it.
        if (!future.isDone() || !s.contains("planAttempt"))
        {
            operation.sleep("planning the station on a worker thread");
            return com.nullandkale.nullspace.core.operations.OperationKind.Step.WAITING;
        }
        operation.done("planned");
        return com.nullandkale.nullspace.core.operations.OperationKind.Step.FINISHED;
    }

    /** A player's own station, built from a deployed core: not a place the world made, a wreck or a hab. */
    public static boolean own(CompoundTag s)
    {
        return StationAccess.station(s) && !s.getBooleanOr("hab", false) && !s.getBooleanOr("worldGenerated", false) && !s.getBooleanOr("salvage", false);
    }

    /** Whether the station can still choose its design: one of a player's own with no design and nothing built from the old tile pieces. */
    public static boolean choosing(CompoundTag s)
    {
        return own(s) && !s.contains("design") && s.getCompoundOrEmpty("roomPieces").isEmpty();
    }

    /** The plan of a station that has one: finished, else null (it is started if it is not being made). */
    public static Planned planned(MinecraftServer server, CompoundTag s)
    {
        if (!s.contains("planAttempt"))
            return null;
        var future = future(server, s);
        return future.isDone() && !future.isCompletedExceptionally() ? future.join() : null;
    }

    private static StationSpec spec(CompoundTag s, Design design, int attempt)
    {
        return new StationSpec(design.maker, StationSpec.Purpose.HARBOR, StationSpec.Size.LARGE, StationSpec.Condition.OPERATIONAL, s.getStringOr("id", "").hashCode() * 31L + attempt);
    }

    /** The plan for this station's design, from the attempt it settled on, or the first attempt that suits it ({@link #plan}). */
    private static CompletableFuture<Planned> future(MinecraftServer server, CompoundTag s)
    {
        String id = s.getStringOr("id", "");
        var design = Design.of(s.getStringOr("design", "")).orElseThrow(() -> new IllegalArgumentException("Choose the station's design first"));
        int settled = s.getIntOr("planAttempt", -1);
        return PLANS.state(server).computeIfAbsent(id, key ->
        {
            var specs = new ArrayList<StationSpec>();
            for (int attempt = settled < 0 ? 0 : settled; attempt < (settled < 0 ? ATTEMPTS : settled + 1); attempt++)
                specs.add(spec(s, design, attempt));
            var future = PLANS.async(server, () -> plan(specs));
            PLANS.onServer(server, future, (planned, failure) ->
            {
                var current = WorldStore.get(server).repository().find(id);
                if (current == null)
                    return;
                // The area grows to the plan's own size, not the most it may take: every berth stands on its edge, where a ship's docking arm reaches it.
                String grown = failure != null ? null : fit(server, current, planned.plan());
                if (failure != null || grown != null)
                {
                    if (failure != null)
                        NullSpace.LOGGER.warn("Station {} could not be planned as {}", id, design, failure);
                    PLANS.state(server).remove(id);
                    current.remove("design");
                    current.putString("planFailure", grown != null ? grown : "No " + design.title + " fits here: choose another design");
                }
                else if (!current.contains("planAttempt"))
                    current.putInt("planAttempt", (int) (planned.plan().spec().seed() - current.getStringOr("id", "").hashCode() * 31L));
                WorldStore.get(server).requestSave();
                com.nullandkale.nullspace.core.operations.Operations.current(server, PLAN, id).ifPresent(com.nullandkale.nullspace.core.operations.Operation::wake);
            });
            return future;
        });
    }

    /** Grows the station's area to its plan's size; the reason when it cannot, else null. */
    private static String fit(MinecraftServer server, CompoundTag s, StationPlan plan)
    {
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        if (level == null)
            return "The station's place is not loaded: choose the design again";
        try
        {
            StationBuilds.grow(level, s, plan.width(), plan.depth());
            return null;
        }
        catch (IllegalArgumentException blocked)
        {
            return blocked.getMessage();
        }
    }

    /** The first of the specs whose plan has its design's berths and its arrival hall clear of the platform, with its blocks shared out among its rooms. Slow: run off the server thread. */
    static Planned plan(List<StationSpec> specs)
    {
        for (var spec : specs)
        {
            StationPlan plan;
            try
            {
                plan = StationPlanner.generate(spec);
            }
            catch (IllegalStateException failed)
            {
                continue;
            }
            // A design promises its berths; an attempt with fewer is passed over like one that will not fit.
            var placed = placed(padded(plan));
            if (placed == null || plan.berths().size() < Design.berths(spec.maker()))
                continue;
            var blocks = StationStructure.buildPlayer(placed);
            return new Planned(placed, blocks, share(placed, blocks));
        }
        throw new IllegalStateException("No plan has its berths and fits the station's area");
    }

    /**
     * The plan with room for what its blocks hang out past its rooms, such as a dock's camera on the outside of its wall: moved east and south by what
     * hangs out west and north, and as wide and deep as all its blocks. The station's area is grown to this, so all its blocks are its own and each berth
     * stands on the area's edge.
     */
    static StationPlan padded(StationPlan plan)
    {
        var cells = StationStructure.buildPlayer(plan).blocks().keySet();
        int west = Math.max(0, -cells.stream().mapToInt(BlockPos::getX).min().orElse(0)), north = Math.max(0, -cells.stream().mapToInt(BlockPos::getZ).min().orElse(0));
        int east = Math.max(0, cells.stream().mapToInt(BlockPos::getX).max().orElse(0) + 1 - plan.width()), south = Math.max(0, cells.stream().mapToInt(BlockPos::getZ).max().orElse(0) + 1 - plan.depth());
        var moved = plan.shift(west, north);
        return new StationPlan(moved.spec(), moved.width() + east, moved.depth() + south, moved.height(), moved.rooms(), moved.doors(), moved.berths(), moved.arrival());
    }

    /** The plan moved within the station's area so its arrival hall keeps clear of the platform at the area's corner, or null when no move does. */
    static StationPlan placed(StationPlan plan)
    {
        int east = AREA - plan.width(), south = AREA - plan.depth();
        if (east < 0 || south < 0)
            return null;
        int[][] moves = {{0, 0}, {PLATFORM, 0}, {0, PLATFORM}, {PLATFORM, PLATFORM}, {east, 0}, {0, south}, {east, south}};
        for (var move : moves)
        {
            if (move[0] > east || move[1] > south)
                continue;
            var moved = plan.shift(move[0], move[1]);
            if (clearOfPlatform(moved))
                return moved;
        }
        return null;
    }

    /**
     * Whether the plan's arrival hall keeps clear of the platform's corner. Only the hall need: it is built first, beside the platform, and building it
     * takes the platform away, so every later room and berth may stand where the platform was.
     */
    static boolean clearOfPlatform(StationPlan plan)
    {
        var corner = new StationPlan.Box(-64, -64, -64, PLATFORM, 64, PLATFORM);
        return plan.rooms().stream().filter(r -> r.id().equals(plan.arrival())).noneMatch(r -> r.outer().intersects(corner));
    }

    /**
     * Shares a station's blocks among its rooms: each block belongs to every room whose walls hold it (a shared wall to both), with the roof above a
     * room its own; a block in no room (a lamp outside, a dock's trim) goes to the nearest.
     */
    static Map<String, Map<BlockPos, BlockState>> share(StationPlan plan, StationBlueprint.Plan blocks)
    {
        var rooms = new LinkedHashMap<String, Map<BlockPos, BlockState>>();
        for (var room : plan.rooms())
            rooms.put(room.id(), new LinkedHashMap<>());
        for (var e : blocks.blocks().entrySet())
        {
            var at = e.getKey();
            boolean placed = false;
            StationPlan.Room nearest = null;
            int best = Integer.MAX_VALUE;
            for (var room : plan.rooms())
            {
                var o = room.outer();
                int dx = Math.max(0, Math.max(o.x0() - at.getX(), at.getX() - o.x1())), dz = Math.max(0, Math.max(o.z0() - at.getZ(), at.getZ() - o.z1()));
                int dy = Math.max(0, Math.max(o.y0() - at.getY(), at.getY() - o.y1() - 2));
                if (dx == 0 && dz == 0 && dy == 0)
                {
                    rooms.get(room.id()).put(at, e.getValue());
                    placed = true;
                }
                else if (dx + dz + dy < best)
                {
                    best = dx + dz + dy;
                    nearest = room;
                }
            }
            if (!placed && nearest != null)
                rooms.get(nearest.id()).put(at, e.getValue());
        }
        return rooms;
    }

    /** The rooms of a station that are built (or being built). */
    static Set<String> built(CompoundTag s)
    {
        return s.getCompoundOrEmpty("builtRooms").keySet();
    }

    /** The rooms that can be built next: the arrival hall first, then any that joins a built room by a door. */
    public static List<StationPlan.Room> next(CompoundTag s, Planned planned)
    {
        var built = built(s);
        if (built.isEmpty())
            return List.of(planned.room(planned.plan().arrival()));
        var out = new ArrayList<StationPlan.Room>();
        for (var room : planned.plan().rooms())
            if (!built.contains(room.id()) && planned.plan().doors().stream().anyMatch(d -> d.a().equals(room.id()) && built.contains(d.b()) || d.b().equals(room.id()) && built.contains(d.a())))
                out.add(room);
        return out;
    }

    /** How many kits a room costs: two for a large room or a long corridor, one for the rest. */
    public static int cost(StationPlan.Room room)
    {
        return room.w() * room.d() >= 150 ? 2 : 1;
    }

    /** What a room is called on the build list: its use, and where it stands. */
    public static String title(StationPlan.Room room)
    {
        String use = room.use().name().toLowerCase(Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(use.charAt(0)) + use.substring(1) + ", deck " + (room.level() + 1) + " (" + room.w() + " x " + room.d() + ")";
    }

    /**
     * The Systems page's build rows for a station's builders: {@code plan} says where its design stands (CHOOSE, PLANNING, READY, or NONE for one that
     * builds by hand only), and each room that can be built next is a {@code build_<room>} row with its cost.
     */
    public static List<Destination> rows(ServerPlayer p, CompoundTag s)
    {
        var out = new ArrayList<Destination>();
        if (!own(s))
            return out;
        if (choosing(s))
        {
            out.add(new Destination("plan", "Choose the station's design", "CHOOSE", s.getStringOr("planFailure", "")));
            return out;
        }
        if (!s.contains("design"))
        {
            out.add(new Destination("plan", "Built from the old pieces: build by hand", "NONE", ""));
            return out;
        }
        var design = Design.of(s.getStringOr("design", "")).orElseThrow();
        var planned = s.contains("planAttempt") ? planned(p.level().getServer(), s) : null;
        if (planned == null)
        {
            planning(p.level().getServer(), s);
            out.add(new Destination("plan", design.title + ": planning the station", "PLANNING", ""));
            return out;
        }
        out.add(new Destination("plan", design.title + ": " + built(s).size() + " of " + planned.plan().rooms().size() + " rooms built", "READY", ""));
        int shown = 0;
        for (var room : next(s, planned))
        {
            if (shown++ >= 24)
                break;
            out.add(new Destination("build_" + room.id(), title(room), "ROOM", Integer.toString(cost(room))));
        }
        return out;
    }

    /** Chooses the station's design, once the full 128 by 128 it may grow into is clear; its plan is made in the background, and the area grows to fit it. */
    public static String choose(ServerPlayer p, CompoundTag s, String argument)
    {
        StationAccess.requireBuilder(p, s);
        if (!choosing(s))
            throw new IllegalArgumentException("This station's design is already chosen");
        var design = Design.of(argument).orElseThrow(() -> new IllegalArgumentException("Choose Rivet, Halcyon or Bastion"));
        if (!StationAccess.ready(s) || TransferLocks.busy(p.level().getServer(), s))
            throw new IllegalArgumentException("Finish construction and travel before choosing the design");
        StationBuilds.requireRoom(p.level(), s, AREA, AREA);
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(p.level().getServer(), "station-design", () ->
        {
            s.putString("design", design.id());
            s.remove("planFailure");
            WorldStore.get(p.level().getServer()).requestSave();
            return null;
        });
        planning(p.level().getServer(), s);
        return "Planning the " + design.title + ". Its rooms appear on the build list when the plan is ready";
    }

    /** Builds one planned room for its kits. */
    public static String build(ServerPlayer p, CompoundTag s, String id)
    {
        StationAccess.requireBuilder(p, s);
        if (!StationAccess.ready(s) || s.contains("dock") || TransferLocks.busy(p.level().getServer(), s))
            throw new IllegalArgumentException("Finish construction and travel before building a room");
        var planned = planned(p.level().getServer(), s);
        if (planned == null)
            throw new IllegalArgumentException("The station's plan is not ready yet");
        var room = planned.room(id);
        if (room == null || !next(s, planned).contains(room))
            throw new IllegalArgumentException("Build a room that joins what is built");
        int cost = cost(room);
        var stack = StationBuilds.kit(p, ModBlocks.STATION_MODULE);
        if (!p.isCreative() && stack.getCount() < cost)
            throw new IllegalArgumentException("This room takes " + cost + " Station Module kits");
        var level = p.level();
        var base = WorldStore.pos(s, "base");
        var out = new LinkedHashMap<>(planned.rooms().get(id));
        boolean arrival = id.equals(planned.plan().arrival());
        BlockPos controller = WorldStore.pos(s, "controller").subtract(base), heart = null;
        var platform = new LinkedHashSet<BlockPos>();
        if (arrival)
        {
            // The arrival hall takes the Station Core and the station's warp core off the platform; the platform's floor goes last, once whoever stood on
            // it has been brought into the hall. Blocks the builders added to the platform stay where they are.
            var oldController = controller;
            controller = planned.blocks().core();
            if (onPlatform(oldController) && level.getBlockState(base.offset(oldController)).is(ModBlocks.STATION_CORE))
                platform.add(oldController);
            BlockState core = null;
            if (s.contains("heart"))
            {
                var at = WorldStore.pos(s, "heart");
                if (onPlatform(at.subtract(base)) && level.getBlockState(at).is(WarpCores.WARP_CORE))
                {
                    core = level.getBlockState(at);
                    platform.add(at.subtract(base));
                }
            }
            var socket = socket(planned);
            if (socket != null)
            {
                out.put(socket, core == null ? Blocks.AIR.defaultBlockState() : core);
                if (core != null)
                    heart = socket;
            }
            var floor = StationBlueprint.foundation().blocks();
            for (var e : floor.entrySet())
                if (e.getValue().is(Blocks.POLISHED_ANDESITE) && level.getBlockState(base.offset(e.getKey())).is(Blocks.POLISHED_ANDESITE))
                    platform.add(e.getKey());
        }
        else
        {
            // Only the arrival hall has the station's cores; a later room keeps the ones the station has.
            out.remove(planned.blocks().core());
        }
        int platformFrom = out.size();
        for (var cell : platform)
            out.put(cell, Blocks.AIR.defaultBlockState());
        for (var e : out.entrySet())
        {
            var at = base.offset(e.getKey());
            var before = level.getBlockState(at);
            if (!before.isAir() && !before.equals(e.getValue()) && !platform.contains(e.getKey()))
            {
                ShipDiagnostics.highlight(p, List.of(at));
                throw ShipMessages.blockProblem(level, at, "A block is in the way of this room: clear it to build here");
            }
            if (!e.getValue().isAir() && !before.equals(e.getValue()) && !com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, Entity.class, new AABB(at)).isEmpty())
                throw new IllegalArgumentException("Move out of the room's footprint first");
        }
        var problem = StationConstruction.constructionProblem(level, s, out);
        if (problem.isPresent())
        {
            ShipDiagnostics.highlight(p, List.of(problem.get().position()));
            throw ShipMessages.blockProblem(level, problem.get().position(), problem.get().message());
        }
        String token = StationBuilds.receipt(p, stack);
        var built = s.getCompoundOrEmpty("builtRooms").copy();
        var journal = BuildJournal.begin(level, "station-room", List.of(s.getStringOr("id", "")), out.keySet().stream().map(base::offset).toList());
        var newController = controller;
        var newHeart = heart;
        journal.step(() ->
        {
            s.putString("buildJournal", journal.fileName());
            s.put("stationBuild", StationBuilds.encode(new StationBlueprint.Plan(out, newController, List.of())));
            s.putString("buildReceipt", token);
            var before = new CompoundTag();
            before.put("builtRooms", built.copy());
            before.putLong("controller", s.getLongOr("controller", 0));
            if (s.contains("heart"))
                before.putLong("heart", s.getLongOr("heart", 0));
            s.put("builtBefore", before);
            built.putBoolean(id, true);
            s.put("builtRooms", built);
            s.putBoolean("buildPaid", false);
            s.putBoolean("foundation", false);
            if (arrival)
            {
                s.putLong("controller", base.offset(newController).asLong());
                if (newHeart != null && s.contains("heart"))
                    s.putLong("heart", base.offset(newHeart).asLong());
                // Whoever stood on the platform is brought in front of the Station Core when the hall is up.
                var facing = out.get(newController).getOptionalValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING).orElse(net.minecraft.core.Direction.SOUTH);
                s.putLong("platformTo", base.offset(newController).relative(facing).asLong());
                s.putInt("platformFrom", platformFrom);
            }
            WorldStore.get(level.getServer()).requestSave();
            StationBuilds.redeem(p, stack, token, cost);
            return null;
        });
        StationBuilds.begin(level.getServer(), s);
        return "Building the " + title(room).toLowerCase(Locale.ROOT) + (arrival ? ". The Station Core and the warp core move into the hall" : "");
    }

    /** Where a planned station's warp core stands: the mark its blocks leave. */
    static BlockPos socket(Planned planned)
    {
        for (var point : planned.blocks().points())
            if (point.name().equals(StationStructure.WARP_CORE))
                return point.pos();
        return null;
    }

    private static boolean onPlatform(BlockPos local)
    {
        return local.getX() >= 0 && local.getX() < PLATFORM && local.getZ() >= 0 && local.getZ() < PLATFORM;
    }

    /** Where an arrival hall's build stops before taking the platform away: the index of its first platform block, or the end of the build. */
    static int platformFrom(CompoundTag s, int size)
    {
        return s.contains("platformTo") ? Math.min(size, s.getIntOr("platformFrom", size)) : size;
    }

    /** The arrival hall is up: whoever stands on the platform is brought into the hall, before the platform goes. */
    static void arrive(ServerLevel level, CompoundTag s)
    {
        if (!s.contains("platformTo"))
            return;
        var to = WorldStore.pos(s, "platformTo");
        s.remove("platformTo");
        s.remove("platformFrom");
        var base = WorldStore.pos(s, "base");
        var platform = new AABB(base.getX(), base.getY(), base.getZ(), base.getX() + PLATFORM, base.getY() + 32, base.getZ() + PLATFORM);
        for (var player : com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ServerPlayer.class, platform))
            player.teleportTo(to.getX() + .5, to.getY(), to.getZ() + .5);
    }

    /** A room build that was never paid for (the server stopped between the record and the kits) is undone: the record goes back to before it. */
    static void unpaid(CompoundTag s)
    {
        if (!s.contains("builtBefore"))
            return;
        var before = s.getCompoundOrEmpty("builtBefore");
        s.put("builtRooms", before.getCompoundOrEmpty("builtRooms"));
        s.putLong("controller", before.getLongOr("controller", s.getLongOr("controller", 0)));
        if (before.contains("heart"))
            s.putLong("heart", before.getLongOr("heart", 0));
        s.remove("builtBefore");
        s.remove("platformTo");
        s.remove("platformFrom");
    }

    /** The plans of stations that are gone are let go. */
    static void forget(MinecraftServer server, String id)
    {
        PLANS.state(server).remove(id);
    }

    private StationPlans()
    {
    }
}
