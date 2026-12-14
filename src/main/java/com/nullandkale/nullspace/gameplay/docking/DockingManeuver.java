package com.nullandkale.nullspace.gameplay.docking;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.OperationKind;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts.Port;
import com.nullandkale.nullspace.gameplay.navigation.JourneyService;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.navigation.Piloting;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.sound.ShipSounds;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationSpace;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.flight.Glide;
import com.nullandkale.nullspace.model.flight.ShipHeading;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.ScenePose;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.util.*;

import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;

import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

/**
 * The docking autopilot: reserving a berth, approaching without collisions, capture, undocking and
 * escape.
 */
public final class DockingManeuver
{

    /** An approach route being glided along: its points, from where the ship started to the stand-off, and how it covers them. */
    record Planned(List<Vec3> points, Glide glide)
    {}

    static final ServerSystem<Map<String, Planned>> ROUTES = ServerSystems.register(ServerSystem.holding("docking-routes", server -> new HashMap<>()));
    /** Top speeds and how long each eases up and down, in ticks: the approach, the turn at the stand-off and the final approach. */
    // The turns were halved after the playtest of December 6 ("ship reorientation speed is too high"), with the jump's and the approach's.
    private static final double APPROACH_SPEED = .8, APPROACH_RAMP = 40, ALIGN_SPEED = Math.toRadians(1), ALIGN_RAMP = 20, CONNECT_SPEED = .35, CONNECT_RAMP = 40;
    /** The top rate the bow turns to the route and follows it, in radians per tick. */
    private static final double HEAD_SPEED = Math.toRadians(1.25);

    public record Readiness(boolean ready, String message)
    {}

    public static Readiness readiness(ServerPlayer p, CompoundTag s)
    {
        if (JourneyService.cruising(s))
            return new Readiness(false, "FTL underway: investigate a signal before docking");
        if (!DockingService.mobile(s) || s.contains("dock") || !p.level().dimension().equals(TravelService.SPACE) || TransferLocks.busy(p) || TransferLocks.busy(p.level().getServer(), s) || !StationAccess.ready(s))
            return new Readiness(false, "Finish docking, construction or travel before starting another maneuver");
        if (!ShipSystems.enabled(s))
            return new Readiness(false, "This ship has no enabled power/air systems record. Open Systems > Upgrade systems.");
        if (FuelSystem.available(p.level(), s) == 0)
            return new Readiness(false, "No shared fuel. Load furnace fuel into a connected generator.");
        if (NavigationService.propulsion(p.level(), s) == 0)
            return new Readiness(false, "Controls and propulsion must have power");
        var bounds = WorldStore.bounds(s);
        var sealed = new HullScan.LivePressure(p.level(), bounds);
        for (var crew : p.level().players())
            if (crew.isAlive() && SceneService.observer(crew) == s && !DockingService.exempt(crew))
            {
                var eye = BlockPos.containing(crew.getEyePosition());
                String who = crew.getPlainTextName() + " at " + eye.toShortString();
                if (!bounds.contains(eye) || !sealed.breathable(eye))
                    return new Readiness(false, who + " is outside a sealed cabin. Return inside, close exterior doors and check the" + " hull seal.");
                if (!ShipAir.breathable(p.level(), s, eye))
                {
                    var local = eye.subtract(WorldStore.pos(s, "base"));
                    int oxygen = ShipAir.pressure(p.level(), s, local.getX(), local.getY(), local.getZ()) * 100 / Atmosphere.FULL;
                    return new Readiness(false, who + " is aboard, but cabin oxygen is " + oxygen + "% (25% needed)." + " Check air power and the supply outlet, then let the cabin refill.");
                }
            }
        return new Readiness(true, "Ready to dock");
    }

    public static void requireFree(ServerPlayer p, CompoundTag s)
    {
        var result = readiness(p, s);
        if (!result.ready())
            throw new IllegalArgumentException(result.message());
    }

