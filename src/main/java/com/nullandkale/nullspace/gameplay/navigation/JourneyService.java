package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.RecordKind;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.EncounterKind;
import com.nullandkale.nullspace.model.galaxy.JourneyPlan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.worldgen.encounters.EncounterSites;
import com.nullandkale.nullspace.worldgen.stations.EncounterStations;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Saved, per-vessel gameplay time. The loading handshake is deliberately separate. */
public final class JourneyService
{
    private static final long SIGNAL_COOLDOWN = 5 * 60 * 20;

    public static boolean active(CompoundTag ship)
    {
        return ship != null && ship.contains("journey");
    }

    public static boolean cruising(CompoundTag ship)
    {
        return active(ship) && ship.getCompoundOrEmpty("journey").getStringOr("state", "").equals("CRUISE");
    }

    public static boolean special(MinecraftServer server, String address)
    {
        return WorldStore.get(server).section("journeyRegions").contains(address);
    }

    public static LocalSpaces.Destination region(MinecraftServer server, String address)
    {
        var t = WorldStore.get(server).section("journeyRegions").getCompoundOrEmpty(address);
        if (t.isEmpty())
            return null;
        return new LocalSpaces.Destination(address, t.getStringOr("system", "sol"), t.getStringOr("systemName", "Sol"), t.getStringOr("name", "Deep space"), t.getLongOr("seed", 1), 0xff999999, false);
    }

    private static void region(MinecraftServer server, String id, LocalSpaces.Destination origin, String name, long seed)
    {
        var regions = WorldStore.get(server).section("journeyRegions");
        if (regions.contains(id))
            return;
        var t = new CompoundTag();
        t.putString("system", origin.system());
        t.putString("systemName", origin.systemName());
        t.putString("name", name);
        t.putLong("seed", seed);
        regions.put(id, t);
    }

