package com.nullandkale.nullspace.model.flight;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.world.phys.Vec3;

/**
 * How an automatic move covers a distance (or a turn covers an angle) over time: speed eases up from rest over {@code ramp} ticks, cruises at {@code speed}
 * and eases back down to rest, each ease a smoothstep, so speed has no jumps and acceleration starts and ends at zero. A move too short to cruise eases up
 * to its top speed and straight back down over shorter ramps, so a short hop is quick. Docking, flying to a planet and the run-up to a jump move this way, not at a constant rate that starts
 * and stops at full speed.
 */
public record Glide(double length, double speed, double ramp)
{
    public Glide
    {
        if (!(length >= 0) || !(speed > 0) || !(ramp > 0))
            throw new IllegalArgumentException("A glide needs a length, a speed and a ramp");
        // Too short to cruise: shorter ramps, up to the top speed and straight back down.
        if (length < speed * ramp)
            ramp = Math.max(1e-9, length / speed);
    }

    /** How long the move takes, in ticks. */
    public double ticks()
    {
        return length <= 0 ? 0 : length / speed + ramp;
    }

    /** The distance covered {@code t} ticks into the move. */
    public double covered(double t)
    {
        double total = ticks();
        if (t <= 0)
            return 0;
        if (t >= total)
            return length;
        if (t < ramp)
            return speed * ramp * easeArea(t / ramp);
        if (t <= total - ramp)
            return speed * (ramp / 2 + (t - ramp));
        return length - speed * ramp * easeArea((total - t) / ramp);
    }

    /** The fraction of the move covered {@code t} ticks in. */
    public double fraction(double t)
    {
        return length <= 0 ? 1 : covered(t) / length;
    }

    /** Whether the move is over {@code t} ticks in. */
    public boolean done(double t)
    {
        return t >= ticks();
    }

    /**
     * The distance covered {@code t} ticks into a run-up that eases from rest to {@code speed} over {@code ramp} ticks and then holds it: the start of a glide
     * with no end, for a ship that leaves at speed (the run-up to a jump).
     */
    public static double runUp(double t, double speed, double ramp)
    {
        if (t <= 0)
            return 0;
        return t < ramp ? speed * ramp * easeArea(t / ramp) : speed * (ramp / 2 + (t - ramp));
    }

    /** The area under a smoothstep ease from 0 to {@code u}: how far a unit speed eased up over one unit of time has gone. */
    private static double easeArea(double u)
    {
        return u * u * u - u * u * u * u / 2;
    }

    /** The total length of a path of points. */
    public static double length(List<Vec3> points)
    {
        double sum = 0;
        for (int i = 1; i < points.size(); i++)
            sum += points.get(i).distanceTo(points.get(i - 1));
        return sum;
    }

    /** The point {@code distance} along a path of points. */
    public static Vec3 along(List<Vec3> points, double distance)
    {
        double left = Math.max(0, distance);
        for (int i = 1; i < points.size(); i++)
        {
            var a = points.get(i - 1);
            var b = points.get(i);
            double piece = a.distanceTo(b);
            if (left <= piece && piece > 0)
                return a.add(b.subtract(a).scale(left / piece));
            left -= piece;
        }
        return points.getLast();
    }

    /**
     * A path with its corners rounded by cutting each one at a quarter of the two pieces that meet there, {@code times} over (Chaikin's corner cutting). The
     * ends stay where they are, so the ship still leaves from where it is and arrives where it was going.
     */
    public static List<Vec3> rounded(List<Vec3> points, int times)
    {
        var path = List.copyOf(points);
        for (int pass = 0; pass < times && path.size() > 2; pass++)
        {
            var next = new ArrayList<Vec3>();
            next.add(path.getFirst());
            for (int i = 1; i < path.size(); i++)
            {
                var a = path.get(i - 1);
                var b = path.get(i);
                if (i > 1)
                    next.add(a.add(b.subtract(a).scale(.25)));
                if (i < path.size() - 1)
                    next.add(a.add(b.subtract(a).scale(.75)));
            }
            next.add(path.getLast());
            path = next;
        }
        return path;
    }
}
