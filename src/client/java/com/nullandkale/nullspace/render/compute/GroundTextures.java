package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.gameplay.scene.GroundMaps;
import com.nullandkale.nullspace.model.space.GroundGrid;
import com.nullandkale.nullspace.render.compute.ComputeImages.Image;

import java.nio.FloatBuffer;
import java.util.*;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.Minecraft;
import net.minecraft.nbt.*;

import com.mojang.renderpearl.api.GpuFormat;
import org.lwjgl.system.MemoryUtil;

import static org.lwjgl.opengl.GL43C.*;

/**
 * The ground past the loaded terrain and the planets seen from space, on the GPU. The server sends the near levels around a player on
 * a planet and the map of each planet a view asks for ({@link GroundMaps}); this keeps them, colours them with {@link GroundPalette}
 * and binds them for the sky shaders: {@code GroundNear} (texture unit 8) stacks the near levels, {@code PlanetMaps} (unit 9) stacks
 * up to eight planet maps. Each texel holds linear albedo and the surface height in blocks.
 */
public final class GroundTextures
{
    private static final int S = GroundGrid.NEAR_SIZE, LEVELS = GroundGrid.NEAR_LEVELS, P = GroundGrid.PLANET_SIZE, MAPS = 8;
    static final int NEAR_UNIT = 8, PLANET_UNIT = 9;

    private static final class Planet
    {
        final CompoundTag data;
        int layer = -1;
        long used;

        Planet(CompoundTag data)
        {
            this.data = data;
        }
    }

    private static String nearDimension = "";
    private static final CompoundTag[] NEAR = new CompoundTag[LEVELS];
    private static boolean nearDirty;
    private static final Map<String, Planet> PLANETS = new HashMap<>();
    /** Body id to its surface dimension; empty when it has none. */
    private static final Map<String, String> BODIES = new HashMap<>();
    private static final Set<String> ASKED = new HashSet<>();
    private static final Planet[] LAYERS = new Planet[MAPS];
    private static Image near, planets;
    private static int sampler, uploadedPalette = -1;
    private static long frame, lastRecolour;
    private static CompoundTag namesSource;
    private static final Map<String, String> NAMES = new HashMap<>();

    /** A near level arrived (client thread). */
    public static void acceptNear(CompoundTag data)
    {
        int level = data.getIntOr("level", -1);
        if (level < 0 || level >= LEVELS || data.getIntArray("heights").map(a -> a.length).orElse(0) != S * S)
            return;
        String dimension = data.getStringOr("dimension", "");
        if (!dimension.equals(nearDimension))
        {
            Arrays.fill(NEAR, null);
            nearDimension = dimension;
        }
        NEAR[level] = data;
        nearDirty = true;
    }

    /** A planet map arrived (client thread). */
    public static void acceptPlanet(CompoundTag data)
    {
        String body = data.getStringOr("body", ""), dimension = data.getStringOr("dimension", "");
        if (!body.isEmpty())
            BODIES.put(body, dimension);
        if (dimension.isEmpty() || data.getByteArray("biomes").map(a -> a.length).orElse(0) != P * P)
            return;
        var old = PLANETS.get(dimension);
        var next = new Planet(data);
        if (old != null && old.layer >= 0)
        {
            next.layer = old.layer;
            LAYERS[old.layer] = next;
            next.used = -1;
        }
        PLANETS.put(dimension, next);
    }

    /** True once the finest two near levels, all that a player on the ground needs, are here for this world (the review test). */
    public static boolean ready(String dimension)
    {
        return dimension.equals(nearDimension) && NEAR[0] != null && NEAR[1] != null;
    }

    /** True when the ground was last coloured with the newest learned colours (the review test). */
    public static boolean learnedColoursDrawn()
    {
        return near != null && uploadedPalette == GroundPalette.version() && !nearDirty;
    }

    /** How many near levels, finest first, are here for this world (the review test). */
    public static int loadedLevels(String dimension)
    {
        int count = 0;
        while (dimension.equals(nearDimension) && count < LEVELS && NEAR[count] != null)
            count++;
        return count;
    }

    /** Asks for a world's planet map (the review test's orbit picture; in play only drawn planets ask). */
    public static void request(String dimension)
    {
        ask("dimension:" + dimension, "", "", dimension);
    }

    /** Draws a body with the map of a world this client already has (the review test's orbit picture). */
    public static void bodyMap(String body, String dimension)
    {
        BODIES.put(body, dimension);
    }

