package com.nullandkale.nullspace.gameplay.pads;

import com.nullandkale.nullspace.content.BrokenMachines;
import com.nullandkale.nullspace.core.operations.Operation;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.habs.NaturalHabs;
import com.nullandkale.nullspace.gameplay.navigation.ShipDestination;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.testing.TestZones;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;

/**
 * The Pad Package (docs/design/procedural-generation.md#pad-package, docs/development/0.10.0-build-plan.md#commit-4-pads-the-pad-package-and-the-release)
 * in the test server's world, which generates no structures and so builds no habs: used in orbit, a package gives the nearest hab site only its pad, where
 * the hab's would stand, sets the ship's course to it and is taken; refused off a ship, aboard a station or where there is nothing to land on, it is kept; a
 * ship that leaves orbit gets it back. Landing on the pad wrecks it as a crash wrecks its pad and unregisters it, and the pad mended is the player's. A hab
 * built with its pad, and the landing that spares the hab, are in NaturalHabGameTest; the package in a world with habs and villages is in
 * PadPackageClientGameTest.
 */
public final class PadPackageGameTest
{
    /** A reference ship in orbit of a region, its record's fields as a real ship's. */
    public static CompoundTag ship(MinecraftServer server, String region)
    {
        return ship(server, region, "ship");
    }

    /** A reference vessel of a kind ("ship" or "station") in orbit of a region, its record's fields as a real one's. */
    public static CompoundTag ship(MinecraftServer server, String region, String kind)
    {
        var level = server.getLevel(TravelService.SPACE);
        var base = TestPlaces.space(server);
        var helm = ShipTestFixture.build(level, base);
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("kind", kind);
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putString("localSpace", region);
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("height", 10);
        ship.putInt("depth", 8);
        return TestVessels.add(server, ship);
    }

    /** A place aboard a reference ship, where a player would use a package. */
    public static BlockPos aboard(CompoundTag ship)
    {
        return WorldStore.pos(ship, "base").offset(3, 2, 3);
    }

    private static Operation search(MinecraftServer server, CompoundTag ship)
    {
        return Operations.current(server, PadPackages.SEARCH, ship.getStringOr("id", "")).orElseThrow(() -> new IllegalStateException("The package started no search"));
    }

