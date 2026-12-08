package com.nullandkale.nullspace.content;

import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.BodyType;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.random.WeightedList;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.NetherFungusBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SaplingBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.VegetationBlock;
import net.minecraft.world.level.block.grower.TreeGrower;
import net.minecraft.world.level.block.sounds.AmbientLeavesBlockSoundPlayer;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * The alien plants of the airless worlds (docs/design/planet-resources.md, plants): vanilla plants recoloured, as our mobs are recoloured vanilla mobs.
 * Each airless type has a tree with its own logs, leaves and sapling (a huge fungus on a lava world), and two or three smaller plants. They grow without air,
 * but only on a world of their own type ({@link #atHome}); anywhere else they stay as they are, with air or without ({@code PlantAir}). Each drops what its
 * vanilla relative drops, with the alien block where the relative drops itself, except the food: the caps drop vanilla mushrooms and the bushes vanilla
 * sweet berries. The logs are in their relative's log tag, so they make its vanilla planks. Textures, models, loot, tags and worldgen are written by
 * {@code scripts/art/generate_alien_plants.py}.
 */
public final class AlienPlants
{
    /** A block that belongs to one airless type's world. */
    public interface Alien
    {
        BodyType home();
    }

    /** One airless type's plants, for the gallery and the tests: its tree's sapling (or fungus), log (or stem) and leaves (or wart), then its small plants. */
    public record Kind(BodyType home, String name, Block sapling, Block log, Block crown, Block bush, List<Block> small)
    {
        /** Every block of this type's plants. */
        public List<Block> blocks()
        {
            var out = new ArrayList<Block>(List.of(sapling, log, crown));
            if (bush != null)
                out.add(bush);
            out.addAll(small);
            return out;
        }
    }

    /** Every alien block, in registration order. Declared before the blocks, which add themselves as they register. */
    public static final List<Block> ALL = new ArrayList<>();

    private static final VoxelShape GRASS_SHAPE = Block.column(12.0, 0.0, 13.0);
    private static final VoxelShape BUSH_SHAPE = Block.column(12.0, 0.0, 13.0);
    private static final VoxelShape CAP_SHAPE = Block.column(6.0, 0.0, 6.0);
    private static final VoxelShape ROOTS_SHAPE = Block.column(12.0, 0.0, 13.0);
    private static final VoxelShape FUNGUS_SHAPE = Block.column(8.0, 0.0, 9.0);

    // Desert: rustwood, an acacia with rust-red leaves; a rust berry bush; the rust bramble, kin of the dead bush.
    public static final Block RUSTWOOD_LOG = log("rustwood_log", BodyType.DESERT, Blocks.ACACIA_LOG);
    public static final Block RUSTWOOD_LEAVES = leaves("rustwood_leaves", BodyType.DESERT, Blocks.ACACIA_LEAVES);
    public static final Block RUSTWOOD_SAPLING = sapling("rustwood_sapling", BodyType.DESERT, "rustwood_tree", Blocks.ACACIA_SAPLING);
    public static final Block RUST_BERRY_BUSH = bush("rust_berry_bush", BodyType.DESERT);
    public static final Block RUST_BRAMBLE = small("rust_bramble", BodyType.DESERT, Blocks.DEAD_BUSH, BUSH_SHAPE);

    // Ice: frostpine, a spruce with pale blue needles; a frost berry bush; the frost fern.
    public static final Block FROSTPINE_LOG = log("frostpine_log", BodyType.ICE, Blocks.SPRUCE_LOG);
    public static final Block FROSTPINE_LEAVES = leaves("frostpine_leaves", BodyType.ICE, Blocks.SPRUCE_LEAVES);
    public static final Block FROSTPINE_SAPLING = sapling("frostpine_sapling", BodyType.ICE, "frostpine_tree", Blocks.SPRUCE_SAPLING);
    public static final Block FROST_BERRY_BUSH = bush("frost_berry_bush", BodyType.ICE);
    public static final Block FROST_FERN = small("frost_fern", BodyType.ICE, Blocks.FERN, GRASS_SHAPE);

    // Lava: the cinder fungus, a huge fungus of charred stems and an ember wart; cinder roots; the ember cap and the ash cap, kin of the red and brown mushrooms.
    public static final Block CINDER_STEM = log("cinder_stem", BodyType.LAVA, Blocks.CRIMSON_STEM);
    public static final Block CINDER_WART_BLOCK = plain("cinder_wart_block", BodyType.LAVA, Blocks.NETHER_WART_BLOCK);
    public static final Block CINDER_FUNGUS = fungus("cinder_fungus", BodyType.LAVA);
    public static final Block CINDER_ROOTS = small("cinder_roots", BodyType.LAVA, Blocks.CRIMSON_ROOTS, ROOTS_SHAPE);
    public static final Block EMBER_CAP = small("ember_cap", BodyType.LAVA, Blocks.RED_MUSHROOM, CAP_SHAPE);
    public static final Block ASH_CAP = small("ash_cap", BodyType.LAVA, Blocks.BROWN_MUSHROOM, CAP_SHAPE);

    // Barren: ghostbirch, a birch with grey-violet leaves; a dusk berry bush; dusk grass.
    public static final Block GHOSTBIRCH_LOG = log("ghostbirch_log", BodyType.BARREN, Blocks.BIRCH_LOG);
    public static final Block GHOSTBIRCH_LEAVES = leaves("ghostbirch_leaves", BodyType.BARREN, Blocks.BIRCH_LEAVES);
    public static final Block GHOSTBIRCH_SAPLING = sapling("ghostbirch_sapling", BodyType.BARREN, "ghostbirch_tree", Blocks.BIRCH_SAPLING);
    public static final Block DUSK_BERRY_BUSH = bush("dusk_berry_bush", BodyType.BARREN);
    public static final Block DUSK_GRASS = small("dusk_grass", BodyType.BARREN, Blocks.SHORT_GRASS, GRASS_SHAPE);

    // Toxic: blightwood, an oak with sickly yellow-green leaves; the blight cap and the murk cap, kin of the red and brown mushrooms; blight grass.
    public static final Block BLIGHTWOOD_LOG = log("blightwood_log", BodyType.TOXIC, Blocks.OAK_LOG);
    public static final Block BLIGHTWOOD_LEAVES = leaves("blightwood_leaves", BodyType.TOXIC, Blocks.OAK_LEAVES);
    public static final Block BLIGHTWOOD_SAPLING = sapling("blightwood_sapling", BodyType.TOXIC, "blightwood_tree", Blocks.OAK_SAPLING);
    public static final Block BLIGHT_CAP = small("blight_cap", BodyType.TOXIC, Blocks.RED_MUSHROOM, CAP_SHAPE);
    public static final Block MURK_CAP = small("murk_cap", BodyType.TOXIC, Blocks.BROWN_MUSHROOM, CAP_SHAPE);
    public static final Block BLIGHT_GRASS = small("blight_grass", BodyType.TOXIC, Blocks.SHORT_GRASS, GRASS_SHAPE);

    /** Every airless type's plants, in the gallery's order. */
    public static final List<Kind> KINDS = List.of(new Kind(BodyType.DESERT, "Desert", RUSTWOOD_SAPLING, RUSTWOOD_LOG, RUSTWOOD_LEAVES, RUST_BERRY_BUSH, List.of(RUST_BRAMBLE)), new Kind(BodyType.ICE, "Ice", FROSTPINE_SAPLING, FROSTPINE_LOG, FROSTPINE_LEAVES, FROST_BERRY_BUSH, List.of(FROST_FERN)), new Kind(BodyType.LAVA, "Lava", CINDER_FUNGUS, CINDER_STEM, CINDER_WART_BLOCK, null, List.of(CINDER_ROOTS, EMBER_CAP, ASH_CAP)), new Kind(BodyType.BARREN, "Barren", GHOSTBIRCH_SAPLING, GHOSTBIRCH_LOG, GHOSTBIRCH_LEAVES, DUSK_BERRY_BUSH, List.of(DUSK_GRASS)), new Kind(BodyType.TOXIC, "Toxic", BLIGHTWOOD_SAPLING, BLIGHTWOOD_LOG, BLIGHTWOOD_LEAVES, null, List.of(BLIGHT_CAP, MURK_CAP, BLIGHT_GRASS)));

    /** The type of the body whose surface this is (Terra is an Ocean world), or null for space and anything that is no body's surface. */
    public static BodyType type(Level level)
    {
        if (level.getServer() == null)
            return null;
        String zone = PlanetSurfaces.address(level);
        if (zone == null)
            return null;
        return com.nullandkale.nullspace.gameplay.navigation.StarSystems.body(level.getServer(), zone).map(com.nullandkale.nullspace.model.galaxy.GalaxyPlan.Body::type).orElse(null);
    }

    /** True where an alien plant grows: on a world of its own type, with air or without. */
    public static boolean atHome(ServerLevel level, Alien plant)
    {
        return plant.home() == type(level);
    }

    /** The feature a sapling or fungus grows, written by the generation script under {@code worldgen/feature/alien/}. */
    public static ResourceKey<Feature> feature(String name)
    {
        return ResourceKey.create(Registries.FEATURE, Identifier.parse("nullspace:alien/" + name));
    }

    /** A plant stands on any solid top face: the airless worlds' ground is sand, snow, packed ice, basalt, gravel, stone and mud, not dirt. */
    static boolean ground(BlockState below, BlockGetter level, BlockPos pos)
    {
        return below.isFaceSturdy(level, pos, Direction.UP) && !below.is(BlockTags.LEAVES);
    }

    /** A log or stem, in its vanilla relative's log tag. */
    public static final class Log extends RotatedPillarBlock implements Alien
    {
        private final BodyType home;

        Log(BodyType home, Properties properties)
        {
            super(properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }
    }

    /** A block of the tree that does not grow: the cinder wart. */
    public static final class Plain extends Block implements Alien
    {
        private final BodyType home;

        Plain(BodyType home, Properties properties)
        {
            super(properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }
    }

    /** Leaves: they decay away from a log as vanilla leaves do, and drop the alien sapling. */
    public static final class Leaves extends LeavesBlock implements Alien
    {
        private final BodyType home;

        Leaves(BodyType home, Properties properties)
        {
            super(AmbientLeavesBlockSoundPlayer.noAmbientSound(), properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }
    }

    /** A sapling: it grows into its tree (light and room as vanilla's need), but only on its own world. */
    public static final class Sapling extends SaplingBlock implements Alien
    {
        private final BodyType home;

        Sapling(BodyType home, TreeGrower grower, Properties properties)
        {
            super(grower, properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos)
        {
            return ground(state, level, pos);
        }
    }

    /** A berry bush: it ripens and is picked as vanilla's is, giving vanilla sweet berries, but only ripens on its own world. */
    public static final class Bush extends SweetBerryBushBlock implements Alien
    {
        private final BodyType home;

        Bush(BodyType home, Properties properties)
        {
            super(properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos)
        {
            return ground(state, level, pos);
        }
    }

    /** The cinder fungus: bone meal grows it into a huge fungus on basalt, its world's floor, as vanilla's grows on its nylium. */
    public static final class Fungus extends NetherFungusBlock implements Alien
    {
        private final BodyType home;

        Fungus(BodyType home, Properties properties)
        {
            super(feature("cinder_fungus_planted"), Blocks.BASALT, BlockTags.NYLIUM, properties);
            this.home = home;
        }

        @Override
        public BodyType home()
        {
            return home;
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context)
        {
            return FUNGUS_SHAPE;
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos)
        {
            return ground(state, level, pos);
        }
    }

    /** Grass, a fern, a bramble, roots or a cap: ground cover that does not grow or spread. */
    public static final class Small extends VegetationBlock implements Alien
    {
        private final BodyType home;
        private final VoxelShape shape;

        Small(BodyType home, VoxelShape shape, Properties properties)
        {
            super(properties);
            this.home = home;
            this.shape = shape;
        }

        @Override
        public BodyType home()
        {
            return home;
        }

        @Override
        protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context)
        {
            return shape;
        }

        @Override
        protected boolean mayPlaceOn(BlockState state, BlockGetter level, BlockPos pos)
        {
            return ground(state, level, pos);
        }
    }

    private static ResourceKey<Block> key(String name)
    {
        return ResourceKey.create(Registries.BLOCK, Identifier.parse("nullspace:" + name));
    }

    /** Registers a block with an item; {@code make} builds it from vanilla {@code like}'s properties under its own id. */
    private static Block register(String name, Block like, Function<BlockBehaviour.Properties, Block> make, boolean item)
    {
        var id = Identifier.parse("nullspace:" + name);
        var block = Registry.register(BuiltInRegistries.BLOCK, id, make.apply(BlockBehaviour.Properties.ofFullCopy(like).setId(key(name))));
        if (item)
            Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
        ALL.add(block);
        return block;
    }

    private static Block log(String name, BodyType home, Block like)
    {
        return register(name, like, p -> new Log(home, p), true);
    }

    private static Block plain(String name, BodyType home, Block like)
    {
        return register(name, like, p -> new Plain(home, p), true);
    }

    private static Block leaves(String name, BodyType home, Block like)
    {
        return register(name, like, p -> new Leaves(home, p), true);
    }

    private static Block sapling(String name, BodyType home, String tree, Block like)
    {
        var grown = feature(tree);
        var grower = new TreeGrower("nullspace_" + tree, WeightedList.of(grown), WeightedList.of(), WeightedList.of(grown), grown);
        return register(name, like, p -> new Sapling(home, grower, p), true);
    }

    /** A bush has no item of its own, as vanilla's has none: its berries are vanilla sweet berries, which plant a vanilla bush. */
    private static Block bush(String name, BodyType home)
    {
        return register(name, Blocks.SWEET_BERRY_BUSH, p -> new Bush(home, p), false);
    }

    private static Block fungus(String name, BodyType home)
    {
        return register(name, Blocks.CRIMSON_FUNGUS, p -> new Fungus(home, p), true);
    }

    private static Block small(String name, BodyType home, Block like, VoxelShape shape)
    {
        return register(name, like, p -> new Small(home, shape, p), true);
    }

    public static void initialize()
    {
    }

    private AlienPlants()
    {
    }
}
