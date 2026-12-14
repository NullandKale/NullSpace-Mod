package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.OperationKind;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.habs.HabSites;
import com.nullandkale.nullspace.gameplay.habs.NaturalHabs;
import com.nullandkale.nullspace.gameplay.navigation.JourneyService;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.worldgen.sites.VillagePorts;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.StructureTags;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Rarity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BuiltinStructureSets;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;

/**
 * The Pad Package (docs/design/procedural-generation.md#pad-package): found in station loot, never crafted. Used aboard a ship in orbit of a landable body,
 * it sets the ship's destination to the nearest free generated pad there, measured from the body's starter pad: a hab's pad on any planet, or on Terra a
 * village port too. A hab or port not built yet is built by the search, an operation that goes outward one site at a time. The package is taken when the
 * search starts and given back if it finds nothing; the search is saved on the ship, so a restart takes it up again.
 */
public final class PadPackages
{
    public static final Identifier ID = Identifier.parse("nullspace:pad_package");
    public static final Item ITEM = Registry.register(BuiltInRegistries.ITEM, ID, new PackageItem(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, ID)).stacksTo(16).rarity(Rarity.UNCOMMON)));
    /** The search on a ship's tag: who used the package, the body's region, and the next site to look at. */
    public static final String TAG = "padPackage";
    /** How far the search goes, in hab cells (768 blocks) or village regions (about 544) round the starter pad's. */
    static final int REACH = 4;

    /** Searches one ship's package; its subject and job are the ship's id. */
    public static final OperationKind<String> SEARCH = new OperationKind<>("pad-package", ServerContext.Phase.TERRAIN, 1)
    {
        @Override
        protected Step step(MinecraftServer server, Operation operation, String ship)
        {
            return PadPackages.step(server, operation, ship);
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var tag : WorldStore.get(server).ships())
                if (tag instanceof CompoundTag ship && ship.contains(TAG))
                    Operations.start(server, SEARCH, ship.getStringOr("id", ""), ship.getStringOr("id", ""));
        }
    };

    public static void initialize()
    {
        Operations.register(SEARCH);
    }

    private static final class PackageItem extends Item
    {
        PackageItem(Properties properties)
        {
            super(properties);
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand)
        {
            if (player instanceof ServerPlayer serverPlayer)
                serverPlayer.sendSystemMessage(Component.literal(PadPackages.use(serverPlayer, player.getItemInHand(hand))));
            return InteractionResult.SUCCESS;
        }
    }

    /** Starts a search from the ship the player is aboard, taking one package from {@code stack}; says what happened. */
    public static String use(ServerPlayer player, ItemStack stack)
    {
        return use(player.level(), player.blockPosition(), player.getUUID(), stack);
    }

    /** As {@link #use(ServerPlayer, ItemStack)}, for a player at {@code at} in {@code level}. */
    public static String use(ServerLevel level, BlockPos at, UUID player, ItemStack stack)
    {
        var server = level.getServer();
        var ship = level.dimension().equals(TravelService.SPACE) ? WorldStore.get(server).at(level, at) : null;
        if (ship == null || StationAccess.station(ship))
            return "Use the Pad Package aboard a ship in orbit.";
        String region = LocalSpaces.address(ship);
        if (PlanetSurfaces.dimension(server, region) == null)
            return "There is nothing here to land on. Use the Pad Package in orbit of a planet.";
        if (JourneyService.cruising(ship))
            return "Arrive before using the Pad Package.";
        if (ship.contains(TAG))
            return "This ship's Pad Package is already searching.";
        var search = new CompoundTag();
        search.putString("player", player.toString());
        search.putString("region", region);
        search.putInt("next", 0);
        String id = ship.getStringOr("id", "");
        WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(id), ShipRepository.Mutation.CONFIGURATION, candidate -> candidate.put(TAG, search));
        WorldStore.get(server).requestSave();
        stack.shrink(1);
        Operations.start(server, SEARCH, id, id);
        return "Pad Package activated: searching " + LocalSpaces.get(server, region).name() + " for " + sought(server.getLevel(PlanetSurfaces.dimension(server, region))) + " to land at.";
    }

    /** A generated pad's site: a hab's cell, or a village region's start chunk on Terra, and how far it is from the starter pad. */
    public record Site(boolean hab, int x, int z, double distance)
    {}

    /** The sites of a body nearest its starter pad first. */
    public static List<Site> sites(ServerLevel level)
    {
        var start = starter(level);
        var out = new ArrayList<Site>();
        int cellX = Math.floorDiv(start.getX(), HabSites.SPACING), cellZ = Math.floorDiv(start.getZ(), HabSites.SPACING);
        // Hab sites on a generated planet surface; a flat world has none.
        if (NaturalHabs.surface(level))
            for (int dx = -REACH; dx <= REACH; dx++)
                for (int dz = -REACH; dz <= REACH; dz++)
                {
                    var site = HabSites.site(level.getSeed(), cellX + dx, cellZ + dz);
                    out.add(new Site(true, cellX + dx, cellZ + dz, Math.hypot(site.x() - start.getX(), site.z() - start.getZ())));
                }
        if (level.dimension().equals(Level.OVERWORLD))
        {
            var villages = level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET).get(BuiltinStructureSets.VILLAGES);
            if (villages.isPresent() && villages.get().value().placement() instanceof RandomSpreadStructurePlacement spread)
            {
                long seed = level.getChunkSource().getGeneratorState().getLevelSeed();
                int gridX = Math.floorDiv(start.getX() >> 4, spread.spacing()), gridZ = Math.floorDiv(start.getZ() >> 4, spread.spacing());
                for (int dx = -REACH; dx <= REACH; dx++)
                    for (int dz = -REACH; dz <= REACH; dz++)
                    {
                        var chunk = spread.getPotentialStructureChunk(seed, (gridX + dx) * spread.spacing(), (gridZ + dz) * spread.spacing());
                        out.add(new Site(false, chunk.x(), chunk.z(), Math.hypot(chunk.getMiddleBlockX() - start.getX(), chunk.getMiddleBlockZ() - start.getZ())));
                    }
            }
        }
        out.sort(Comparator.comparingDouble(Site::distance));
        return out;
    }

    /** Where the body's starter pad is made: by Terra's spawn, by a planet's middle. Pads players register elsewhere do not move it. */
    static BlockPos starter(ServerLevel level)
    {
        return level.dimension().equals(Level.OVERWORLD) ? level.getRespawnData().pos() : BlockPos.ZERO;
    }

    private static OperationKind.Step step(MinecraftServer server, Operation operation, String id)
    {
        var ship = WorldStore.get(server).repository().find(id);
        if (ship == null || !ship.contains(TAG))
        {
            operation.failed(ship == null ? "the ship is gone" : "no search on the ship");
            return OperationKind.Step.FINISHED;
        }
        var search = ship.getCompoundOrEmpty(TAG);
        String region = search.getStringOr("region", "");
        var key = PlanetSurfaces.dimension(server, region);
        var level = key == null ? null : server.getLevel(key);
        if (level == null)
            return fail(server, operation, ship, "The Pad Package could not search this planet.");
        if (!ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()) || !LocalSpaces.address(ship).equals(region) || JourneyService.cruising(ship))
            return fail(server, operation, ship, "The ship left orbit, so the Pad Package stopped searching.");
        var sites = sites(level);
        int next = search.getIntOr("next", 0);
        if (next >= sites.size())
            return fail(server, operation, ship, "The Pad Package searched " + LocalSpaces.get(server, region).name() + " and found no free landing pad.");
        var site = sites.get(next);
        var pad = site.hab() ? hab(level, operation, site) : village(level, operation, site);
        if (pad == WAIT)
            return OperationKind.Step.PROGRESSED;
        // A village port's pad holds a crashed ship until someone clears it (owner, December 10): from orbit, the package does, for a ship that fits.
        boolean cleared = pad != null && !site.hab() && fits(pad, ship) && VillagePorts.clearWreck(level, pad.computer());
        if (pad == null || !free(server, pad, ship))
        {
            WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(id), ShipRepository.Mutation.CONFIGURATION, candidate -> candidate.getCompoundOrEmpty(TAG).putInt("next", next + 1));
            operation.running("looking at site " + (next + 2) + " of " + sites.size());
            return OperationKind.Step.PROGRESSED;
        }
        var destination = new ShipDestination(ShipDestination.Kind.PAD, pad.id(), BlockPos.ZERO, region, pad.name(), PadRegistry.state(server, pad).state().name());
        WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(id), ShipRepository.Mutation.CONFIGURATION, candidate ->
        {
            candidate.put("destination", destination.save());
            candidate.remove(TAG);
        });
        WorldStore.get(server).requestSave();
        // A hab's pad is already a wreck when it is found (playtest, December 7: the old wording said the landing would break it, and spoke of pad crews and
        // beacons that do not exist). The landing still wrecks a pad that was whole.
        tell(server, search, "Course set for " + pad.name() + "'s landing pad at " + (pad.bounds().minX() + pad.bounds().width() / 2) + ", " + (pad.bounds().minZ() + pad.bounds().depth() / 2) + "." + HabPads.hab(server, pad.id()).map(hab -> " The pad is wrecked: you will set down on what is left of it. A repair kit to mend it is " + (hab.getBooleanOr("padOnly", false) ? "on its ring beside the Pad Computer." : "just inside the hab's door.")).orElse("") + (cleared ? " A wrecked ship stood on the pad: the package cleared it from orbit." : ""));
        operation.done("destination " + pad.name());
        return OperationKind.Step.FINISHED;
    }

    /** Returned by a site's look when the search waits for it to be built. */
    private static final PadRegistry.Pad WAIT = new PadRegistry.Pad("", "", "", BlockPos.ZERO, new PadScanner.Pad(0, 0, 0, 0, 0));

    /** A hab cell's pad: the hab (or, in a world without habs, only its pad) planned and built if it is not yet, then the pad if it has one. */
    private static PadRegistry.Pad hab(ServerLevel level, Operation operation, Site site)
    {
        var server = level.getServer();
        // Where the world builds no habs (structures turned off), the site gets only its pad (owner, December 6).
        var record = NaturalHabs.consider(level, site.x(), site.z(), !NaturalHabs.builds(level));
        var build = NaturalHabs.begin(server, NaturalHabs.key(level, site.x(), site.z()));
        if (build.isPresent())
        {
            operation.await(build.get());
            clearing(server, operation, NaturalHabs.builds(level) ? "Found a hab. Locating its landing pad: stand by in orbit." : "Found a landing site. Locating its pad: stand by in orbit.");
            return WAIT;
        }
        return record.getStringOr("state", "").equals("built") ? PadRepository.get(server).id(record.getStringOr("pad", "")) : null;
    }

    /** A village region's port on Terra: the village found and its port built if it is chosen for one, then its pad. */
    private static PadRegistry.Pad village(ServerLevel level, Operation operation, Site site)
    {
        var start = new ChunkPos(site.x(), site.z());
        if (!VillagePorts.chosen(level.getSeed(), start))
            return null;
        var ports = WorldStore.get(level.getServer()).section("villagePorts");
        String key = Long.toString(start.pack());
        if (!ports.contains(key))
        {
            // Whether a village starts there depends on the biome: the chunk's structure starts say, without generating its terrain.
            var structures = level.registryAccess().lookupOrThrow(Registries.STRUCTURE);
            var chunk = level.getChunk(start.x(), start.z(), ChunkStatus.STRUCTURE_STARTS, true);
            var village = chunk.getAllStarts().entrySet().stream().filter(e -> e.getValue().isValid() && structures.wrapAsHolder(e.getKey()).is(StructureTags.VILLAGE)).findFirst();
            if (village.isEmpty())
                return null;
            operation.running("building a village port");
            VillagePorts.consider(level, start, village.get().getValue().getBoundingBox());
            clearing(level.getServer(), operation, "Found a village. Locating its port: stand by in orbit.");
            return WAIT;
        }
        var port = ports.getCompoundOrEmpty(key);
        if (!port.getStringOr("state", "").equals("built"))
            return null;
        var computer = BlockPos.of(port.getLongOr("computer", 0));
        String dimension = level.dimension().identifier().toString();
        return PadRegistry.read(level.getServer()).stream().filter(p -> p.dimension().equals(dimension) && p.computer().equals(computer)).findFirst().orElse(null);
    }

    /** A pad the ship can land on: not known to be held or blocked, and big enough for the ship. */
    static boolean free(MinecraftServer server, PadRegistry.Pad pad, CompoundTag ship)
    {
        var state = PadRegistry.state(server, pad).state();
        return (state == PadRegistry.State.READY || state == PadRegistry.State.UNKNOWN) && fits(pad, ship);
    }

    /** Whether the ship's footprint fits on the pad. */
    static boolean fits(PadRegistry.Pad pad, CompoundTag ship)
    {
        return ship.getIntOr("width", 32) <= pad.bounds().width() && ship.getIntOr("depth", 32) <= pad.bounds().depth();
    }

    private static OperationKind.Step fail(MinecraftServer server, Operation operation, CompoundTag ship, String why)
    {
        var search = ship.getCompoundOrEmpty(TAG).copy();
        WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(ship.getStringOr("id", "")), ShipRepository.Mutation.CONFIGURATION, candidate -> candidate.remove(TAG));
        WorldStore.get(server).requestSave();
        // The package is given back: to the player if they are here, else beside the ship's helm.
        var stack = new ItemStack(ITEM);
        var player = player(server, search);
        if (player != null)
        {
            player.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
        }
        else
        {
            var at = BlockPos.of(ship.getLongOr("controller", 0)).above();
            var space = server.getLevel(TravelService.SPACE);
            space.addFreshEntity(new ItemEntity(space, at.getX() + .5, at.getY() + .5, at.getZ() + .5, stack));
        }
        tell(server, search, why + " The package is given back.");
        operation.failed(why);
        return OperationKind.Step.FINISHED;
    }

    /**
     * Says once, the first time the search waits for a site to be built, what was found and why there is a wait, in the game's own terms (playtest, December 6:
     * "an in universe lore explanation, not a programmer explanation"). It says the package found the place and is locating its pad: there is nobody at a hab
     * to clear a pad, and a hab has one pad (playtest, December 7).
     */
    private static void clearing(MinecraftServer server, Operation operation, String found)
    {
        String id = operation.subject();
        var ship = WorldStore.get(server).repository().find(id);
        if (ship == null || ship.getCompoundOrEmpty(TAG).getBooleanOr("clearing", false))
            return;
        WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(id), ShipRepository.Mutation.CONFIGURATION, candidate -> candidate.getCompoundOrEmpty(TAG).putBoolean("clearing", true));
        tell(server, ship.getCompoundOrEmpty(TAG), found);
    }

    /** What the search looks for on a body, as {@link #sites} does: habs on a generated planet, village ports on Terra. */
    static String sought(ServerLevel level)
    {
        boolean habs = level != null && NaturalHabs.surface(level) && NaturalHabs.builds(level), villages = level != null && level.dimension().equals(Level.OVERWORLD);
        return habs && villages ? "a hab or a village" : habs ? "a hab" : villages ? "a village" : "a landing site";
    }

    private static ServerPlayer player(MinecraftServer server, CompoundTag search)
    {
        try
        {
            return server.getPlayerList().getPlayer(UUID.fromString(search.getStringOr("player", "")));
        }
        catch (IllegalArgumentException malformed)
        {
            return null;
        }
    }

    private static void tell(MinecraftServer server, CompoundTag search, String message)
    {
        var player = player(server, search);
        if (player != null)
            player.sendSystemMessage(Component.literal(message));
    }

    private PadPackages()
    {
    }
}
