package com.nullandkale.nullspace.worldgen;

import com.nullandkale.nullspace.gameplay.navigation.PlanetDimensions;

import java.util.stream.Stream;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.AbstractOreFeature;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.OreFeature;
import net.minecraft.world.level.levelgen.feature.ScatteredOreFeature;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

/**
 * A planet's signature ore (docs/design/planet-resources.md, signature ores): a vanilla ore vein grown by the planet's difficulty score, a quarter
 * bigger per point ({@link OreRichness#veinSize}), so a harder planet has bigger veins of the ores it is known for while the number of veins stays Terra's. The
 * score comes from {@link PlanetDimensions#score}, set at world load, because every planet of a type shares this feature. Written into the planet
 * biomes by {@code scripts/art/generate_planet_surfaces.py} as {@code nullspace:signature/<ore>}.
 */
public record SignatureOreFeature(Holder<Feature> ore) implements Feature
{
    public static final MapCodec<SignatureOreFeature> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(Feature.CODEC.fieldOf("ore").forGetter(SignatureOreFeature::ore)).apply(i, SignatureOreFeature::new));

    public static void initialize()
    {
        Registry.register(BuiltInRegistries.FEATURE_TYPE, Identifier.parse("nullspace:signature_ore"), CODEC);
    }

    @Override
    public MapCodec<SignatureOreFeature> codec()
    {
        return CODEC;
    }

    @Override
    public Stream<Holder<Feature>> getSubFeatures()
    {
        return Stream.of(ore);
    }

    @Override
    public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin)
    {
        if (!(ore.value() instanceof AbstractOreFeature vein))
            return ore.value().place(level, generator, random, origin);
        int size = OreRichness.veinSize(vein.size(), PlanetDimensions.score(level.getLevel()));
        Feature grown = vein instanceof ScatteredOreFeature ? new ScatteredOreFeature(vein.targetStates(), size, vein.discardChanceOnAirExposure()) : new OreFeature(vein.targetStates(), size, vein.discardChanceOnAirExposure());
        return grown.place(level, generator, random, origin);
    }
}
