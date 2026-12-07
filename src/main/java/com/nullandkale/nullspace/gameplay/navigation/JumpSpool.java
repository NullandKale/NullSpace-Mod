package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.gameplay.docking.DockingThrusters;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.flight.Glide;
import com.nullandkale.nullspace.model.flight.ShipHeading;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.ScenePose;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The run-up to a jump into FTL. The ship first turns its bow to the destination (the planet, when it is in this system and in the sky; otherwise the way to
 * the destination's star), easing into the turn and out of it, then gathers speed along it with its engines firing, and jumps at speed. A ship that is not in
 * space, or whose way ahead is blocked, jumps where it is.
 */
final class JumpSpool
{
    /** The turn's top rate in radians per tick and the ticks it eases up and down over; the speed gathered in blocks per tick and the ticks it takes. */
    // Halved after the playtest of December 6 ("ship reorientation speed is too high"): 30 degrees a second, not 60.
    static final double TURN = Math.toRadians(1.5), TURN_RAMP = 15, RUN_SPEED = 2.5, RUN_TICKS = 60;

    /** One step of the run-up; true once the ship is turned and up to speed, ready to jump. */
    static boolean step(MinecraftServer server, Jumps.Jump j, CompoundTag ship)
    {
        var level = server.getLevel(TravelService.SPACE);
        if (level == null || !ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()))
            return true;
        var old = SceneService.pose(ship);
        var center = PlanetApproach.center(ship);
        var half = new Vec3(ship.getIntOr("width", 32) / 2., ship.getIntOr("height", 32) / 2., ship.getIntOr("depth", 32) / 2.);
        var bowLocal = DockingMotion.normal(ShipHeading.forward(level, ship));
        if (j.spoolFrom == null)
        {
            var heading = heading(server, ship, j.destination, center);
            var bow = FlightDynamics.rotate(old.orientation(), bowLocal);
            j.spoolFrom = new Quaterniond(old.orientation());
            j.spoolGoal = heading == null ? new Quaterniond(old.orientation()) : new Quaterniond().rotationTo(new Vector3d(bow.x, bow.y, bow.z), new Vector3d(heading.x, heading.y, heading.z)).mul(old.orientation());
            j.spoolAngle = 2 * Math.acos(Math.min(1, Math.abs(j.spoolFrom.dot(j.spoolGoal))));
            j.spoolTick = 0;
            ship.putString("flightStatus", "Turning to the jump heading");
        }
        j.spoolTick++;
        ScenePose next;
        if (!j.running)
        {
            var turn = new Glide(j.spoolAngle, TURN, TURN_RAMP);
            var q = new Quaterniond(j.spoolFrom).slerp(j.spoolGoal, turn.fraction(j.spoolTick));
            next = new ScenePose(center.subtract(FlightDynamics.rotate(q, half)), q);
            if (turn.done(j.spoolTick))
            {
                j.running = true;
                j.runFrom = center;
                j.runDirection = FlightDynamics.rotate(q, bowLocal);
                j.spoolTick = 0;
                ship.putString("flightStatus", "Building speed for the jump");
            }
        }
        else
        {
            var nextCenter = j.runFrom.add(j.runDirection.scale(Glide.runUp(j.spoolTick, RUN_SPEED, RUN_TICKS)));
            var obstacles = PlanetApproach.others(server, ship).stream().filter(o -> center.distanceTo(o.center()) > o.radius() + 29).toList();
            if (!DockingMotion.clear(center, nextCenter, obstacles, 29))
                return jump(server, ship);
            next = new ScenePose(nextCenter.subtract(FlightDynamics.rotate(old.orientation(), half)), old.orientation());
            if (j.spoolTick >= RUN_TICKS)
            {
                SceneService.setPose(ship, next);
                return jump(server, ship);
            }
        }
        SceneService.setPose(ship, next);
        DockingThrusters.fire(server, level, ship, old, next);
        return false;
    }

    private static boolean jump(MinecraftServer server, CompoundTag ship)
    {
        DockingThrusters.stop(server, ship);
        return true;
    }

    /** The way to a destination, in this sky: to its star in another system, to its planet in this one, or null when it is not to be seen. */
    static Vec3 heading(MinecraftServer server, CompoundTag ship, String destination, Vec3 center)
    {
        try
        {
            var galaxy = StarSystems.galaxy(server);
            var here = galaxy.placeOfZone(LocalSpaces.address(ship));
            var there = galaxy.placeOfZone(destination);
            if (here != null && there != null && !here.id().equals(there.id()))
            {
                var way = new Vec3(there.x() - here.x(), 0, there.y() - here.y());
                if (way.lengthSqr() > 1e-9)
                    return way.normalize();
            }
        }
        catch (RuntimeException outsideTheGalaxy)
        {
            // Not a charted zone: look for it in this sky instead.
        }
        String name = "";
        try
        {
            name = LocalSpaces.get(server, destination).name();
        }
        catch (RuntimeException unknown)
        {
            // An unknown destination has no name to find.
        }
        for (var tag : SceneCatalog.forShip(server, ship).getListOrEmpty("bodies"))
        {
            var body = (CompoundTag) tag;
            if (!body.getStringOr("id", "").equals("nullspace:" + destination) && (name.isEmpty() || !body.getStringOr("name", "").equals(name)))
                continue;
            var way = new Vec3(body.getDoubleOr("x", 0), body.getDoubleOr("y", 0), body.getDoubleOr("z", 0)).subtract(center);
            if (way.lengthSqr() > 1)
                return way.normalize();
        }
        return null;
    }

    private JumpSpool()
    {
    }
}
