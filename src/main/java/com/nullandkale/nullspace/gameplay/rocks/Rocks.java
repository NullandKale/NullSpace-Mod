package com.nullandkale.nullspace.gameplay.rocks;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.space.BrokenRocks;
import com.nullandkale.nullspace.model.space.SpaceBvh;
import com.nullandkale.nullspace.model.space.SpaceDefinition;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.util.*;
import java.util.function.IntPredicate;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;

/**
 * The rocks of each region as the server sees them (docs/design/planet-farms.md#asteroid-mining): every rock of its fields and its loose rocks, less the broken
 * ones ({@link BrokenRocks}), with a bounding-volume tree for shots. Rocks are scene data, not blocks, so breaking one marks it broken in the region's scene and
 * hands back what it held. Kept per region and rebuilt when the scene's revision changes; the hits a rock has taken are kept while the server runs.
 */
public final class Rocks
{
    /**
     * How far a Drone Bay's drones reach, and how far from the ship a rock the cannon breaks is fetched: 400 blocks, so a ship parked beside a field mines much
     * of it, the far rocks slower for the flight (playtest, December 6: "think Factorio's robots").
     */
    public static final double REACH = 400;

    private static final int ROCK = 3;

    private static final class State
    {
        final Map<String, Region> regions = new HashMap<>();
        final Map<String, Integer> hits = new HashMap<>();
        /** Rocks a drone is flying to or mining, so no other drone takes them: until the game time given. */
        final Map<String, Long> claims = new HashMap<>();
    }

    private static final ServerSystem<State> KEY = ServerSystems.register(ServerSystem.holding("rocks", server -> new State()));

    /** One region's rocks at one revision: the scene, every instance, the indices of the rocks standing, a tree over them, and how many rocks it has in all. */
    private record Region(CompoundTag scene, long revision, List<SpaceDefinition.Body> instances, int[] standing, SpaceBvh bvh, int rocks)
    {}

    /** A rock a ray meets: its index in the region's instances, the rock, and how far along the ray. */
    public record Hit(int index, SpaceDefinition.Body rock, double distance)
    {}

    /** What a hit did: whether the rock broke, the hits it still takes if not, and what it held if it did. */
    public record Outcome(boolean broken, int hitsLeft, List<ItemStack> drops)
    {}

    private static Region region(MinecraftServer server, String address)
    {
        var scene = SceneCatalog.region(server, address);
        var state = KEY.state(server);
        long revision = scene.getLongOr("revision", 0);
        var held = state.regions.get(address);
        if (held != null && held.scene == scene && held.revision == revision)
            return held;
        var instances = SpaceDefinitionCodec.decode(scene).instances();
        var gone = new boolean[instances.size()];
        for (int i : BrokenRocks.broken(scene))
            if (i >= 0 && i < gone.length)
                gone[i] = true;
        int rocks = 0;
        var standing = new ArrayList<Integer>();
        var bodies = new ArrayList<SpaceDefinition.Body>();
        for (int i = 0; i < instances.size(); i++)
            if (instances.get(i).kind() == ROCK)
            {
                rocks++;
                if (!gone[i])
                {
                    standing.add(i);
                    bodies.add(instances.get(i));
                }
            }
        var region = new Region(scene, revision, instances, standing.stream().mapToInt(Integer::intValue).toArray(), new SpaceBvh(bodies, 0), rocks);
        state.regions.put(address, region);
        return region;
    }

    /** The kind of rock in a region: a nebula's, a rogue planet's, or metals everywhere else. */
    public static RockYield.Kind kind(MinecraftServer server, String address)
    {
        return RockYield.kind(StarSystems.feature(server, address).map(GalaxyPlan.Feature::type).orElse(null));
    }

    /** The nearest standing rock a ray from {@code origin} meets within {@code range}, if any. */
    public static Optional<Hit> trace(MinecraftServer server, String address, Vec3 origin, Vec3 direction, double range)
    {
        var region = region(server, address);
        var hit = region.bvh.intersect(origin, direction);
        if (hit.index() < 0 || hit.distance() > range)
            return Optional.empty();
        int index = region.standing[hit.index()];
        return Optional.of(new Hit(index, region.instances.get(index), hit.distance()));
    }