    /** A world's planet map as the shaders get it, albedo and height per texel, or null before it arrives (the review test). */
    static float[] planetColours(String dimension)
    {
        var planet = PLANETS.get(dimension);
        if (planet == null)
            return null;
        var buffer = FloatBuffer.allocate(P * P * 4);
        byte[] raw = planet.data.getByteArray("heights").orElse(new byte[P * P]);
        int[] heights = new int[P * P];
        for (int i = 0; i < heights.length; i++)
            heights[i] = (raw[i] & 255) * 2 - 64;
        colour(planet.data, P * P, heights, buffer);
        return buffer.array();
    }

    /** Share of dry cells and the median height in each near level and the planet map (the review test). */
    static String landStats(String dimension)
    {
        var out = new StringBuilder();
        for (int l = 0; l < LEVELS; l++)
            if (NEAR[l] != null)
                out.append("near").append(l).append(' ').append(stats(NEAR[l].getIntArray("heights").orElseThrow(), NEAR[l].getIntOr("sea", 63))).append("; ");
        var planet = PLANETS.get(dimension);
        if (planet != null)
        {
            byte[] raw = planet.data.getByteArray("heights").orElseThrow(), biomes = planet.data.getByteArray("biomes").orElseThrow();
            int count = 0;
            for (byte b : biomes)
                if (b != -1)
                    count++;
            int[] heights = new int[count];
            for (int i = 0, j = 0; i < raw.length; i++)
                if (biomes[i] != -1)
                    heights[j++] = (raw[i] & 255) * 2 - 64;
            out.append("planet ").append(stats(heights, planet.data.getIntOr("sea", 63)));
        }
        return out.toString();
    }

    private static String stats(int[] heights, int sea)
    {
        int dry = 0;
        for (int h : heights)
            if (h >= sea)
                dry++;
        int[] sorted = heights.clone();
        Arrays.sort(sorted);
        return String.format("dry %.0f%% median %d", 100. * dry / Math.max(1, heights.length), sorted.length == 0 ? 0 : sorted[sorted.length / 2]);
    }

    /** True once a body's map has been answered. */
    public static boolean answered(String body)
    {
        return BODIES.containsKey(body);
    }

    /** Forget the server's data (leaving a world). The textures stay for the next one. */
    public static void clear()
    {
        Arrays.fill(NEAR, null);
        nearDimension = "";
        nearDirty = true;
        PLANETS.clear();
        BODIES.clear();
        ASKED.clear();
        Arrays.fill(LAYERS, null);
        GroundPalette.clear();
    }

    /** Free the textures (the compute renderer is going away). */
    static void release()
    {
        if (near != null)
            near.close();
        if (planets != null)
            planets.close();
        near = null;
        planets = null;
        if (sampler != 0)
            glDeleteSamplers(sampler);
        sampler = 0;
        uploadedPalette = -1;
        Arrays.fill(LAYERS, null);
        for (var p : PLANETS.values())
            p.layer = -1;
        nearDirty = true;
    }

    private static void ask(String key, String body, String name, String dimension)
    {
        if (!ASKED.add(key) || !ClientPlayNetworking.canSend(GroundMaps.PlanetRequest.TYPE))
            return;
        ClientPlayNetworking.send(new GroundMaps.PlanetRequest(body, name, dimension));
    }

