package com.nullandkale.nullspace.gameplay.farms;

import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Pictures of the farms for the owner's review (docs/development/0.10.0-build-plan.md#commit-2-drones-and-the-tree-farm): a Tree Farm's ring with a giant
 * jungle tree, a birch and a spruce, its drones out felling them, a drone close up, the farm's screen; a Mining Laser's beam down its shaft and its screen.
 * Single player, so both machines are kept loaded as the host's.
 */
public final class FarmGalleryClientGameTest implements FabricClientGameTest
{
    /** The ring's floor is this square; the farm stands on its west side. */
    private static final int SIZE = com.nullandkale.nullspace.gameplay.shipyard.FarmGallery.SIZE;

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            var corner = new BlockPos[1];
            var laser = new BlockPos[1];
            world.getServer().runOnServer(server ->
            {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                var level = (ServerLevel) p.level();
                var ground = level.getHeightmapPos(Heightmap.Types.WORLD_SURFACE, p.blockPosition().offset(12, 0, -6)).below();
                corner[0] = ground;
                // The same farm and laser as the shipyard's farm gallery, south of the ring here so the pictures frame them.
                com.nullandkale.nullspace.gameplay.shipyard.FarmGallery.treeFarm(level, ground, p);
                laser[0] = com.nullandkale.nullspace.gameplay.shipyard.FarmGallery.laser(level, ground.offset(SIZE / 2 + 1, 0, SIZE + 10), p);
            });
            // Read on the server's thread: the level the player is in.
            var level = (java.util.function.Supplier<ServerLevel>) () -> (ServerLevel) world.getConnection().getServerPlayer().level();
            var farmAt = new BlockPos(corner[0].getX(), corner[0].getY() + 1, corner[0].getZ() + 1 + SIZE / 2);
            // The drones out and up in the trees: the farm at work from the south-west, above the ring.
            boolean[] up = {false};
            String[] seen = {""};
            ClientWaits.until(c, () -> up[0], "two drones up in the trees", () -> up[0] = world.getServer().computeOnServer(server ->
            {
                var entity = farm(level.get(), farmAt);
                String state = entity.status() + ", " + entity.out() + " out, felled " + entity.felled() + ", running " + FarmMachines.running(level.get(), farmAt).isPresent();
                if (!state.equals(seen[0]))
                    com.nullandkale.nullspace.NullSpace.LOGGER.info("Farm gallery: the farm is {}", seen[0] = state);
                if (FarmMachines.running(level.get(), farmAt).isEmpty() && entity.status().stops())
                    throw new AssertionError("The gallery's farm stopped: " + state + "; its ring: " + entity.ringReport());
                return entity.drones().stream().filter(d -> d.getY() > farmAt.getY() + 4).count() >= 2;
            }));
            // From the north-west, above the ring, away from the laser's mound to the south.
            shoot(c, world, corner[0].getX() - 7.5, corner[0].getY() + 16, corner[0].getZ() - 7.5, -45, 30, "nullspace-tree-farm-drones-at-work");
            world.getServer().runOnServer(server ->
            {
                // The camera outside the drone, away from the middle of the ring where the trees are, looking at it.
                var drone = farm(level.get(), farmAt).drones().getFirst();
                double dx = drone.getX() - (corner[0].getX() + (SIZE + 2) / 2.0), dz = drone.getZ() - (corner[0].getZ() + (SIZE + 2) / 2.0), length = Math.max(1.0E-3, Math.sqrt(dx * dx + dz * dz));
                double x = drone.getX() + dx / length * 3, z = drone.getZ() + dz / length * 3;
                float yaw = (float) (Math.atan2(drone.getZ() - z, drone.getX() - x) * 180 / Math.PI) - 90;
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level.get(), x, drone.getY() - 1.2, z, Set.of(), yaw, 10, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-tree-farm-drone-close-up");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().openMenu(farm(level.get(), farmAt)));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.FarmScreen);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-tree-farm-screen");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().closeContainer());
            // The laser: wait for a shot, then look down its shaft while the beam is drawn.
            boolean[] fired = {false};
            ClientWaits.until(c, () -> fired[0], "a fresh shot of the laser", () -> fired[0] = world.getServer().computeOnServer(server -> laser(level.get(), laser[0]).shots() >= 3 && level.get().getGameTime() - laser(level.get(), laser[0]).firedAt() < 4));
            shoot(c, world, laser[0].getX() + 2.5, laser[0].getY() + 4, laser[0].getZ() + 3.5, 145, 62, "nullspace-mining-laser-beam");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().openMenu(laser(level.get(), laser[0])));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof com.nullandkale.nullspace.ui.screen.FarmScreen);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-mining-laser-screen");
            world.getServer().runOnServer(server -> world.getConnection().getServerPlayer().closeContainer());
        }
        ClientTestEvidence.passed(getClass());
    }

    private static TreeFarmBlockEntity farm(ServerLevel level, BlockPos at)
    {
        return (TreeFarmBlockEntity) level.getBlockEntity(at);
    }

    private static MiningLaserBlockEntity laser(ServerLevel level, BlockPos at)
    {
        return (MiningLaserBlockEntity) level.getBlockEntity(at);
    }

    /** Puts the player at a spot, looking the given way, lets the picture settle, and takes it. */
    private static void shoot(ClientGameTestContext c, TestSingleplayerContext world, double x, double y, double z, float yaw, float pitch, String name)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            p.getAbilities().flying = true;
            p.onUpdateAbilities();
            p.teleportTo((ServerLevel) p.level(), x, y, z, Set.of(), yaw, pitch, true);
        });
        ClientWaits.arrived(c, world);
        ClientWaits.rendered(c);
        c.takeScreenshot(name);
    }
}
