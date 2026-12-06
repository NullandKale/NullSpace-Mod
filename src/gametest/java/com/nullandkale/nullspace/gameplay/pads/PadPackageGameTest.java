package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.content.BrokenMachines;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.habs.NaturalHabs;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.TestZones;
import com.nullandkale.nullspace.worldgen.sites.VillagePorts;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * Hab pads and the Pad Package (docs/design/procedural-generation.md#pad-package, docs/development/0.10.0-build-plan.md#commit-4-pads-the-pad-package-and-the-release):
 * used in orbit, a package builds the nearest hab that is not built yet and sets the ship's course to its pad, and is taken; refused off a ship or where
 * there is nothing to land on, it is kept; a search that finds no free pad gives it back; on Terra a village port is found as well. Landing on a hab's pad
 * wrecks it as a crash wrecks its pad and unregisters it, sparing the hab.
 */
public final class PadPackageGameTest
{
    /** A reference ship in orbit of a region, its record's fields as a real ship's. */
    private static CompoundTag ship(MinecraftServer server, String region)
    {
        var level = server.getLevel(TravelService.SPACE);
        var base = TestPlaces.space(server);
        var helm = ShipTestFixture.build(level, base);
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("kind", "ship");
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putString("localSpace", region);
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("height", 10);
        ship.putInt("depth", 8);
        return TestVessels.add(server, ship);
    }

    private static BlockPos aboard(CompoundTag ship)
    {
        return WorldStore.pos(ship, "base").offset(3, 2, 3);
    }

    private static Operation search(MinecraftServer server, CompoundTag ship)
    {
        return Operations.current(server, PadPackages.SEARCH, ship.getStringOr("id", "")).orElseThrow(() -> new IllegalStateException("The package started no search"));
    }

    @GameTest(maxTicks = 600000)
    public void aPackageBuildsTheNearestHabAndLandsOnItsPadWhichTheLandingWrecks(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var player = ctx.makeMockServerPlayerInLevel();
        String region = "sol_luna";
        var ship = ship(server, region);
        var stack = new ItemStack(PadPackages.ITEM, 2);

        String refused = PadPackages.use(space, aboard(ship).offset(0, 100, 0), player.getUUID(), stack);
        ctx.assertTrue(refused.startsWith("Use the Pad Package aboard a ship") && stack.getCount() == 2, "Off a ship the package is refused and kept: " + refused);
        String nebula = StarSystems.galaxy(server).features().stream().filter(f -> f.type() == GalaxyPlan.FeatureType.NEBULA).findFirst().orElseThrow().id();
        var drifting = ship(server, nebula);
        refused = PadPackages.use(space, aboard(drifting), player.getUUID(), stack);
        ctx.assertTrue(refused.startsWith("There is nothing here to land on") && stack.getCount() == 2, "In orbit of nothing landable the package is refused and kept: " + refused);

        String started = PadPackages.use(space, aboard(ship), player.getUUID(), stack);
        ctx.assertTrue(stack.getCount() == 1 && WorldStore.get(server).repository().find(ship.getStringOr("id", "")).contains(PadPackages.TAG), "The package is taken when its search starts: " + started);
        refused = PadPackages.use(space, aboard(ship), player.getUUID(), stack);
        ctx.assertTrue(refused.startsWith("A Pad Package is already searching") && stack.getCount() == 1, "A second package waits for the first: " + refused);
        var operation = search(server, ship);
        TestWaits.onDone(ctx, operation, () ->
        {
            var after = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
            var destination = ShipDestination.selected(after);
            ctx.assertTrue(!after.contains(PadPackages.TAG) && destination != null && destination.kind() == ShipDestination.Kind.PAD && destination.region().equals(region), "The search ends by setting a course to a pad over " + region);
            var pad = PadRepository.get(server).id(destination.reference());
            ctx.assertTrue(pad != null, "The course is to a registered pad");
            var record = HabPads.hab(server, pad.id()).orElseThrow(() -> new IllegalStateException("The pad is a hab's"));
            ctx.assertTrue(record.getStringOr("state", "").equals("built"), "Its hab is built");
            var surface = WorldStore.level(server, pad.dimension());
            // The nearest hab with a pad: every site before it was found unsuitable.
            var sites = PadPackages.sites(surface);
            int index = 0;
            while (sites.get(index).x() != record.getIntOr("cellX", 0) || sites.get(index).z() != record.getIntOr("cellZ", 0))
            {
                ctx.assertTrue(NaturalHabs.consider(surface, sites.get(index).x(), sites.get(index).z()).getStringOr("state", "").equals("skipped"), "Every nearer hab site was found unsuitable");
                index++;
            }
            var vessel = WorldStore.get(server).repository().find(record.getStringOr("id", ""));
            var hab = WorldStore.bounds(vessel);
            var b = pad.bounds();
            ctx.assertTrue(b.width() == HabPads.SIDE && b.depth() == HabPads.SIDE, "A hab's pad takes the largest ship");
            ctx.assertTrue(b.minX() - 1 > hab.max().getX() || b.maxX() + 1 < hab.min().getX() || b.minZ() - 1 > hab.max().getZ() || b.maxZ() + 1 < hab.min().getZ(), "The pad and its ring lie outside the hab");
            ctx.assertTrue(surface.getBlockState(pad.computer()).is(PadComputers.BLOCK), "The pad has its Pad Computer");
            ctx.assertTrue(surface.getBlockState(new BlockPos(b.minX() + 16, b.y(), b.minZ() + 16)).is(Blocks.DIRT) && surface.getBlockState(new BlockPos(b.minX() - 1, b.y(), b.minZ() + 3)).is(Blocks.COBBLESTONE), "It is a dirt floor in a cobblestone ring");
            for (int y = 1; y <= 32; y++)
                ctx.assertTrue(surface.getBlockState(new BlockPos(b.minX() + 16, b.y() + y, b.minZ() + 16)).isAir(), "The sky over the pad is clear");

            var core = WorldStore.pos(vessel, "controller");
            HabPads.landed(server, pad.id());
            ctx.assertTrue(surface.getBlockState(pad.computer()).is(BrokenMachines.PAD_COMPUTER), "The landing breaks the Pad Computer");
            ctx.assertTrue(PadRepository.get(server).id(pad.id()) == null && record.getBooleanOr("padWrecked", false), "The wrecked pad is registered no more");
            int gone = 0;
            for (int x = b.minX() - 1; x <= b.maxX() + 1; x++)
                for (int z : new int[]{b.minZ() - 1, b.maxZ() + 1})
                    if (surface.getBlockState(new BlockPos(x, b.y(), z)).isAir())
                        gone++;
            ctx.assertTrue(gone > 0, "Part of the ring is blown away");
            ctx.assertTrue(surface.getBlockState(new BlockPos(b.minX() + 16, b.y(), b.minZ() + 16)).is(Blocks.DIRT), "The floor under the ship is unharmed");
            ctx.assertTrue(surface.getBlockState(core).is(ModBlocks.STATION_CORE), "The hab beside the pad is spared");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 12000)
    public void aSearchThatFindsNoFreePadGivesThePackageBack(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var player = ctx.makeMockServerPlayerInLevel();
        String region = TestZones.landable(server);
        var surface = server.getLevel(PlanetSurfaces.dimension(server, region));
        // Every hab site in reach has been found unsuitable for a hab.
        for (var site : PadPackages.sites(surface))
        {
            var record = NaturalHabs.consider(surface, site.x(), site.z());
            if (!record.getStringOr("state", "").equals("built"))
                record.putString("state", "skipped");
        }
        var ship = ship(server, region);
        var stack = new ItemStack(PadPackages.ITEM, 1);
        PadPackages.use(server.getLevel(TravelService.SPACE), aboard(ship), player.getUUID(), stack);
        ctx.assertTrue(stack.isEmpty(), "The package is taken while it searches");
        var operation = search(server, ship);
        TestWaits.on(ctx, operation, () ->
        {
            ctx.assertTrue(operation.state() == Operation.State.FAILED, "With no free pad in reach the search fails: " + operation);
            ctx.assertTrue(!WorldStore.get(server).repository().find(ship.getStringOr("id", "")).contains(PadPackages.TAG), "The ship's search is over");
            ctx.assertTrue(player.getInventory().countItem(PadPackages.ITEM) == 1, "The package is given back");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 12000)
    public void onTerraAPackageFindsAVillagePort(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var player = ctx.makeMockServerPlayerInLevel();
        // The first village region chosen for a port; the hab sites nearer the spawn have been found unsuitable.
        var sites = PadPackages.sites(level);
        var target = sites.stream().filter(s -> !s.hab() && VillagePorts.chosen(level.getSeed(), new ChunkPos(s.x(), s.z()))).findFirst().orElseThrow();
        for (var site : sites.subList(0, sites.indexOf(target)))
            if (site.hab())
            {
                var record = NaturalHabs.consider(level, site.x(), site.z());
                ctx.assertTrue(!record.getStringOr("state", "").equals("built"), "No hab near Terra's spawn is built in the test world");
                record.putString("state", "skipped");
            }
        var ports = WorldStore.get(server).section("villagePorts");
        String key = Long.toString(new ChunkPos(target.x(), target.z()).pack());
        if (!ports.getCompoundOrEmpty(key).getStringOr("state", "").equals("built"))
        {
            // The village's port, built as the village's first load builds it, beside a square of test ground.
            var square = TestPlaces.ground(server, 0);
            var computer = VillagePorts.build(level, new BoundingBox(square.getX() + 100, 0, square.getZ() + 100, square.getX() + 160, 40, square.getZ() + 160), 42);
            ctx.assertTrue(computer != null, "A flat site takes the port");
            var record = new CompoundTag();
            record.putString("state", "built");
            record.putLong("computer", computer.asLong());
            ports.put(key, record);
        }
        var computer = BlockPos.of(ports.getCompoundOrEmpty(key).getLongOr("computer", 0));
        var ship = ship(server, LocalSpaces.HOME);
        var stack = new ItemStack(PadPackages.ITEM, 1);
        PadPackages.use(server.getLevel(TravelService.SPACE), aboard(ship), player.getUUID(), stack);
        var operation = search(server, ship);
        TestWaits.onDone(ctx, operation, () ->
        {
            var destination = ShipDestination.selected(WorldStore.get(server).repository().find(ship.getStringOr("id", "")));
            var pad = destination == null ? null : PadRepository.get(server).id(destination.reference());
            ctx.assertTrue(pad != null && pad.dimension().equals(Level.OVERWORLD.identifier().toString()) && pad.computer().equals(computer), "The course is to the village's port");
            ctx.assertTrue(stack.isEmpty() && player.getInventory().countItem(PadPackages.ITEM) == 0, "The package was used");
            ctx.succeed();
        });
    }
}
