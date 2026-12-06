package com.nullandkale.nullspace.model.space;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import net.minecraft.nbt.CompoundTag;

/**
 * A region's broken rocks (docs/design/planet-farms.md#rock-regrowth), saved in its scene tag beside the definition: the index of each broken rock in
 * {@link SpaceDefinition#instances}, and the world time it comes back. The field regrows at a fixed rate, one rock at a time: a rock broken comes back one
 * {@link #interval} after the rock broken before it, and never sooner than {@link #REST} after it broke, so a rock just shot does not reappear in front of
 * the ship, a field mined out is back in about {@link #WEEK} and never beyond its full count. Nothing ticks: a rock is back once its time has passed, and the list is pruned when the scene is read. Every change raises the
 * scene's revision, so clients are sent the scene again and leave broken rocks out.
 */
public final class BrokenRocks
{
    /** Broken rock indices and their return times, in the order they return. */
    public static final String BROKEN = "broken", BACK = "brokenBack";

    /** How long a field fully mined out takes to come back: a week of in-game days. */
    public static final long WEEK = 7 * 24000L;

    /** The soonest a broken rock comes back: an in-game day, so the rocks a ship has cleared around it stay cleared while it is there. */
    public static final long REST = 24000L;

    /** Ticks between one rock coming back and the next, for a region of {@code rocks} rocks: a week spread over them, at least a tick. */
    public static long interval(int rocks)
    {
        return Math.max(1, WEEK / Math.max(1, rocks));
    }

    /** The indices of the rocks broken now, in the order they return. */
    public static int[] broken(CompoundTag scene)
    {
        return scene.getIntArray(BROKEN).orElse(new int[0]);
    }

    private static long[] back(CompoundTag scene)
    {
        return scene.getLongArray(BACK).orElse(new long[0]);
    }

    public static boolean isBroken(CompoundTag scene, int index)
    {
        for (int i : broken(scene))
            if (i == index)
                return true;
        return false;
    }

    /** The instances still standing: every instance except the broken ones, in order. */
    public static List<SpaceDefinition.Body> standing(CompoundTag scene, List<SpaceDefinition.Body> instances)
    {
        int[] broken = broken(scene);
        if (broken.length == 0)
            return instances;
        var gone = new boolean[instances.size()];
        for (int i : broken)
            if (i >= 0 && i < gone.length)
                gone[i] = true;
        var out = new ArrayList<SpaceDefinition.Body>(instances.size() - broken.length);
        for (int i = 0; i < instances.size(); i++)
            if (!gone[i])
                out.add(instances.get(i));
        return out;
    }

    /** When the next broken rock comes back, or {@link Long#MAX_VALUE} with none broken. */
    public static long nextBack(CompoundTag scene)
    {
        long[] back = back(scene);
        return back.length == 0 ? Long.MAX_VALUE : back[0];
    }

    /**
     * Marks a rock broken at world time {@code now} in a region of {@code rocks} rocks: it comes back one interval after the last rock due back, or a
     * {@link #REST} after now if that is later. Raises the revision. False if it was already broken.
     */
    public static boolean breakRock(CompoundTag scene, int index, long now, int rocks)
    {
        if (isBroken(scene, index))
            return false;
        int[] broken = broken(scene);
        long[] back = back(scene);
        long due = back.length == 0 ? now + REST : Math.max(now + REST, back[back.length - 1] + interval(rocks));
        var nextBroken = Arrays.copyOf(broken, broken.length + 1);
        var nextBack = Arrays.copyOf(back, back.length + 1);
        nextBroken[broken.length] = index;
        nextBack[back.length] = due;
        write(scene, nextBroken, nextBack);
        return true;
    }

    /** Lets the rocks whose time has come at world time {@code now} come back; raises the revision and returns true if any did. */
    public static boolean regrow(CompoundTag scene, long now)
    {
        long[] back = back(scene);
        int returned = 0;
        while (returned < back.length && back[returned] <= now)
            returned++;
        if (returned == 0)
            return false;
        int[] broken = broken(scene);
        write(scene, Arrays.copyOfRange(broken, Math.min(returned, broken.length), broken.length), Arrays.copyOfRange(back, returned, back.length));
        return true;
    }

    private static void write(CompoundTag scene, int[] broken, long[] back)
    {
        if (broken.length == 0)
        {
            scene.remove(BROKEN);
            scene.remove(BACK);
        }
        else
        {
            scene.putIntArray(BROKEN, broken);
            scene.putLongArray(BACK, back);
        }
        scene.putLong("revision", scene.getLongOr("revision", 1) + 1);
    }

    private BrokenRocks()
    {
    }
}
