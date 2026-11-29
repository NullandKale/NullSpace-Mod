package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.gameplay.navigation.PlanetDimensions;

import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementModifier;

import com.mojang.serialization.MapCodec;

/**
 * The harder a planet, the nearer the surface its ore lies. Added to the planets' copies of the vanilla ore features
 * ({@code data/nullspace/worldgen/placed_feature/ore_*.json} and the signature ores under {@code planet/}, written by
 * {@code scripts/art/generate_planet_surfaces.py}), it lifts each vein toward the surface by up to {@link #LIFT_PER_POINT} blocks per point of the
 * planet's difficulty score ({@link PlanetDimensions#score}), at most {@link #MOST_LIFT}. It never adds veins: a planet is richer through the
 * bigger veins of its signature ores ({@link SignatureOreFeature}). Terra and anything that is not a planet surface score 0 and keep vanilla ore.
 */
public record OreRichness() implements PlacementModifier
{
    public static final MapCodec<OreRichness> CODEC = MapCodec.unit(new OreRichness());

    /** The most blocks a vein may be lifted per point of score: half the 16 per distance band it used to be. */
    public static final int LIFT_PER_POINT = 8;

    /** The most any vein is lifted, whatever the score: half the old farthest band's 48. */
    public static final int MOST_LIFT = 24;

    /** How much bigger a signature vein is per point of score ({@link SignatureOreFeature}). */
    public static final double VEIN_PER_POINT = .25;

    /** The largest vein Minecraft's ore features allow. */
    public static final int MOST_VEIN = 64;

    /** A signature vein of {@code base} blocks on a planet with this score: a quarter bigger per point. */
    public static int veinSize(int base, int score)
    {
        return (int) Math.min(MOST_VEIN, Math.round(base * (1 + VEIN_PER_POINT * Math.max(0, score))));
    }

    /** Blocks kept between a lifted vein and the open sky. */
    private static final int COVER = 3;

    public static void initialize()
    {
        Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, Identifier.parse("nullspace:richness"), CODEC);
    }

    /** The most a vein is lifted on a planet with this score. */
    public static int lift(int score)
    {
        return Math.clamp((long) score * LIFT_PER_POINT, 0, MOST_LIFT);
    }

    /** Where a vein at height {@code y} moves to on a planet with this score, given the height of the surface above it. */
    public static int lifted(int score, int y, int surface, RandomSource random)
    {
        int lift = lift(score);
        if (lift == 0)
            return y;
        int ceiling = surface - COVER;
        return ceiling <= y ? y : Math.min(y + random.nextInt(lift + 1), ceiling);
    }

    @Override
    public void modify(PlacementContext context, RandomSource random, BlockPos origin, Consumer<BlockPos> output)
    {
        int score = PlanetDimensions.score(context.getLevel().getLevel());
        int surface = score == 0 ? origin.getY() : context.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, origin.getX(), origin.getZ());
        output.accept(new BlockPos(origin.getX(), lifted(score, origin.getY(), surface, random), origin.getZ()));
    }

    @Override
    public MapCodec<OreRichness> codec()
    {
        return CODEC;
    }
}
