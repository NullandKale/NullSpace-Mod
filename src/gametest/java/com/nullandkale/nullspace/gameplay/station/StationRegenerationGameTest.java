package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.operations.OperationKind;
import com.nullandkale.nullspace.core.operations.Operations;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.testing.TestWaits;

import java.nio.file.*;
import java.util.*;
import java.util.stream.StreamSupport;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.Blocks;

import com.google.gson.*;

public final class StationRegenerationGameTest
{
    @GameTest(maxTicks = 400)
    public void backedUpRebuildRestoresMissingDocksPreservesShipsAndDoesNotRepeat(GameTestHelper ctx) throws Exception
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var store = WorldStore.get(server);
        var base = TestPlaces.ground(ctx, 80);
        var old = StationGameTest.fixtureAt(ctx, level, base, false);
        var id = old.getStringOr("id", "");
        for (var port : DockingPorts.ports(level, old))
            level.setBlock(port.controller(), Blocks.QUARTZ_BLOCK.defaultBlockState(), 18);
        ctx.assertTrue(DockingPorts.ports(level, old).isEmpty(), "Reproduce the saved world's missing docking bases");
        var other = new CompoundTag();
        other.putString("id", UUID.randomUUID().toString());
        other.putString("home", "Keep this ship");
        other.putInt("cargoMarker", 71);
        TestVessels.add(store, other);
        var chest = StreamSupport.stream(BlockPos.betweenClosed(base, base.offset(31, 31, 31)).spliterator(), false).filter(at -> level.getBlockEntity(at) instanceof Container).map(BlockPos::immutable).findFirst().orElseThrow();
        var oldCargo = (Container) level.getBlockEntity(chest);
        oldCargo.setItem(0, new ItemStack(Items.DIAMOND, 17));
        var outside = base.offset(40, 3, 8);
        level.setBlock(outside, Blocks.DIAMOND_BLOCK.defaultBlockState(), 18);
        store.save();
        var backup = store.directory.resolve("regeneration-test-backup");
        Files.createDirectories(backup.resolve("nullspace"));
        Files.copy(store.storeFile(), backup.resolve("nullspace").resolve(store.storeFile().getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
        var request = new JsonObject();
        request.addProperty("version", 1);
        request.addProperty("id", UUID.randomUUID().toString());
        request.addProperty("sourceSha256", StationRegeneration.sha(store.storeFile()));
        request.addProperty("backup", backup.toAbsolutePath().toString());
        var ids = new JsonArray();
        ids.add(id);
        request.add("stations", ids);
        var file = StationRegeneration.request(server);
        var original = store.snapshot();
        var invalid = request.deepCopy();
        var wrongIds = new JsonArray();
        wrongIds.add(other.getStringOr("id", ""));
        invalid.add("stations", wrongIds);
        Files.writeString(file, invalid.toString());
        boolean refused = false;
        try
        {
            StationRegeneration.applyPending(server);
        }
        catch (NotReady loading)
        {
            throw loading;
        }
        catch (IllegalArgumentException expected)
        {
            refused = expected.getMessage().contains("is a ship");
        }
        ctx.assertTrue(refused && store.snapshot().equals(original), "A ship cannot be included in a regeneration request");
        Files.writeString(file, request.toString());
        ctx.assertTrue(StationRegeneration.applyPending(server) == 1, "Explicit request queues the current template");
        var station = store.repository().find(id);
        ctx.assertTrue(!StationAccess.ready(station), "Regeneration is a persisted construction job");
        ctx.assertTrue(store.repository().find(other.getStringOr("id", "")).equals(other), "Other ship records are untouched");
        var rebuild = Operations.current(server, StationBuilds.BUILD, id).orElseThrow();
        StationBuilds.step(server, rebuild, id);
        long blocksBefore = StreamSupport.stream(BlockPos.betweenClosed(base, base.offset(31, 31, 31)).spliterator(), false).filter(at -> !level.getBlockState(at).isAir()).count();
        var visitor = ctx.makeMockServerPlayerInLevel();
        visitor.teleportTo(base.getX() + 8.5, base.getY() + 3, base.getZ() + 8.5);
        for (int pause = 0; pause < 3; pause++)
            ctx.assertTrue(StationBuilds.step(server, rebuild, id) == OperationKind.Step.WAITING && rebuild.note().contains("players aboard"), "A visitor aboard makes the rebuild wait: " + rebuild);
        long blocksAfter = StreamSupport.stream(BlockPos.betweenClosed(base, base.offset(31, 31, 31)).spliterator(), false).filter(at -> !level.getBlockState(at).isAir()).count();
        ctx.assertTrue(blocksBefore == blocksAfter, "An unexpected visitor pauses regeneration instead of being cleared with the station");
        visitor.teleportTo(base.getX() + 50, base.getY() + 3, base.getZ() + 8);
        server.getPlayerList().remove(visitor);
        // The server's scheduler replays the station: a rebuild first waits for the entities of its area to load, then places its blocks.
        TestWaits.onDone(ctx, rebuild, () ->
        {
            try
            {
                ctx.assertTrue(StationAccess.ready(station) && DockingPorts.ports(level, station).size() == 2, "Both current compact ports exist after replay");
                ctx.assertTrue(WorldStore.pos(station, "base").equals(base), "Station identity and location survive regeneration");
                ctx.assertTrue(HullEntities.inBox(level, Entity.class, WorldStore.bounds(station).box()).stream().noneMatch(e -> e instanceof ItemEntity), "Old container contents are reset without dropping duplicate cargo into space");
                ctx.assertTrue(level.getBlockState(outside).is(Blocks.DIAMOND_BLOCK), "Blocks outside the station remain intact");
                var barrel = chest;
                var inventory = (Container) level.getBlockEntity(barrel);
                inventory.setItem(0, new ItemStack(Items.DIAMOND, 7));
                var archive = file.resolveSibling("station-regeneration-queued-" + request.get("id").getAsString() + ".json");
                Files.copy(archive, file, StandardCopyOption.REPLACE_EXISTING);
                ctx.assertTrue(StationRegeneration.applyPending(server) == 0 && StationAccess.ready(station), "A completed request never rebuilds on revisit");
                ctx.assertTrue(inventory.getItem(0).is(Items.DIAMOND) && inventory.getItem(0).getCount() == 7, "Later station edits and cargo survive duplicate requests");
                TestVessels.removeIf(store, t -> Set.of(id, other.getStringOr("id", "")).contains(((CompoundTag) t).getStringOr("id", "")));
                ctx.succeed();
            }
            catch (RuntimeException failed)
            {
                throw failed;
            }
            catch (Exception failed)
            {
                throw new IllegalStateException(failed);
            }
        });
    }
}