    /** Makes the textures; called where the compute renderer makes its own, outside any raw GL state scope. */
    static void allocate()
    {
        if (near != null)
            return;
        near = Image.make("Ground past the terrain", S, S * LEVELS, GpuFormat.RGBA16_FLOAT);
        planets = Image.make("Planet maps", P, P * MAPS, GpuFormat.RGBA16_FLOAT);
        sampler = glGenSamplers();
        glSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glSamplerParameteri(sampler, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        var empty = MemoryUtil.memCallocFloat(P * P * 4);
        try
        {
            upload(near, 0, S, S * LEVELS, empty);
            for (int layer = 0; layer < MAPS; layer++)
                upload(planets, layer * P, P, P, empty);
        }
        finally
        {
            MemoryUtil.memFree(empty);
        }
    }

    private static void upload(Image image, int y, int w, int h, FloatBuffer data)
    {
        int[] keys = {GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_UNPACK_SKIP_PIXELS, GL_UNPACK_SKIP_ROWS, GL_UNPACK_IMAGE_HEIGHT, GL_UNPACK_SKIP_IMAGES, GL_UNPACK_SWAP_BYTES, GL_UNPACK_LSB_FIRST};
        int[] old = new int[keys.length];
        for (int i = 0; i < keys.length; i++)
            old[i] = glGetInteger(keys[i]);
        int unpack = glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING);
        try (var state = new ComputeStateScope())
        {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            for (int key : keys)
                glPixelStorei(key, key == GL_UNPACK_ALIGNMENT ? 4 : 0);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, image.id());
            data.position(0).limit(w * h * 4);
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, y, w, h, GL_RGBA, GL_FLOAT, data);
        }
        finally
        {
            for (int i = 0; i < keys.length; i++)
                glPixelStorei(keys[i], old[i]);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
            data.clear();
        }
    }

    private static String[] palette(CompoundTag data)
    {
        var list = data.getListOrEmpty("palette");
        var out = new String[list.size()];
        for (int i = 0; i < out.length; i++)
            out[i] = list.getString(i).orElse("minecraft:plains");
        return out;
    }

    /** Fills {@code out} with albedo and height for {@code count} cells of a level or map. */
    private static void colour(CompoundTag data, int count, int[] heights, FloatBuffer out)
    {
        var names = palette(data);
        byte[] biomes = data.getByteArray("biomes").orElse(new byte[0]);
        int sea = data.getIntOr("sea", 63);
        byte fluid = data.getByteOr("fluid", GroundMaps.NONE);
        var land = new HashMap<Integer, float[]>();
        var wet = new HashMap<Integer, float[]>();
        float[] average = GroundPalette.average();
        float[] outside = average == null ? new float[]{.1f, .12f, .08f} : average;
        for (int i = 0; i < count; i++)
        {
            int index = biomes[i] & 255;
            float[] rgb;
            float height = heights[i];
            if (index >= names.length)
            {
                rgb = outside;
                height = sea;
            }
            else if (fluid != GroundMaps.NONE && heights[i] < sea)
            {
                rgb = wet.computeIfAbsent(index, k -> GroundPalette.fluid(names[k], fluid));
                height = sea;
            }
            else
                rgb = land.computeIfAbsent(index, k -> GroundPalette.land(names[k]));
            out.put(rgb[0]).put(rgb[1]).put(rgb[2]).put(height);
        }
    }

    private static void uploadNear()
    {
        var buffer = MemoryUtil.memAllocFloat(S * S * 4);
        try
        {
            for (int l = 0; l < LEVELS; l++)
            {
                var data = NEAR[l];
                buffer.clear();
                if (data == null)
                    for (int i = 0; i < S * S * 4; i++)
                        buffer.put(0);
                else
                    colour(data, S * S, data.getIntArray("heights").orElseThrow(), buffer);
                upload(near, l * S, S, S, buffer);
            }
        }
        finally
        {
            MemoryUtil.memFree(buffer);
        }
    }

    private static void uploadPlanet(Planet planet)
    {
        var buffer = MemoryUtil.memAllocFloat(P * P * 4);
        try
        {
            byte[] raw = planet.data.getByteArray("heights").orElse(new byte[P * P]);
            int[] heights = new int[P * P];
            for (int i = 0; i < heights.length; i++)
                heights[i] = (raw[i] & 255) * 2 - 64;
            colour(planet.data, P * P, heights, buffer);
            upload(planets, planet.layer * P, P, P, buffer);
        }
        finally
        {
            MemoryUtil.memFree(buffer);
        }
    }

    /** Gives a planet a layer, taking the one used longest ago, and uploads it. Returns the layer. */
    private static int layer(Planet planet)
    {
        if (planet.layer >= 0 && planet.used >= 0)
        {
            planet.used = frame;
            return planet.layer;
        }
        if (planet.layer < 0)
        {
            int best = 0;
            for (int i = 0; i < MAPS; i++)
            {
                if (LAYERS[i] == null)
                {
                    best = i;
                    break;
                }
                if (LAYERS[i].used < LAYERS[best].used)
                    best = i;
            }
            if (LAYERS[best] != null)
                LAYERS[best].layer = -1;
            LAYERS[best] = planet;
            planet.layer = best;
        }
        planet.used = frame;
        uploadPlanet(planet);
        return planet.layer;
    }

    private static String name(SpaceComputeRenderer o, String id)
    {
        var source = o.current.source;
        if (source != namesSource)
        {
            namesSource = source;
            NAMES.clear();
            for (var tag : source.getListOrEmpty("bodies"))
            {
                var body = (CompoundTag) tag;
                NAMES.put(body.getStringOr("id", ""), body.getStringOr("name", ""));
            }
        }
        return NAMES.getOrDefault(id, "");
    }

    /** Binds the ground for one compute pass. The view's ground frame comes from {@code SceneUpload.selectAtmosphere}. */
    static void bind(SpaceComputeRenderer o, ComputeProgram p)
    {
        if (near == null)
        {
            p.integer("HasGround", 0);
            p.integer("PlanetMapCount", 0);
            p.integer("GroundPlanetLayer", -1);
            return;
        }
        frame++;
        var mc = Minecraft.getInstance();
        // Learned colours shift as the player looks around; redraw at most every two seconds.
        if (uploadedPalette != GroundPalette.version() && System.nanoTime() - lastRecolour > 2_000_000_000L)
        {
            uploadedPalette = GroundPalette.version();
            lastRecolour = System.nanoTime();
            nearDirty = true;
            for (var planet : LAYERS)
                if (planet != null)
                    planet.used = -1;
        }
        if (nearDirty)
        {
            nearDirty = false;
            uploadNear();
        }
        String here = mc.level == null ? "" : mc.level.dimension().identifier().toString();
        int surfaceLayer = -1;
        // The near levels always reach the horizon within the build height, so this world's own map is never asked for here; it is
        // used past them only when the client already has it from drawing the planet.
        if (o.hasGround && !here.isEmpty())
        {
            var planet = PLANETS.get(here);
            if (planet != null)
                surfaceLayer = layer(planet);
        }
        // Planets and moons drawn in this view, coloured by their own world's map when they have one.
        int[] bodies = new int[MAPS], layers = new int[MAPS];
        int count = 0;
        if (o.current != null)
            for (int i = 0; i < o.current.bodies.size() && count < MAPS; i++)
            {
                var body = o.current.bodies.get(i);
                if (body.kind() != 1 && body.kind() != 2 || body.radius() < 100)
                    continue;
                String dimension = BODIES.get(body.id());
                if (dimension == null)
                {
                    // A map costs the server seconds of sampling, so only planets that look big enough to show it ask.
                    var at = body.at(o.currentTime - o.current.definition.epoch()).subtract(o.celestialEye);
                    if (body.radius() / Math.max(1, at.length()) > .03)
                        ask("body:" + body.id(), body.id(), name(o, body.id()), "");
                    continue;
                }
                var planet = dimension.isEmpty() ? null : PLANETS.get(dimension);
                if (planet == null)
                    continue;
                bodies[count] = i;
                layers[count] = layer(planet);
                count++;
            }
        o.texture(NEAR_UNIT, near.texture());
        glBindSampler(NEAR_UNIT, sampler);
        o.texture(PLANET_UNIT, planets.texture());
        glBindSampler(PLANET_UNIT, sampler);
        p.integer("GroundNear", NEAR_UNIT);
        p.integer("PlanetMaps", PLANET_UNIT);
        p.integer("PlanetMapCount", count);
        if (count > 0)
        {
            glUniform1iv(p.uniform("PlanetMapBody"), Arrays.copyOf(bodies, count));
            glUniform1iv(p.uniform("PlanetMapLayer"), Arrays.copyOf(layers, count));
        }
        p.integer("GroundPlanetLayer", surfaceLayer);
        p.integer("HasGround", o.hasGround ? 1 : 0);
        if (!o.hasGround)
            return;
        var eye = o.groundEye;
        float median = GroundPalette.groundHeight();
        double level = Float.isNaN(median) ? 64 : median;
        // The ground past the terrain sits at the height the terrain ends at, and never above the eye.
        double groundY = Math.min(level, eye.y - 1);
        glUniform3f(p.uniform("GroundCenter"), (float) o.groundCenter.x, (float) o.groundCenter.y, (float) o.groundCenter.z);
        p.scalar("GroundRadius", (float) (o.groundRadius + (groundY - 65) * o.groundScale));
        p.scalar("GroundScale", (float) o.groundScale);
        p.matrix("GroundRotation", o.groundRotation);
        // Well below the ground level (in a valley floor, a cave mouth or under the sea) the ground past the terrain is dark.
        p.scalar("GroundDark", (float) Math.clamp((level - 3 - eye.y) / 11, 0, 1));
        glUniform2f(p.uniform("GroundEye"), (float) eye.x, (float) eye.z);
        float[] fallback = GroundPalette.average();
        if (fallback == null)
            fallback = new float[]{.1f, .12f, .08f};
        glUniform4f(p.uniform("GroundFallback"), fallback[0], fallback[1], fallback[2], (float) level);
        boolean sameWorld = here.equals(nearDimension);
        float[] levels = new float[LEVELS * 4];
        int loaded = 0;
        for (int l = 0; l < LEVELS; l++)
        {
            var data = NEAR[l];
            if (!sameWorld || data == null)
                continue;
            levels[l * 4] = (float) (data.getIntOr("x", 0) - eye.x);
            levels[l * 4 + 1] = (float) (data.getIntOr("z", 0) - eye.z);
            levels[l * 4 + 2] = data.getIntOr("cell", GroundGrid.cell(l));
            levels[l * 4 + 3] = 1;
            loaded = l + 1;
        }
        p.integer("GroundLevels", loaded);
        glUniform4fv(p.uniform("GroundLevel"), levels);
    }

    private GroundTextures()
    {
    }
}
