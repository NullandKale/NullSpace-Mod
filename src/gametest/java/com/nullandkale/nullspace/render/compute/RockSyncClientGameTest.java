package com.nullandkale.nullspace.render.compute;

import com.nullandkale.nullspace.NullSpaceClient;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmMachines;
import com.nullandkale.nullspace.gameplay.navigation.StarSystems;
import com.nullandkale.nullspace.gameplay.rocks.DroneBayBlockEntity;
import com.nullandkale.nullspace.gameplay.rocks.Rocks;
import com.nullandkale.nullspace.gameplay.scene.SceneCatalog;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan;
import com.nullandkale.nullspace.model.space.BrokenRocks;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;
import com.nullandkale.nullspace.render.effects.DroneTripRenderer;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.ui.screen.FarmScreen;
import com.nullandkale.nullspace.ui.screen.ViewportScreen;

import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

/**
 * A broken rock as a player sees it (docs/design/planet-farms.md#rock-regrowth): through a ship's camera in a rock zone, a rock breaks on the server and is gone
 * from the client's scene and its render list, then comes back when its time comes. Screenshots of the rock standing, broken and back, of a Drone Bay's screen
 * aboard, and of its drones mining seen from the ship's roof, are for review.
 */
public final class RockSyncClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    private static final List<GalaxyPlan.FeatureType> ROCKY = List.of(GalaxyPlan.FeatureType.NEBULA, GalaxyPlan.FeatureType.ROGUE_PLANET, GalaxyPlan.FeatureType.ASTEROID_FIELD);

    /** Whether the client has the rock in the list it renders. */
    private static boolean rendered(String id)
    {
        var encoded = NullSpaceClient.definitions().encoded();
        return encoded != null && PreparedScenes.prepared(encoded).bodies.stream().anyMatch(b -> b.id().equals(id));
    }

    private static long revision()
    {
        var scene = NullSpaceClient.definitions().scene();
        return scene == null ? -1 : scene.revision();
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            String[] zone = {""}, rockId = {""};
            int[] rock = {-1};
            BlockPos[] shipBase = {BlockPos.ZERO};
            world.getServer().runOnServer(server ->
            {
                zone[0] = StarSystems.galaxy(server).features().stream().filter(f -> ROCKY.contains(f.type())).min(Comparator.comparingInt(f -> ROCKY.indexOf(f.type()))).orElseThrow().id();
                var rocks = SpaceDefinitionCodec.decode(SceneCatalog.region(server, zone[0])).instances();
                // A rock of the dense field near the arrival point, big enough to fill part of the view from 30 blocks.
                for (int i = 0; i < rocks.size() && rock[0] < 0; i++)
                    if (rocks.get(i).kind() == 3 && rocks.get(i).id().contains(":near:") && rocks.get(i).radius() >= 7)
                        rock[0] = i;
                if (rock[0] < 0)
                    throw new AssertionError("The rock zone " + zone[0] + " has no rock to look at");
                var target = rocks.get(rock[0]);
                rockId[0] = target.id();
                var level = server.getLevel(TravelService.SPACE);
                var base = new BlockPos(4_200_000, 96, 0);
                shipBase[0] = base;
                var helm = ShipTestFixture.build(level, base);
                var ship = new CompoundTag();
                ship.putString("id", UUID.randomUUID().toString());
                ship.putString("kind", "ship");
                ship.putString("dimension", level.dimension().identifier().toString());
                ship.putString("localSpace", zone[0]);
                ship.putLong("base", base.above().asLong());
                ship.putLong("controller", helm.asLong());
                ship.putInt("width", 8);
                ship.putInt("height", 10);
                ship.putInt("depth", 8);
                var camera = base.offset(6, 4, 3);
                level.setBlock(camera, ModBlocks.CAMERA.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.EAST), 18);
                // The camera 30 blocks west of the rock's surface, looking east at it.
                var lens = Vec3.atCenterOf(camera.subtract(base.above()));
                TestPlaces.sceneAt(ship, target.center().subtract(target.radius() + 30, 0, 0).subtract(lens));
                TestVessels.add(server, ship);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, base.getX() + 5.5, base.getY() + 3, base.getZ() + 3.5, Set.of(), -90, 0, true);
                SceneService.open(p, camera);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof ViewportScreen v && v.viewport() != null && NullSpaceClient.definitions().scene() != null && NullSpaceClient.definitions().scene().id().equals("nullspace:" + zone[0]));
            ClientWaits.rendered(c);
            c.runOnClient(mc ->
            {
                if (!rendered(rockId[0]))
                    throw new AssertionError("The client renders the standing rock " + rockId[0]);
            });
            c.takeScreenshot("nullspace-rock-standing");

            long before = c.computeOnClient(mc -> revision());
            world.getServer().runOnServer(server ->
            {
                if (Rocks.breakRock(server, zone[0], rock[0]).isEmpty())
                    throw new AssertionError("The rock breaks and gives what it held");
            });
            ClientWaits.waitFor(c, mc -> revision() > before && BrokenRocks.isBroken(NullSpaceClient.definitions().encoded(), rock[0]));
            c.runOnClient(mc ->
            {
                if (rendered(rockId[0]))
                    throw new AssertionError("The broken rock is gone from what the client renders");
            });
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-rock-broken");

            long broken = c.computeOnClient(mc -> revision());
            world.getServer().runOnServer(server ->
            {
                // Its time has come: the next read of the region lets it back.
                var scene = SceneCatalog.region(server, zone[0]);
                scene.putLongArray(BrokenRocks.BACK, new long[BrokenRocks.broken(scene).length]);
            });
            ClientWaits.waitFor(c, mc -> revision() > broken && !BrokenRocks.isBroken(NullSpaceClient.definitions().encoded(), rock[0]));
            c.runOnClient(mc ->
            {
                if (!rendered(rockId[0]))
                    throw new AssertionError("The rock that came back is rendered again");
            });
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-rock-back");
            c.runOnClient(mc -> mc.gui.setScreen(null));

            // A Drone Bay beside the ship's chest, with its drones, working the rocks in reach once a hole in the roof above it lets them out.
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                var at = shipBase[0].offset(2, 3, 3);
                level.setBlock(at, FarmBlocks.DRONE_BAY.defaultBlockState(), 18);
                var scoop = (DroneBayBlockEntity) level.getBlockEntity(at);
                scoop.setItem(0, new ItemStack(FarmBlocks.DRONE_ITEM, DroneBayBlockEntity.DRONES));
                FarmMachines.start(level, at);
                world.getConnection().getServerPlayer().openMenu(scoop);
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof FarmScreen);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-drone-bay-screen");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().closeContainer());

            // The drones as a player sees them (playtest, December 6: "are they visible when they mine?"): the roof above the bay opened, the player stands on
            // the roof looking east at the rock, and the shot is taken once a drone is at its rock with its beam on.
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                level.setBlock(shipBase[0].offset(2, 6, 3), Blocks.AIR.defaultBlockState(), 18);
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, shipBase[0].getX() + 1.5, shipBase[0].getY() + 7, shipBase[0].getZ() + 3.5, Set.of(), -90, 5, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> DroneTripRenderer.mining() > 0);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-drones-mining");
        }
        ClientTestEvidence.passed(getClass());
    }
}
