package com.nullandkale.nullspace.gameplay.scene;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.GroundGrid;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.densityfunction.DensityFunction;
import net.minecraft.world.level.storage.LevelResource;

/**
 * The land past the loaded terrain, and whole planets seen from space, sampled from each world's own terrain noise without generating
 * a chunk ({@link GroundGrid}). A player on a planet's surface is sent the near levels around them as they move; a client drawing a
 * planet asks for that planet's map, which is sampled once per world on a background thread and kept in the save.
 * <p>
 * Each cell is the biome at the surface and the noise's estimate of the surface height (the same estimate aquifers use), and whether
 * the world's sea covers it. The client turns biomes into colours, so the colours match the blocks it already draws.
 */
public final class GroundMaps
{
    /** One near level: {@code dimension, level, cell, x, z} (its centre), {@code sea, fluid, palette, biomes, heights}. */
    public record Near(CompoundTag data) implements CustomPacketPayload
    {
        public static final Type<Near> TYPE = new Type<>(Identifier.parse("nullspace:ground_near"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Near> CODEC = StreamCodec.of((b, p) -> b.writeNbt(p.data), b -> new Near(b.readNbt()));

        @Override
        public Type<Near> type()
        {
            return TYPE;
        }
    }

    /** A client asks for the map of a body it draws, or (with a dimension) of the surface it stands on. */
    public record PlanetRequest(String body, String name, String dimension) implements CustomPacketPayload
    {

        public static final Type<PlanetRequest> TYPE = new Type<>(Identifier.parse("nullspace:planet_map_request"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlanetRequest> CODEC = StreamCodec.composite(ByteBufCodecs.stringUtf8(256), PlanetRequest::body, ByteBufCodecs.stringUtf8(256), PlanetRequest::name, ByteBufCodecs.stringUtf8(256), PlanetRequest::dimension, PlanetRequest::new);

        @Override
        public Type<PlanetRequest> type()
        {
            return TYPE;
        }
    }

    /** A planet map: {@code body} (as asked), {@code dimension} (empty when the body has no surface), {@code sea, fluid, palette, biomes, heights}. */
    public record PlanetMap(CompoundTag data) implements CustomPacketPayload
    {
        public static final Type<PlanetMap> TYPE = new Type<>(Identifier.parse("nullspace:planet_map"));
        public static final StreamCodec<RegistryFriendlyByteBuf, PlanetMap> CODEC = StreamCodec.of((b, p) -> b.writeNbt(p.data), b -> new PlanetMap(b.readNbt()));

        @Override
        public Type<PlanetMap> type()
        {
            return TYPE;
        }
    }

    /** Fluid covering cells below sea level. */
    public static final byte NONE = 0, WATER = 1, LAVA = 2, ICE = 3;
    /** Bumped when sampling changes, so saved maps are made again. */
    private static final int MAP_VERSION = 2;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable ->
    {
        var thread = new Thread(runnable, "NullSpace ground sampler");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final Map<UUID, Viewer> VIEWERS = new ConcurrentHashMap<>();
    private static final Map<String, CompoundTag> MAPS = new ConcurrentHashMap<>();
    private static final Map<String, List<Waiting>> PENDING = new HashMap<>();
    private static volatile long serverGeneration;

    private record Waiting(UUID player, String body)
    {}

    private static final class Viewer
    {
        String dimension = "";
        final int[] x = new int[GroundGrid.NEAR_LEVELS], z = new int[GroundGrid.NEAR_LEVELS];
        final boolean[] sent = new boolean[GroundGrid.NEAR_LEVELS], pending = new boolean[GroundGrid.NEAR_LEVELS];
        long generation;
    }

    /** Reads one world's terrain noise. Everything it holds is immutable or made per job, so it runs off the server thread. */
    static final class Sampler
    {
        final ServerLevel level;
        final BiomeResolver biomes;
        final DensityFunction surface;
        final int sea;
        final byte fluid;
        final List<String> palette = new ArrayList<>();
        final Map<String, Integer> indices = new HashMap<>();
        final List<Boolean> wet = new ArrayList<>();
        /**
         * True when the world makes its seas from ocean and river biomes, as Terra does. There the biome decides what is sea: the
         * surface height estimate reads a few blocks low, which would drown low coasts and plains.
         */
        final boolean biomeSeas;

        Sampler(ServerLevel level)
        {
            this.level = level;
            var chunks = level.getChunkSource();
            var generator = chunks.getGenerator();
            biomes = generator.getBiomeSource().createCachingResolver(chunks.randomState());
            sea = generator.getSeaLevel();
            biomeSeas = generator.getBiomeSource().possibleBiomes().stream().anyMatch(Sampler::sea);
            if (generator instanceof NoiseBasedChunkGenerator noise)
            {
                var settings = noise.generatorSettings().value();
                surface = settings.noiseRouter().chunkSurfaceLevel();
                var state = settings.defaultFluid();
                fluid = state.is(Blocks.WATER) ? WATER : state.is(Blocks.LAVA) ? LAVA : state.is(Blocks.ICE) || state.is(Blocks.PACKED_ICE) || state.is(Blocks.BLUE_ICE) ? ICE : NONE;
            }
            else
            {
                surface = null;
                fluid = NONE;
            }
        }

        /** The surface height estimate at a block column. */
        int height(int x, int z)
        {
            return estimate(level, surface, x, z);
        }

        static int estimate(ServerLevel level, DensityFunction surface, int x, int z)
        {
            var chunks = level.getChunkSource();
            if (surface == null)
                return chunks.getGenerator().getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, level, chunks.randomState()) - 1;
            return (int) Math.floor(chunks.randomState().sampleBlockValueUncached(surface, x, 0, z));
        }

        /**
         * Heights for a size x size grid, sampled at every other cell and filled in between: the height estimate is the costly part of
         * sampling, and the biome, sampled at every cell, carries the detail. Null when {@code stop} says the job is no longer wanted.
         */
        int[] heights(int size, java.util.function.IntBinaryOperator at, java.util.function.BooleanSupplier stop)
        {
            int coarse = size / 2 + 1;
            int[] samples = new int[coarse * coarse];
            for (int b = 0; b < coarse; b++)
            {
                if (stop.getAsBoolean())
                    return null;
                for (int a = 0; a < coarse; a++)
                    samples[b * coarse + a] = at.applyAsInt(Math.min(2 * a, size - 1), Math.min(2 * b, size - 1));
            }
            int[] out = new int[size * size];
            for (int j = 0; j < size; j++)
                for (int i = 0; i < size; i++)
                {
                    int a = i / 2, b = j / 2, a1 = Math.min(a + 1, coarse - 1), b1 = Math.min(b + 1, coarse - 1);
                    double fa = i % 2 * .5, fb = j % 2 * .5;
                    double top = samples[b * coarse + a] * (1 - fa) + samples[b * coarse + a1] * fa;
                    double bottom = samples[b1 * coarse + a] * (1 - fa) + samples[b1 * coarse + a1] * fa;
                    out[j * size + i] = (int) Math.round(top * (1 - fb) + bottom * fb);
                }
            return out;
        }

        /** True for an ocean or river biome. A planet biome is named after its planet first ({@code planet/ocean_mushroom_fields}). */
        static boolean sea(net.minecraft.core.Holder<net.minecraft.world.level.biome.Biome> holder)
        {
            if (holder.is(net.minecraft.tags.BiomeTags.IS_OCEAN) || holder.is(net.minecraft.tags.BiomeTags.IS_RIVER))
                return true;
            String path = holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
            if (path.startsWith("planet/"))
                path = path.substring(path.indexOf('_') + 1);
            return path.contains("ocean") || path.contains("river");
        }

        /** The palette index of the biome at the surface of a column (at least sea level, where a sea covers it). */
        int biome(int x, int y, int z)
        {
            var holder = biomes.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z));
            String id = holder.unwrapKey().map(k -> k.identifier().toString()).orElse("minecraft:plains");
            Integer index = indices.get(id);
            if (index == null)
            {
                if (palette.size() >= 255)
                    return 0;
                index = palette.size();
                palette.add(id);
                indices.put(id, index);
                wet.add(sea(holder));
            }
            return index;
        }

        /** A column's biome index and its height, below sea level exactly when the world's sea covers it. */
        int[] column(int x, int z, int y)
        {
            int index = biome(x, Math.max(y, sea), z);
            if (biomeSeas && fluid != NONE)
                y = wet.get(index) ? Math.min(y, sea - 2) : Math.max(y, sea);
            return new int[]{index, y};
        }

        ListTag paletteTag()
        {
            var list = new ListTag();
            for (String id : palette)
                list.add(StringTag.valueOf(id));
            return list;
        }

        CompoundTag near(int level, int cx, int cz, java.util.function.BooleanSupplier stop)
        {
            int size = GroundGrid.NEAR_SIZE;
            byte[] biomeCells = new byte[size * size];
            int[] heights = heights(size, (i, j) -> height((int) Math.floor(GroundGrid.cellCenter(level, cx, i)), (int) Math.floor(GroundGrid.cellCenter(level, cz, j))), stop);
            if (heights == null)
                return null;
            for (int j = 0; j < size; j++)
                for (int i = 0; i < size; i++)
                {
                    var cell = column((int) Math.floor(GroundGrid.cellCenter(level, cx, i)), (int) Math.floor(GroundGrid.cellCenter(level, cz, j)), heights[j * size + i]);
                    heights[j * size + i] = cell[1];
                    biomeCells[j * size + i] = (byte) cell[0];
                }
            var tag = new CompoundTag();
            tag.putString("dimension", this.level.dimension().identifier().toString());
            tag.putInt("level", level);
            tag.putInt("cell", GroundGrid.cell(level));
            tag.putInt("x", cx);
            tag.putInt("z", cz);
            tag.putInt("sea", sea);
            tag.putByte("fluid", fluid);
            tag.put("palette", paletteTag());
            tag.putByteArray("biomes", biomeCells);
            tag.putIntArray("heights", heights);
            return tag;
        }

        CompoundTag planet(java.util.function.BooleanSupplier stop)
        {
            int size = GroundGrid.PLANET_SIZE;
            byte[] biomeCells = new byte[size * size], heights = new byte[size * size];
            Arrays.fill(biomeCells, (byte) -1);
            int[] estimated = heights(size, (u, v) ->
            {
                var world = GroundGrid.planetWorld(u, v);
                return world == null ? sea : height((int) Math.floor(world[0]), (int) Math.floor(world[1]));
            }, stop);
            if (estimated == null)
                return null;
            for (int v = 0; v < size; v++)
                for (int u = 0; u < size; u++)
                {
                    var world = GroundGrid.planetWorld(u, v);
                    if (world == null)
                        continue;
                    var cell = column((int) Math.floor(world[0]), (int) Math.floor(world[1]), estimated[v * size + u]);
                    // Two blocks per step, rounded away from sea level so that sea stays under it and land at it stays dry.
                    heights[v * size + u] = (byte) Math.clamp(Math.floorDiv(cell[1] + 64 + (cell[1] >= sea ? 1 : 0), 2), 0, 255);
                    biomeCells[v * size + u] = (byte) cell[0];
                }
            var tag = new CompoundTag();
            tag.putInt("version", MAP_VERSION);
            tag.putString("dimension", level.dimension().identifier().toString());
            tag.putInt("size", size);
            tag.putInt("sea", sea);
            tag.putByte("fluid", fluid);
            tag.put("palette", paletteTag());
            tag.putByteArray("biomes", biomeCells);
            tag.putByteArray("heights", heights);
            return tag;
        }
    }

    public static void initialize()
    {
        PayloadTypeRegistry.clientboundPlay().register(Near.TYPE, Near.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PlanetMap.TYPE, PlanetMap.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(PlanetRequest.TYPE, PlanetRequest.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(PlanetRequest.TYPE, (packet, context) -> context.server().execute(() -> request(context.player(), packet)));
        ServerTickEvents.END_SERVER_TICK.register(server ->
        {
            if (server.getTickCount() % 10 != 0)
                return;
            for (var player : server.getPlayerList().getPlayers())
                if (ServerPlayNetworking.canSend(player, Near.TYPE))
                    update(player);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> VIEWERS.remove(handler.getPlayer().getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> clear());
    }

    private static void clear()
    {
        serverGeneration++;
        VIEWERS.clear();
        MAPS.clear();
        synchronized (PENDING)
        {
            PENDING.clear();
        }
    }

    /** True when a level is the surface of a planet, whose sky draws ground past the terrain. */
    public static boolean surface(Level level)
    {
        return PlanetSurfaces.address(level) != null;
    }

    private static void update(ServerPlayer player)
    {
        var viewer = VIEWERS.computeIfAbsent(player.getUUID(), id -> new Viewer());
        var level = player.level();
        String dimension = level.dimension().identifier().toString();
        if (!surface(level))
        {
            viewer.dimension = "";
            return;
        }
        if (!dimension.equals(viewer.dimension))
        {
            viewer.dimension = dimension;
            viewer.generation++;
            Arrays.fill(viewer.sent, false);
            Arrays.fill(viewer.pending, false);
        }
        // Only the levels the horizon reaches from the eye's height above the ground (or its sea).
        var generator = level.getChunkSource().getGenerator();
        DensityFunction surface = generator instanceof NoiseBasedChunkGenerator noise ? noise.generatorSettings().value().noiseRouter().chunkSurfaceLevel() : null;
        int ground = Math.max(Sampler.estimate(level, surface, player.getBlockX(), player.getBlockZ()), generator.getSeaLevel());
        int needed = GroundGrid.levelsNeeded(player.getEyeY() - ground);
        for (int l = 0; l < needed; l++)
        {
            int cx = GroundGrid.center(l, player.getX()), cz = GroundGrid.center(l, player.getZ());
            if (viewer.pending[l] || viewer.sent[l] && viewer.x[l] == cx && viewer.z[l] == cz)
                continue;
            viewer.pending[l] = true;
            int levelIndex = l;
            long generation = viewer.generation, server = serverGeneration;
            var id = player.getUUID();
            var minecraft = level.getServer();
            WORKER.execute(() ->
            {
                CompoundTag data;
                try
                {
                    // A job queued for a world that has since stopped, or a player who has left it, is dropped.
                    java.util.function.BooleanSupplier stop = () -> server != serverGeneration || VIEWERS.get(id) == null || VIEWERS.get(id).generation != generation;
                    data = stop.getAsBoolean() ? null : new Sampler(level).near(levelIndex, cx, cz, stop);
                }
                catch (RuntimeException failure)
                {
                    NullSpace.LOGGER.warn("Ground sampling failed in {}", dimension, failure);
                    data = null;
                }
                var result = data;
                minecraft.execute(() ->
                {
                    var current = VIEWERS.get(id);
                    if (server != serverGeneration || current == null || current.generation != generation)
                        return;
                    current.pending[levelIndex] = false;
                    var target = minecraft.getPlayerList().getPlayer(id);
                    if (result == null || target == null || !ServerPlayNetworking.canSend(target, Near.TYPE))
                        return;
                    current.sent[levelIndex] = true;
                    current.x[levelIndex] = cx;
                    current.z[levelIndex] = cz;
                    ServerPlayNetworking.send(target, new Near(result));
                });
            });
        }
    }

    /** The surface dimension of a scene body, or null when it has none. */
    static ResourceKey<Level> dimensionOf(MinecraftServer server, String body, String name)
    {
        try
        {
            if (body.startsWith("nullspace:"))
            {
                var key = PlanetSurfaces.dimension(server, body.substring("nullspace:".length()));
                if (key != null)
                    return key;
            }
        }
        catch (RuntimeException ignored)
        {
            // Not a zone id; the name may still match one.
        }
        if (!name.isEmpty())
            for (var destination : LocalSpaces.destinations(server))
                if (destination.name().equals(name))
                {
                    try
                    {
                        var key = PlanetSurfaces.dimension(server, destination.id());
                        if (key != null)
                            return key;
                    }
                    catch (RuntimeException ignored)
                    {
                        // A destination without a surface.
                    }
                }
        return null;
    }

    private static void request(ServerPlayer player, PlanetRequest packet)
    {
        var server = player.level().getServer();
        ServerLevel level = null;
        if (!packet.dimension().isEmpty())
        {
            var key = ResourceKey.create(Registries.DIMENSION, Identifier.parse(packet.dimension()));
            level = server.getLevel(key);
            if (level != null && !surface(level))
                level = null;
        }
        else
        {
            var key = dimensionOf(server, packet.body(), packet.name());
            if (key != null)
                level = server.getLevel(key);
        }
        if (level == null)
        {
            var none = new CompoundTag();
            none.putString("body", packet.body());
            none.putString("dimension", "");
            ServerPlayNetworking.send(player, new PlanetMap(none));
            return;
        }
        String dimension = level.dimension().identifier().toString();
        var ready = MAPS.get(dimension);
        if (ready != null)
        {
            send(player, packet.body(), ready);
            return;
        }
        synchronized (PENDING)
        {
            var waiting = PENDING.get(dimension);
            if (waiting != null)
            {
                waiting.add(new Waiting(player.getUUID(), packet.body()));
                return;
            }
            waiting = new ArrayList<>();
            waiting.add(new Waiting(player.getUUID(), packet.body()));
            PENDING.put(dimension, waiting);
        }
        var target = level;
        long generation = serverGeneration;
        var file = file(server, dimension);
        WORKER.execute(() ->
        {
            CompoundTag map = generation == serverGeneration ? load(file) : null;
            if (map == null && generation == serverGeneration)
            {
                long start = System.nanoTime();
                try
                {
                    map = new Sampler(target).planet(() -> generation != serverGeneration);
                    if (map != null)
                    {
                        save(file, map);
                        NullSpace.LOGGER.info("Sampled the planet map of {} in {} ms", dimension, (System.nanoTime() - start) / 1_000_000);
                    }
                }
                catch (RuntimeException failure)
                {
                    NullSpace.LOGGER.warn("Planet map sampling failed in {}", dimension, failure);
                    map = null;
                }
            }
            var result = map;
            server.execute(() ->
            {
                List<Waiting> waiting;
                synchronized (PENDING)
                {
                    waiting = PENDING.remove(dimension);
                }
                if (generation != serverGeneration || result == null || waiting == null)
                    return;
                MAPS.put(dimension, result);
                for (var w : waiting)
                {
                    var p = server.getPlayerList().getPlayer(w.player());
                    if (p != null)
                        send(p, w.body(), result);
                }
            });
        });
    }

    private static void send(ServerPlayer player, String body, CompoundTag map)
    {
        if (!ServerPlayNetworking.canSend(player, PlanetMap.TYPE))
            return;
        var tag = map.copy();
        tag.putString("body", body);
        ServerPlayNetworking.send(player, new PlanetMap(tag));
    }

    private static Path file(MinecraftServer server, String dimension)
    {
        return server.getWorldPath(LevelResource.ROOT).resolve("nullspace").resolve("planet_maps").resolve(dimension.replace(':', '_').replace('/', '_') + ".dat");
    }

    private static CompoundTag load(Path file)
    {
        try
        {
            if (!Files.exists(file))
                return null;
            var tag = NbtIo.readCompressed(file, NbtAccounter.create(16L * 1024 * 1024));
            return tag.getIntOr("version", 0) == MAP_VERSION && tag.getIntOr("size", 0) == GroundGrid.PLANET_SIZE ? tag : null;
        }
        catch (java.io.IOException | RuntimeException failure)
        {
            NullSpace.LOGGER.warn("Ignoring unreadable planet map {}", file, failure);
            return null;
        }
    }

    private static void save(Path file, CompoundTag map)
    {
        try
        {
            Files.createDirectories(file.getParent());
            NbtIo.writeCompressed(map, file);
        }
        catch (java.io.IOException failure)
        {
            NullSpace.LOGGER.warn("Cannot keep the planet map {}", file, failure);
        }
    }

    /** Samples a level's planet map now, on the calling thread (the review test's orbit picture). */
    public static CompoundTag planetNow(ServerLevel level)
    {
        return new Sampler(level).planet(() -> false);
    }

    /** Samples one near level now, on the calling thread. */
    public static CompoundTag nearNow(ServerLevel level, int index, double x, double z)
    {
        return new Sampler(level).near(index, GroundGrid.center(index, x), GroundGrid.center(index, z), () -> false);
    }

    private GroundMaps()
    {
    }
}