    static Vec3 localFace(CompoundTag s, BlockPos controller, Direction direction)
    {
        long position = controller.subtract(WorldStore.pos(s, "base")).asLong();
        boolean compact = s.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).anyMatch(d -> d.getLongOr("position", Long.MIN_VALUE) == position && d.getStringOr("type", "").equals("nullspace:docking_base"));
        return Vec3.atCenterOf(controller.subtract(WorldStore.pos(s, "base"))).add(0, compact ? 1 : -2, 0).add(DockingMotion.normal(direction).scale(.5));
    }

    static void reserveTarget(MinecraftServer server, CompoundTag source, CompoundTag target, Port port, CompoundTag d)
    {
        var links = target.getCompoundOrEmpty("dockLinks");
        if (links.contains(port.id()))
            throw new IllegalArgumentException("Berth was reserved by another ship; refresh contacts");
        var marker = new CompoundTag();
        marker.putString("source", DockingService.id(source));
        links.put(port.id(), marker);
        target.put("dockLinks", links);
        // A ship asked to dock keeps flying until its crew accepts ({@link #hold}): in the December 12 playtest a request alone locked it in place.
        if (DockingService.mobile(target) && !d.getStringOr("state", "").equals("WAITING_CONSENT"))
            hold(server, source, target);
    }

    /** The ship docked at holds still for the docking: it takes the docking's record (whose source is the visiting ship) and its helms close. */
    static void hold(MinecraftServer server, CompoundTag source, CompoundTag target)
    {
        var mirror = new CompoundTag();
        mirror.putString("source", DockingService.id(source));
        mirror.putString("state", "REQUESTED");
        target.put("dock", mirror);
        NavigationService.closeShip(server, DockingService.id(target));
    }

    /** Why a request waiting for the other crew's consent has ended, or null while it still waits. */
    static String unanswerable(MinecraftServer server, CompoundTag own, CompoundTag target)
    {
        if (!LocalSpaces.together(own, target) || TransferLocks.inTransit(server, target))
            return "request cancelled: the other ship left";
        if (target.contains("dock"))
            return "request cancelled: the other ship is docking elsewhere";
        if (new Vec3(target.getDoubleOr("simVX", 0), target.getDoubleOr("simVY", 0), target.getDoubleOr("simVZ", 0)).length() > .01)
            return "request cancelled: the other ship moved off";
        return null;
    }

    public static Readiness request(ServerPlayer p, CompoundTag own, String targetId, BlockPos targetPort)
    {
        var readiness = readiness(p, own);
        if (!readiness.ready())
            return readiness;
        var server = p.level().getServer();
        var target = DockingService.find(server, targetId);
        if (target == null || target == own || !LocalSpaces.together(own, target) || !StationAccess.allowed(p, target) || !StationAccess.ready(target) || TransferLocks.inTransit(server, target) || target.contains("dock"))
            throw new IllegalArgumentException("Target berth is unavailable");
        if (new Vec3(target.getDoubleOr("simVX", 0), target.getDoubleOr("simVY", 0), target.getDoubleOr("simVZ", 0)).length() > .01)
            throw new IllegalArgumentException("Target ship must stop before accepting docking");
        DockingService.chunks(p.level(), target);
        var sourcePort = DockingPorts.firstPort(p.level(), own);
        var destination = DockingPorts.readPort(p.level(), target, WorldStore.pos(target, "base").offset(targetPort), true);
        for (var endpoint : List.of(Map.entry(own, sourcePort), Map.entry(target, destination)))
        {
            var blocked = StationConstruction.doorwayObstruction(p.level(), endpoint.getKey(), endpoint.getValue());
            if (blocked.isPresent())
                return new Readiness(false, "Dock doorway is blocked at " + blocked.get().toShortString() + ". Keep a two-block-high passage clear in front of the door.");
        }
        double gap = StationConstruction.protrusion(p.level(), own, sourcePort) + StationConstruction.protrusion(p.level(), target, destination) + .05;
        if (gap > 4.05)
            return new Readiness(false, "The docking door is recessed more than four blocks behind the hull. Move the Docking" + " Base outward or clear blocks in front of it.");
        // The hulls will stand side by side, joined by a docking arm: the ship stops where its blocks can stand beside the berth. A berth too deep in its
        // station for an arm, or with no room beside it, is docked as before: the hulls stay apart and the crew board through the door.
        boolean join = true;
        try
        {
            int arm = DockJoin.gap(p.level(), own, sourcePort, target, destination);
            DockJoin.placement(p.level(), own, sourcePort, target, destination, arm, DockJoin.hull(p.level(), own));
            gap = arm;
        }
        catch (NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException apart)
        {
            join = false;
            NullSpace.LOGGER.info("Docking {} at {} without joining the hulls: {}", own.getStringOr("home", "Ship"), target.getStringOr("home", "a berth"), apart.getMessage());
        }
        var d = new CompoundTag();
        d.putDouble("gap", gap);
        d.putBoolean("join", join);
        d.putString("source", DockingService.id(own));
        d.putString("target", DockingService.id(target));
        d.putLong("sourcePort", sourcePort.controller().subtract(WorldStore.pos(own, "base")).asLong());
        d.putLong("targetPort", targetPort.asLong());
        d.putString("sourceNode", sourcePort.id());
        d.putString("targetNode", destination.id());
        d.putString("actor", p.getUUID().toString());
        d.putString("state", StationAccess.station(target) ? "APPROACHING" : "WAITING_CONSENT");
        d.putLong("expires", server.overworld().getGameTime() + 12000);
        reserveTarget(server, own, target, destination, d);
        own.put("dock", d);
        // The other crew answer at their helm; nothing else on their ship changes, so tell them.
        if (d.getStringOr("state", "").equals("WAITING_CONSENT"))
            for (var member : target.getListOrEmpty("crew"))
            {
                var crew = server.getPlayerList().getPlayer(UUID.fromString(((CompoundTag) member).getStringOr("id", "")));
                if (crew != null)
                    crew.sendSystemMessage(Component.literal(own.getStringOr("name", own.getStringOr("home", "A ship")) + " asks to dock with your ship. Choose Allow docking or Decline at your helm."));
            }
        reportFlight(server, own, d.getStringOr("state", ""), false);
        begin(server, own);
        NavigationService.closeShip(server, DockingService.id(own));
        Piloting.stop(own);
        WorldStore.get(server).requestSave();
        return new Readiness(true, "Docking requested");
    }

    /**
     * What a docking ship keeps clear of: every vessel together with it as a sphere round its area, and the bodies of the scene. Its steps near the berth
     * ({@code targetToo} false) leave out the station it docks at and the other ships docking there or docked there: berths are close together, and a sphere
     * round a ship at the next berth took in this ship's own (playtest, December 12). Their blocks are still kept clear, block by block ({@link #nearHull}).
     */
    static List<DockingMotion.Obstacle> obstacles(MinecraftServer server, CompoundTag own, boolean targetToo)
    {
        var out = new ArrayList<DockingMotion.Obstacle>();
        String target = own.getCompoundOrEmpty("dock").getStringOr("target", "");
        for (var tag : WorldStore.get(server).ships())
        {
            var s = (CompoundTag) tag;
            if (s == own || !s.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) || !LocalSpaces.together(own, s))
                continue;
            if (!targetToo && !target.isEmpty() && (DockingService.id(s).equals(target) || s.getCompoundOrEmpty("dock").getStringOr("target", "").equals(target)))
                continue;
            out.add(new DockingMotion.Obstacle(SceneService.pose(s).toUniverse(center(s)), StationSpace.radius(s)));
        }
        var definition = SpaceDefinitionCodec.decode(SceneCatalog.forShip(server, own));
        double time = server.overworld().getGameTime() / 20. - definition.epoch();
        for (var body : definition.bodies())
            out.add(new DockingMotion.Obstacle(body.at(time), body.radius() * (1 + body.roughness())));
        return out;
    }

    static Vec3 center(CompoundTag s)
    {
        return new Vec3(s.getIntOr("width", 32) / 2., s.getIntOr("height", 32) / 2., s.getIntOr("depth", 32) / 2.);
    }

    static ScenePose matingPose(CompoundTag own, Port source, CompoundTag target, Port destination, double gap)
    {
        return DockingMotion.mate(localFace(own, source.controller(), source.facing()), source.facing(), SceneService.pose(target), localFace(target, destination.controller(), destination.facing()), destination.facing(), gap);
    }

    static boolean intersects(ServerLevel level, CompoundTag own, ScenePose pose, CompoundTag target)
    {
        return intersects(level, own, pose, target, null);
    }

    static AABB hullBox(BlockPos local, ScenePose pose, ScenePose targetPose)
    {
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int x = 0; x <= 1; x++)
            for (int y = 0; y <= 1; y++)
                for (int z = 0; z <= 1; z++)
                {
                    var v = targetPose.toLocal(pose.toUniverse(new Vec3(local.getX() + x, local.getY() + y, local.getZ() + z)));
                    minX = Math.min(minX, v.x);
                    minY = Math.min(minY, v.y);
                    minZ = Math.min(minZ, v.z);
                    maxX = Math.max(maxX, v.x);
                    maxY = Math.max(maxY, v.y);
                    maxZ = Math.max(maxZ, v.z);
                }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    static double overlap(AABB box, int x, int y, int z)
    {
        return Math.max(0, Math.min(box.maxX, x + 1) - Math.max(box.minX, x)) * Math.max(0, Math.min(box.maxY, y + 1) - Math.max(box.minY, y)) * Math.max(0, Math.min(box.maxZ, z + 1) - Math.max(box.minZ, z));
    }

    /** During recovery, existing overlaps may shrink; no voxel may enter a new obstruction. */
    static boolean intersects(ServerLevel level, CompoundTag own, ScenePose pose, CompoundTag target, ScenePose retreatFrom)
    {
        var targetPose = SceneService.pose(target);
        var targetBase = WorldStore.pos(target, "base");
        for (var block : ShipSystems.connected(level, own))
        {
            if (level.getBlockState(block).isAir())
                continue;
            var local = block.subtract(WorldStore.pos(own, "base"));
            var box = hullBox(local, pose, targetPose);
            double minX = box.minX, minY = box.minY, minZ = box.minZ;
            double maxX = box.maxX, maxY = box.maxY, maxZ = box.maxZ;
            AABB previous = null;
            if (maxX <= 0 || maxY <= 0 || maxZ <= 0 || minX >= target.getIntOr("width", 32) || minY >= target.getIntOr("height", 32) || minZ >= target.getIntOr("depth", 32))
                continue;
            for (int x = Math.max(0, (int) Math.floor(minX + 1e-6)); x <= Math.min(target.getIntOr("width", 32) - 1, (int) Math.floor(maxX - 1e-6)); x++)
                for (int y = Math.max(0, (int) Math.floor(minY + 1e-6)); y <= Math.min(target.getIntOr("height", 32) - 1, (int) Math.floor(maxY - 1e-6)); y++)
                    for (int z = Math.max(0, (int) Math.floor(minZ + 1e-6)); z <= Math.min(target.getIntOr("depth", 32) - 1, (int) Math.floor(maxZ - 1e-6)); z++)
                        if (!level.getBlockState(targetBase.offset(x, y, z)).isAir())
                        {
                            if (retreatFrom == null)
                                return true;
                            if (previous == null)
                                previous = hullBox(local, retreatFrom, targetPose);
                            if (overlap(box, x, y, z) > overlap(previous, x, y, z) + 1e-7)
                                return true;
                        }
        }
        return false;
    }

    /** The orientation that points a ship's bow ({@code bowLocal} in its own frame) along {@code way}, turning it as little as it can. */
    private static Quaterniond facing(Quaterniondc q, Vec3 bowLocal, Vec3 way)
    {
        var bow = FlightDynamics.rotate(new Quaterniond(q), bowLocal);
        if (way.lengthSqr() < 1e-8)
            return new Quaterniond(q);
        var dir = way.normalize();
        return new Quaterniond().rotationTo(new Vector3d(bow.x, bow.y, bow.z), new Vector3d(dir.x, dir.y, dir.z)).mul(q);
    }

    private static void putTurn(CompoundTag d, String key, Quaterniondc q)
    {
        var t = new CompoundTag();
        t.putDouble("x", q.x());
        t.putDouble("y", q.y());
        t.putDouble("z", q.z());
        t.putDouble("w", q.w());
        d.put(key, t);
    }

    private static Quaterniond turn(CompoundTag d, String key)
    {
        var t = d.getCompoundOrEmpty(key);
        return new Quaterniond(t.getDoubleOr("x", 0), t.getDoubleOr("y", 0), t.getDoubleOr("z", 0), t.getDoubleOr("w", 1));
    }

    static void pose(CompoundTag s, ScenePose p)
    {
        SceneService.setPose(s, p);
        Piloting.stop(s);
    }

    static boolean nearHull(ServerLevel level, CompoundTag own, ScenePose next)
    {
        return nearHull(level, own, next, null);
    }

    static boolean nearHull(ServerLevel level, CompoundTag own, ScenePose next, ScenePose retreatFrom)
    {
        var center = next.toUniverse(center(own));
        for (var tag : WorldStore.get(level.getServer()).ships())
        {
            var other = (CompoundTag) tag;
            if (other == own || !other.getStringOr("dimension", "").equals(level.dimension().identifier().toString()) || !LocalSpaces.together(own, other))
                continue;
            if (center.distanceToSqr(SceneService.pose(other).toUniverse(center(other))) < Math.pow(StationSpace.radius(own) + StationSpace.radius(other) + 8, 2) && intersects(level, own, next, other, retreatFrom))
                return true;
        }
        return false;
    }

    static void saveEscape(CompoundTag dock, Vec3 position)
    {
        dock.putDouble("escapeX", position.x);
        dock.putDouble("escapeY", position.y);
        dock.putDouble("escapeZ", position.z);
    }

    static boolean savedEscape(CompoundTag dock)
    {
        return dock.contains("escapeX") && dock.contains("escapeY") && dock.contains("escapeZ") && Double.isFinite(dock.getDoubleOr("escapeX", Double.NaN)) && Double.isFinite(dock.getDoubleOr("escapeY", Double.NaN)) && Double.isFinite(dock.getDoubleOr("escapeZ", Double.NaN));
    }

    static void recoverEscape(ServerLevel level, CompoundTag source, CompoundTag target, CompoundTag dock)
    {
        if (savedEscape(dock))
            return;
        Vec3 normal = null;
        try
        {
            var port = DockingPorts.readPort(level, source, WorldStore.pos(source, "base").offset(WorldStore.pos(dock, "sourcePort")), false);
            normal = FlightDynamics.rotate(SceneService.pose(source).orientation(), DockingMotion.normal(port.facing())).scale(-1);
        }
        catch (IllegalArgumentException damagedSource)
        {
            if (target != null)
            {
                try
                {
                    var port = DockingPorts.readPort(level, target, WorldStore.pos(target, "base").offset(WorldStore.pos(dock, "targetPort")), false);
                    normal = FlightDynamics.rotate(SceneService.pose(target).orientation(), DockingMotion.normal(port.facing()));
                }
                catch (IllegalArgumentException damagedTarget)
                {
                }
            }
        }
        if (normal == null)
            throw new IllegalArgumentException("This older connection has no saved departure route. Repair either docking doorway in its" + " original facing, then press Undock again.");
        saveEscape(dock, SceneService.pose(source).position().add(normal.scale(112)));
    }

    static void depart(MinecraftServer server, ServerLevel level, CompoundTag own, CompoundTag d)
    {
        if (!savedEscape(d))
        {
            reportFlight(server, own, "No saved departure route; repair the docking doorway before trying again", true);
            return;
        }
        if (NavigationService.propulsion(level, own) == 0)
        {
            own.putInt("thrustDemand", 0);
            reportFlight(server, own, "Undocking paused: restore your ship's controls and propulsion power", true);
            return;
        }
        var old = SceneService.pose(own);
        var escape = new Vec3(d.getDoubleOr("escapeX", 0), d.getDoubleOr("escapeY", 0), d.getDoubleOr("escapeZ", 0));
        var next = DockingMotion.step(old, new ScenePose(escape, old.orientation()), .35, 0);
        // Use the path saved at capture, rather than recomputing it from a changed or demolished
        // station port. New obstructions still stop us.
        DockingTunnel.retract(server, d);
        if (nearHull(level, own, next, old) || !DockingMotion.clear(old.toUniverse(center(own)), next.toUniverse(center(own)), obstacles(server, own, false), 29))
        {
            own.putInt("thrustDemand", 0);
            reportFlight(server, own, "Undocking paused: clear the departure corridor; it will resume automatically", true);
            return;
        }
        own.putInt("thrustDemand", NavigationService.propulsion(level, own));
        if (!FuelSystem.spend(level, own, FuelSystem.travelCost(level, own, 2)))
        {
            own.putInt("thrustDemand", 0);
            reportFlight(server, own, "Undocking paused: load furnace fuel into your ship's generator", true);
            return;
        }
        pose(own, next);
        DockingThrusters.fire(server, level, own, old, next);
        if (next.position().distanceTo(escape) < .001)
            release(server, own, "Undocked safely");
        else
            reportFlight(server, own, "UNDOCKING", false);
    }

    /** Report transitions once, including failures after the controller has been closed. */
    static void reportFlight(MinecraftServer server, CompoundTag own, String message, boolean blocked)
    {
        if (message.equals(own.getStringOr("flightStatus", "")))
            return;
        var dock = own.getCompoundOrEmpty("dock");
        var target = DockingService.find(server, dock.getStringOr("target", ""));
        var details = new Object[]{blocked ? "stopped" : "status", message, own.getStringOr("home", "Ship"), DockingService.id(own), target == null ? dock.getStringOr("target", "unavailable") : target.getStringOr("home", "Ship"), WorldStore.pos(dock, "targetPort").toShortString(), dock.getStringOr("state", ""), dock.getStringOr("actor", "")};
        String format = "Docking {}: {} | ship={} ({}) target={} port={} stage={} pilot={}";
        if (blocked)
            NullSpace.LOGGER.warn(format, details);
        else
            NullSpace.LOGGER.info(format, details);
        String text = switch (message)
        {
            case "APPROACHING" -> "Docking: approaching the selected port.";
            case "ALIGNING" -> "Docking: aligning with the selected port.";
            case "CONNECTING" -> "Docking: making the final approach.";
            case "CLAMPED" -> own.getCompoundOrEmpty("dock").getBooleanOr("join", false) ? "Docked. Open the dock door and walk through the docking arm." : "Docked. Open the dock door and walk through.";
            case "SEPARATING" -> "Undocking: separating from the berth.";
            case "UNDOCKING" -> "Undocking: backing away from the port.";
            case "WAITING_CONSENT" -> "Docking: waiting for the other ship to accept.";
            default -> "Docking " + (blocked ? "stopped: " : "") + message;
        };
        for (var player : server.getPlayerList().getPlayers())
            if (player.getUUID().toString().equals(dock.getStringOr("actor", "")))
                player.sendSystemMessage(Component.literal(text));
        own.putString("flightStatus", message);
    }

    static void release(MinecraftServer server, CompoundTag own, String message)
    {
        release(server, own, message, false);
    }

    static void release(MinecraftServer server, CompoundTag own, String message, boolean blocked)
    {
        reportFlight(server, own, message, blocked);
        var d = own.getCompoundOrEmpty("dock");
        if (d.contains("tunnel"))
        {
            DockingTunnel.retract(server, d);
            // The BUILD retains the collar footprint and its rollback plan through the shared save.
        }
        var target = DockingService.find(server, d.getStringOr("target", ""));
        if (target != null)
        {
            target.getCompoundOrEmpty("dockLinks").remove(d.getStringOr("targetNode", ""));
            // Only this docking's hold: the other ship's own docking (or another ship's hold) is not this one's to end.
            if (DockingService.mobile(target) && target.getCompoundOrEmpty("dock").getStringOr("source", "").equals(DockingService.id(own)))
                target.remove("dock");
        }
        own.remove("dock");
        // The maneuver is over now: a request made in the same tick starts a docking of its own.
        dockingOf(server, DockingService.id(own)).ifPresent(operation -> operation.failed(message));
        Piloting.stop(own);
        DockingThrusters.stop(server, own);
        ROUTES.state(server).remove(DockingService.id(own));
        WorldStore.get(server).requestSave();
    }

    /** The stages of a dock that is moving away from its berth. */
    static final Set<String> LEAVING = Set.of("SEPARATING", "UNDOCKING", "EMERGENCY_BACKOFF");

    /**
     * A ship flying in to a port and making the berth fast (docs/design/operations.md): the flight until it is clamped (it passes {@code CLAMPED}), then the
     * berth's setup, which this operation runs itself: the hull joined beside the berth, the clamp heard, the arm built.
     * The join's move and the arm's save are operations of their own, and this one waits for each as it starts it, so it is done exactly when the berth is
     * set up: boarding and claiming open then. It fails with the reason the maneuver stopped (the flight status the pilot was told) if the dock is released
     * first. Its subject is the ship's id.
     */
    public static final OperationKind<String> DOCKING = new OperationKind<>("docking", ServerContext.Phase.NAVIGATION, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, Operation operation, String id)
        {
            if (released(server, operation, id))
                return Step.FINISHED;
            if (steppedNow(server, id))
                return Step.WAITING;
            var own = DockingService.find(server, id);
            boolean clamped = own.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED");
            if (clamped)
                operation.phase("CLAMPED");
            // One piece of the flight, or of the berth's setup once clamped.
            tickMotion(server, own);
            if (released(server, operation, id))
                return Step.FINISHED;
            if (!clamped)
            {
                operation.running(own.getStringOr("flightStatus", ""));
                return Step.PROGRESSED;
            }
            // What the setup started that takes time, the operation waits for: the join's move, and the save that keeps the arm it built.
            var d = own.getCompoundOrEmpty("dock");
            TravelService.transferOf(server, id).ifPresent(operation::await);
            var target = DockingService.find(server, d.getStringOr("target", ""));
            for (var vessel : target == null ? List.of(own) : List.of(own, target))
                BuildJournal.savingOf(server, DockingService.id(vessel)).ifPresent(operation::await);
            if (!operation.awaited().isEmpty())
                return Step.WAITING;
            if (setUp(d))
            {
                operation.done("docked");
                return Step.FINISHED;
            }
            operation.running(own.getStringOr("flightStatus", "setting up the berth"));
            return Step.PROGRESSED;
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var tag : List.copyOf(WorldStore.get(server).ships()))
                begin(server, (CompoundTag) tag);
        }
    };

    /** A ship leaving its berth: from Undock until the dock is gone. It fails if the ship is clamped again (a damaged berth, a separation that failed). */
    public static final OperationKind<String> UNDOCKING = new OperationKind<>("undocking", ServerContext.Phase.NAVIGATION, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, Operation operation, String id)
        {
            if (departed(server, operation, id))
                return Step.FINISHED;
            if (steppedNow(server, id))
                return Step.WAITING;
            tickMotion(server, DockingService.find(server, id));
            if (departed(server, operation, id))
                return Step.FINISHED;
            operation.running(DockingService.find(server, id).getStringOr("flightStatus", ""));
            return Step.PROGRESSED;
        }
    };

    /** Whether a docking maneuver was released before it was done (the ship gone, the dock dropped or leaving), failing its operation if it was. */
    private static boolean released(MinecraftServer server, Operation operation, String id)
    {
        var own = DockingService.find(server, id);
        if (own == null)
        {
            operation.failed("the ship is gone");
            return true;
        }
        if (!own.contains("dock") || LEAVING.contains(own.getCompoundOrEmpty("dock").getStringOr("state", "")))
        {
            operation.failed(own.getStringOr("flightStatus", "the maneuver was released"));
            return true;
        }
        return false;
    }

    /**
     * Whether a clamped berth's setup has run (see the CLAMPED step of tickMotion): the clamp heard and a joining hull joined. The arm is built in the same
     * step as the join ends, and its save is waited for as an operation. A berth at a construction site stays clamped until the station is finished and
     * commissioned, which is the builders' work, not the dock's: the berth is watched by the docking system meanwhile.
     */
    private static boolean setUp(CompoundTag d)
    {
        return !d.getBooleanOr("clampSound", false) && (!d.getBooleanOr("join", false) || d.getBooleanOr("joined", false));
    }

    /** Whether an undocking is over, finishing its operation if it is. */
    private static boolean departed(MinecraftServer server, Operation operation, String id)
    {
        var own = DockingService.find(server, id);
        if (own == null || !own.contains("dock"))
        {
            operation.done("departed");
            return true;
        }
        if (own.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED"))
        {
            operation.failed(own.getStringOr("flightStatus", "clamped again"));
            return true;
        }
        return false;
    }

    /**
     * The operation moving a ship's dock, started now or the one already running: docking while it flies in and while its clamped berth is set up, undocking
     * while it leaves; none for a ship whose berth is set up, is the target of another's dock, or has no dock.
     */
    public static Optional<Operation> begin(MinecraftServer server, CompoundTag own)
    {
        var d = own.getCompoundOrEmpty("dock");
        String id = DockingService.id(own);
        if (!own.contains("dock") || !d.getStringOr("source", "").equals(id))
            return Optional.empty();
        String state = d.getStringOr("state", "");
        if (state.equals("CLAMPED"))
        {
            // A berth being set up is still docking: its operation runs the setup, after a restart too.
            var running = Operations.current(server, DOCKING, id);
            if (running.isPresent() || setUp(d))
                return running;
            return Optional.of(Operations.start(server, DOCKING, id, id));
        }
        var kind = LEAVING.contains(state) ? UNDOCKING : DOCKING;
        return Optional.of(Operations.start(server, kind, id, id));
    }

    /** The docking operation of a ship whose berth is still being set up or that is still flying in, if there is one: the dock is not usable until it is done. */
    public static Optional<Operation> dockingOf(MinecraftServer server, String ship)
    {
        return Operations.current(server, DOCKING, ship);
    }

    /** The tick each dock was last stepped by a caller ({@link #stepNow}), per server. */
    private static final ServerSystem<Map<String, Integer>> STEPPED = ServerSystems.register(ServerSystem.holding("docking-stepped", server -> new HashMap<>()));

    /**
     * Steps a dock's motion now, for a caller that drives a maneuver stage by stage (a test checking each stage of an approach): its operation and the
     * docking system pass it over for the rest of the tick, so it is never stepped twice in one tick.
     */
    public static void stepNow(MinecraftServer server, CompoundTag own)
    {
        STEPPED.state(server).put(DockingService.id(own), server.getTickCount());
        tickMotion(server, own);
    }

    /** Whether a caller stepped this dock by hand this tick (see {@link #stepNow}). */
    static boolean steppedNow(MinecraftServer server, String id)
    {
        Integer at = STEPPED.state(server).get(id);
        return at != null && at == server.getTickCount();
    }

    static void tickMotion(MinecraftServer server, CompoundTag own)
    {
        var d = own.getCompoundOrEmpty("dock");
        if (!d.getStringOr("source", "").equals(DockingService.id(own)))
            return;
        var target = DockingService.find(server, d.getStringOr("target", ""));
        String phase = d.getStringOr("state", "");
        if (target == null)
        {
            release(server, own, "Target unavailable; maneuver cancelled", true);
            return;
        }
        if (!StationAccess.ready(target))
        {
            reportFlight(server, own, "Waiting for destination station construction to finish", false);
            Piloting.stop(own);
            return;
        }
        var level = WorldStore.level(server, own.getStringOr("dimension", ""));
        DockingService.chunks(level, own);
        DockingService.chunks(level, target);
        if (phase.equals("EMERGENCY_BACKOFF") || phase.equals("UNDOCKING"))
        {
            depart(server, level, own, d);
            return;
        }
        if (phase.equals("SEPARATING"))
        {
            // A joined visitor first goes back to an area of its own, then backs away as any other.
            own.putInt("thrustDemand", 0);
            // The move and the crew's arrival behind the loading screen finish first.
            if (TransferLocks.inTransit(server, own))
                return;
            if (d.getBooleanOr("joined", false))
                DockJoin.requestSeparation(server, level, own);
            else
            {
                // The release is heard once the hull and its crew stand in their own area: played as Undock was pressed, the move would leave it behind.
                if (d.getBooleanOr("releaseSound", false))
                {
                    d.remove("releaseSound");
                    ShipSounds.play(level, Vec3.atCenterOf(WorldStore.pos(own, "base").offset(WorldStore.pos(d, "sourcePort"))), "dock.release");
                }
                d.putString("state", d.getStringOr("then", "UNDOCKING"));
                d.remove("then");
                d.putLong("expires", server.overworld().getGameTime() + 12000);
                reportFlight(server, own, d.getStringOr("state", ""), false);
            }
            return;
        }
        if (phase.equals("WAITING_CONSENT"))
        {
            String ended = unanswerable(server, own, target);
            if (ended != null)
            {
                release(server, own, ended);
                return;
            }
        }
        try
        {
            var source = DockingPorts.readPort(level, own, WorldStore.pos(own, "base").offset(WorldStore.pos(d, "sourcePort")), !phase.equals("CLAMPED") && !phase.equals("UNDOCKING"));
            if (!source.id().equals(d.getStringOr("sourceNode", "")))
                throw new IllegalArgumentException("Docking controller was replaced");
            Port destination = null;
            Direction face = Direction.WEST;
            if (!d.getBooleanOr("construction", false))
            {
                destination = DockingPorts.readPort(level, target, WorldStore.pos(target, "base").offset(WorldStore.pos(d, "targetPort")), !phase.equals("CLAMPED") && !phase.equals("UNDOCKING"));
                face = destination.facing();
                if (!destination.id().equals(d.getStringOr("targetNode", "")))
                    throw new IllegalArgumentException("Destination port was replaced");
            }
            if (phase.equals("CLAMPED"))
            {
                // The clamp, heard once the hull stands where it stays (beside the berth when joined), at its docking door, by both crews.
                if (d.getBooleanOr("clampSound", false) && (!d.getBooleanOr("join", false) || d.getBooleanOr("joined", false)) && !TransferLocks.inTransit(server, own))
                {
                    d.remove("clampSound");
                    ShipSounds.play(level, Vec3.atCenterOf(source.outer()), "dock.clamp");
                }
                if (d.getBooleanOr("construction", false))
                {
                    StationConstruction.commissionConstruction(server, target);
                    if (!d.getBooleanOr("construction", false))
                        return;
                }
                own.putInt("thrustDemand", 0);
                // While the hull is moving to the berth or back, its blocks and the area round it are reserved: wait.
                if (TransferLocks.inTransit(server, own))
                    return;
                if (d.getBooleanOr("join", false) && !d.getBooleanOr("joined", false))
                {
                    DockJoin.requestJoin(server, level, own, target);
                    return;
                }
                DockingTunnel.ensure(server, d, source, destination);
                if (d.getBooleanOr("joined", false))
                    reportFlight(server, own, "CLAMPED", false);
                return;
            }
            if (phase.equals("UNDOCKING"))
                DockingTunnel.retract(server, d);
            own.putInt("thrustDemand", NavigationService.propulsion(level, own));
            if (!FuelSystem.spend(level, own, FuelSystem.travelCost(level, own, 2)))
                throw new IllegalArgumentException("Shared fuel exhausted during automatic docking; load the generator");
            if (server.overworld().getGameTime() > d.getLongOr("expires", 0))
                throw new IllegalArgumentException("Docking request timed out");
            var actor = server.getPlayerList().getPlayer(UUID.fromString(d.getStringOr("actor", "")));
            if (actor == null)
                throw new IllegalArgumentException("Pilot disconnected before capture");
            if (!StationAccess.allowed(actor, target))
                throw new IllegalArgumentException("Station permission changed");
            if (phase.equals("WAITING_CONSENT"))
            {
                // Holding station for the other crew's answer: nothing burns.
                own.putInt("thrustDemand", 0);
                return;
            }
            if (NavigationService.propulsion(level, own) == 0)
                throw new IllegalArgumentException("Docking stopped: propulsion has no power");
            var sourceFace = localFace(own, source.controller(), source.facing());
            var targetFace = localFace(target, WorldStore.pos(target, "base").offset(WorldStore.pos(d, "targetPort")), face);
            var goal = DockingMotion.mate(sourceFace, source.facing(), SceneService.pose(target), targetFace, face, d.getDoubleOr("gap", .05));
            var normal = FlightDynamics.rotate(SceneService.pose(target).orientation(), DockingMotion.normal(face));
            var standOff = new ScenePose(goal.position().add(normal.scale(112)), goal.orientation());
            var old = SceneService.pose(own);
            ScenePose next;
            if (phase.equals("APPROACHING"))
            {
                // Fly the route nose first, as a ship pushed by its engines does: turn the bow to the way out (easing into the turn and out of
                // it), then glide along the route, easing up from rest, steering the bow round its rounded corners, and easing down to rest at
                // the stand-off.
                var routes = ROUTES.state(server);
                var center = old.toUniverse(new Vec3(16, 16, 16));
                var plan = routes.get(DockingService.id(own));
                if (plan == null)
                {
                    var points = new ArrayList<Vec3>();
                    points.add(center);
                    points.addAll(DockingMotion.route(center, standOff.toUniverse(new Vec3(16, 16, 16)), obstacles(server, own, true)));
                    var path = DockingMotion.smoothed(points, obstacles(server, own, true), 29);
                    plan = new Planned(path, new Glide(Glide.length(path), APPROACH_SPEED, APPROACH_RAMP));
                    routes.put(DockingService.id(own), plan);
                    d.putInt("glideTick", 0);
                    for (var key : List.of("headed", "headFrom", "headTo", "headAngle"))
                        d.remove(key);
                }
                var bowLocal = DockingMotion.normal(ShipHeading.forward(level, own));
                double total = plan.glide().length();
                int tick = d.getIntOr("glideTick", 0) + 1;
                if (!d.getBooleanOr("headed", false) && total > 1)
                {
                    if (!d.contains("headFrom"))
                    {
                        var way = Glide.along(plan.points(), Math.min(total, 12)).subtract(center);
                        var to = facing(old.orientation(), bowLocal, way);
                        putTurn(d, "headFrom", old.orientation());
                        putTurn(d, "headTo", to);
                        d.putDouble("headAngle", 2 * Math.acos(Math.min(1, Math.abs(old.orientation().dot(to)))));
                        tick = 1;
                    }
                    var turn = new Glide(d.getDoubleOr("headAngle", 0), HEAD_SPEED, ALIGN_RAMP);
                    var q = turn(d, "headFrom").slerp(turn(d, "headTo"), turn.fraction(tick));
                    next = new ScenePose(center.subtract(FlightDynamics.rotate(q, new Vec3(16, 16, 16))), q);
                    d.putInt("glideTick", tick);
                    if (turn.done(tick))
                    {
                        d.putBoolean("headed", true);
                        d.putInt("glideTick", 0);
                        for (var key : List.of("headFrom", "headTo", "headAngle"))
                            d.remove(key);
                    }
                }
                else
                {
                    double covered = plan.glide().covered(tick);
                    var point = Glide.along(plan.points(), covered);
                    var ahead = Glide.along(plan.points(), Math.min(total, covered + 12));
                    var q = old.orientation();
                    if (ahead.distanceToSqr(point) > 1e-4)
                        q = DockingMotion.step(old, new ScenePose(old.position(), facing(q, bowLocal, ahead.subtract(point))), 0, HEAD_SPEED).orientation();
                    if (!DockingMotion.clear(center, point, obstacles(server, own, true), 29))
                        throw new IllegalArgumentException("Automatic approach became obstructed");
                    next = new ScenePose(point.subtract(FlightDynamics.rotate(q, new Vec3(16, 16, 16))), q);
                    d.putInt("glideTick", tick);
                    if (plan.glide().done(tick))
                    {
                        routes.remove(DockingService.id(own));
                        d.remove("glideTick");
                        d.remove("headed");
                        d.putString("state", "ALIGNING");
                    }
                }
            }
            else if (phase.equals("ALIGNING"))
            {
                // Rotate around the center at a safe stand-off, easing into the turn and out of it, then translate along the port normal.
                var center = old.toUniverse(new Vec3(16, 16, 16));
                if (!d.contains("alignFrom"))
                {
                    putTurn(d, "alignFrom", old.orientation());
                    d.putDouble("alignAngle", 2 * Math.acos(Math.min(1, Math.abs(old.orientation().dot(goal.orientation())))));
                    d.putInt("glideTick", 0);
                }
                int tick = d.getIntOr("glideTick", 0) + 1;
                var turn = new Glide(d.getDoubleOr("alignAngle", 0), ALIGN_SPEED, ALIGN_RAMP);
                var q = turn(d, "alignFrom").slerp(goal.orientation(), turn.fraction(tick));
                next = new ScenePose(center.subtract(FlightDynamics.rotate(q, new Vec3(16, 16, 16))), q);
                d.putInt("glideTick", tick);
                if (turn.done(tick))
                {
                    pose(own, standOff);
                    d.remove("alignFrom");
                    d.remove("alignAngle");
                    d.remove("glideTick");
                    d.putString("state", "CONNECTING");
                    reportFlight(server, own, "CONNECTING", false);
                    return;
                }
            }
            else if (phase.equals("CONNECTING"))
            {
                // Glide in from the stand-off to the clamp along the port normal, toward where the berth is now.
                if (!d.contains("connectFrom"))
                {
                    d.putDouble("connectFromX", old.position().x);
                    d.putDouble("connectFromY", old.position().y);
                    d.putDouble("connectFromZ", old.position().z);
                    d.putDouble("connectFrom", old.position().distanceTo(goal.position()));
                    d.putInt("glideTick", 0);
                }
                int tick = d.getIntOr("glideTick", 0) + 1;
                var glide = new Glide(d.getDoubleOr("connectFrom", 0), CONNECT_SPEED, CONNECT_RAMP);
                var from = new Vec3(d.getDoubleOr("connectFromX", 0), d.getDoubleOr("connectFromY", 0), d.getDoubleOr("connectFromZ", 0));
                var q = DockingMotion.step(old, goal, 0, Math.toRadians(1)).orientation();
                next = glide.done(tick) ? goal : new ScenePose(from.add(goal.position().subtract(from).scale(glide.fraction(tick))), q);
                d.putInt("glideTick", tick);
                if (nearHull(level, own, next))
                    throw new IllegalArgumentException("A nearby hull obstructs final approach");
                if (intersects(level, own, next, target))
                    throw new IllegalArgumentException("Hull or connector blocks obstruct final approach");
                if (next.position().distanceTo(goal.position()) < .001)
                {
                    for (var key : List.of("connectFrom", "connectFromX", "connectFromY", "connectFromZ", "glideTick"))
                        d.remove(key);
                    DockingPorts.close(level, source);
                    if (destination != null)
                        DockingPorts.close(level, destination);
                    pose(own, next);
                    d.putString("state", "CLAMPED");
                    saveEscape(d, standOff.position());
                    // The clamp is heard once the hull is where it stays (see the CLAMPED step): a joined hull first moves beside the berth behind the
                    // loading screen, which would leave a sound played now behind it.
                    d.putBoolean("clampSound", true);
                    WorldStore.get(server).requestSave();
                }
            }
            else
                throw new IllegalArgumentException("Unknown docking stage");
            if (!DockingMotion.clear(old.toUniverse(new Vec3(16, 16, 16)), next.toUniverse(new Vec3(16, 16, 16)), obstacles(server, own, false), 29))
                throw new IllegalArgumentException("Docking route intersects another object");
            if ((phase.equals("APPROACHING") || phase.equals("ALIGNING")) && nearHull(level, own, next))
                throw new IllegalArgumentException("A nearby hull obstructs the automatic maneuver");
            pose(own, next);
            if (d.getStringOr("state", "").equals("CLAMPED"))
                DockingThrusters.stop(server, own);
            else
                DockingThrusters.fire(server, level, own, old, next);
            reportFlight(server, own, d.getStringOr("state", phase), false);
        }
        catch (IllegalArgumentException unavailable)
        {
            if (phase.equals("CLAMPED") || phase.equals("UNDOCKING"))
            {
                d.putString("state", "CLAMPED");
                reportFlight(server, own, unavailable.getMessage() + ". Use Undock at your ship's controller to leave the damaged berth.", true);
                Piloting.stop(own);
            }
            else
                release(server, own, unavailable.getMessage(), true);
        }
    }

    public static double sceneDistance(CompoundTag own, CompoundTag other)
    {
        if (own == other)
            return -2;
        var d = own.getCompoundOrEmpty("dock");
        if (d.getStringOr("target", "").equals(DockingService.id(other)) || d.getStringOr("source", "").equals(DockingService.id(other)))
            return -1;
        for (var key : own.getCompoundOrEmpty("dockLinks").keySet())
            if (own.getCompoundOrEmpty("dockLinks").getCompoundOrEmpty(key).getStringOr("source", "").equals(DockingService.id(other)))
                return -1;
        return SceneService.pose(own).position().distanceToSqr(SceneService.pose(other).position());
    }

    private DockingManeuver()
    {
    }
}
