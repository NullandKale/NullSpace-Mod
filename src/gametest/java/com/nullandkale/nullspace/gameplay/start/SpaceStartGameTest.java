package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.crew.LifeSupport;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

public final class SpaceStartGameTest
{
    @GameTest(maxTicks = 300)
    public void tinyStartsHaveTwoBreathableCompartmentsAndKeepTheirIdentity(GameTestHelper ctx)
    {
        for (var preset : com.nullandkale.nullspace.worldgen.ships.ShipBlueprints.PRESETS.stream().filter(com.nullandkale.nullspace.worldgen.ships.ShipBlueprints.Preset::tiny).toList())
        {
            var player = ctx.makeMockServerPlayerInLevel();
            var ship = SpaceStart.start(player, new WorldStartSettings(true, preset.id()));
            var origin = WorldStore.pos(ship, "controller").subtract(preset.helm());
            ctx.assertTrue(ShipSystems.enabled(ship) && FuelSystem.available(player.level(), ship) > 0, preset.name() + " starts powered and fueled");
            for (var room : com.nullandkale.nullspace.worldgen.ships.ShipBlueprints.rooms(preset.id()))
                ctx.assertTrue(ShipAir.breathable(player.level(), ship, origin.offset(room.walk()).above()), preset.name() + " has air in " + room.name());
            ctx.assertTrue(DockingPorts.ports(player.level(), ship).size() == 1, "Tiny start has one working dock");
            ctx.assertTrue(player.level().getBlockState(origin.offset(1, 1, 4)).getBlock() instanceof net.minecraft.world.level.block.BedBlock, "Tiny start includes its actual bed");
            int bread = player.getInventory().countItem(Items.BREAD);
            ctx.assertTrue(SpaceStart.start(player, new WorldStartSettings(true, "rivet_bolt")) == ship, "Rejoin preserves the tiny identity");
            ctx.assertTrue(player.getInventory().countItem(Items.BREAD) == bread, "Rejoin never duplicates supplies");
        }
        ctx.succeed();
    }

