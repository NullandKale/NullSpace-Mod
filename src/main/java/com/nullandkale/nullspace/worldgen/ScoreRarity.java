package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.gameplay.navigation.PlanetDimensions;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.placement.PlacementContext;
import net.minecraft.world.level.levelgen.placement.PlacementFilter;

import com.mojang.serialization.MapCodec;

/**
 * Vanilla's rarity filter with a chance that grows with the planet's difficulty score ({@link PlanetDimensions#score}): a feature is placed in one chunk in
 * {@code per / score}, so a planet twice as hard has it twice as often, and Terra and anything else that scores 0 never has it. The green geode uses it
 * ({@code data/nullspace/worldgen/placed_feature/green_geode.json}) at one chunk in 192 / score: one in 96 on Luna and Ares, one in 24 at score 8, so gems
 * come mostly from far trips (docs/design/planet-farms.md#decisions).
 */
public record ScoreRarity(int per) implements PlacementFilter
{
    public static final MapCodec<ScoreRarity> CODEC = ExtraCodecs.POSITIVE_INT.fieldOf("per").xmap(ScoreRarity::new, ScoreRarity::per);

    public static void initialize()
    {
        Registry.register(BuiltInRegistries.PLACEMENT_MODIFIER_TYPE, Identifier.parse("nullspace:score_rarity"), CODEC);
    }

    /** The chance a chunk has the feature on a planet with this score: {@code score / per}, at most every chunk, and none at score 0. */
    public static float chance(int per, int score)
    {
        return score <= 0 ? 0F : Math.min(1F, (float) score / per);
    }

    @Override
    public boolean shouldPlace(PlacementContext context, RandomSource random, BlockPos origin)
    {
        return random.nextFloat() < chance(per, PlanetDimensions.score(context.getLevel().getLevel()));
    }

    @Override
    public MapCodec<ScoreRarity> codec()
    {
        return CODEC;
    }
}
