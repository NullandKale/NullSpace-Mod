package com.nullandkale.nullspace.worldgen.encounters;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationBuilds;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.EncounterKind;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestPlayers;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.stations.StationPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationStructure;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/**
 * Arriving in a zone that has an orbital station builds it: planned from the zone alone, furnished,
 * published ready with a working port, its frames and stands in place and every container empty.
 */
public final class OrbitalStationGameTest
{
    @GameTest(maxTicks = 6000)
    public void arrivingInAZoneWithAnOrbitalStationBuildsItFurnished(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var galaxy = StarSystems.galaxy(server);
        long seed = server.overworld().getSeed();
        // The smallest orbital station, in a zone the chart gives no other site, so the build is quick and no other test shares it.
        var others = GalaxyPlan.population(galaxy).keySet();
        String address = galaxy.zones().stream().filter(z -> !others.contains(z) && OrbitalStations.placed(seed, galaxy, z)).min(Comparator.comparingInt(z -> OrbitalStations.spec(seed, z).size().ordinal())).orElseThrow();
        var source = StationGameTest.fixture(space, true);
        source.putString("localSpace", address);
        var player = TestPlayers.join(ctx, ctx.getLevel(), "orbital-visitor", GameType.CREATIVE);
        var at = StationGameTest.boardingPoint(space, source);
        player.teleportTo(space, at.x, at.y, at.z, Set.of(), 0, 0, true);
        var site = SpacePopulation.plan(server, address).stream().filter(s -> s.role().equals("orbital")).findFirst().orElseThrow();
        var poll = new Runnable[1];
        poll[0] = () ->
        {
            {
                var station = WorldStore.get(server).repository().find(site.id());
                if (station == null || !StationAccess.ready(station) || BuildJournal.pending(server, site.id()))
                {
                    TestWaits.describing(ctx, () -> "The orbital station was never published ready: " + OrbitalStations.spec(seed, address).description() + ", " + StationStructure.build(StationPlanner.generate(OrbitalStations.spec(seed, address))).blocks().size() + " blocks" + ", record " + (station != null) + ", building " + (station != null && !StationAccess.ready(station)));
                    TestWaits.after(ctx, () -> poll[0].run(), () -> station == null ? SpacePopulation.populationOf(server, address) : StationBuilds.begin(server, station), () -> BuildJournal.savingOf(server, site.id()));
                    return;
                }
                try
                {
                    ctx.assertTrue(station.getBooleanOr("worldGenerated", false) && station.getBooleanOr("generatedRooms", false), "Arrival, not a command, created a furnished station");
                    ctx.assertTrue(station.getStringOr("populationRole", "").equals("orbital"), "It is recorded as the zone's orbital station");
                    // Every orbital station is a wreck with crews and loot (the owner, November 26); its role stays "orbital", so it never resets.
                    ctx.assertTrue(station.getBooleanOr("salvage", false) && station.getIntOr("encounterKind", -1) == EncounterKind.ABANDONED_STATION.id && station.contains("encounterDanger"), "An orbital station is a wreck, stocked and defended as an abandoned station");
                    ctx.assertTrue(!DockingPorts.ports(space, station).isEmpty(), "It has a usable berth");
                    ctx.assertTrue(ShipSystems.power(space, station, PowerBus.System.CONTROLS) > 0, "It has controller power");
                    ctx.assertTrue(ShipSystems.power(space, station, PowerBus.System.DOORS) > 0, "It has door power: stats " + Arrays.toString(ShipSystems.powerStats(space, station)) + " fuel " + FuelSystem.available(space, station) + " requests " + Arrays.toString(station.getCompoundOrEmpty("systems").getIntArray("requests").orElse(new int[0])) + " " + OrbitalStations.spec(seed, address).description());
                    for (var port : DockingPorts.ports(space, station))
                        DockingPorts.readPort(space, station, port.controller(), true);
                    ctx.assertTrue(WorldStore.pos(station, "base").getX() >= 6000 * TravelService.SPACE_SPACING, "Ambient storage does not consume the next player launch slot");
                    var box = WorldStore.bounds(station).box().inflate(4);
                    ctx.assertTrue(!HullEntities.inBox(space, ItemFrame.class, box).isEmpty(), "Its item frames are hung");
                    int stocked = 0;
                    for (var pos : BlockPos.betweenClosed(WorldStore.bounds(station).min(), WorldStore.bounds(station).max()))
                        if ((space.getBlockEntity(pos) instanceof BarrelBlockEntity || space.getBlockEntity(pos) instanceof ChestBlockEntity) && space.getBlockEntity(pos) instanceof Container container && !container.isEmpty())
                            stocked++;
                    ctx.assertTrue(stocked > 0, "The wreck's rooms hold loot, as an abandoned station's: found " + stocked + " stocked containers");
                    ctx.succeed();
                }
                finally
                {
                    server.getPlayerList().remove(player);
                    StationGameTest.cleanup(space, source);
                    StationGameTest.cleanup(space, station);
                    WorldStore.get(server).section("spacePopulation").remove(address);
                    WorldStore.get(server).save();
                }
            }
        };
        TestWaits.loaded(ctx, () -> poll[0].run());
    }
}
