package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.core.mixin.client.SpriteImageAccessor;
import com.nullandkale.nullspace.gameplay.scene.GroundMaps;

import java.util.*;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.resources.model.geometry.BakedQuad;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Colours for the ground past the loaded terrain ({@link GroundTextures}). A biome's colour is learned from the top blocks of the
 * terrain the client already has: each block's own top-face texture, averaged the way mipmaps average far terrain and tinted the way
 * the world tints it, so the land past the edge matches the land before it. A biome not seen yet gets the texture of the block its
 * name suggests (sand, snow, stone, grass or leaves under its own tint). Also tracks the typical ground height near the edge of the
 * loaded terrain, where the ground past it must sit.
 */
public final class GroundPalette
{
    /** Linear r, g, b and how many samples the average holds. */
    private static final Map<String, double[]> LEARNED = new HashMap<>();
    private static final Map<String, float[]> GUESSED = new HashMap<>();
    /** Per block state: the linear colour of its top face untinted, its tint layer (or -1), and 1 when it has a real top face. */
    private static final Map<BlockState, float[]> FACES = new HashMap<>();
    private static Object models;
    private static final Random RANDOM = new Random(17);
    private static final int[] HEIGHTS = new int[96];
    private static int heightCount, heightNext, version;
    private static String dimension = "";
    private static float median = Float.NaN;

    /** Changes when a learned colour has moved enough to redraw the ground. */
    public static int version()
    {
        return version;
    }

    /** True once the ring of ground heights near the edge of the loaded terrain is full: the height the ground past it sits at is known. */
    public static boolean heightsKnown()
    {
        return heightCount == HEIGHTS.length;
    }

    public static void clear()
    {
        LEARNED.clear();
        GUESSED.clear();
        FACES.clear();
        heightCount = 0;
        heightNext = 0;
        median = Float.NaN;
        dimension = "";
        version++;
    }

    /** The typical ground height near the edge of the loaded terrain, or NaN before any is seen. */
    public static float groundHeight()
    {
        return median;
    }

    private static float linear(int channel)
    {
        return (float) Math.pow(Math.clamp(channel, 0, 255) / 255.0, 2.2);
    }

    private static float[] linear(int rgb, double scale)
    {
        return new float[]{(float) (linear(rgb >> 16 & 255) * scale), (float) (linear(rgb >> 8 & 255) * scale), (float) (linear(rgb & 255) * scale)};
    }

    /**
     * A block's top face as Minecraft draws it from afar: its texture averaged in the texture's own values (as mipmaps average far
     * terrain), then made linear; the see-through gaps of leaves and the like count as the shade beneath them. Untinted.
     */
    static float[] face(BlockState state)
    {
        var set = Minecraft.getInstance().getModelManager().getBlockStateModelSet();
        if (set != models)
        {
            models = set;
            FACES.clear();
            GUESSED.clear();
        }
        return FACES.computeIfAbsent(state, key ->
        {
            var parts = new ArrayList<BlockStateModelPart>();
            set.get(key).collectParts(RandomSource.create(42), parts);
            BakedQuad quad = null;
            boolean top = false;
            for (var part : parts)
                for (var q : part.getQuads(Direction.UP))
                    if (quad == null)
                    {
                        quad = q;
                        top = true;
                    }
            for (var part : parts)
                for (var q : part.getQuads(null))
                    if (quad == null)
                        quad = q;
            var sprite = quad != null ? quad.materialInfo().sprite() : parts.isEmpty() ? null : parts.getFirst().particleMaterial().sprite();
            if (sprite == null)
                return null;
            var image = ((SpriteImageAccessor) sprite.contents()).nullspace$image();
            int w = Math.min(sprite.contents().width(), image.getWidth()), h = Math.min(sprite.contents().height(), image.getHeight());
            double r = 0, g = 0, b = 0, cover = 0;
            for (int y = 0; y < h; y++)
                for (int x = 0; x < w; x++)
                {
                    int argb = image.getPixel(x, y);
                    double a = (argb >>> 24) / 255.0;
                    r += (argb >> 16 & 255) * a;
                    g += (argb >> 8 & 255) * a;
                    b += (argb & 255) * a;
                    cover += a;
                }
            if (cover <= 0)
                return null;
            double coverage = cover / Math.max(1, w * h), keep = coverage + (1 - coverage) * .25;
            return new float[]{(float) (linear((int) Math.round(r / cover)) * keep), (float) (linear((int) Math.round(g / cover)) * keep), (float) (linear((int) Math.round(b / cover)) * keep), quad == null ? -1 : quad.materialInfo().tintIndex(), top ? 1 : 0};
        });
    }