    @GameTest
    public void nativePlayerDataAndBackupsNeverAwardAnotherStartingShip(GameTestHelper ctx) throws Exception
    {
        var server = ctx.getLevel().getServer();
        var data = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR);
        java.nio.file.Files.createDirectories(data);
        for (String suffix : List.of(".dat", ".dat_old"))
        {
            var player = ctx.makeMockServerPlayerInLevel();
            var saved = data.resolve(player.getUUID() + suffix);
            java.nio.file.Files.writeString(saved, "Existing native player data");
            ctx.assertTrue(!SpaceStart.firstArrival(player), "Native player " + suffix + " must preserve the existing start");
            java.nio.file.Files.delete(saved);
        }
        ctx.succeed();
    }

    @GameTest(maxTicks = 300)
    public void existingPlayerBackupsArePreservedAndInterruptedStartsResumeTheirShip(GameTestHelper ctx) throws Exception
    {
        var existing = ctx.makeMockServerPlayerInLevel();
        var server = ctx.getLevel().getServer();
        var backup = server.getWorldPath(net.minecraft.world.level.storage.LevelResource.PLAYER_DATA_DIR).resolve(existing.getUUID() + ".dat_old");
        java.nio.file.Files.createDirectories(backup.getParent());
        java.nio.file.Files.writeString(backup, "existing player backup");
        ctx.assertTrue(!SpaceStart.firstArrival(existing), "Existing player backups never trigger a starting ship");
        var player = ctx.makeMockServerPlayerInLevel();
        var settings = new WorldStartSettings(true, "rivet_bolt");
        var ship = SpaceStart.start(player, settings);
        var record = WorldStore.get(server).section("spaceStarts").getCompoundOrEmpty(player.getUUID().toString());
        record.putBoolean("completed", false);
        ctx.assertTrue(SpaceStart.firstArrival(player), "A saved construction intent resumes even when player data already exists");
        var floor = WorldStore.pos(ship, "base").offset(9, 0, 12);
        ctx.assertTrue(!player.level().getBlockState(floor).isAir(), "Fixture removes an actual deck block");
        player.level().setBlock(floor, Blocks.AIR.defaultBlockState(), 18);
        int bread = player.getInventory().countItem(Items.BREAD);
        var resumed = SpaceStart.start(player, new WorldStartSettings(true, "rivet_ranger"));
        ctx.assertTrue(resumed == ship && resumed.getStringOr("blueprint", "").equals("rivet_bolt"), "Recovery keeps the reserved ship and preset");
        ctx.assertTrue(!player.level().getBlockState(floor).isAir(), "Interrupted construction finishes missing hull blocks");
        ctx.assertTrue(player.getInventory().countItem(Items.BREAD) == bread, "Recovery never duplicates previously delivered food");
        ctx.assertTrue(!SpaceStart.firstArrival(player), "A finished start cannot be awarded again");
        ctx.succeed();
    }

    @GameTest(maxTicks = 300)
    public void firstJoinHasAWorkingShipAndRepeatJoinsNeverReplaceIt(GameTestHelper ctx)
    {
        var player = ctx.makeMockServerPlayerInLevel();
        var server = ctx.getLevel().getServer();
        var settings = new WorldStartSettings(true, "rivet_bolt");
        var ship = SpaceStart.start(player, settings);
        ctx.assertTrue(player.level().dimension().equals(TravelService.SPACE), "New player boards space ship");
        ctx.assertTrue(ship.getStringOr("owner", "").equals(player.getUUID().toString()), "Ship belongs to the player");
        ctx.assertTrue(ship.getStringOr("blueprint", "").equals("rivet_bolt"), "Selected ship was built");
        ctx.assertTrue(ShipSystems.enabled(ship) && ShipAir.breathable(player.level(), ship, player.blockPosition().above()), "New cabin has functioning finite air");
        ctx.assertTrue(FuelSystem.available(player.level(), ship) > 0, "Generator contains real burnable fuel");
        ctx.assertTrue(!DockingPorts.ports(player.level(), ship).isEmpty(), "Ship has a usable normal-door dock");
        PlacedSupplies.check(ctx, (net.minecraft.server.level.ServerLevel) player.level(), ship, player, 1, true, true);
        var planet = LocalSpaces.get(server, LocalSpaces.address(ship));
        ctx.assertTrue(!planet.moon(), "Start orbits a landable planet rather than a moon");
        var surface = PlanetSurfaces.dimension(server, planet.id());
        ctx.assertTrue(PadRegistry.read(server).stream().anyMatch(p -> p.dimension().equals(surface.identifier().toString()) && PadRegistry.check(server.getLevel(surface), p).state() == PadRegistry.State.READY), "The first starting planet already has a usable landing destination, before any FTL jump: " + planet.id() + " " + PadRegistry.read(server).stream().filter(p -> p.dimension().equals(surface.identifier().toString())).map(p -> p.bounds() + "=" + PadRegistry.check(server.getLevel(surface), p).state()).toList());
        ctx.assertTrue(LocalSpaces.address(ship).equals(SpaceStart.planet(server, player.getUUID())), "Random starting planet is stable for the same player and world");
        String id = ship.getStringOr("id", "");
        java.util.function.LongSupplier owned = () -> WorldStore.get(server).ships().stream().filter(t -> ((net.minecraft.nbt.CompoundTag) t).getStringOr("owner", "").equals(player.getUUID().toString())).count();
        long before = owned.getAsLong();
        var hull = WorldStore.pos(ship, "base").offset(9, 0, 12);
        ctx.assertTrue(!player.level().getBlockState(hull).isAir(), "Fixture removes an actual deck block");
        player.level().setBlock(hull, Blocks.AIR.defaultBlockState(), 18);
        player.getInventory().clearContent();
        SpaceStart.start(player, new WorldStartSettings(true, "rivet_ranger"));
        ctx.assertTrue(owned.getAsLong() == before, "Rejoin or changed server preset never grants another ship");
        ctx.assertTrue(WorldStore.get(server).repository().find(id) == ship, "Existing ship identity is retained");
        ctx.assertTrue(player.level().getBlockState(hull).isAir(), "Rejoining never repairs or rebuilds player changes");
        ctx.assertTrue(player.getInventory().isEmpty() && PlacedSupplies.suits((net.minecraft.server.level.ServerLevel) player.level(), ship) == 1, "Rejoining never refills or places supplies again");
        ctx.succeed();
    }

    @GameTest(maxTicks = 300)
    public void separatePlayersGetSeparateSelectedShipsAndPlanetsVary(GameTestHelper ctx)
    {
        var first = ctx.makeMockServerPlayerInLevel();
        var second = ctx.makeMockServerPlayerInLevel();
        var a = SpaceStart.start(first, new WorldStartSettings(true, "rivet_ranger"));
        var b = SpaceStart.start(second, new WorldStartSettings(true, "halcyon_swift"));
        ctx.assertTrue(!a.getStringOr("id", "").equals(b.getStringOr("id", "")), "Each new player gets their own ship");
        ctx.assertTrue(!WorldStore.bounds(a).box().intersects(WorldStore.bounds(b).box()), "Ships never share physical storage");
        ctx.assertTrue(a.getStringOr("blueprint", "").equals("rivet_ranger") && b.getStringOr("blueprint", "").equals("halcyon_swift"), "Multi-deck and manufacturer ship choices work");
        ctx.assertTrue(ShipAir.breathable(first.level(), a, first.blockPosition().above()) && ShipAir.breathable(second.level(), b, second.blockPosition().above()), "Both starting cabins are breathable");
        var planets = new HashSet<String>();
        for (int i = 0; i < 64; i++)
            planets.add(SpaceStart.planet(ctx.getLevel().getServer(), new UUID(i, i * 31L)));
        ctx.assertTrue(planets.size() > 1, "New players are spread across different planets");
        ctx.succeed();
    }

    @GameTest(maxTicks = 100)
    public void vanillaStartsDoNotBuildOrMoveAnything(GameTestHelper ctx)
    {
        var player = ctx.makeMockServerPlayerInLevel();
        var level = player.level();
        var position = player.position();
        java.util.function.LongSupplier owned = () -> WorldStore.get(level.getServer()).ships().stream().filter(t -> ((net.minecraft.nbt.CompoundTag) t).getStringOr("owner", "").equals(player.getUUID().toString())).count();
        long before = owned.getAsLong();
        ctx.assertTrue(SpaceStart.start(player, WorldStartSettings.DEFAULT) == null, "Disabled start has no ship");
        ctx.assertTrue(player.level() == level && player.position().equals(position), "Vanilla position is preserved");
        ctx.assertTrue(owned.getAsLong() == before, "Vanilla start creates no vessels");
        ctx.succeed();
    }

    @GameTest(maxTicks = 300)
    public void aDerelictStartStillFliesButIsStrippedWithACanisterAndAnAxeOnTheBridge(GameTestHelper ctx)
    {
        var player = ctx.makeMockServerPlayerInLevel();
        var ship = SpaceStart.start(player, new WorldStartSettings(true, "rivet_bolt", false, false, "random", true));
        var level = (net.minecraft.server.level.ServerLevel) player.level();
        ctx.assertTrue(level.dimension().equals(TravelService.SPACE) && ship.getBooleanOr(DerelictStart.STRIPPED, false), "The derelict start wakes the player in orbit aboard a stripped ship");
        ctx.assertTrue(player.getInventory().isEmpty(), "The player starts with an empty inventory");
        ctx.assertTrue(PlacedSupplies.suits(level, ship) == 1, "The suit stands aboard");
        var bounds = WorldStore.bounds(ship).box().inflate(1);
        var framed = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.decoration.ItemFrame.class, bounds).stream().map(f -> f.getItem().getItem()).toList();
        var loose = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.item.ItemEntity.class, bounds).stream().map(e -> e.getItem().getItem()).toList();
        ctx.assertTrue((framed.contains(com.nullandkale.nullspace.content.ModBlocks.AIR_CANISTER) || loose.contains(com.nullandkale.nullspace.content.ModBlocks.AIR_CANISTER)) && (framed.contains(Items.IRON_AXE) || loose.contains(Items.IRON_AXE)), "An empty canister and an axe are on the bridge: " + framed + " " + loose);
        ctx.assertTrue(PlacedSupplies.stowed(level, ship, Items.BREAD) == 0 && PlacedSupplies.stowed(level, ship, Items.IRON_PICKAXE) == 0, "No food or tools: the rest is found on a planet");
        ctx.assertTrue(ShipSystems.enabled(ship) && FuelSystem.available(level, ship) > 0 && com.nullandkale.nullspace.gameplay.navigation.NavigationService.propulsion(level, ship) > 0, "It still flies: powered, fuelled, with working engines");
        ctx.assertTrue(ShipAir.breathable(level, ship, player.blockPosition().above()), "The bridge has air");
        ctx.succeed();
    }
}