    @GameTest(maxTicks = 600000)
    public void inAWorldWithoutHabsAPackageGivesTheNearestHabSiteOnlyItsPadWhichTheLandingWrecks(GameTestHelper ctx)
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
        ctx.assertTrue(refused.equals("This ship's Pad Package is already searching.") && stack.getCount() == 1, "A second package waits for the first: " + refused);
        var operation = search(server, ship);
        TestWaits.onDone(ctx, operation, () ->
        {
            var after = WorldStore.get(server).repository().find(ship.getStringOr("id", ""));
            var destination = ShipDestination.selected(after);
            ctx.assertTrue(!after.contains(PadPackages.TAG) && destination != null && destination.kind() == ShipDestination.Kind.PAD && destination.region().equals(region), "The search ends by setting a course to a pad over " + region);
            var pad = PadRepository.get(server).id(destination.reference());
            ctx.assertTrue(pad != null, "The course is to a registered pad");
            var record = HabPads.hab(server, pad.id()).orElseThrow(() -> new IllegalStateException("The pad is a hab site's"));
            var surface = WorldStore.level(server, pad.dimension());
            ctx.assertTrue(!NaturalHabs.builds(surface), "The test server's world builds no habs");
            ctx.assertTrue(record.getStringOr("state", "").equals("built") && record.getBooleanOr("padOnly", false) && !record.contains("id"), "The site is given only its pad, and no hab is registered there");
            ctx.assertTrue(pad.name().startsWith("Landing "), "A pad with no hab is not named after one: " + pad.name());
            // The nearest hab site that suits: every site before it was found unsuitable.
            var sites = PadPackages.sites(surface);
            int index = 0;
            while (sites.get(index).x() != record.getIntOr("cellX", 0) || sites.get(index).z() != record.getIntOr("cellZ", 0))
            {
                ctx.assertTrue(NaturalHabs.consider(surface, sites.get(index).x(), sites.get(index).z()).getStringOr("state", "").equals("skipped"), "Every nearer hab site was found unsuitable");
                index++;
            }
            var b = pad.bounds();
            ctx.assertTrue(b.width() == HabPads.SIDE && b.depth() == HabPads.SIDE, "A hab site's pad takes the largest ship");
            var min = WorldStore.pos(record, "min");
            var max = WorldStore.pos(record, "max");
            ctx.assertTrue(min.getX() == b.minX() - 1 && max.getX() == b.maxX() + 1 && min.getZ() == b.minZ() - 1 && max.getZ() == b.maxZ() + 1, "Nothing but the pad and its ring was built");
            ctx.assertTrue(surface.getBlockState(pad.computer()).is(PadComputers.BLOCK), "The pad has its Pad Computer");
            ctx.assertTrue(surface.getBlockState(new BlockPos(b.minX() + 16, b.y(), b.minZ() + 16)).is(Blocks.DIRT) && surface.getBlockState(new BlockPos(b.minX() - 1, b.y(), b.minZ() + 3)).is(Blocks.COBBLESTONE), "It is a dirt floor in a cobblestone ring");
            for (int y = 1; y <= 32; y++)
                ctx.assertTrue(surface.getBlockState(new BlockPos(b.minX() + 16, b.y() + y, b.minZ() + 16)).isAir(), "The sky over the pad is clear");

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

            // Mended and given a new computer, it is the player's pad: registered again as any pad is, and a landing leaves it alone.
            for (int x = b.minX() - 1; x <= b.maxX() + 1; x++)
                for (int z = b.minZ() - 1; z <= b.maxZ() + 1; z++)
                {
                    boolean ring = x < b.minX() || x > b.maxX() || z < b.minZ() || z > b.maxZ();
                    var at = new BlockPos(x, b.y(), z);
                    if (ring && !surface.getBlockState(at).is(Blocks.COBBLESTONE))
                        surface.setBlock(at, Blocks.COBBLESTONE.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_ALL);
                }
            surface.setBlock(pad.computer(), PadComputers.BLOCK.defaultBlockState().setValue(com.nullandkale.nullspace.content.machine.PadComputerBlock.FACING, net.minecraft.core.Direction.WEST), net.minecraft.world.level.block.Block.UPDATE_ALL);
            var scan = PadComputers.inspect(surface, pad.computer());
            ctx.assertTrue(scan.valid() && scan.pad().equals(b), "The mended ring is a pad again: " + scan.message());
            String registered;
            try
            {
                registered = PadComputers.register(surface, pad.computer(), scan.pad(), "Mended " + pad.name());
            }
            catch (java.io.IOException error)
            {
                throw new java.io.UncheckedIOException(error);
            }
            ctx.assertTrue(registered.startsWith("Registered"), "It registers: " + registered);
            var mended = PadRegistry.read(server).stream().filter(p -> p.dimension().equals(pad.dimension()) && p.computer().equals(pad.computer())).findFirst().orElseThrow();
            ctx.assertTrue(!mended.id().equals(pad.id()) && HabPads.hab(server, mended.id()).isEmpty(), "The mended pad is the player's, not the site's");
            HabPads.landed(server, mended.id());
            ctx.assertTrue(surface.getBlockState(pad.computer()).is(PadComputers.BLOCK) && PadRepository.get(server).id(mended.id()) != null, "A landing on the mended pad leaves it as it is");
            ctx.succeed();
        });
    }

    @GameTest(maxTicks = 12000)
    public void aShipThatLeavesOrbitGetsItsPackageBackAndAStationIsRefused(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var space = server.getLevel(TravelService.SPACE);
        var player = ctx.makeMockServerPlayerInLevel();
        String region = TestZones.landable(server);
        var stack = new ItemStack(PadPackages.ITEM, 1);
        var station = ship(server, region, "station");
        String refused = PadPackages.use(space, aboard(station), player.getUUID(), stack);
        ctx.assertTrue(refused.startsWith("Use the Pad Package aboard a ship") && stack.getCount() == 1, "A station is no ship to bring down, and the package is kept: " + refused);
        var ship = ship(server, region, "ship");
        String id = ship.getStringOr("id", "");
        PadPackages.use(space, aboard(ship), player.getUUID(), stack);
        ctx.assertTrue(stack.isEmpty(), "The package is taken while it searches");
        var operation = search(server, ship);
        // The ship leaves for a nebula before the search has looked at a site: it is no longer in orbit of the body it was used over.
        String nebula = StarSystems.galaxy(server).features().stream().filter(f -> f.type() == GalaxyPlan.FeatureType.NEBULA).findFirst().orElseThrow().id();
        WorldStore.get(server).repository().mutate(new ShipRepository.ShipId(id), ShipRepository.Mutation.CONFIGURATION, candidate -> candidate.putString("localSpace", nebula));
        TestWaits.on(ctx, operation, () ->
        {
            ctx.assertTrue(operation.state() == Operation.State.FAILED, "A ship that left orbit stops the search: " + operation);
            var after = WorldStore.get(server).repository().find(id);
            ctx.assertTrue(!after.contains(PadPackages.TAG) && ShipDestination.selected(after) == null, "The search is over and set no course");
            ctx.assertTrue(player.getInventory().countItem(PadPackages.ITEM) == 1, "The package is given back");
            ctx.succeed();
        });
    }
}