    /**
     * The colour of a block's top face under a tint, an sRGB colour with its alpha byte (so usually negative). -1, opaque white, is no
     * tint, which changes nothing anyway.
     */
    private static float[] tinted(float[] face, int tint)
    {
        if (face == null)
            return null;
        if (face[3] < 0 || tint == -1)
            return new float[]{face[0], face[1], face[2]};
        return new float[]{face[0] * linear(tint >> 16 & 255), face[1] * linear(tint >> 8 & 255), face[2] * linear(tint & 255)};
    }

    private static float[] block(BlockState state, int tint, int fallback)
    {
        var colour = tinted(face(state), tint);
        return colour != null ? colour : linear(fallback, .5);
    }

    private static float[] mix(float[] a, float[] b)
    {
        return new float[]{(a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2};
    }

    private static Biome biome(String id)
    {
        var level = Minecraft.getInstance().level;
        if (level == null)
            return null;
        try
        {
            return level.registryAccess().lookupOrThrow(Registries.BIOME).getValue(Identifier.parse(id));
        }
        catch (RuntimeException unknown)
        {
            return null;
        }
    }

    /**
     * A colour from the biome's name and its own colours, for a biome the player has not seen yet. Worked out first and stored after: working it out reads
     * block faces, which empties this cache when the block models have changed, and a map cannot be emptied in the middle of its own computeIfAbsent (it
     * crashed the first frame that drew a planet's ground, the live session of November 27).
     */
    private static float[] guess(String id)
    {
        var known = GUESSED.get(id);
        if (known != null)
            return known;
        var guessed = guessed(id);
        GUESSED.put(id, guessed);
        return guessed;
    }

    private static float[] guessed(String key)
    {
        {
            String name = key.substring(key.indexOf(':') + 1);
            var biome = biome(key);
            int grass = biome == null ? 0x79c05a : biome.getGrassColor(0, 0), foliage = biome == null ? 0x59ae30 : biome.getFoliageColor();
            if (name.contains("badlands") || name.contains("mesa"))
                return mix(block(Blocks.TERRACOTTA.defaultBlockState(), -1, 0x985e43), block(Blocks.RED_SAND.defaultBlockState(), -1, 0xbe6621));
            if (name.contains("desert") || name.contains("beach") || name.contains("dune") || name.contains("sand"))
                return block(Blocks.SAND.defaultBlockState(), -1, 0xdbcfa3);
            if (name.contains("snow") || name.contains("frozen") || name.contains("ice") || name.contains("peaks") || name.contains("glacier") || name.contains("tundra"))
                return block(Blocks.SNOW_BLOCK.defaultBlockState(), -1, 0xf0fafa);
            if (name.contains("soul"))
                return block(Blocks.SOUL_SAND.defaultBlockState(), -1, 0x513e32);
            if (name.contains("basalt") || name.contains("lava") || name.contains("volcan") || name.contains("ash"))
                return block(Blocks.BASALT.defaultBlockState(), -1, 0x4a4a50);
            if (name.contains("mushroom"))
                return block(Blocks.MYCELIUM.defaultBlockState(), -1, 0x6f6265);
            if (name.contains("stony") || name.contains("stone") || name.contains("barren") || name.contains("shore") || name.contains("gravel") || name.contains("dripstone"))
                return block(Blocks.STONE.defaultBlockState(), -1, 0x7d7d7d);
            if (name.contains("ocean") || name.contains("river"))
                return fluid(key, GroundMaps.WATER);
            if (name.contains("jungle") || name.contains("forest") || name.contains("taiga") || name.contains("grove") || name.contains("wood") || name.contains("swamp"))
                return block(Blocks.OAK_LEAVES.defaultBlockState(), foliage, foliage);
            return block(Blocks.GRASS_BLOCK.defaultBlockState(), grass, grass);
        }
    }

    /** The linear albedo of a biome's dry ground. */
    public static float[] land(String id)
    {
        var guess = guess(id);
        var learned = LEARNED.get(id);
        if (learned == null)
            return guess;
        double w = Math.min(1, learned[3] / 12);
        return new float[]{(float) (guess[0] + (learned[0] - guess[0]) * w), (float) (guess[1] + (learned[1] - guess[1]) * w), (float) (guess[2] + (learned[2] - guess[2]) * w)};
    }

    /** The linear albedo of a sea of {@code fluid} ({@link GroundMaps#WATER} and the rest) in a biome. */
    public static float[] fluid(String id, byte fluid)
    {
        if (fluid == GroundMaps.LAVA)
            return linear(0xe0601a, 1);
        if (fluid == GroundMaps.ICE)
            return block(Blocks.PACKED_ICE.defaultBlockState(), -1, 0x8db4fe);
        var biome = biome(id);
        // Water seen from far above is darker than its tint: it shows the depths and the sky's reflection is small.
        return linear(biome == null ? 0x3f76e4 : biome.getWaterColor(), .32);
    }

    /** The average colour of everything learned so far, for ground no map covers yet; null before anything is seen. */
    public static float[] average()
    {
        double r = 0, g = 0, b = 0, n = 0;
        for (var v : LEARNED.values())
        {
            r += v[0] * v[3];
            g += v[1] * v[3];
            b += v[2] * v[3];
            n += v[3];
        }
        return n <= 0 ? null : new float[]{(float) (r / n), (float) (g / n), (float) (b / n)};
    }

    private static void learn(String id, float[] rgb)
    {
        var v = LEARNED.computeIfAbsent(id, k -> new double[4]);
        double n = Math.min(v[3], 200);
        double[] old = {v[0], v[1], v[2]};
        for (int i = 0; i < 3; i++)
            v[i] = (v[i] * n + rgb[i]) / (n + 1);
        v[3] = n + 1;
        // Redraw the ground when a biome's colour is new or has moved by a noticeable step.
        double moved = Math.abs(old[0] - v[0]) + Math.abs(old[1] - v[1]) + Math.abs(old[2] - v[2]);
        if (v[3] == 1 || v[3] == 12 || moved > .01)
            version++;
    }

    /** Looks at a few columns of loaded terrain. Called every client tick. */
    public static void tick(Minecraft mc)
    {
        var level = mc.level;
        if (level == null || mc.player == null || level.getGameTime() % 5 != 0)
            return;
        String here = level.dimension().identifier().toString();
        if (!here.equals(dimension))
        {
            dimension = here;
            heightCount = 0;
            heightNext = 0;
            median = Float.NaN;
        }
        int radius = Math.max(32, mc.options.renderDistance().get() * 16 - 16);
        var colors = mc.getBlockColors();
        for (int i = 0; i < 16; i++)
        {
            double angle = RANDOM.nextDouble() * Math.PI * 2;
            // Colours anywhere in the loaded terrain; heights from its outer half, where it meets the ground past it.
            boolean outer = i % 2 == 0;
            double reach = outer ? radius * (.55 + .4 * RANDOM.nextDouble()) : radius * Math.sqrt(RANDOM.nextDouble());
            int x = (int) Math.floor(mc.player.getX() + Math.cos(angle) * reach), z = (int) Math.floor(mc.player.getZ() + Math.sin(angle) * reach);
            if (!level.hasChunk(x >> 4, z >> 4))
                continue;
            // Colour from whatever is on top; height from the ground, under the trees.
            int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z) - 1, ground = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
            if (top <= level.getMinY())
                continue;
            if (outer)
            {
                HEIGHTS[heightNext] = ground;
                heightNext = (heightNext + 1) % HEIGHTS.length;
                heightCount = Math.min(HEIGHTS.length, heightCount + 1);
            }
            var pos = new BlockPos(x, top, z);
            var state = level.getBlockState(pos);
            if (state.isAir() || !state.getFluidState().isEmpty())
                continue;
            // A plant has no top face: from far above the ground under it shows.
            var face = face(state);
            if (face != null && face[4] < .5 && !level.getBlockState(pos.below()).isAir())
            {
                pos = pos.below();
                state = level.getBlockState(pos);
                face = face(state);
            }
            String biome = level.getBiome(pos).unwrapKey().map(k -> k.identifier().toString()).orElse(null);
            if (biome == null || face == null)
                continue;
            int tint = -1;
            if (face[3] >= 0)
            {
                var source = colors.getTintSource(state, (int) face[3]);
                if (source != null)
                    tint = source.colorInWorld(state, level, pos);
            }
            learn(biome, tinted(face, tint));
        }
        if (heightCount >= 8)
        {
            int[] sorted = Arrays.copyOf(HEIGHTS, heightCount);
            Arrays.sort(sorted);
            median = sorted[sorted.length / 2] + 1;
        }
    }

    private GroundPalette()
    {
    }
}
