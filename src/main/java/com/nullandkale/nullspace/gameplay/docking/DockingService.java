package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.operations.Requests;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts.Port;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.sound.ShipSounds;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationService;
import com.nullandkale.nullspace.gameplay.station.StationSpace;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;

import java.util.*;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;

/** Server-owned docking reservations, complete autopilot maneuvers and passenger-only transfers. */
public final class DockingService
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.lifecycle("docking");

    static CompoundTag find(MinecraftServer server, String id)
    {
        return WorldStore.get(server).repository().find(id);
    }

    static String id(CompoundTag s)
    {
        return s.getStringOr("id", "");
    }

    static boolean exempt(ServerPlayer p)
    {
        return p.isCreative() || p.isSpectator();
    }

    static boolean mobile(CompoundTag s)
    {
        return s != null && !StationAccess.station(s);
    }

    public static boolean motionLocked(CompoundTag s)
    {
        return StationAccess.station(s) || s != null && s.contains("dock");
    }

    public static boolean engaged(CompoundTag s)
    {
        return s.contains("dock") || !s.getCompoundOrEmpty("dockLinks").isEmpty();
    }

    /** How near a player keeps a berth that is set up watched (see {@link #unattended}): the distance a player sees, as for a hab's air. */
    static final int ATTENDED = 128;

    /**
     * Whether a berth that is set up is left alone: clamped with its setup done and nothing leaving, no station commissioned through it, neither hull
     * moving, nobody boarding anywhere, and no player within {@link #ATTENDED} blocks of either vessel. It is not watched then and holds none of its
     * chunks: it stays docked in its records and is watched again (its port read, its arm made good) when a player comes near. The source is the ship
     * whose dock record it is.
     */
    static boolean idle(MinecraftServer server, CompoundTag source)
    {
        var d = source.getCompoundOrEmpty("dock");
        String id = id(source);
        if (!d.getStringOr("state", "").equals("CLAMPED") || !d.getStringOr("source", "").equals(id) || d.getBooleanOr("construction", false))
            return false;
        if (Operations.current(server, DockingManeuver.DOCKING, id).isPresent() || Operations.current(server, DockingManeuver.UNDOCKING, id).isPresent())
            return false;
        // A gone target is released by the watch.
        var target = find(server, d.getStringOr("target", ""));
        if (target == null || !WorldStore.get(server).list("stationBoarding").isEmpty())
            return false;
        for (var vessel : List.of(source, target))
        {
            if (TransferLocks.inTransit(server, vessel))
                return false;
            var near = WorldStore.bounds(vessel).box().inflate(ATTENDED);
            if (WorldStore.level(server, vessel.getStringOr("dimension", "")).players().stream().anyMatch(p -> near.contains(p.position())))
                return false;
        }
        return true;
    }

    /** Whether every berth a vessel is in, as the docking ship or as the one docked at, is left alone (see {@link #idle}); true for one in none. */
    public static boolean unattended(MinecraftServer server, CompoundTag vessel)
    {
        var sources = new ArrayList<String>();
        if (vessel.contains("dock"))
            sources.add(vessel.getCompoundOrEmpty("dock").getStringOr("source", ""));
        for (var key : vessel.getCompoundOrEmpty("dockLinks").keySet())
            sources.add(vessel.getCompoundOrEmpty("dockLinks").getCompoundOrEmpty(key).getStringOr("source", ""));
        for (var id : sources)
        {
            var source = find(server, id);
            if (source == null || !idle(server, source))
                return false;
        }
        return true;
    }

    static void chunks(ServerLevel level, CompoundTag s)
    {
        StationSpace.chunks(level, s);
    }

    /** Whether a crew member is in the game: a player in one of the server's levels. */
    private static boolean online(MinecraftServer server, CompoundTag member)
    {
        UUID id;
        try
        {
            id = UUID.fromString(member.getStringOr("id", ""));
        }
        catch (IllegalArgumentException malformed)
        {
            return false;
        }
        for (var level : server.getAllLevels())
            if (level.getPlayerByUUID(id) != null)
                return true;
        return false;
    }

    /** The docking record of a ship waiting for this one's consent (at any of its ports), or null. A request leaves no record on the ship asked. */
    public static CompoundTag incoming(MinecraftServer server, CompoundTag s)
    {
        for (var key : s.getCompoundOrEmpty("dockLinks").keySet())
        {
            var source = find(server, s.getCompoundOrEmpty("dockLinks").getCompoundOrEmpty(key).getStringOr("source", ""));
            if (source == null)
                continue;
            var d = source.getCompoundOrEmpty("dock");
            if (d.getStringOr("target", "").equals(id(s)) && d.getStringOr("state", "").equals("WAITING_CONSENT"))
                return d;
        }
        return null;
    }

    static CompoundTag link(MinecraftServer server, CompoundTag s, BlockPos at)
    {
        if (s.contains("dock"))
        {
            var d = s.getCompoundOrEmpty("dock");
            var owner = find(server, d.getStringOr("source", ""));
            return owner == null ? null : owner.getCompoundOrEmpty("dock");
        }
        for (var key : s.getCompoundOrEmpty("dockLinks").keySet())
        {
            var marker = s.getCompoundOrEmpty("dockLinks").getCompoundOrEmpty(key);
            var source = find(server, marker.getStringOr("source", ""));
            if (source != null)
            {
                var d = source.getCompoundOrEmpty("dock");
                if (WorldStore.pos(d, "targetPort").offset(WorldStore.pos(s, "base")).equals(at))
                    return d;
            }
        }
        return null;
    }

    public static void action(ServerPlayer p, CompoundTag s, BlockPos at, String verb)
    {
        var notice = perform(p, s, at, verb);
        if (!Boarding.busy(p))
            StationService.open(p, at, notice);
    }

    /** Execute without changing screens, so the controller can keep its destination visible. */
    public static String perform(ServerPlayer p, CompoundTag s, BlockPos at, String verb)
    {
        if (StationAccess.station(s) && !StationAccess.builder(p, s) && Set.of("DOCK_ACCEPT", "DOCK_DECLINE", "DOCK_CANCEL", "DOCK_UNDOCK", "DOCK_EMERGENCY").contains(verb))
            throw new IllegalArgumentException("Only station builders control this berth. Return to your ship to undock.");
        var server = p.level().getServer();
        var d = link(server, s, at);
        String notice = "";
        switch (verb)
        {
            case "DOCK_NEXT" ->
            {
                var choices = DockingTargets.choices(p, s);
                if (choices.isEmpty())
                    throw new IllegalArgumentException("No available docking berth");
                var selected = DockingTargets.selectedDestination(s);
                int index = -1;
                for (int i = 0; i < choices.size(); i++)
                    if (DockingTargets.sameChoice(selected, choices.get(i)))
                        index = i;
                DockingTargets.selectDestination(p, s, choices.get((index + 1) % choices.size()));
            }
            case "DOCK_REQUEST" ->
            {
                var choices = DockingTargets.choices(p, s);
                if (choices.isEmpty())
                    throw new IllegalArgumentException("No available docking berth");
                var choice = DockingTargets.selectedDestination(s);
                if (choices.stream().noneMatch(c -> DockingTargets.sameChoice(choice, c)))
                    throw new IllegalArgumentException("Selected berth changed or became unavailable; select another berth");
                // A hull still loading is docked the moment it has loaded, never refused (see Requests).
                var vessel = s;
                String[] said = {"The ship's hull is still loading: docking is requested as soon as it has."};
                if (Requests.whenReady(p, q ->
                {
                    var result = DockingManeuver.request(q, vessel, choice.vessel(), choice.port());
                    said[0] = result.ready() ? null : result.message();
                }, q ->
                {}, (q, refused) -> q.sendSystemMessage(Component.literal(refused.getMessage()))))
                {
                    if (said[0] != null)
                        notice = said[0];
                }
                else
                    notice = said[0];
            }
            case "DOCK_ACCEPT" ->
            {
                // The helm answers whichever request waits; a docking port answers its own.
                var request = d != null && d.getStringOr("state", "").equals("WAITING_CONSENT") ? d : incoming(server, s);
                if (request == null || !request.getStringOr("target", "").equals(id(s)))
                    throw new IllegalArgumentException("No request is waiting for consent");
                var source = find(server, request.getStringOr("source", ""));
                if (source == null)
                    throw new IllegalArgumentException("The ship asking to dock is gone");
                if (mobile(s))
                {
                    if (s.contains("dock"))
                        throw new IllegalArgumentException("Finish or cancel this ship's own docking first");
                    if (new Vec3(s.getDoubleOr("simVX", 0), s.getDoubleOr("simVY", 0), s.getDoubleOr("simVZ", 0)).length() > .01)
                        throw new IllegalArgumentException("Stop the ship before allowing docking");
                    DockingManeuver.hold(server, source, s);
                }
                request.putString("state", "APPROACHING");
                WorldStore.get(server).requestSave();
            }
            case "DOCK_CANCEL" ->
            {
                if (!s.contains("dock") || !s.getCompoundOrEmpty("dock").getStringOr("source", "").equals(id(s)))
                    throw new IllegalArgumentException("No outgoing docking maneuver");
                if (s.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"))
                    throw new IllegalArgumentException("Use Undock after capture");
                if (s.getCompoundOrEmpty("dock").getStringOr("state", "").equals("SEPARATING"))
                    throw new IllegalArgumentException("Wait for the ship to separate from the berth");
                DockingManeuver.release(server, s, "Docking cancelled; ship stopped");
            }
            case "DOCK_DECLINE" ->
            {
                var request = d != null && d.getStringOr("state", "").equals("WAITING_CONSENT") ? d : incoming(server, s);
                if (request == null || !request.getStringOr("target", "").equals(id(s)))
                    throw new IllegalArgumentException("No incoming request to decline");
                var source = find(server, request.getStringOr("source", ""));
                if (source != null)
                    DockingManeuver.release(server, source, "Docking request declined");
            }
            case "DOCK_INNER" -> DockingPorts.safeInner(p, s, DockingPorts.readPort(p.level(), s, at, true));
            case "DOCK_OUTER" ->
            {
                if (d != null)
                    throw new IllegalArgumentException("Exterior door stays sealed while a docking connection is reserved");
                if (!StationAccess.allowed(p, s))
                    throw new IllegalArgumentException("Station access is private");
                var port = DockingPorts.readPort(p.level(), s, at, true);
                if (!ShipDoors.open(p.level().getBlockState(port.outer())))
                {
                    if (ShipDoors.powered(p.level(), port.inner()))
                        throw new IllegalArgumentException("Inner door has a redstone override");
                    ShipDoors.setOpen(p.level(), port.inner(), false);
                    if (!ShipDoors.sealed(p.level(), port.inner()))
                        throw new IllegalArgumentException("Seal the inner door first");
                }
                if (ShipDoors.powered(p.level(), port.outer()))
                    throw new IllegalArgumentException("Exterior door has a redstone override");
                ShipDoors.setOpen(p.level(), port.outer(), !ShipDoors.open(p.level().getBlockState(port.outer())));
            }
            case "DOCK_BOARD", "DOCK_CONSTRUCTION" ->
            {
                if (d == null || !d.getStringOr("state", "").equals("CLAMPED"))
                    throw new IllegalArgumentException("Wait for automatic capture before boarding");
                if (d.getBooleanOr("joined", false))
                    throw new IllegalArgumentException("Walk through the docking arm to board");
                if (d.getBooleanOr("join", false))
                    throw new IllegalArgumentException("Wait for the hulls to join, then walk through the docking arm");
                var source = find(server, d.getStringOr("source", ""));
                var target = find(server, d.getStringOr("target", ""));
                boolean forward = s == source;
                var other = forward ? target : source;
                if (!at.equals(WorldStore.pos(s, "base").offset(WorldStore.pos(d, forward ? "sourcePort" : "targetPort"))))
                    throw new IllegalArgumentException("Use the connected airlock");
                var port = DockingPorts.readPort(p.level(), s, at, false);
                boolean construction = forward && d.getBooleanOr("construction", false);
                if (construction && !StationAccess.builder(p, target))
                    throw new IllegalArgumentException("Construction site is private");
                var otherPort = construction ? null : DockingPorts.readPort(p.level(), other, WorldStore.pos(other, "base").offset(WorldStore.pos(d, forward ? "targetPort" : "sourcePort")), false);
                Boarding.beginBoard(p, s, other, port, otherPort, construction);
            }
            case "DOCK_RETURN" ->
            {
                String home = s.getStringOr("constructionShip", "");
                for (var tag : s.getListOrEmpty("crew"))
                {
                    var member = (CompoundTag) tag;
                    if (member.getStringOr("id", "").equals(p.getUUID().toString()))
                        home = member.getStringOr("returnShip", home);
                }
                var source = find(server, home);
                if (source == null || !source.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED") || !source.getCompoundOrEmpty("dock").getStringOr("target", "").equals(id(s)))
                    throw new IllegalArgumentException("Your home ship is not connected");
                Port port = null;
                try
                {
                    port = DockingPorts.readPort(p.level(), source, WorldStore.pos(source, "base").offset(WorldStore.pos(source.getCompoundOrEmpty("dock"), "sourcePort")), false);
                }
                catch (IllegalArgumentException damaged)
                {
                }
                Boarding.beginBoard(p, s, source, null, port, false);
            }
            case "DOCK_EMERGENCY" ->
            {
                if (d == null || !d.getStringOr("source", "").equals(id(s)) || !d.getStringOr("state", "").equals("CLAMPED"))
                    throw new IllegalArgumentException("Use emergency departure from the clamped visiting ship");
                var target = find(server, d.getStringOr("target", ""));
                if (DockingTunnel.occupied(server, d))
                    throw new IllegalArgumentException("Move inside a cabin before retracting the docking tunnel");
                if (target != null && target.getListOrEmpty("crew").stream().map(t -> (CompoundTag) t).anyMatch(t -> t.getStringOr("returnShip", "").equals(id(s)) && online(server, t)))
                    throw new IllegalArgumentException("Bring everyone back aboard before emergency departure");
                if (Boarding.boarding(server, id(s)) || target != null && Boarding.boarding(server, id(target)))
                    throw new IllegalArgumentException("Finish boarding before releasing the clamp");
                // As at Undock: those left behind offline belong to the other vessel now.
                if (target != null)
                    target.getListOrEmpty("crew").stream().map(t -> (CompoundTag) t).filter(t -> t.getStringOr("returnShip", "").equals(id(s))).forEach(t -> t.remove("returnShip"));
                for (var vessel : new CompoundTag[]{s, target})
                    if (vessel != null)
                    {
                        var controller = WorldStore.pos(vessel, "base").offset(WorldStore.pos(d, vessel == s ? "sourcePort" : "targetPort"));
                        try
                        {
                            DockingPorts.close(p.level(), DockingPorts.readPort(p.level(), vessel, controller, false));
                        }
                        catch (IllegalArgumentException damaged)
                        {
                            p.sendSystemMessage(Component.literal("Damaged airlock: surviving seals could not be confirmed. Cabin pressure" + " remains real."));
                        }
                    }
                d.putString("state", "EMERGENCY_BACKOFF");
                if (!d.getBooleanOr("joined", false))
                    ShipSounds.play(p.level(), Vec3.atCenterOf(WorldStore.pos(s, "base").offset(WorldStore.pos(d, "sourcePort"))), "dock.release");
                if (d.getBooleanOr("joined", false))
                {
                    // The hull leaves its berth for an area of its own before backing away; its release is heard once it has.
                    d.putBoolean("releaseSound", true);
                    DockingTunnel.retract(server, d);
                    d.putString("state", "SEPARATING");
                    d.putString("then", "EMERGENCY_BACKOFF");
                }
                WorldStore.get(server).requestSave();
            }
            case "DOCK_UNDOCK" ->
            {
                if (d == null || !d.getStringOr("state", "").equals("CLAMPED"))
                    throw new IllegalArgumentException("No clamped docking connection");
                var source = find(server, d.getStringOr("source", ""));
                var target = find(server, d.getStringOr("target", ""));
                if (s != source)
                    throw new IllegalArgumentException("Undock from the visiting ship's helm or port");
                if (DockingTunnel.occupied(server, d))
                    throw new IllegalArgumentException("Move inside a cabin before retracting the docking tunnel");
                if (WorldStore.get(server).list("stationBoarding").stream().map(t -> (CompoundTag) t).anyMatch(t -> t.getStringOr("source", "").equals(id(s)) || t.getStringOr("target", "").equals(id(s))))
                    throw new IllegalArgumentException("Wait for passengers to finish boarding");
                // Only those online are waited for: an offline crewmate left aboard the other vessel stays there as its crew (playtest, December 12:
                // a friend who had logged off held the ship at the berth until they came back).
                if (target != null && target.getListOrEmpty("crew").stream().map(t -> (CompoundTag) t).anyMatch(t -> t.getStringOr("returnShip", "").equals(id(source)) && online(server, t)))
                    throw new IllegalArgumentException("Bring everyone back from the other vessel before undocking");
                if (NavigationService.propulsion(p.level(), source) == 0)
                    throw new IllegalArgumentException("Your ship needs controls, engine power and fuel to undock");
                // Those left behind offline belong to the other vessel now.
                if (target != null)
                    target.getListOrEmpty("crew").stream().map(t -> (CompoundTag) t).filter(t -> t.getStringOr("returnShip", "").equals(id(source))).forEach(t -> t.remove("returnShip"));
                DockingManeuver.recoverEscape(p.level(), source, target, d);
                boolean intact = DockingPorts.closeSurviving(p.level(), source, WorldStore.pos(source, "base").offset(WorldStore.pos(d, "sourcePort")));
                if (!d.getBooleanOr("construction", false) && target != null)
                    intact &= DockingPorts.closeSurviving(p.level(), target, WorldStore.pos(target, "base").offset(WorldStore.pos(d, "targetPort")));
                if (!intact)
                    notice = "Undocking from the damaged berth. Surviving doors are closed; repair any hull" + " leaks.";
                // A joined hull is heard releasing once it has separated (see DockingManeuver's SEPARATING step).
                if (!d.getBooleanOr("joined", false))
                    ShipSounds.play(p.level(), Vec3.atCenterOf(WorldStore.pos(source, "base").offset(WorldStore.pos(d, "sourcePort"))), "dock.release");
                d.putString("state", "UNDOCKING");
                if (d.getBooleanOr("joined", false))
                {
                    d.putBoolean("releaseSound", true);
                    // The hull leaves its berth for an area of its own before backing away.
                    DockingTunnel.retract(server, d);
                    d.putString("state", "SEPARATING");
                    d.putString("then", "UNDOCKING");
                }
                d.putLong("expires", server.overworld().getGameTime() + 12000);
                DockingManeuver.begin(server, source);
                WorldStore.get(server).requestSave();
            }
            default -> throw new IllegalArgumentException("Unsupported docking action");
        }
        return notice;
    }

    public static void initialize()
    {
        Operations.register(DockingManeuver.DOCKING);
        Operations.register(DockingManeuver.UNDOCKING);
        Operations.register(Boarding.BOARDING);
        SYSTEM.ticking(ServerContext.Phase.NAVIGATION, server ->
        {
            // A dock that moves, or a berth still being set up, is an operation of its own, started here for any writer of a dock record that did not start
            // it; a berth that is set up is watched here each tick (a damaged port, a separation asked for) unless it is left alone (idle).
            for (var tag : List.copyOf(WorldStore.get(server).ships()))
            {
                var s = (CompoundTag) tag;
                if (!s.contains("dock"))
                    continue;
                var working = DockingManeuver.begin(server, s);
                if (working.isEmpty() && s.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED") && !DockingManeuver.steppedNow(server, DockingService.id(s)) && !idle(server, s))
                    DockingManeuver.tickMotion(server, s);
            }
            DockingPorts.walkThrough(server);
        }).alsoEvery(5, DockJoin::crossings).alsoEvery(40, server -> WorldStore.get(server).requestSave());
    }

    private DockingService()
    {
    }
}
