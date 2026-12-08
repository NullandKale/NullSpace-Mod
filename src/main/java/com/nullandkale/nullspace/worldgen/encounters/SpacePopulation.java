package com.nullandkale.nullspace.worldgen.encounters;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.JourneyService;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationBuilds;
import com.nullandkale.nullspace.gameplay.station.StationSpace;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.docking.DockingMotion;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;
import com.nullandkale.nullspace.worldgen.stations.StationBlueprint;
import com.nullandkale.nullspace.worldgen.stations.StationPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationStructure;

import java.util.*;

import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

/** Persistent orbital population. Menus only discover places; they never create them. */
public final class SpacePopulation
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Boolean> SYSTEM = com.nullandkale.nullspace.core.systems.ServerSystem.lifecycle("space-population");

    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<String, Integer>> RETRY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("population-retries", server -> new java.util.HashMap<>()));
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<String, java.util.concurrent.CompletableFuture<StationBlueprint.Plan>>> PLANNED = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.<Map<String, java.util.concurrent.CompletableFuture<StationBlueprint.Plan>>>holding("population-plans", server -> new java.util.HashMap<>())).workers(2, Thread.MIN_PRIORITY, com.nullandkale.nullspace.core.systems.ServerSystem.Shutdown.CANCEL);

    public static void initialize()
    {
        SYSTEM.ticking(ServerContext.Phase.TRAVEL, SpacePopulation::tick).every(20);
        com.nullandkale.nullspace.core.operations.Operations.register(POPULATION);
    }

    /** Once a second (the system's cadence). */
    public static void tick(MinecraftServer server)
    {
        var regions = new TreeSet<String>();
        for (var player : server.getPlayerList().getPlayers())
            if (player.level().dimension().equals(TravelService.SPACE))
            {
                var observer = SceneService.observer(player);
                if (observer != null)
                    regions.add(LocalSpaces.address(observer));
            }
        var retry = RETRY.state(server);
        for (var address : regions)
        {
            if (retry.getOrDefault(address, 0) > server.getTickCount())
                continue;
            try
            {
                discover(server, address);
            }
            catch (RuntimeException failure)
            {
                NullSpace.LOGGER.error("Could not save orbital plan for region {}; retrying in 60 seconds", address, failure);
                retry.put(address, server.getTickCount() + 1200);
            }
        }
        resetAbandoned(server, regions);
        for (var address : regions)
            begin(server, address);
    }

    /**
     * The places of one region being built (docs/design/operations.md): from the first visit until every planned station and derelict of the region is placed
     * and built, also after its explorer leaves. One place is queued at a time, only while no other place of the world is being built. Its subject is the
     * region's address.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<String> POPULATION = new com.nullandkale.nullspace.core.operations.OperationKind<>("population", com.nullandkale.nullspace.core.ServerContext.Phase.TRAVEL, 1)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String address)
        {
            return SpacePopulation.step(server, operation, address);
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var address : new TreeSet<>(WorldStore.get(server).section("spacePopulation").keySet()))
                begin(server, address);
        }
    };

    /** The building of a region's places, started now or the one already running; none once they are all built. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> begin(MinecraftServer server, String address)
    {
        if (!unfinished(server, WorldStore.get(server).section("spacePopulation").getCompoundOrEmpty(address)))
            return java.util.Optional.empty();
        return java.util.Optional.of(com.nullandkale.nullspace.core.operations.Operations.start(server, POPULATION, address, address));
    }

    /** The building of a region's places in progress, if it is. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> populationOf(MinecraftServer server, String address)
    {
        return com.nullandkale.nullspace.core.operations.Operations.current(server, POPULATION, address);
    }

    /** Whether a region still has a place planned, or placed and still being built. */
    private static boolean unfinished(MinecraftServer server, CompoundTag region)
    {
        if (region.getIntOr("version", 0) < 1 || region.getIntOr("version", 0) > SpacePopulationPlan.VERSION)
            return false;
        var store = WorldStore.get(server);
        for (var tag : region.getListOrEmpty("sites"))
        {
            var site = (CompoundTag) tag;
            if (retired(site.getStringOr("role", "")))
                continue;
            var existing = store.repository().find(site.getStringOr("id", ""));
            if (existing != null ? !StationAccess.ready(existing) : site.getStringOr("state", "").equals("planned"))
                return true;
        }
        return false;
    }

    private static com.nullandkale.nullspace.core.operations.OperationKind.Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String address)
    {
        var region = WorldStore.get(server).section("spacePopulation").getCompoundOrEmpty(address);
        if (!unfinished(server, region))
        {
            operation.done("every place built");
            return com.nullandkale.nullspace.core.operations.OperationKind.Step.FINISHED;
        }
        var retry = RETRY.state(server);
        if (retry.getOrDefault(address, 0) > server.getTickCount())
        {
            operation.waiting("a failed placement, retried after 60 seconds");
            return com.nullandkale.nullspace.core.operations.OperationKind.Step.WAITING;
        }
        if (StationAccess.worldBuilding(server))
        {
            operation.waiting("a place of the world being built");
            return com.nullandkale.nullspace.core.operations.OperationKind.Step.WAITING;
        }
        try
        {
            if (populate(server, address, region))
            {
                operation.running("placing a station");
                return com.nullandkale.nullspace.core.operations.OperationKind.Step.PROGRESSED;
            }
        }
        catch (RuntimeException failure)
        {
            // IO/commissioning faults are real errors, not normal availability checks.
            NullSpace.LOGGER.error("Orbital population failed for region {}; retrying in 60 seconds", address, failure);
            retry.put(address, server.getTickCount() + 1200);
        }
        operation.waiting("a station planned in the background, or clear space for it");
        return com.nullandkale.nullspace.core.operations.OperationKind.Step.WAITING;
    }

    /** 2.5 in-game days: a derelict resets this long after the last player left its zone. */
    public static final long RESET_TICKS = 24000L * 5 / 2;

    /**
     * Fixed loot sites (derelicts) reset once nobody has been in their zone for {@link #RESET_TICKS}:
     * everything in the site's bounds is disposed of and the site is planned again with a new seed,
     * so population rebuilds a fresh variation. Claimed derelicts are players' ships and never reset.
     * Service stations (Waypoint, Exchange) do not reset.
     */
    static void resetAbandoned(MinecraftServer server, Set<String> occupied)
    {
        var store = WorldStore.get(server);
        var ledger = store.section("spacePopulation");
        long now = server.overworld().getGameTime();
        for (var address : ledger.keySet())
        {
            for (var tag : ledger.getCompoundOrEmpty(address).getListOrEmpty("sites"))
            {
                var site = (CompoundTag) tag;
                if (!site.getStringOr("role", "").startsWith("salvage-") || site.getStringOr("state", "").equals("claimed"))
                    continue;
                var ship = store.repository().find(site.getStringOr("id", ""));
                if (ship != null && !ship.getStringOr("owner", "").isEmpty())
                {
                    site.putString("state", "claimed");
                    store.requestSave();
                    continue;
                }
                if (occupied.contains(address))
                {
                    site.putLong("seen", now);
                    continue;
                }
                // Never visited sites wait; a site resets only after someone was there and left.
                if (!site.contains("seen") || now - site.getLongOr("seen", now) < RESET_TICKS)
                    continue;
                reset(server, site, ship);
            }
        }
    }

    /** Removes a generated site completely: every entity and block in its bounds, and its record. */
    public static void dispose(MinecraftServer server, CompoundTag ship)
    {
        var level = server.getLevel(TravelService.SPACE);
        var bounds = WorldStore.bounds(ship);
        for (var entity : com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.Entity.class, bounds.box()).stream().filter(e -> !(e instanceof net.minecraft.world.entity.player.Player)).toList())
            entity.discard();
        for (var at : net.minecraft.core.BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (!level.getBlockState(at).isAir())
            {
                level.removeBlockEntity(at);
                level.setBlock(at, net.minecraft.world.level.block.Blocks.AIR.defaultBlockState(), 18);
            }
        WorldStore.get(server).ships().remove(ship);
    }

    /** Disposes of a site's contents and plans it again with a new variation. */
    static void reset(MinecraftServer server, CompoundTag site, CompoundTag ship)
    {
        var store = WorldStore.get(server);
        if (ship != null)
            dispose(server, ship);
        long resets = site.getLongOr("resets", 0) + 1;
        site.putLong("resets", resets);
        site.putLong("seed", site.getLongOr("seed", 0) ^ resets * 0x9e3779b97f4a7c15L);
        site.putString("state", "planned");
        site.remove("seen");
        store.requestSave();
        NullSpace.LOGGER.info("Reset derelict site {} ({})", site.getStringOr("id", ""), resets);
    }

    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<String, List<SpacePopulationPlan.Site>>> UNVISITED = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("population-unvisited", server -> new java.util.HashMap<>()));

    /**
     * The places of a region that are planned but not built yet, for the scanner to list before anyone goes there. A region a player has been to answers from
     * its saved record (a removed or salvaged place stays gone, a reset one is planned again); any other from the world seed, as its first visit will record it.
     */
    public static List<SpacePopulationPlan.Site> unbuilt(MinecraftServer server, String address)
    {
        var store = WorldStore.get(server);
        var ledger = store.section("spacePopulation");
        if (!ledger.contains(address))
            return UNVISITED.state(server).computeIfAbsent(address, a -> plan(server, a));
        var out = new ArrayList<SpacePopulationPlan.Site>();
        for (var tag : ledger.getCompoundOrEmpty(address).getListOrEmpty("sites"))
        {
            var site = (CompoundTag) tag;
            String id = site.getStringOr("id", "");
            if (!retired(site.getStringOr("role", "")) && site.getStringOr("state", "").equals("planned") && store.repository().find(id) == null)
                out.add(new SpacePopulationPlan.Site(site.getStringOr("role", ""), id, site.getStringOr("name", "Unknown place"), site.getLongOr("seed", 0)));
        }
        return out;
    }

    /** The places this region starts with, as the galaxy chart allocates them (P9). */
    public static List<SpacePopulationPlan.Site> plan(MinecraftServer server, String address)
    {
        var galaxy = StarSystems.galaxy(server);
        var population = GalaxyPlan.population(galaxy).getOrDefault(address, GalaxyPlan.Population.NONE);
        var region = LocalSpaces.get(server, address);
        // A zone spawned from a creative Scanner holds the one encounter it was spawned for, and nothing else.
        var spawned = WorldStore.get(server).section("creativeSites").getCompoundOrEmpty(address);
        if (!spawned.isEmpty())
            return List.of(SpacePopulationPlan.creative(server.overworld().getSeed(), region, spawned));
        var sites = new ArrayList<>(SpacePopulationPlan.sites(server.overworld().getSeed(), region, population));
        sites.removeIf(site -> retired(site.role()));
        SpacePopulationPlan.orbital(server.overworld().getSeed(), region, galaxy).ifPresent(sites::add);
        return List.copyOf(sites);
    }

    /** Record the region before reserving storage, so reloads cannot reroll its inventory. */
    public static void discover(MinecraftServer server, String address)
    {
        if (JourneyService.special(server, address))
            return;
        var store = WorldStore.get(server);
        var ledger = store.section("spacePopulation");
        // The first visit records the region's plan; later visits keep it, including removals.
        if (ledger.contains(address))
        {
            // A region recorded before orbital stations existed gets its one roll, once; the old stations go.
            var saved = ledger.getCompoundOrEmpty(address);
            if (saved.getIntOr("version", 0) < SpacePopulationPlan.VERSION && saved.getIntOr("version", 0) >= 1)
            {
                var list = new ListTag();
                boolean hasOrbital = false;
                for (var tag : saved.getListOrEmpty("sites"))
                {
                    var entry = (CompoundTag) tag;
                    if (retired(entry.getStringOr("role", "")))
                    {
                        var old = store.repository().find(entry.getStringOr("id", ""));
                        if (old != null && old.getStringOr("owner", "").isEmpty())
                            dispose(server, old);
                        continue;
                    }
                    hasOrbital |= entry.getStringOr("role", "").equals("orbital");
                    list.add(entry);
                }
                if (!hasOrbital)
                {
                    var galaxy = StarSystems.galaxy(server);
                    SpacePopulationPlan.orbital(server.overworld().getSeed(), LocalSpaces.get(server, address), galaxy).ifPresent(site ->
                    {
                        var entry = new CompoundTag();
                        entry.putString("id", site.id());
                        entry.putString("role", site.role());
                        entry.putString("name", site.name());
                        entry.putLong("seed", site.seed());
                        entry.putString("state", "planned");
                        list.add(entry);
                    });
                }
                saved.put("sites", list);
                saved.putInt("version", SpacePopulationPlan.VERSION);
                store.requestSave();
            }
            return;
        }
        var region = new CompoundTag();
        var sites = new ListTag();
        region.putInt("version", SpacePopulationPlan.VERSION);
        for (var site : plan(server, address))
        {
            var saved = new CompoundTag();
            saved.putString("id", site.id());
            saved.putString("role", site.role());
            saved.putString("name", site.name());
            saved.putLong("seed", site.seed());
            saved.putString("state", "planned");
            sites.add(saved);
        }
        region.put("sites", sites);
        ledger.put(address, region);
        store.requestSave();
    }

    /** The old Waypoint and Exchange stations are no longer built; planned orbital stations replace them. */
    private static boolean retired(String role)
    {
        return role.equals("waypoint") || role.equals("exchange");
    }

    private static boolean populate(MinecraftServer server, String address, CompoundTag region)
    {
        if (region.getIntOr("version", 0) < 1 || region.getIntOr("version", 0) > SpacePopulationPlan.VERSION)
            return false;
        var store = WorldStore.get(server);
        for (var tag : region.getListOrEmpty("sites"))
        {
            var site = (CompoundTag) tag;
            if (retired(site.getStringOr("role", "")))
                continue;
            var existing = store.repository().find(site.getStringOr("id", ""));
            if (existing != null)
            {
                if (!site.getStringOr("state", "").equals("placed"))
                {
                    site.putString("state", "placed");
                    store.requestSave();
                }
                continue;
            }
            if (!site.getStringOr("state", "").equals("planned"))
            {
                // Removal is intentional. A later visit never replaces a salvaged/dismantled place.
                if (!site.getStringOr("state", "").equals("removed"))
                {
                    site.putString("state", "removed");
                    store.requestSave();
                }
                continue;
            }
            var definition = SpaceDefinitionCodec.decode(SceneCatalog.region(server, address));
            var obstacles = new ArrayList<DockingMotion.Obstacle>();
            double time = server.overworld().getGameTime() / 20. - definition.epoch();
            for (var body : definition.bodies())
                obstacles.add(new DockingMotion.Obstacle(body.at(time), body.radius() * (1 + body.roughness())));
            for (var field : definition.fields())
                obstacles.add(new DockingMotion.Obstacle(field.center(), field.extent().length()));
            for (var vessel : store.ships())
            {
                var ship = (CompoundTag) vessel;
                if (LocalSpaces.address(ship).equals(address))
                    obstacles.add(new DockingMotion.Obstacle(SceneService.pose(ship).toUniverse(new Vec3(ship.getIntOr("width", 32) / 2., 16, ship.getIntOr("depth", 32) / 2.)), StationSpace.radius(ship) + 64));
            }
            var plan = new SpacePopulationPlan.Site(site.getStringOr("role", ""), site.getStringOr("id", ""), site.getStringOr("name", "Station"), site.getLongOr("seed", 0));
            // A planned station is built once and kept while it waits for clear space; a big one needs a wide berth.
            StationBlueprint.Plan orbital = null;
            double clearance = 64;
            if (plan.role().equals("orbital"))
            {
                // Planning a big station takes seconds, so it runs in the background and this checks back next cycle.
                var spec = OrbitalStations.spec(server.overworld().getSeed(), address);
                // Every orbital station is a wreck (the owner, after the playtest of November 26), Sol's included: damaged by its zone's danger, with
                // its crews and loot as an abandoned station's, to be repaired.
                int danger = StarSystems.danger(server, address);
                var history = com.nullandkale.nullspace.worldgen.condition.DerelictHistory.of(plan.seed(), danger);
                var planning = PLANNED.state(server).computeIfAbsent(plan.id(), id -> PLANNED.async(server, () -> com.nullandkale.nullspace.worldgen.stations.EncounterStations.build(spec, danger, history)));
                if (!planning.isDone())
                    continue;
                try
                {
                    orbital = planning.join();
                }
                catch (java.util.concurrent.CompletionException failure)
                {
                    // A brief that cannot be planned is given up on for good, not retried every minute.
                    NullSpace.LOGGER.warn("Orbital station {} in {} could not be planned and is dropped", plan.name(), address, failure.getCause());
                    PLANNED.state(server).remove(plan.id());
                    site.putString("state", "removed");
                    store.requestSave();
                    continue;
                }
                clearance = Math.sqrt(Math.pow(StationSpace.extent(orbital, true), 2) + 32 * 32 + Math.pow(StationSpace.extent(orbital, false), 2)) / 2 + 64;
            }
            Vec3 position = null;
            for (int attempt = 0; attempt < 32; attempt++)
            {
                var candidate = plan.candidate(attempt);
                if (DockingMotion.clear(candidate.add(16, 16, 16), candidate.add(16, 16, 16), obstacles, clearance))
                {
                    position = candidate;
                    break;
                }
            }
            if (position == null)
                continue; // Occupied space is ordinary; wait for a safe site.
            var metadata = new CompoundTag();
            metadata.putBoolean("worldGenerated", true);
            metadata.putLong("populationSeed", plan.seed());
            metadata.putInt("populationVersion", SpacePopulationPlan.VERSION);
            metadata.putString("populationRole", plan.role());
            StationBlueprint.Plan blocks;
            if (plan.role().equals("orbital"))
            {
                // Designed rooms keep their containers empty; their frames, stands and animals appear once the build finishes.
                blocks = orbital;
                metadata.putBoolean("generatedRooms", true);
                metadata.put("stationSpec", OrbitalStations.spec(server.overworld().getSeed(), address).save());
                // A wreck like an abandoned station: crews (SiteThreats), loot, defences and broken machines (EncounterSites.stock). Its role stays
                // "orbital", so it is never reset: what a player repairs stays repaired.
                int danger = StarSystems.danger(server, address);
                metadata.putBoolean("salvage", true);
                metadata.putInt("encounterKind", com.nullandkale.nullspace.model.galaxy.EncounterKind.ABANDONED_STATION.id);
                metadata.putLong("encounterSeed", plan.seed());
                metadata.putInt("encounterDanger", danger);
                metadata.putInt("encounterHistory", com.nullandkale.nullspace.worldgen.condition.DerelictHistory.of(plan.seed(), danger).ordinal());
            }
            else if (plan.role().startsWith("salvage-") || plan.role().equals("creative"))
            {
                var creative = store.section("creativeSites").getCompoundOrEmpty(address);
                boolean spawned = plan.role().equals("creative");
                int kind = spawned ? creative.getIntOr("kind", 2) : SpacePopulationPlan.salvageKind(plan.seed());
                if (spawned)
                {
                    metadata.putInt("encounterDanger", creative.getIntOr("danger", 0));
                    if (kind == com.nullandkale.nullspace.model.galaxy.EncounterKind.ABANDONED_STATION.id)
                    {
                        metadata.putBoolean("generatedRooms", true);
                        metadata.put("stationSpec", com.nullandkale.nullspace.worldgen.stations.EncounterStations.encounter(plan.seed()).save());
                    }
                }
                String design = EncounterSites.design(kind, plan.seed());
                // A found vessel is a wreck: the zone's danger sets how much of it is destroyed.
                blocks = EncounterSites.plan(kind, plan.seed(), spawned ? creative.getIntOr("danger", 0) : StarSystems.danger(server, address));
                metadata.putBoolean("salvage", true);
                metadata.putInt("encounterKind", kind);
                metadata.putLong("encounterSeed", plan.seed());
                metadata.putString("encounterDesign", design);
                if (!design.isEmpty() && com.nullandkale.nullspace.worldgen.ships.ShipBlueprints.get(design).planned())
                    metadata.putBoolean("generatedRooms", true);
            }
            else
                continue; // Only orbital stations and salvage ships are built; no other role exists.
            var station = StationBuilds.queueAmbient(server, plan.id(), plan.name(), address, position, blocks, metadata);
            if (station == null)
                return false; // No clear storage section yet; never throw for this.
            PLANNED.state(server).remove(plan.id());
            site.putString("state", "placed");
            store.requestSave();
            NullSpace.LOGGER.info("Orbital place registered: {} in {} at {}", plan.name(), address, position);
            return true;
        }
        return false;
    }

    private SpacePopulation()
    {
    }
}