    /** One cannon hit on a standing rock: it breaks once it has taken {@link RockYield#hits} for its size. */
    public static Outcome hit(MinecraftServer server, String address, int index)
    {
        var rock = region(server, address).instances.get(index);
        var hits = KEY.state(server).hits;
        String key = address + "#" + index;
        int taken = hits.merge(key, 1, Integer::sum);
        int needed = RockYield.hits(rock.radius());
        if (taken < needed)
            return new Outcome(false, needed - taken, List.of());
        return new Outcome(true, 0, breakRock(server, address, index));
    }

    /** Breaks a standing rock now and returns what it held; nothing if it was already broken. */
    public static List<ItemStack> breakRock(MinecraftServer server, String address, int index)
    {
        var region = region(server, address);
        if (index < 0 || index >= region.instances.size() || region.instances.get(index).kind() != ROCK || !BrokenRocks.breakRock(region.scene, index, server.overworld().getGameTime(), region.rocks))
            return List.of();
        WorldStore.get(server).requestSave();
        KEY.state(server).hits.remove(address + "#" + index);
        return held(server, address, index);
    }

    /** What a rock holds, by its zone, size and seed: what breaking it gives. */
    public static List<ItemStack> held(MinecraftServer server, String address, int index)
    {
        var rock = region(server, address).instances.get(index);
        var stacks = new ArrayList<ItemStack>();
        RockYield.drops(kind(server, address), rock.radius(), rock.seed()).forEach((id, count) -> stacks.add(new ItemStack(BuiltInRegistries.ITEM.getValue(Identifier.parse(id)), count)));
        return stacks;
    }

    /** A rock of the region: its centre, size and seed. */
    public static SpaceDefinition.Body body(MinecraftServer server, String address, int index)
    {
        return region(server, address).instances.get(index);
    }

    /** Marks a rock taken by a drone until {@code until} (a game time), so other drones pass it by. */
    public static void claim(MinecraftServer server, String address, int index, long until)
    {
        KEY.state(server).claims.put(address + "#" + index, until);
    }

    public static void release(MinecraftServer server, String address, int index)
    {
        KEY.state(server).claims.remove(address + "#" + index);
    }

    /** Whether a drone has the rock at this game time. */
    public static boolean claimed(MinecraftServer server, String address, int index, long now)
    {
        var claims = KEY.state(server).claims;
        String key = address + "#" + index;
        var until = claims.get(key);
        if (until != null && until < now)
            claims.remove(key);
        return until != null && until >= now;
    }

    /** The standing rock whose surface is nearest {@code at}, if one is within {@code reach} and not {@code skipped}: its index in the region's instances. */
    public static OptionalInt nearest(MinecraftServer server, String address, Vec3 at, double reach, IntPredicate skipped)
    {
        var region = region(server, address);
        int best = -1;
        double bestDistance = reach;
        for (int index : region.standing)
        {
            if (skipped.test(index))
                continue;
            var rock = region.instances.get(index);
            double distance = rock.center().distanceTo(at) - rock.radius();
            if (distance <= bestDistance)
            {
                best = index;
                bestDistance = distance;
            }
        }
        return best < 0 ? OptionalInt.empty() : OptionalInt.of(best);
    }

    /** What the scanner says of a region's rocks: what they give, how many stand, and how fast they come back. */
    public static List<String> report(MinecraftServer server, String address)
    {
        var region = region(server, address);
        if (region.rocks == 0)
            return List.of("Rocks: none here");
        long seconds = BrokenRocks.interval(region.rocks) / 20;
        return List.of("Rocks here give " + kind(server, address).gives, region.standing.length + " of " + region.rocks + " rocks standing; the field grows back a rock every " + seconds + " seconds, and a broken rock stays gone at least a day");
    }

    private Rocks()
    {
    }
}