    public static CompoundTag plan(MinecraftServer server, CompoundTag ship, String destination, int cost)
    {
        // Every journey rolls its own signal; tests may fix the next one with nextSignalNonce.
        long nonce = ship.contains("nextSignalNonce") ? ship.getLongOr("nextSignalNonce", 0) : ThreadLocalRandom.current().nextLong();
        ship.remove("nextSignalNonce");
        // Tests may also shorten the next journey, as they fix its signal, so that waiting through a real cruise stays cheap.
        int seconds = ship.contains("nextJourneySeconds") ? Math.max(1, ship.getIntOr("nextJourneySeconds", 1)) : -1;
        ship.remove("nextJourneySeconds");
        var plan = preview(server, ship, destination, nonce);
        var from = LocalSpaces.get(server, LocalSpaces.address(ship));
        // A signal is as dangerous as the more dangerous end of the trip.
        int danger = Math.max(StarSystems.danger(server, from.id()), StarSystems.danger(server, destination));
        String contact = danger >= 2 && (plan.kind() == 1 || plan.kind() == 2) ? "Distress call: " + plan.name() : plan.name();
        var j = new CompoundTag();
        j.putInt("version", 1);
        j.putString("destination", destination);
        j.putString("from", from.id());
        j.putString("corridor", "j_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
        j.putString("encounter", plan.site());
        j.putString("contact", contact);
        j.putInt("danger", danger);
        j.putLong("seed", plan.seed());
        j.putInt("kind", plan.kind());
        int length = seconds > 0 ? seconds : plan.seconds();
        j.putInt("duration", length * 20);
        boolean cooledDown = !ship.contains("lastSignalAt") || server.overworld().getGameTime() - ship.getLongOr("lastSignalAt", 0) >= SIGNAL_COOLDOWN;
        j.putInt("contactAt", plan.hasSignal() && cooledDown ? Math.min(plan.contactSecond(), length) * 20 : Integer.MAX_VALUE);
        j.putInt("elapsed", 0);
        j.putInt("paid", cost);
        j.putString("state", "CRUISE");
        if (ship.contains("destination"))
            j.put("selection", ship.getCompoundOrEmpty("destination").copy());
        return j;
    }

    /**
     * A journey made by a creative Scanner: it leaves the ship's own place, carries one signal with the chosen
     * settings, and returns to the same place. The signal is in contact from the start, the trip costs nothing, and
     * the ship goes to the signal by itself as soon as the site is built.
     */
    public static CompoundTag creative(MinecraftServer server, CompoundTag ship, CreativeEncounter c)
    {
        var from = LocalSpaces.get(server, LocalSpaces.address(ship));
        long nonce = ThreadLocalRandom.current().nextLong();
        var id = UUID.nameUUIDFromBytes(("nullspace:creative:" + c.seed() + ":" + nonce).getBytes(StandardCharsets.UTF_8));
        var j = new CompoundTag();
        j.putInt("version", 1);
        j.putString("destination", from.id());
        j.putString("from", from.id());
        j.putString("corridor", "j_" + id.toString().replace("-", "").substring(0, 24));
        j.putString("encounter", "e_" + id.toString().replace("-", "").substring(0, 24));
        j.putString("contact", "Creative: " + JourneyPlan.name(c.kind()));
        j.putInt("danger", c.danger());
        j.putLong("seed", c.seed());
        j.putInt("kind", c.kind());
        j.putInt("duration", 120 * 20);
        j.putInt("contactAt", 0);
        j.putInt("elapsed", 0);
        j.putInt("paid", 0);
        j.putString("state", "CRUISE");
        j.putBoolean("autoVisit", true);
        j.put("custom", c.save());
        return j;
    }

    public static JourneyPlan preview(MinecraftServer server, CompoundTag ship, String destination)
    {
        return preview(server, ship, destination, null);
    }

    private static JourneyPlan preview(MinecraftServer server, CompoundTag ship, String destination, Long nonce)
    {
        var level = WorldStore.level(server, ship.getStringOr("dimension", ""));
        var from = LocalSpaces.get(server, LocalSpaces.address(ship));
        var to = LocalSpaces.get(server, destination);
        double lightYears = StarSystems.sameSystem(server, from.id(), to.id()) ? 0 : StarSystems.lightYears(server, from.id(), to.id());
        long seed = server.overworld().getSeed();
        int tier = StarSystems.engineTier(level, ship);
        return nonce == null ? JourneyPlan.between(seed, from.id(), to.id(), lightYears, tier) : JourneyPlan.between(seed, from.id(), to.id(), lightYears, tier, nonce);
    }

    public static void register(MinecraftServer server, CompoundTag j)
    {
        var from = LocalSpaces.get(server, j.getStringOr("from", ""));
        region(server, j.getStringOr("corridor", ""), from, "FTL journey", j.getLongOr("seed", 1));
        region(server, j.getStringOr("encounter", ""), from, j.getStringOr("contact", "Signal"), j.getLongOr("seed", 1));
        var sites = WorldStore.get(server).section("encounters");
        String id = j.getStringOr("encounter", "");
        if (!sites.contains(id))
        {
            var site = new CompoundTag();
            site.putString("state", "planned");
            site.putInt("kind", j.getIntOr("kind", 0));
            site.putLong("seed", j.getLongOr("seed", 1));
            site.putString("name", j.getStringOr("contact", "Signal"));
            site.putInt("danger", j.getIntOr("danger", 0));
            // A creative Scanner's journey carries the settings it was made with; they are the site's own.
            var custom = j.getCompoundOrEmpty("custom");
            if (custom.contains("history"))
                site.putInt("history", custom.getIntOr("history", 0));
            if (!custom.getStringOr("design", "").isEmpty())
                site.putString("design", custom.getStringOr("design", ""));
            if (custom.contains("stationSpec"))
                site.put("stationSpec", custom.getCompoundOrEmpty("stationSpec").copy());
            else if (j.getIntOr("kind", 0) == EncounterKind.ABANDONED_STATION.id)
                site.put("stationSpec", EncounterStations.encounter(j.getLongOr("seed", 1)).save());
            sites.put(id, site);
        }
    }

    /**
     * Seconds until a cruising journey arrives, to the tick: the journey counts whole seconds and arrives when the count reaches its length, so the time since
     * the last count comes off what is left (at most a second, while it waits for its crew). The FTL schedule ends on it: the stars and the jolt into the
     * slow-down (SceneService, TravelSounds).
     */
    public static double secondsLeft(MinecraftServer server, CompoundTag ship)
    {
        var journey = ship.getCompoundOrEmpty("journey");
        double now = server.overworld().getGameTime() / 20.0;
        double elapsed = journey.getIntOr("elapsed", 0) / 20.0;
        double sinceCount = Math.max(0, now - journey.getLongOr("countedAt", (long) (journey.getDoubleOr("visualStarted", now) * 20)) / 20.0);
        return Math.max(0, journey.getIntOr("duration", 0) / 20.0 - elapsed - Math.min(1, sinceCount));
    }

    public static boolean contact(CompoundTag ship)
    {
        var j = ship.getCompoundOrEmpty("journey");
        return cruising(ship) && !j.getBooleanOr("visited", false) && j.getIntOr("elapsed", 0) >= j.getIntOr("contactAt", Integer.MAX_VALUE);
    }

    public static String summary(MinecraftServer server, CompoundTag ship)
    {
        if (ship.getStringOr("flightStatus", "").startsWith("Arrival ready:"))
            return ship.getStringOr("flightStatus", "");
        if (!active(ship))
            return "";
        var j = ship.getCompoundOrEmpty("journey");
        String to = LocalSpaces.get(server, j.getStringOr("destination", "")).name();
        int remaining = Math.max(0, (j.getIntOr("duration", 0) - j.getIntOr("elapsed", 0) + 19) / 20);
        return (!cruising(ship) ? "Journey paused" : "FTL " + remaining / 60 + ":" + String.format(Locale.ROOT, "%02d", remaining % 60)) + " to " + to + (contact(ship) ? " | Signal: " + j.getStringOr("contact", "") + " (Trip: Visit signal)" : "");
    }

    /** Why this journey's signal cannot be visited, or "" if it can. A signal still resolving can: the visit waits for it (see {@link #resolving}). */
    public static String stopReason(MinecraftServer server, CompoundTag ship)
    {
        if (!contact(ship))
            return "No unvisited signal on this journey";
        var site = WorldStore.get(server).section("encounters").getCompoundOrEmpty(ship.getCompoundOrEmpty("journey").getStringOr("encounter", ""));
        var vessel = WorldStore.get(server).repository().find(site.getStringOr("vessel", ""));
        if (vessel == null && !site.getStringOr("state", "").equals("planned"))
            return "This site has already been salvaged";
        return "";
    }

    /** Whether the journey's signal is still being placed and built: a visit asked for now goes as soon as it is done. */
    public static boolean resolving(MinecraftServer server, CompoundTag ship)
    {
        var site = WorldStore.get(server).section("encounters").getCompoundOrEmpty(ship.getCompoundOrEmpty("journey").getStringOr("encounter", ""));
        var vessel = WorldStore.get(server).repository().find(site.getStringOr("vessel", ""));
        return vessel == null || !StationAccess.ready(vessel) || BuildJournal.pending(server, vessel.getStringOr("id", ""));
    }

    /** Select the investigated site's berth once; the paid destination stays in journey.selection. */
    public static boolean selectEncounterDock(ServerPlayer player, CompoundTag ship)
    {
        if (!active(ship) || cruising(ship))
            return false;
        var journey = ship.getCompoundOrEmpty("journey");
        String region = journey.getStringOr("encounter", "");
        if (journey.getBooleanOr("encounterDockSelected", false) || !LocalSpaces.address(ship).equals(region))
            return false;
        var selected = ShipDestination.selected(ship);
        if (selected != null && selected.kind() == ShipDestination.Kind.PORT && selected.region().equals(region))
        {
            journey.putBoolean("encounterDockSelected", true);
            return true;
        }
        String vessel = WorldStore.get(player.level().getServer()).section("encounters").getCompoundOrEmpty(region).getStringOr("vessel", "");
        Optional<ShipDestination> berth = Optional.empty();
        var target = WorldStore.get(player.level().getServer()).repository().find(vessel);
        var dock = ship.getCompoundOrEmpty("dock");
        String own = ship.getStringOr("id", "-");
        // An older paused save can already be approaching or clamped at its own berth.
        // The picker calls that berth occupied (and omits docked mobile targets entirely).
        // Restore only the reservation whose authoritative marker names this ship.
        if (target != null && LocalSpaces.address(target).equals(region) && dock.getStringOr("source", "").equals(own) && dock.getStringOr("target", "").equals(vessel) && dock.contains("targetPort") && target.getCompoundOrEmpty("dockLinks").getCompoundOrEmpty(dock.getStringOr("targetNode", "")).getStringOr("source", "").equals(own))
        {
            var port = WorldStore.pos(dock, "targetPort");
            berth = Optional.of(new ShipDestination(ShipDestination.Kind.PORT, vessel, port, region, target.getStringOr("home", "Ship") + " / Port " + port.getX() + "," + port.getY() + "," + port.getZ(), "Occupied"));
        }
        if (berth.isEmpty())
            berth = ShipDestination.catalog(player, ship).stream().filter(d -> d.kind() == ShipDestination.Kind.PORT && d.region().equals(region) && d.reference().equals(vessel) && !d.state().equalsIgnoreCase("Occupied") && !d.state().equalsIgnoreCase("Unavailable")).findFirst();
        if (berth.isEmpty())
            return false;
        ship.put("destination", berth.get().save());
        journey.putBoolean("encounterDockSelected", true);
        return true;
    }

    /**
     * A journey through FTL (docs/design/operations.md): from the jump into FTL until the ship arrives, counting its seconds, announcing the signal it meets
     * and arriving when the time is up. It only counts while crew are aboard and no jump is in progress. Its subject is the ship's id.
     */
    public static final RecordKind JOURNEY = new RecordKind("journey", ServerContext.Phase.NAVIGATION, 20)
    {
        @Override
        protected boolean active(CompoundTag ship)
        {
            return JourneyService.active(ship);
        }

        @Override
        protected void work(MinecraftServer server, Operation operation, CompoundTag ship)
        {
            JourneyService.work(server, operation, ship);
        }

        @Override
        protected String failure(MinecraftServer server, CompoundTag ship)
        {
            return null;
        }

        @Override
        protected String doing(CompoundTag ship)
        {
            return active(ship) ? ship.getCompoundOrEmpty("journey").getStringOr("state", "") : "arrived";
        }
    };

    /** The signal sites of the regions ships travel through are kept up from the navigation tick. */
    public static void tick(MinecraftServer server)
    {
        if (NavigationService.KEY.due(server, 20))
            EncounterSites.tick(server);
    }

    private static void work(MinecraftServer server, Operation operation, CompoundTag ship)
    {
        if (!ship.getStringOr("dimension", "").equals(TravelService.SPACE.identifier().toString()))
        {
            operation.waiting("the ship is not in space");
            return;
        }
        var crew = server.getPlayerList().getPlayers().stream().filter(p -> p.isAlive() && SceneService.observer(p) == ship).toList();
        if (crew.isEmpty() || NavigationService.pending(server, ship.getStringOr("id", "")))
        {
            operation.waiting(crew.isEmpty() ? "everyone aboard" : "the jump in progress");
            return;
        }
        var j = ship.getCompoundOrEmpty("journey");
        if (cruising(ship))
        {
            int elapsed = Math.min(j.getIntOr("duration", 0), j.getIntOr("elapsed", 0) + 20);
            j.putInt("elapsed", elapsed);
            // When it last counted a second, so the stars can end the journey on the tick the ship arrives (see SceneService).
            j.putLong("countedAt", server.overworld().getGameTime());
            Piloting.stop(ship);
            if (contact(ship) && !j.getBooleanOr("announced", false))
            {
                j.putBoolean("announced", true);
                ship.putLong("lastSignalAt", server.overworld().getGameTime());
                for (var p : crew)
                    p.sendSystemMessage(Component.literal("Signal: " + j.getStringOr("contact", "") + ". In the ship controller's Trip panel, choose Visit signal, or keep travelling."));
                EncounterSites.begin(server, ship);
            }
            if (j.getBooleanOr("autoVisit", false) && contact(ship) && stopReason(server, ship).isEmpty() && !resolving(server, ship))
                Jumps.autoVisit(crew.getFirst(), ship);
            else if (elapsed >= j.getIntOr("duration", 0))
                Jumps.arrive(crew.getFirst(), ship);
            WorldStore.get(server).requestSave();
        }
        else if (!j.getBooleanOr("encounterDockSelected", false) && LocalSpaces.address(ship).equals(j.getStringOr("encounter", "")))
        {
            // Visiting a signal docks at its vessel. The berth is chosen at arrival; if the vessel's berths had not loaded then, the journey loads them and
            // chooses it now, not when the pilot next opens the controller.
            if (!selectEncounterDock(crew.getFirst(), ship))
            {
                var vessel = WorldStore.get(server).repository().find(WorldStore.get(server).section("encounters").getCompoundOrEmpty(j.getStringOr("encounter", "")).getStringOr("vessel", ""));
                if (vessel != null)
                    HullEntities.ready(WorldStore.level(server, vessel.getStringOr("dimension", "")), WorldStore.bounds(vessel));
                operation.waiting("the signal vessel's berths loading");
            }
        }
        if (active(ship))
            for (var p : crew)
                p.sendSystemMessage(Component.literal(summary(server, ship)), true);
    }

    private JourneyService()
    {
    }
}
