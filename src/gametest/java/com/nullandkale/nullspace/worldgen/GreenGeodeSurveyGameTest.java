package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.SpaceMaterials;
import com.nullandkale.nullspace.gameplay.navigation.PlanetDimensions;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * What a player sees on landing: the green geodes within a server's default view distance (10 chunks each way, 441 chunks) of the landing site of
 * an airless planet of each difficulty score, counted in the generated terrain (docs/design/planet-farms.md#decisions). The rate itself is
 * {@link ScoreRarity}'s; this counts what the world makes of it, since a geode that cannot fit is not placed and one biome listing it twice would
 * double it.
 */
public final class GreenGeodeSurveyGameTest
{
    /** A server's default view distance, in chunks each way. */
    static final int VIEW = 10;

    record Count(String planet, int score, int geodes, int clusters)
    {}

    @GameTest(maxTicks = 24000)
    public void aPlayerLandingOnAnAirlessPlanetSeesTheGeodesItsScoreGives(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        // One airless planet of each score, the lowest first.
        var byScore = new TreeMap<Integer, ServerLevel>();
        for (var destination : LocalSpaces.destinations(server))
        {
            var key = PlanetSurfaces.dimension(server, destination.id());
            var level = key == null ? null : server.getLevel(key);
            if (level != null && PlanetSurfaces.vacuum(level) && PlanetDimensions.score(level) > 0)
                byScore.putIfAbsent(PlanetDimensions.score(level), level);
        }
        ctx.assertTrue(!byScore.isEmpty(), "The galaxy has an airless planet with a surface");
        var counts = new ArrayList<Count>();
        survey(ctx, new ArrayDeque<>(byScore.values()), counts);
    }

    private static void survey(GameTestHelper ctx, Deque<ServerLevel> planets, List<Count> counts)
    {
        if (planets.isEmpty())
        {
            var table = new StringBuilder("Green geodes within " + VIEW + " chunks of the landing site:");
            for (var count : counts)
                table.append("\n  ").append(count.planet()).append(" (score ").append(count.score()).append("): ").append(count.geodes()).append(" geodes, ").append(count.clusters()).append(" gem clusters; designed ").append(String.format(Locale.ROOT, "%.1f", ScoreRarity.chance(per(ctx.getLevel()), count.score()) * (2 * VIEW + 1) * (2 * VIEW + 1)));
            NullSpace.LOGGER.info(table.toString());
            // Each run has a new world seed, so the counts are chance: the bounds only catch a rate the world ignores. About half the geodes placed fit
            // (December 14: 41 counted where 64 were designed), so the count is checked over all the planets together, against what was designed.
            int seen = counts.stream().mapToInt(Count::geodes).sum();
            double designed = counts.stream().mapToDouble(c -> ScoreRarity.chance(per(ctx.getLevel()), c.score()) * (2 * VIEW + 1) * (2 * VIEW + 1)).sum();
            ctx.assertTrue(seen > 0, "The airless planets have geodes near their landing sites: " + table);
            ctx.assertTrue(seen <= designed * 1.5, "No more geodes than the rate gives: " + table);
            ctx.succeed();
            return;
        }
        var level = planets.poll();
        var site = PlanetSurfaces.landingSite(level);
        int cx = (site.getX() + 16) >> 4, cz = (site.getZ() + 16) >> 4;
        var area = new HullScan.Bounds(new BlockPos((cx - VIEW) << 4, level.getMinY(), (cz - VIEW) << 4), new BlockPos(((cx + VIEW) << 4) + 15, level.getMaxY(), ((cz + VIEW) << 4) + 15));
        TestWaits.loaded(ctx, level, area, () ->
        {
            counts.add(count(level, cx, cz));
            survey(ctx, planets, counts);
        });
    }

    /** The geodes in the view around chunk {@code cx}, {@code cz}: gem clusters near the surface, those within 6 blocks of each other one geode. */
    static Count count(ServerLevel level, int cx, int cz)
    {
        var clusters = new ArrayList<BlockPos>();
        var at = new BlockPos.MutableBlockPos();
        for (int x = (cx - VIEW) << 4; x < (cx + VIEW + 1) << 4; x++)
            for (int z = (cz - VIEW) << 4; z < (cz + VIEW + 1) << 4; z++)
            {
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                // A geode is placed 2 below the ocean floor and is at most about 12 across.
                for (int y = top - 16; y <= top + 2; y++)
                    if (level.getBlockState(at.set(x, y, z)).is(SpaceMaterials.GREEN_GEM_CLUSTER))
                        clusters.add(at.immutable());
            }
        int geodes = 0;
        var seen = new boolean[clusters.size()];
        for (int i = 0; i < clusters.size(); i++)
        {
            if (seen[i])
                continue;
            geodes++;
            var open = new ArrayDeque<Integer>(List.of(i));
            seen[i] = true;
            while (!open.isEmpty())
            {
                var a = clusters.get(open.poll());
                for (int j = 0; j < clusters.size(); j++)
                    if (!seen[j] && a.distManhattan(clusters.get(j)) <= 6)
                    {
                        seen[j] = true;
                        open.add(j);
                    }
            }
        }
        return new Count(level.dimension().identifier().getPath(), PlanetDimensions.score(level), geodes, clusters.size());
    }

    /** The geode's {@code per} in its placed feature: one chunk in {@code per / score}. */
    static int per(ServerLevel level)
    {
        var placed = level.registryAccess().lookupOrThrow(Registries.PLACED_FEATURE).getValueOrThrow(ResourceKey.create(Registries.PLACED_FEATURE, Identifier.parse("nullspace:green_geode")));
        return placed.placement().stream().filter(ScoreRarity.class::isInstance).map(m -> ((ScoreRarity) m).per()).findFirst().orElseThrow();
    }
}
