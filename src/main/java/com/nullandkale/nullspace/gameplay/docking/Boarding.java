package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts.Port;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationGraph;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelPackets;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.BoardingView;

import java.util.*;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;

/** Moving passengers between docked vessels: the boarding handshake, crew records and arrival. */
public final class Boarding
{
    static final com.nullandkale.nullspace.core.systems.ServerSystem<Set<UUID>> READY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("boarding-ready", server -> new java.util.HashSet<>()));
    static final com.nullandkale.nullspace.core.systems.ServerSystem<Set<UUID>> ARRIVED = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("boarding-arrived", server -> new java.util.HashSet<>()));
    static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, Integer>> WAIT = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("boarding-waits", server -> new java.util.HashMap<>()));

    public static boolean busy(ServerPlayer p)
    {
        return WorldStore.get(p.level().getServer()).list("stationBoarding").stream().map(t -> (CompoundTag) t).anyMatch(t -> t.getStringOr("player", "").equals(p.getUUID().toString()));
    }

    public static boolean boarding(MinecraftServer server, String ship)
    {
        return WorldStore.get(server).list("stationBoarding").stream().map(t -> (CompoundTag) t).anyMatch(t -> t.getStringOr("source", "").equals(ship) || t.getStringOr("target", "").equals(ship));
    }

    public static boolean ready(ServerPlayer p, TravelPackets.Ready packet)
    {
        for (var tag : WorldStore.get(p.level().getServer()).list("stationBoarding"))
        {
            var t = (CompoundTag) tag;
            if (t.getStringOr("player", "").equals(p.getUUID().toString()) && t.getStringOr("token", "").equals(packet.id().toString()))
            {
                if (packet.arrived() != t.getBooleanOr("committed", false))
                    return true;
                (packet.arrived() ? ARRIVED : READY).state(p.level().getServer()).add(packet.id());
                return true;
            }
        }
        return false;
    }

    static void progress(ServerPlayer p, CompoundTag t, String text, boolean done)
    {
        if (done)
            ENDED.state(p.level().getServer()).put(UUID.fromString(t.getStringOr("token", "")), text);
        if (ServerPlayNetworking.canSend(p, TravelPackets.Progress.TYPE))
            ServerPlayNetworking.send(p, new TravelPackets.Progress(UUID.fromString(t.getStringOr("token", "")), text, t.getBooleanOr("committed", false) ? p.level().dimension().identifier().toString() : "", done, TravelPackets.Kind.BOARD));
    }

    static void beginBoard(ServerPlayer p, CompoundTag source, CompoundTag target, Port port, Port other, boolean construction)
    {
        String blocked = blockedReason(p, source, target);
        if (!blocked.isEmpty())
            throw new IllegalArgumentException(blocked);
        if (!StationAccess.allowed(p, target))
            throw new IllegalArgumentException("Destination access is private");
        if (port != null && !port.cells().contains(BlockPos.containing(p.position())) && !DockingPorts.compactEntrance(p, source, port))
            throw new IllegalArgumentException("Enter the airlock chamber before boarding");
        BlockPos to;
        if (construction)
            to = WorldStore.pos(target, "base").offset(com.nullandkale.nullspace.worldgen.stations.StationBlueprint.ARRIVAL);
        else if (other != null)
            to = DockingPorts.anchor(p.level(), other);
        else
        {
            // Prefer a breathable spot, but an airless ship can still be boarded.
            BlockPos airless = null;
            to = null;
            for (var cell : BlockPos.betweenClosed(WorldStore.bounds(target).min(), WorldStore.bounds(target).max()))
            {
                if (!StationGraph.standing(p.level(), cell) || !com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(p.level(), net.minecraft.world.entity.Entity.class, new AABB(cell).expandTowards(0, 1, 0)).isEmpty())
                    continue;
                if (ShipAir.breathable(p.level(), target, cell.above()))
                {
                    to = cell.immutable();
                    break;
                }
                if (airless == null)
                    airless = cell.immutable();
            }
            if (to == null)
                to = airless;
            if (to == null)
                throw new IllegalArgumentException("Home ship has no room to stand in");
        }
        if (port != null && !port.inner().equals(port.outer()))
            DockingPorts.close(p.level(), port);
        if (other != null && !other.inner().equals(other.outer()))
            DockingPorts.close(p.level(), other);
        var t = new CompoundTag();
        t.putString("token", UUID.randomUUID().toString());
        t.putString("player", p.getUUID().toString());
        t.putString("source", DockingService.id(source));
        t.putString("target", DockingService.id(target));
        t.putLong("at", to.asLong());
        t.putBoolean("construction", construction);
        t.putBoolean("committed", false);
        t.putLong("sourcePort", port == null ? 0 : port.controller().subtract(WorldStore.pos(source, "base")).asLong());
        t.putLong("targetPort", other == null ? 0 : other.controller().subtract(WorldStore.pos(target, "base")).asLong());
        if (port != null)
            t.putLong("sourceStanding", port.anchors().getFirst().asLong());
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(p.level().getServer(), "request-boarding", () ->
        {
            WorldStore.get(p.level().getServer()).list("stationBoarding").add(t);
            begin(p.level().getServer(), t);
            return null;
        });
        p.closeContainer();
        progress(p, t, "Cycling airlocks", false);
    }

    static String blockedReason(ServerPlayer p, CompoundTag source, CompoundTag target)
    {
        var server = p.level().getServer();
        if (busy(p))
            return "Finish your current boarding first";
        if (!StationAccess.ready(source) || !StationAccess.ready(target))
            return "Wait for vessel construction to finish before boarding";
        // A berth still being made fast (the join, the arm and its save) is waited for by the boarding itself, never refused (see BOARDING).
        if (securing(server, source) || securing(server, target))
            return "";
        if (TransferLocks.inTransit(server, source) || TransferLocks.inTransit(server, target))
            return "A vessel is reserved by travel or recovery; finish that operation before boarding";
        return "";
    }

    /** Whether a vessel's dock is still being made fast: its docking operation running, or a build of its waiting for the save that keeps it. */
    private static boolean securing(MinecraftServer server, CompoundTag vessel)
    {
        String id = DockingService.id(vessel);
        return DockingManeuver.dockingOf(server, id).isPresent() || com.nullandkale.nullspace.gameplay.travel.BuildJournal.pending(server, id) || dockingTarget(server, id).isPresent();
    }

    /** The docking operation of the ship docking to a vessel (a station's visitor), if one is running. */
    private static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> dockingTarget(MinecraftServer server, String id)
    {
        for (var tag : WorldStore.get(server).ships())
        {
            var dock = ((CompoundTag) tag).getCompoundOrEmpty("dock");
            if (dock.getStringOr("target", "").equals(id))
            {
                var docking = DockingManeuver.dockingOf(server, dock.getStringOr("source", ""));
                if (docking.isPresent())
                    return docking;
            }
        }
        return java.util.Optional.empty();
    }

    static boolean captured(CompoundTag a, CompoundTag b)
    {
        for (var vessel : new CompoundTag[]{a, b})
        {
            var dock = vessel.getCompoundOrEmpty("dock");
            if (!dock.getStringOr("state", "").equals("CLAMPED") || dock.getBooleanOr("construction", false))
                continue;
            if ((dock.getStringOr("source", "").equals(DockingService.id(a)) && dock.getStringOr("target", "").equals(DockingService.id(b))) || (dock.getStringOr("source", "").equals(DockingService.id(b)) && dock.getStringOr("target", "").equals(DockingService.id(a))))
                return true;
        }
        return false;
    }

    static void crew(ServerPlayer p, CompoundTag source, CompoundTag target, boolean construction)
    {
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(p.level().getServer(), "board-crew", () ->
        {
            crewRecord(p, source, target, construction);
            return null;
        });
    }

    private static void crewRecord(ServerPlayer p, CompoundTag source, CompoundTag target, boolean construction)
    {
        var store = WorldStore.get(p.level().getServer());
        String home = DockingService.id(source);
        for (var tag : store.ships())
        {
            var s = (CompoundTag) tag;
            for (var member : s.getListOrEmpty("crew"))
            {
                var m = (CompoundTag) member;
                if (m.getStringOr("id", "").equals(p.getUUID().toString()))
                    home = m.getStringOr("returnShip", home);
            }
            s.getListOrEmpty("crew").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(p.getUUID().toString()));
        }
        var member = new CompoundTag();
        member.putString("id", p.getUUID().toString());
        member.putString("returnShip", home);
        member.putBoolean("construction", construction);
        var list = target.getListOrEmpty("crew");
        if (!target.contains("crew"))
            target.put("crew", list);
        list.add(member);
    }

    /** How each boarding ended, kept until its operation has read it: "Boarded", or why it stopped. */
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, String>> ENDED = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("boarding-ended", server -> new java.util.HashMap<>()));

    /**
     * A passenger crossing between docked vessels (docs/design/operations.md): the client's ready, the move of their crew record and body (it passes
     * {@code COMMITTED}), then the client's arrival. Done when they have boarded; failed with what they were told otherwise. Its subject is the boarding's
     * token.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<UUID> BOARDING = new com.nullandkale.nullspace.core.operations.OperationKind<>("boarding", com.nullandkale.nullspace.core.ServerContext.Phase.NAVIGATION, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, UUID token)
        {
            var record = intent(server, token);
            if (record != null && !record.getBooleanOr("committed", false))
            {
                // A boarding asked for while the berth is still being made fast waits for that work: the docking, and the save that keeps a build.
                for (var side : List.of("source", "target"))
                {
                    String vessel = record.getStringOr(side, "");
                    DockingManeuver.dockingOf(server, vessel).ifPresent(operation::await);
                    dockingTarget(server, vessel).ifPresent(operation::await);
                    com.nullandkale.nullspace.gameplay.travel.BuildJournal.savingOf(server, vessel).ifPresent(operation::await);
                }
                if (!operation.awaited().isEmpty())
                    return Step.WAITING;
            }
            if (record != null)
            {
                Boarding.step(server, record);
                if (record.getBooleanOr("committed", false))
                    operation.phase("COMMITTED");
                record = intent(server, token);
            }
            if (record == null)
            {
                String end = ENDED.state(server).remove(token);
                if ("Boarded".equals(end))
                    operation.done(end);
                else
                    operation.failed(end == null ? "the boarding was dropped" : end);
                return Step.FINISHED;
            }
            operation.waiting(record.getBooleanOr("committed", false) ? "the passenger's client arriving" : "the passenger's client getting ready");
            return Step.WAITING;
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var tag : List.copyOf(WorldStore.get(server).list("stationBoarding")))
                begin(server, (CompoundTag) tag);
        }
    };

    private static CompoundTag intent(MinecraftServer server, UUID token)
    {
        for (var tag : WorldStore.get(server).list("stationBoarding"))
            if (((CompoundTag) tag).getStringOr("token", "").equals(token.toString()))
                return (CompoundTag) tag;
        return null;
    }

    /** The operation of a boarding intent, started now or the one already running. */
    public static com.nullandkale.nullspace.core.operations.Operation begin(MinecraftServer server, CompoundTag intent)
    {
        var token = UUID.fromString(intent.getStringOr("token", ""));
        return com.nullandkale.nullspace.core.operations.Operations.start(server, BOARDING, token.toString(), token);
    }

    /** The boarding of a player in progress, if they are boarding. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> boardingOf(MinecraftServer server, java.util.UUID player)
    {
        for (var tag : WorldStore.get(server).list("stationBoarding"))
            if (((CompoundTag) tag).getStringOr("player", "").equals(player.toString()))
                return com.nullandkale.nullspace.core.operations.Operations.current(server, BOARDING, ((CompoundTag) tag).getStringOr("token", ""));
        return java.util.Optional.empty();
    }

    private static void step(MinecraftServer server, CompoundTag t)
    {
        var store = WorldStore.get(server);
        var wait = WAIT.state(server);
        var ready = READY.state(server);
        var arrived = ARRIVED.state(server);
        UUID token = UUID.fromString(t.getStringOr("token", ""));
        var p = server.getPlayerList().getPlayer(UUID.fromString(t.getStringOr("player", "")));
        if (p == null)
        {
            if (!t.getBooleanOr("committed", false))
            {
                store.list("stationBoarding").remove(t);
                store.requestSave();
                wait.remove(token);
                ready.remove(token);
                arrived.remove(token);
            }
            return;
        }
        if (!p.isAlive() || !p.level().dimension().equals(TravelService.SPACE))
        {
            progress(p, t, "Boarding cancelled: passenger left space", true);
            store.list("stationBoarding").remove(t);
            store.requestSave();
            wait.remove(token);
            ready.remove(token);
            arrived.remove(token);
            return;
        }
        if (!wait.containsKey(token) && t.getBooleanOr("committed", false))
            progress(p, t, "Finishing boarding", false);
        int ticks = wait.merge(token, 1, Integer::sum);
        try
        {
            var source = DockingService.find(server, t.getStringOr("source", ""));
            var target = DockingService.find(server, t.getStringOr("target", ""));
            if (source == null || target == null)
                throw new IllegalArgumentException("Boarding vessel no longer exists");
            DockingService.chunks(p.level(), target);
            boolean committed = t.getBooleanOr("committed", false);
            if (!committed)
            {
                if (t.contains("sourceStanding"))
                {
                    var safe = WorldStore.pos(t, "sourceStanding");
                    p.teleportTo(safe.getX() + .5, safe.getY(), safe.getZ() + .5);
                    p.setDeltaMovement(Vec3.ZERO);
                }
                if (ticks > 600)
                    throw new IllegalArgumentException("Boarding timed out; check air supply and destination occupancy");
                if (!ready.contains(token))
                    return;
                if (!StationAccess.allowed(p, target))
                    throw new IllegalArgumentException("Destination permission changed");
                boolean construction = t.getBooleanOr("construction", false);
                boolean joined = captured(source, target);
                var at = WorldStore.pos(t, "at");
                if (!StationGraph.standing(p.level(), at) || !com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(p.level(), net.minecraft.world.entity.Entity.class, new AABB(at).expandTowards(0, 1, 0)).isEmpty())
                    throw new IllegalArgumentException("Arrival position became obstructed");
                if (t.getLongOr("sourcePort", 0) != 0)
                {
                    var port = DockingPorts.readPort(p.level(), source, WorldStore.pos(source, "base").offset(WorldStore.pos(t, "sourcePort")), !joined);
                    if (!port.inner().equals(port.outer()))
                        DockingPorts.close(p.level(), port);
                    if (!port.cells().contains(BlockPos.containing(p.position())) && !DockingPorts.compactEntrance(p, source, port))
                        throw new IllegalArgumentException("Passenger left the source chamber");
                }
                if (!construction && t.getLongOr("targetPort", 0) != 0)
                {
                    var other = DockingPorts.readPort(p.level(), target, WorldStore.pos(target, "base").offset(WorldStore.pos(t, "targetPort")), !joined);
                    if (!other.inner().equals(other.outer()))
                        DockingPorts.close(p.level(), other);
                }
                var view = BoardingView.between(SceneService.pose(source), SceneService.pose(target), p.getYRot(), p.getXRot());
                com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(server, "board-passenger", () ->
                {
                    crew(p, source, target, construction);
                    t.putBoolean("committed", true);
                    // Only the arrival targets are copied to be changed, not the whole store.
                    var root = new CompoundTag();
                    root.put("targets", store.list("targets").copy());
                    WorldStore.target(root, p.getUUID(), TravelService.SPACE.identifier().toString(), at.getX() + .5, at.getY(), at.getZ() + .5, view.yaw(), view.pitch());
                    store.document("targets", root.getListOrEmpty("targets"));
                    return null;
                });
                p.teleportTo(p.level(), at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), view.yaw(), view.pitch(), true);
                p.setDeltaMovement(Vec3.ZERO);
                if (construction && t.getLongOr("sourcePort", 0) != 0)
                {
                    var sourceBase = WorldStore.pos(source, "base").offset(WorldStore.pos(t, "sourcePort"));
                    if (p.level().getBlockState(sourceBase).is(ModBlocks.DOCKING_BASE))
                        ShipDoors.setOpen(p.level(), sourceBase.above(), false);
                }
                server.getPlayerList().saveAll();
                progress(p, t, "Boarding", false);
                wait.put(token, 0);
            }
            else if (arrived.contains(token) || ticks > 200)
            {
                if (!arrived.contains(token) && ServerPlayNetworking.canSend(p, TravelPackets.Progress.TYPE))
                    p.connection.disconnect(Component.literal("Arrival timed out. Reconnect to finish boarding safely."));
                else
                {
                    store.list("targets").removeIf(a -> ((CompoundTag) a).getStringOr("id", "").equals(p.getUUID().toString()));
                    progress(p, t, "Boarded", true);
                    if (!t.getBooleanOr("construction", false) && t.getLongOr("targetPort", 0) != 0)
                    {
                        var port = DockingPorts.readPort(p.level(), target, WorldStore.pos(target, "base").offset(WorldStore.pos(t, "targetPort")), false);
                        DockingPorts.safeInner(p, target, port);
                    }
                }
                store.list("stationBoarding").remove(t);
                store.requestSave();
                wait.remove(token);
                ready.remove(token);
                arrived.remove(token);
            }
        }
        catch (IllegalArgumentException invalid)
        {
            progress(p, t, invalid.getMessage(), true);
            store.list("stationBoarding").remove(t);
            store.requestSave();
            wait.remove(token);
            ready.remove(token);
            arrived.remove(token);
        }
    }

    private Boarding()
    {
    }
}
