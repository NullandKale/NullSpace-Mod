package com.nullandkale.nullspace.worldgen.sites;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.StructureTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;

/**
 * P8 in a real world: walk up to a generated village that was chosen for a port, let the normal
 * chunk loading find it, and look at the port that was built beside it.
 */
public final class VillagePortClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        // Real terrain and villages: the default preset with a fixed seed.
        try (var world = ClientWaits.generatedWorld(c, "nullspace-village-ports"))
        {
            ClientWaits.chunksRendered(world.getConnection());
            // Find a village whose start chunk is chosen for a port.
            BlockPos village = world.getServer().computeOnServer(server ->
            {
                var level = server.overworld();
                for (int ring = 0; ring < 40; ring++)
                {
                    var origin = new BlockPos(ring * 640, 0, (ring % 5) * 640);
                    var found = level.findNearestMapStructure(StructureTags.VILLAGE, origin, 50, false);
                    if (found != null && VillagePorts.chosen(level.getSeed(), ChunkPos.containing(found)))
                        return found;
                }
                return null;
            });
            if (village == null)
                throw new AssertionError("No village chosen for a port was found");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.SPECTATOR);
                p.teleportTo(server.overworld(), village.getX(), 120, village.getZ(), Set.of(), 0, 60, true);
            });
            ClientWaits.teleported(world);
            String key = Long.toString(ChunkPos.containing(village).pack());
            long[] computer = {0};
            // The port is decided as the village's terrain loads: wait for the decision, however long the loading takes.
            ClientWaits.until(c, () -> computer[0] != 0, "the village port being decided as its terrain loads", () ->
            {
                computer[0] = world.getServer().computeOnServer(server ->
                {
                    var record = WorldStore.get(server).section("villagePorts").getCompoundOrEmpty(key);
                    if (record.getStringOr("state", "").equals("no_site"))
                        return -1L;
                    return record.getLongOr("computer", 0);
                });
            });
            if (computer[0] == -1L)
            {
                // Some villages sit on water or cliffs; the decision is still recorded once.
                ClientTestEvidence.passed(getClass());
                return;
            }
            var at = BlockPos.of(computer[0]);
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                // Above and behind the hut, looking over it to the pad.
                p.teleportTo(server.overworld(), at.getX() - 10, at.getY() + 12, at.getZ() - 14, Set.of(), -35, 35, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-village-port");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                // Inside the service hut.
                p.setGameMode(GameType.CREATIVE);
                p.teleportTo(server.overworld(), at.getX() - 2.5, at.getY(), at.getZ() + 0.5, Set.of(), 90, 10, true);
            });
            ClientWaits.arrived(c, world);
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-village-port-hut");
            ClientTestEvidence.passed(getClass());
        }
    }
}
