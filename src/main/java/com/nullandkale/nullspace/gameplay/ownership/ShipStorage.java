package com.nullandkale.nullspace.gameplay.ownership;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.mixin.ShipBlockEventsAccessor;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.Boarding;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.navigation.Piloting;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.BlockSupport;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TransferRecovery;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;

import java.nio.charset.StandardCharsets;
import java.util.*;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;

/** Uncrewed recovery uses the same durable transfer journal as normal flight. */
public final class ShipStorage
{
    static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, Job>> KEY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("ship-storage", server -> new java.util.LinkedHashMap<>()));

    static Map<UUID, Job> jobs(MinecraftServer server)
    {
        return KEY.state(server);
    }

    /**
     * A ship called down to a pad, or put away into storage, by a player at the pad computer (docs/design/operations.md): it waits for the areas to load,
     * then moves the ship by a transfer journal. Done when the ship is there; failed with what the player was told otherwise (they walked away, it timed out,
     * the ship is gone). Its subject is the ship's id.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<Job> RECALL = new com.nullandkale.nullspace.core.operations.OperationKind<>("recall", ServerContext.Phase.TRAVEL, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, Job job)
        {
            if (jobs(server).get(job.player) == job)
                tick(server, job);
            if (jobs(server).get(job.player) == job)
            {
                operation.waiting("the ship's areas loading");
                return Step.WAITING;
            }
            if (job.succeeded)
                operation.done(job.outcome);
            else
                operation.failed(job.outcome == null ? "cancelled" : job.outcome);
            return Step.FINISHED;
        }
    };

    /** The recall or storing of a ship in progress, if it is. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> recallOf(MinecraftServer server, String ship)
    {
        return com.nullandkale.nullspace.core.operations.Operations.current(server, RECALL, ship);
    }

    static final class Job
    {
        final UUID player, session;
        final BlockPos computer;
        final String ship, dimension;
        final HullScan.Bounds source, target;
        final boolean store;
        int ticks;
        /** What the player was told when the job ended, and whether the ship reached the pad or storage. */
        String outcome;
        boolean succeeded;

        Job(ServerPlayer p, BlockPos computer, CompoundTag ship, PadRegistry.Pad pad, UUID session)
        {
            this(p, computer, ship, pad, session, false);
        }

        Job(ServerPlayer p, BlockPos computer, CompoundTag ship, PadRegistry.Pad pad, UUID session, boolean store)
        {
            this.store = store;
            player = p.getUUID();
            this.session = session;
            this.computer = computer.immutable();
            this.ship = ship.getStringOr("id", "");
            dimension = pad.dimension();
            source = WorldStore.bounds(ship);
            var b = pad.bounds();
            target = new HullScan.Bounds(new BlockPos(b.minX(), b.y() + 1, b.minZ()), new BlockPos(b.maxX(), b.y() + 32, b.maxZ()));
        }
    }

    public static void initialize()
    {
        com.nullandkale.nullspace.core.operations.Operations.register(RECALL);
        // When each player was last online, for deciding when a ship left on a pad is abandoned.
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> CrewRelease.seen(server, handler.player.getUUID()));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> CrewRelease.seen(server, handler.player.getUUID()));
    }

    public static boolean active(MinecraftServer server)
    {
        return !jobs(server).isEmpty();
    }

    public static boolean active(MinecraftServer server, String ship)
    {
        return jobs(server).values().stream().anyMatch(j -> j.ship.equals(ship));
    }

    public static boolean areaBusy(ServerLevel level, HullScan.Bounds bounds, UUID exceptOwner)
    {
        return jobs(level.getServer()).values().stream().anyMatch(j -> !j.player.equals(exceptOwner) && holds(level, j, bounds));
    }

    public static boolean locked(ServerLevel level, BlockPos at)
    {
        if (TravelService.worldMutation())
            return false;
        return areaBusy(level, new HullScan.Bounds(at, at), null);
    }

    static String key(CompoundTag ship)
    {
        return UUID.nameUUIDFromBytes(("recall:" + ship.getStringOr("id", "")).getBytes(StandardCharsets.UTF_8)).toString();
    }

    static PadRegistry.Pad pad(ServerPlayer p, BlockPos at)
    {
        return PadRepository.get(p.level().getServer()).dimension(p.level().dimension().identifier().toString()).stream().filter(pad -> pad.computer().equals(at)).findFirst().orElse(null);
    }

    static boolean permitted(ServerPlayer p, CompoundTag ship, PadRegistry.Pad pad)
    {
        String user = p.getUUID().toString();
        // With claims on, the crew build, use and fly a ship, but only its owner stores or recalls it.
        if (com.nullandkale.nullspace.gameplay.claims.ClaimRules.on(p.level().getServer()))
            return ship.getStringOr("owner", "").equals(user);
        return ship.getStringOr("owner", "").equals(user) || ship.getCompoundOrEmpty("recallUsers").getBooleanOr(user, false);
    }

    static String unavailable(MinecraftServer server, CompoundTag ship, UUID requester)
    {
        String shipId = ship.getStringOr("id", "");
        if (jobs(server).values().stream().anyMatch(j -> j.ship.equals(shipId) && !j.player.equals(requester)))
            return "This ship is already being recalled by another player";
        if (TransferLocks.physicalBusy(server, ship) || NavigationService.pending(server, shipId) || Boarding.boarding(server, shipId))
            return "This ship is already travelling or boarding";
        if (!ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) || Set.of("station", "debris").contains(ship.getStringOr("kind", "")))
            return "Only ships in space can be recalled";
        if (ship.contains("dock") || !ship.getCompoundOrEmpty("dockLinks").isEmpty())
            return "Undock this ship before recalling it";
        if (ship.contains("stationBuild"))
            return "Finish station construction before recalling this ship";
        var bounds = WorldStore.bounds(ship);
        for (var p : server.getPlayerList().getPlayers())
            if (p.isAlive() && p.level().dimension().equals(TravelService.SPACE) && bounds.box().intersects(p.getBoundingBox()))
                return "Aboard: " + p.getPlainTextName() + " at " + p.blockPosition().toShortString() + ". Everyone must leave before recall";
        // Offline crew are moved to Terra Harbor when the ship moves (releaseOfflineCrew).
        return "";
    }

    /**
     * My ships: owned or recoverable ships in space (deployable here; stored ones need their title)
     * and owned ships standing on this pad (storable).
     */
    public static List<TerminalPackets.Destination> candidates(ServerPlayer p, BlockPos at)
    {
        var pad = pad(p, at);
        var server = p.level().getServer();
        String space = TravelService.SPACE.identifier().toString();
        return WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).filter(s -> !Set.of("station", "debris").contains(s.getStringOr("kind", ""))).filter(s -> s.getStringOr("dimension", "").equals(space) && permitted(p, s, pad) || pad != null && onPad(s, pad) && (ShipTitles.owner(p, s) || CrewRelease.abandoned(server, s))).sorted(Comparator.comparing(s -> s.getStringOr("home", "Ship"))).limit(128).map(s ->
        {
            boolean here = pad != null && onPad(s, pad);
            String problem = here ? surfaceProblem(server, p.level(), s, p.getUUID()) : unavailable(server, s, p.getUUID());
            String name = s.getStringOr("home", "Ship") + " / " + s.getStringOr("id", "").substring(0, Math.min(8, s.getStringOr("id", "").length()));
            String state = !problem.isEmpty() ? problem.startsWith("Undock") ? "DOCKED" : "CREW ABOARD" : here && !ShipTitles.owner(p, s) ? "ABANDONED" : here ? "ON_PAD" : ShipTitles.stored(s) ? "STORED" : "AVAILABLE";
            return new TerminalPackets.Destination(key(s), name.substring(0, Math.min(32, name.length())), state, problem);
        }).toList();
    }

    public static void open(ServerPlayer p, BlockPos at, String notice)
    {
        ComputerTerminal.send(p, at, notice.isEmpty() ? "Deploy brings an empty ship here with its cargo and damage; no fuel needed." + " Store clears this pad. Stay beside the computer while ships move." : notice, "recall", "");
    }

    public static String request(ServerPlayer p, BlockPos at, String selection, UUID session)
    {
        if (!p.isAlive() || p.level().dimension().equals(TravelService.SPACE) || !p.level().hasChunkAt(at) || !p.level().getBlockState(at).is(PadComputers.BLOCK) || p.distanceToSqr(at.getX() + .5, at.getY() + .5, at.getZ() + .5) > 64 || !p.mayInteract(p.level(), at))
            return "Use an accessible surface Pad Computer within 8 blocks";
        if (active(p) || TransferLocks.busy(p))
            return "Finish or cancel your current travel or recall first";
        var pad = pad(p, at);
        if (pad == null)
            return "Register this landing pad before recalling a ship";
        var ship = WorldStore.get(p.level().getServer()).ships().stream().map(t -> (CompoundTag) t).filter(s -> key(s).replace("-", "").equals(selection)).findFirst().orElse(null);
        if (ship == null || !permitted(p, ship, pad))
            return "Choose one of your ships from the recall list";
        // The owner never needs the paper; a title lets someone else deploy (playtest 3).
        if (ShipTitles.stored(ship) && !ShipTitles.owner(p, ship) && !ShipTitles.holds(p, ship))
            return "Carry " + ship.getStringOr("home", "this ship") + "'s Ship Title to deploy it";
        String problem = unavailable(p.level().getServer(), ship, p.getUUID());
        if (!problem.isEmpty())
            return problem;
        var area = new HullScan.Bounds(new BlockPos(pad.bounds().minX(), pad.bounds().y() + 1, pad.bounds().minZ()), new BlockPos(pad.bounds().maxX(), pad.bounds().y() + 32, pad.bounds().maxZ()));
        if (TransferLocks.areaBusy(p.level(), area))
            return "This landing pad is reserved by another ship";
        CrewRelease.authorize(ship, p);
        WorldStore.get(p.level().getServer()).requestSave();
        NavigationService.closeShip(p.level().getServer(), ship.getStringOr("id", ""));
        Piloting.stop(ship);
        var job = new Job(p, at, ship, pad, session);
        jobs(p.level().getServer()).put(p.getUUID(), job);
        com.nullandkale.nullspace.core.operations.Operations.start(p.level().getServer(), RECALL, job.ship, job);
        return "Recall requested. Stay beside this computer; the pad and ship must remain clear";
    }

    public static boolean active(ServerPlayer p)
    {
        return jobs(p.level().getServer()).containsKey(p.getUUID());
    }

    public static String cancel(ServerPlayer p)
    {
        var job = jobs(p.level().getServer()).remove(p.getUUID());
        if (job == null)
            return "No recall of yours is waiting";
        return "Ship recall cancelled";
    }

    public static TravelService.Result move(ServerPlayer p, BlockPos at, CompoundTag ship)
    {
        var server = p.level().getServer();
        var destination = pad(p, at);
        if (destination == null || !permitted(p, ship, destination))
            return TravelService.Result.rejected("Pad registration or ship access changed; reopen Recall ships");
        String problem = unavailable(server, ship, p.getUUID());
        if (!problem.isEmpty())
            return TravelService.Result.rejected(problem);
        CrewRelease.releaseOfflineCrew(server, ship, p.getUUID());
        var padBounds = new HullScan.Bounds(new BlockPos(destination.bounds().minX(), destination.bounds().y() + 1, destination.bounds().minZ()), new BlockPos(destination.bounds().maxX(), destination.bounds().y() + 32, destination.bounds().maxZ()));
        if (TransferLocks.areaBusy(p.level(), padBounds, p.getUUID()))
            return TravelService.Result.rejected("This landing pad is reserved by another ship");
        var source = server.getLevel(TravelService.SPACE);
        if (source == null)
            return TravelService.Result.rejected("Space is unavailable");
        var bounds = WorldStore.bounds(ship);
        if (bounds.max().getX() - bounds.min().getX() > 31 || bounds.max().getZ() - bounds.min().getZ() > 31 || bounds.max().getY() < bounds.min().getY())
            return TravelService.Result.rejected("Saved ship bounds are invalid");
        for (int x = bounds.min().getX() >> 4; x <= bounds.max().getX() >> 4; x++)
            for (int z = bounds.min().getZ() >> 4; z <= bounds.max().getZ() >> 4; z++)
            {
                source.getChunk(x, z);
                com.nullandkale.nullspace.core.ChunkHolds.hold(source, x, z);
            }
        if (!HullEntities.ready(source, bounds))
            return TravelService.Result.waiting();
        var blocks = new HashSet<BlockPos>();
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (var cursor : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (!source.getBlockState(cursor).isAir())
            {
                var pos = cursor.immutable();
                BlockSupport.validate(source, pos);
                blocks.add(pos);
                x0 = Math.min(x0, pos.getX());
                y0 = Math.min(y0, pos.getY());
                z0 = Math.min(z0, pos.getZ());
                x1 = Math.max(x1, pos.getX());
                y1 = Math.max(y1, pos.getY());
                z1 = Math.max(z1, pos.getZ());
            }
        if (blocks.isEmpty())
            return TravelService.Result.rejected("No ship blocks remain to recover");
        BlockSupport.validatePistons(source, blocks);
        for (var event : ((ShipBlockEventsAccessor) source).nullspace$blockEvents())
            if (blocks.contains(event.pos()))
                return TravelService.Result.rejected("A ship mechanism has a queued action at " + event.pos().toShortString() + ". Wait for it to finish");
        var actual = new HullScan.Bounds(new BlockPos(x0, y0, z0), new BlockPos(x1, y1, z1));
        var scan = new HullScan.Result(Set.copyOf(blocks), actual, HullScan.pressure(source, actual, blocks), WorldStore.pos(ship, "controller"));
        return TravelService.transferRecall(p, source, WorldStore.pos(ship, "controller"), "id:" + destination.id(), new ShipService.Inspection(scan, null, ship, WorldStore.pos(ship, "base")));
    }

    static CompoundTag find(MinecraftServer server, String selection)
    {
        return WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).filter(s -> key(s).replace("-", "").equals(selection)).findFirst().orElse(null);
    }

    static HullScan.Bounds padColumn(PadRegistry.Pad pad)
    {
        var b = pad.bounds();
        return new HullScan.Bounds(new BlockPos(b.minX(), b.y() + 1, b.minZ()), new BlockPos(b.maxX(), b.y() + 32, b.maxZ()));
    }

    /** A ship sits on this pad when its record is in the pad's level and inside its column. */
    static boolean onPad(CompoundTag ship, PadRegistry.Pad pad)
    {
        return ship.getStringOr("dimension", "").equals(pad.dimension()) && !Set.of("station", "debris").contains(ship.getStringOr("kind", "")) && padColumn(pad).box().intersects(WorldStore.bounds(ship).box());
    }

    /** Crew, docking and travel checks for a ship on a surface pad (mirrors unavailable()). */
    static String surfaceProblem(MinecraftServer server, ServerLevel level, CompoundTag ship, UUID requester)
    {
        String shipId = ship.getStringOr("id", "");
        if (jobs(server).values().stream().anyMatch(j -> j.ship.equals(shipId) && !j.player.equals(requester)))
            return "This ship is already being stored or recalled by another player";
        if (TransferLocks.physicalBusy(server, ship) || NavigationService.pending(server, shipId) || Boarding.boarding(server, shipId))
            return "This ship is already travelling or boarding";
        if (ship.contains("dock") || !ship.getCompoundOrEmpty("dockLinks").isEmpty())
            return "Undock this ship before storing it";
        var bounds = WorldStore.bounds(ship);
        for (var p : server.getPlayerList().getPlayers())
            if (p.isAlive() && p.level() == level && bounds.box().intersects(p.getBoundingBox()))
                return "Aboard: " + p.getPlainTextName() + ". Everyone must leave the ship before it is stored";
        return "";
    }

    static String access(ServerPlayer p, BlockPos at)
    {
        if (!p.isAlive() || p.level().dimension().equals(TravelService.SPACE) || !p.level().hasChunkAt(at) || !p.level().getBlockState(at).is(PadComputers.BLOCK) || p.distanceToSqr(at.getX() + .5, at.getY() + .5, at.getZ() + .5) > 64 || !p.mayInteract(p.level(), at))
            return "Use an accessible surface Pad Computer within 8 blocks";
        return "";
    }

    static void markStored(ServerPlayer p, CompoundTag ship)
    {
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(p.level().getServer(), "store-ship", () ->
        {
            markStoredRecord(p, ship);
            return null;
        });
    }

    private static void markStoredRecord(ServerPlayer p, CompoundTag ship)
    {
        NavigationService.closeShip(p.level().getServer(), ship.getStringOr("id", ""));
        Piloting.stop(ship);
        ship.putBoolean("stored", true);
        // Only the owner is issued a title: a crew member storing the ship must not void the owner's.
        if (ShipTitles.owner(p, ship))
            ShipTitles.ensureHeld(p, ship);
    }

    /**
     * Store: a ship on this pad moves into its own private space slot through the uncrewed transfer
     * journal (no fuel, working engines or controller needed); a ship already in space is marked
     * stored where it is. Either way the owner keeps or receives the ship's title.
     */
    public static String store(ServerPlayer p, BlockPos at, String selection, UUID session)
    {
        String access = access(p, at);
        if (!access.isEmpty())
            return access;
        if (active(p) || TransferLocks.busy(p))
            return "Finish or cancel your current travel or recall first";
        var server = p.level().getServer();
        var pad = pad(p, at);
        if (pad == null)
            return "Register this landing pad first";
        var ship = find(server, selection);
        if (ship == null)
            return "Choose one of your ships from the list";
        String name = ship.getStringOr("home", "This ship");
        boolean clearing = !ShipTitles.owner(p, ship) && onPad(ship, pad) && CrewRelease.abandoned(server, ship);
        if (!ShipTitles.owner(p, ship) && !clearing)
            return "Only the owner can store " + name;
        if (ShipTitles.stored(ship))
            return name + " is already stored";
        if (onPad(ship, pad))
        {
            String problem = surfaceProblem(server, p.level(), ship, p.getUUID());
            if (!problem.isEmpty())
                return problem;
            var storing = new Job(p, at, ship, pad, session, true);
            jobs(server).put(p.getUUID(), storing);
            com.nullandkale.nullspace.core.operations.Operations.start(server, RECALL, storing.ship, storing);
            return "Storing " + name + ". Stay beside this computer until the pad is clear";
        }
        if (ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()))
        {
            String problem = unavailable(server, ship, p.getUUID());
            if (!problem.isEmpty())
                return problem;
            CrewRelease.releaseOfflineCrew(server, ship, p.getUUID());
            markStored(p, ship);
            WorldStore.get(server).requestSave();
            return name + " stored where it was. Its title is in your inventory; deploy it from My ships";
        }
        return "Bring " + name + " to this pad first";
    }

    /** Issues a replacement title; every earlier copy stops working. */
    public static String title(ServerPlayer p, BlockPos at, String selection)
    {
        String access = access(p, at);
        if (!access.isEmpty())
            return access;
        var server = p.level().getServer();
        var ship = find(server, selection);
        if (ship == null)
            return "Choose one of your ships from the list";
        String name = ship.getStringOr("home", "This ship");
        if (!ShipTitles.owner(p, ship))
            return "Only the owner can get " + name + "'s title";
        if (ShipTitles.holds(p, ship))
            return "You already carry " + name + "'s title";
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(server, "replace-title", () ->
        {
            p.getInventory().placeItemBackInInventory(ShipTitles.issue(ship), net.minecraft.util.Prediction.SERVER_ONLY);
            return null;
        });
        WorldStore.get(server).requestSave();
        return "New title for " + name + " issued. Older copies no longer work";
    }

    static TravelService.Result storeMove(ServerPlayer p, BlockPos at, CompoundTag ship)
    {
        var server = p.level().getServer();
        var pad = pad(p, at);
        if (pad == null || !onPad(ship, pad) || !ShipTitles.owner(p, ship) && !CrewRelease.abandoned(server, ship))
            return TravelService.Result.rejected("The ship or pad changed; reopen My ships");
        var level = p.level();
        String problem = surfaceProblem(server, level, ship, p.getUUID());
        if (!problem.isEmpty())
            return TravelService.Result.rejected(problem);
        CrewRelease.releaseOfflineCrew(server, ship, p.getUUID());
        var column = padColumn(pad);
        var saved = WorldStore.bounds(ship);
        // Capture only inside the pad column, never neighbouring terrain or builds.
        var bounds = overlap(column, saved);
        if (!HullEntities.ready(level, bounds))
            return TravelService.Result.waiting();
        var blocks = new HashSet<BlockPos>();
        int x0 = Integer.MAX_VALUE, y0 = x0, z0 = x0, x1 = Integer.MIN_VALUE, y1 = x1, z1 = x1;
        for (var cursor : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (!level.getBlockState(cursor).isAir())
            {
                var pos = cursor.immutable();
                BlockSupport.validate(level, pos);
                blocks.add(pos);
                x0 = Math.min(x0, pos.getX());
                y0 = Math.min(y0, pos.getY());
                z0 = Math.min(z0, pos.getZ());
                x1 = Math.max(x1, pos.getX());
                y1 = Math.max(y1, pos.getY());
                z1 = Math.max(z1, pos.getZ());
            }
        if (blocks.isEmpty())
            return TravelService.Result.rejected("No ship blocks remain on this pad");
        BlockSupport.validatePistons(level, blocks);
        var actual = new HullScan.Bounds(new BlockPos(x0, y0, z0), new BlockPos(x1, y1, z1));
        var scan = new HullScan.Result(Set.copyOf(blocks), actual, HullScan.pressure(level, actual, blocks), WorldStore.pos(ship, "controller"));
        return TravelService.transferRecall(p, level, WorldStore.pos(ship, "controller"), "", new ShipService.Inspection(scan, null, ship, WorldStore.pos(ship, "base")));
    }

    static void tick(MinecraftServer server)
    {
        for (var job : List.copyOf(jobs(server).values()))
            tick(server, job);
    }

    /** Another player's recall or storage job holds the area: the ship's flight area in space, or the pad's column on the surface. */
    private static boolean holds(ServerLevel level, Job job, HullScan.Bounds bounds)
    {
        boolean inSpace = level.dimension().equals(TravelService.SPACE) && job.source.box().intersects(bounds.box());
        boolean onSurface = level.dimension().identifier().toString().equals(job.dimension) && job.target.box().intersects(bounds.box());
        return inSpace || onSurface;
    }

    /** The part of a ship that lies inside the pad's column. Storing takes only that; neighbouring terrain and builds stay. */
    static HullScan.Bounds overlap(HullScan.Bounds column, HullScan.Bounds saved)
    {
        var min = new BlockPos(Math.max(column.min().getX(), saved.min().getX()), Math.max(column.min().getY(), saved.min().getY()), Math.max(column.min().getZ(), saved.min().getZ()));
        var max = new BlockPos(Math.min(column.max().getX(), saved.max().getX()), Math.min(column.max().getY(), saved.max().getY()), Math.min(column.max().getZ(), saved.max().getZ()));
        return new HullScan.Bounds(min, max);
    }

    /** The player left, died, changed dimension, walked away from the pad computer, or the computer changed. */
    private static boolean cannotContinue(ServerPlayer p, Job job)
    {
        if (p == null || !p.isAlive() || !p.level().dimension().identifier().toString().equals(job.dimension))
            return true;
        if (p.distanceToSqr(job.computer.getX() + .5, job.computer.getY() + .5, job.computer.getZ() + .5) > 64)
            return true;
        return !p.level().getBlockState(job.computer).is(PadComputers.BLOCK) || !p.mayInteract(p.level(), job.computer);
    }

    /** What the player is told when the job ends. */
    private static String recallNotice(ServerPlayer p, Job job, TravelService.Result result, CompoundTag moved)
    {
        if (result.outcome() != TravelService.Outcome.COMPLETED || moved == null)
            return result.message();
        String name = moved.getStringOr("home", "Ship");
        if (job.store && !ShipTitles.owner(p, moved))
            return name + " was moved to its owner's storage. The pad is clear";
        if (job.store)
            return name + " stored. The pad is clear and the ship's title is in your inventory";
        return "Ship recalled to this pad. Your cargo, fuel and upgrades are preserved; damage still needs repair";
    }

    static void tick(MinecraftServer server, Job job)
    {
        var p = server.getPlayerList().getPlayer(job.player);
        String notice = "";
        if (cannotContinue(p, job))
            notice = "Recall cancelled: stay beside the accessible Pad Computer";
        else if (++job.ticks > 600)
            notice = "Recall timed out while loading. Reopen Recall ships and try again";
        else
        {
            var ship = WorldStore.get(server).repository().find(job.ship);
            if (ship == null)
                notice = "This ship no longer exists";
            else
                try
                {
                    var result = job.store ? storeMove(p, job.computer, ship) : move(p, job.computer, ship);
                    if (result.outcome() == TravelService.Outcome.WAITING)
                        return;
                    var moved = WorldStore.get(server).repository().find(job.ship);
                    if (result.outcome() == TravelService.Outcome.COMPLETED && moved != null)
                    {
                        if (job.store)
                            markStored(p, moved);
                        else
                            ShipTitles.consumeHeld(p, moved);
                        job.succeeded = true;
                        WorldStore.get(server).requestSave();
                    }
                    notice = recallNotice(p, job, result, moved);
                }
                catch (Exception failure)
                {
                    TransferRecovery.recover(server);
                    if (!(failure instanceof IllegalArgumentException))
                        NullSpace.LOGGER.error("Ship recall failed", failure);
                    notice = "Recall failed: " + ShipMessages.failure(failure);
                }
        }
        job.outcome = notice;
        jobs(server).remove(job.player, job);
        if (p != null)
        {
            p.sendSystemMessage(Component.literal(notice));
            if (job.session != null && ComputerTerminal.current(p, job.session))
                open(p, job.computer, notice);
        }
    }

    private ShipStorage()
    {
    }
}
