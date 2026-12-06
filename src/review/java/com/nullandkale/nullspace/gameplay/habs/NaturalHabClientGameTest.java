package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.travel.BuildJournal;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.worldgen.stations.HabPlanner;
import com.nullandkale.nullspace.worldgen.stations.HabStructure;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.GameType;

/** Real exploration triggers placement; no gallery or direct population entrypoint is called. */
public final class NaturalHabClientGameTest implements FabricClientGameTest
{
    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        String previous = System.getProperty("nullspace.habs.enabled");
        System.setProperty("nullspace.habs.enabled", "false");
        try (var world = ClientWaits.generatedWorld(c, "79419843"))
        {
            ClientWaits.chunksRendered(world.getConnection());
            var found = new CompoundTag[1];
            var surface = new ServerLevel[1];
            world.getServer().runOnServer(server ->
            {
                var player = world.getConnection().getServerPlayer();
                surface[0] = server.getLevel(PlanetSurfaces.dimension(server, "sol_luna"));
                int cell = 20;
                while (HabSites.site(surface[0].getSeed(), cell, 20).spec().size() != StationSpec.Size.COMPACT)
                    cell++;
                var site = HabSites.site(surface[0].getSeed(), cell, 20);
                player.setGameMode(GameType.CREATIVE);
                player.setNoGravity(true);
                player.teleportTo(surface[0], site.x() + HabSites.SPACING, 180, site.z() + HabSites.SPACING, Set.of(), 0, 0, true);
                System.setProperty("nullspace.habs.enabled", "true");
            });
            ClientWaits.teleported(world);
            // What the natural habs system has decided near the player, each step waiting for the event that changes it: a hab built and saved ends the wait;
            // one planned or building is waited for through its build operation (whatever its end: a failed site is skipped and another tried) and the save
            // that releases it; with neither, the system's next pass, where it plans the next.
            while (found[0] == null)
            {
                String[] next = world.getServer().computeOnServer(server ->
                {
                    var records = WorldStore.get(server).section(NaturalHabs.SECTION);
                    String working = null;
                    for (var key : records.keySet())
                    {
                        var record = records.getCompoundOrEmpty(key);
                        if (!record.getStringOr("dimension", "").equals(surface[0].dimension().identifier().toString()))
                            continue;
                        String state = record.getStringOr("state", "");
                        if (state.equals("built") && !BuildJournal.pending(server, record.getStringOr("id", "")))
                        {
                            found[0] = record.copy();
                            return new String[]{"built", key};
                        }
                        if (state.equals("built") || state.equals("planned") || state.equals("building"))
                            working = key;
                    }
                    if (working != null)
                        return new String[]{"working", working};
                    var player = world.getConnection().getServerPlayer();
                    int cx = Math.floorDiv(player.blockPosition().getX(), HabSites.SPACING), cz = Math.floorDiv(player.blockPosition().getZ(), HabSites.SPACING);
                    boolean available = false;
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++)
                        {
                            var site = HabSites.site(surface[0].getSeed(), cx + dx, cz + dz);
                            double distance = Math.hypot(site.x() - player.getX(), site.z() - player.getZ());
                            if (distance < 384 || distance > 1280)
                                continue;
                            String key = surface[0].dimension().identifier() + "/" + (cx + dx) + "/" + (cz + dz);
                            if (!records.contains(key) || !records.getCompoundOrEmpty(key).getStringOr("state", "").equals("skipped"))
                                available = true;
                        }
                    if (!available)
                        throw new AssertionError("Exploration exhausted every nearby hab candidate: " + records);
                    return new String[]{"none", String.valueOf(com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "natural-habs"))};
                });
                if (next[0].equals("working"))
                {
                    String key = next[1];
                    var build = world.getServer().computeOnServer(server -> NaturalHabs.begin(server, key).orElse(null));
                    if (build != null)
                        ClientWaits.waitFor(world.getServer(), server -> build.finished());
                    String id = world.getServer().computeOnServer(server -> WorldStore.get(server).section(NaturalHabs.SECTION).getCompoundOrEmpty(key).getStringOr("id", ""));
                    var saving = world.getServer().computeOnServer(server -> BuildJournal.savingOf(server, id).orElse(null));
                    if (saving != null)
                        ClientWaits.waitFor(world.getServer(), server -> saving.finished());
                    if (build == null && saving == null)
                    {
                        // Nothing of it running: the system's next pass takes it up.
                        long passes = world.getServer().computeOnServer(server -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "natural-habs"));
                        ClientWaits.waitFor(world.getServer(), server -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "natural-habs") > passes);
                    }
                }
                else if (next[0].equals("none"))
                {
                    long passes = Long.parseLong(next[1]);
                    ClientWaits.waitFor(world.getServer(), server -> com.nullandkale.nullspace.core.systems.ServerSystems.passes(server, "natural-habs") > passes);
                }
            }
            System.setProperty("nullspace.habs.enabled", "false");
            var build = HabStructure.build(HabPlanner.generate(StationSpec.read(found[0].getCompoundOrEmpty("spec"))));
            var origin = WorldStore.pos(found[0], "origin");
            var door = origin.offset(build.entrance());
            shoot(c, world, surface[0], door.relative(build.outside(), 24).above(7), build.outside().getOpposite().toYRot(), 18, "nullspace-natural-hab-surface");
            // The hab's pad beside its entrance (docs/design/procedural-generation.md#pad-package), from above its far side, looking back at the door.
            var pad = world.getServer().computeOnServer(server -> com.nullandkale.nullspace.core.save.PadRepository.get(server).id(found[0].getStringOr("pad", "")));
            if (pad == null)
                throw new AssertionError("The hab has no registered pad: " + found[0]);
            var padMiddle = new BlockPos(pad.bounds().minX() + 16, pad.bounds().y(), pad.bounds().minZ() + 16);
            double awayX = padMiddle.getX() - door.getX(), awayZ = padMiddle.getZ() - door.getZ(), away = Math.max(1, Math.hypot(awayX, awayZ));
            var eye = padMiddle.offset((int) Math.round(awayX / away * 30), 30, (int) Math.round(awayZ / away * 30));
            float yaw = (float) Math.toDegrees(Math.atan2(-(door.getX() - eye.getX()), door.getZ() - eye.getZ()));
            shoot(c, world, surface[0], eye, yaw, 35, "nullspace-natural-hab-pad");
            shoot(c, world, surface[0], door.relative(build.outside().getOpposite(), 2), build.outside().getOpposite().toYRot(), 15, "nullspace-natural-hab-entry");
            var room = build.hab().groveRoom();
            var interior = room.interior();
            var middle = origin.offset((interior.x0() + interior.x1()) / 2, room.standY(), (interior.z0() + interior.z1()) / 2);
            shoot(c, world, surface[0], middle.offset(0, 0, -7), 0, -12, "nullspace-natural-hab-grove");
        }
        finally
        {
            if (previous == null)
                System.clearProperty("nullspace.habs.enabled");
            else
                System.setProperty("nullspace.habs.enabled", previous);
        }
        ClientTestEvidence.passed(getClass());
    }

    private static void shoot(ClientGameTestContext c, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world, ServerLevel level, BlockPos at, float yaw, float pitch, String name)
    {
        world.getServer().runOnServer(server ->
        {
            var player = world.getConnection().getServerPlayer();
            player.teleportTo(level, at.getX() + .5, at.getY(), at.getZ() + .5, Set.of(), yaw, pitch, true);
        });
        ClientWaits.arrived(c, world);
        ClientWaits.rendered(c);
        c.takeScreenshot(name);
    }
}
