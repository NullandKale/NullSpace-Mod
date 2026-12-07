package com.nullandkale.nullspace.gameplay.habs;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.shipyard.HabGallery;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationService;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.shipgen.Spec.Maker;
import com.nullandkale.nullspace.worldgen.stations.HabPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationPlan.Use;
import com.nullandkale.nullspace.worldgen.stations.StationSpec;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** A hab in the gallery is a registered station, its Station Core is the real controller, and its systems see the hab and not the rock round it. */
public final class HabVesselGameTest
{
    public static void checkRegistered(GameTestHelper ctx, HabGallery.Placed placed)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var plan = placed.build().hab().plan();
        var store = WorldStore.get(server);
        var vessel = store.repository().find(HabVessels.idAt(level, placed.origin()));
        ctx.assertTrue(vessel != null && StationAccess.station(vessel) && StationAccess.ready(vessel) && HabVessels.is(vessel), "The hab is a registered, ready station vessel");
        var core = WorldStore.pos(vessel, "controller");
        ctx.assertTrue(level.getBlockState(core).is(ModBlocks.STATION_CORE), "Its controller is a Station Core: " + level.getBlockState(core));
        var room = plan.rooms(Use.CONTROLLER_ROOM).getFirst().interior();
        var local = core.subtract(placed.origin());
        ctx.assertTrue(local.getX() >= room.x0() && local.getX() <= room.x1() && local.getZ() >= room.z0() && local.getZ() <= room.z1(), "The core stands in the controller room");
        ctx.assertTrue(store.at(level, core) == vessel, "The vessel is found from its core's position");
        // Its blocks are its own, not the rock: about as many as the build placed.
        long own = placed.build().plan().blocks().values().stream().filter(b -> !b.isAir()).count();
        var connected = ShipSystems.connected(level, vessel);
        ctx.assertTrue(connected.size() >= own * 0.99 && connected.size() <= own, "The vessel is the hab's blocks (" + own + ") and not the rock round it: " + connected.size());
        // The Station Core reports its power, air and doors. How long it takes is logged for review, not judged: real time depends on the machine.
        var player = ctx.makeMockServerPlayerInLevel();
        long started = System.nanoTime();
        var text = StationService.status(player, vessel, core);
        long ms = (System.nanoTime() - started) / 1_000_000;
        com.nullandkale.nullspace.NullSpace.LOGGER.info("HAB VESSEL status took {} ms: {}", ms, text.replace('\n', '|'));
        ctx.assertTrue(text.contains("Power:") && text.contains("Fuel:") && text.contains("Air:") && text.contains("Door nodes"), "The Station Core shows power, fuel, air and doors: " + text);
        // A large vessel is saved from its own records: its air and seals are kept as runs, and neither is read back from the world.
        ShipSystems.flushLargeAir(server);
        var systems = vessel.getCompoundOrEmpty("systems");
        ctx.assertTrue(systems.getIntArray("airz").isPresent() && systems.getIntArray("sealz").isPresent() && systems.getIntArray("air").isEmpty(), "The air and the seals are saved as runs");
        ctx.assertTrue(systems.getIntArray("sealz").orElseThrow().length < 200_000, "The seals are a few runs, not a cell each");
        // A hab is given no free fuel; coal in a generator is fuel.
        ctx.assertTrue(FuelSystem.available(level, vessel) == 0, "No free fuel in a hab: " + FuelSystem.available(level, vessel));
        var generator = connected.stream().filter(p -> level.getBlockState(p).is(ModBlocks.GENERATOR)).findFirst().orElseThrow();
        ((MachineBlockEntity) level.getBlockEntity(generator)).setItem(3, new ItemStack(Items.COAL, 8));
        ctx.assertTrue(FuelSystem.available(level, vessel) > 0, "Coal in a generator is fuel for the hab");
        server.getPlayerList().remove(player);
    }

    /**
     * A large hab with nobody near lets go of what it holds for its air (a few numbers for each of its millions of cells, about a hundred megabytes for
     * the largest) once its chunks have unloaded, and keeps it in its record. Asking about its air reads it back as it was, after which it is let go again;
     * a player coming near wakes it. The test starts with the hab's chunks held, and {@code chunks} holds or lets them go.
     */
    public static void checkSleep(GameTestHelper ctx, HabGallery.Placed placed, java.util.function.Consumer<Boolean> chunks, Runnable then)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        // Always the store's current record: another test in this JVM may replace the store's records, and a runtime is kept per record.
        String id = HabVessels.idAt(level, placed.origin());
        java.util.function.Supplier<net.minecraft.nbt.CompoundTag> vessel = () -> WorldStore.get(server).repository().find(id);
        var core = WorldStore.pos(vessel.get(), "controller");
        var visitor = ctx.makeMockServerPlayerInLevel();
        visitor.teleportTo(level, core.getX() + 0.5, core.getY() + 1, core.getZ() + 0.5, java.util.Set.of(), 0, 0, true);
        TestWaits.describing(ctx, () -> "the hab holding its air with a player in it");
        TestWaits.until(ctx, () -> ShipSystems.holdsAir(server, vessel.get()), () ->
        {
            long held = air(level, vessel.get());
            ctx.assertTrue(held > 0, "The hab has air while a player is in it: " + held);
            server.getPlayerList().remove(visitor);
            chunks.accept(false);
            TestWaits.describing(ctx, () -> "the hab letting go of its air with nobody near and its chunks unloaded");
            TestWaits.until(ctx, () -> !ShipSystems.holdsAir(server, vessel.get()), () ->
            {
                var systems = vessel.get().getCompoundOrEmpty("systems");
                ctx.assertTrue(systems.getIntArray("airz").isPresent() && systems.getIntArray("sealz").isPresent() && systems.getLongArray("candidates").isPresent(), "The hab's air, seals and devices are in its record while it sleeps");
                // Read back from the record: as it was, but for the air of the cells the block change of checkAirUpdates sealed, if its rooms were not
                // worked out again before the hab slept.
                long read = air(level, vessel.get());
                ctx.assertTrue(ShipSystems.holdsAir(server, vessel.get()), "Asking about a sleeping hab's air reads it back");
                ctx.assertTrue(Math.abs(read - held) <= held / 100, "The hab's air is what it had before it slept: " + read + " now, " + held + " then");
                TestWaits.describing(ctx, () -> "the hab letting go again of the air that was read back, with nobody near");
                TestWaits.until(ctx, () -> !ShipSystems.holdsAir(server, vessel.get()), () ->
                {
                    var returning = ctx.makeMockServerPlayerInLevel();
                    returning.teleportTo(level, core.getX() + 0.5, core.getY() + 1, core.getZ() + 0.5, java.util.Set.of(), 0, 0, true);
                    TestWaits.describing(ctx, () -> "the hab waking for a player who came back");
                    TestWaits.until(ctx, () -> ShipSystems.holdsAir(server, vessel.get()), () ->
                    {
                        ctx.assertTrue(Math.abs(air(level, vessel.get()) - held) <= held / 100, "The hab woke with the air it had: " + air(level, vessel.get()) + " now, " + held + " then");
                        server.getPlayerList().remove(returning);
                        then.run();
                    });
                });
            });
        });
    }

    private static long air(net.minecraft.server.level.ServerLevel level, net.minecraft.nbt.CompoundTag vessel)
    {
        return com.nullandkale.nullspace.gameplay.systems.ShipAir.rooms(level, vessel).stream().mapToLong(com.nullandkale.nullspace.gameplay.systems.ShipAir.RoomReading::quantity).sum();
    }

    /** What a large hab costs the server tick while it runs, and what one block change costs: measured, since a player in one noticed lag. */
    public static void checkAirUpdates(GameTestHelper ctx, HabGallery.Placed placed, Runnable then)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var tick = new Runnable[1];
        var phase = new int[]{1, 0};
        var worst = new long[]{0, 0};
        var rebuilds = new long[]{0, 0};
        var total = new long[]{0, 0};
        var vessel = new net.minecraft.nbt.CompoundTag[]{WorldStore.get(server).repository().find(HabVessels.idAt(level, placed.origin()))};
        var edit = new net.minecraft.core.BlockPos[]{WorldStore.pos(vessel[0], "controller").offset(2, 0, 2)};
        tick[0] = () ->
        {
            // Always the store's current record: another test in this JVM may have replaced the store's records, and a runtime is kept per record.
            vessel[0] = WorldStore.get(server).repository().find(vessel[0].getStringOr("id", ""));
            long started = System.nanoTime();
            ShipSystems.stepNow(level, vessel[0]);
            long ms = (System.nanoTime() - started) / 1_000_000;
            int stage = phase[0] == 1 ? 0 : 1;
            worst[stage] = Math.max(worst[stage], ms);
            total[stage] += ms;
            phase[1]++;
            if (phase[0] == 1 && phase[1] == 200)
            {
                // A block next to a door's frame changes: stone where there was air, as a player placing a block would.
                level.setBlock(edit[0], net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                level.setBlock(edit[0].above(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState(), 3);
                phase[0] = 2;
                phase[1] = 0;
                rebuilds[1] = ShipSystems.airRebuilds(level, vessel[0]);
            }
            if (phase[0] == 2 && phase[1] == 200)
            {
                rebuilds[0] = ShipSystems.airRebuilds(level, vessel[0]) - rebuilds[1];
                com.nullandkale.nullspace.NullSpace.LOGGER.info("HAB VESSEL TICK steady: avg {} ms, worst {} ms over 200 ticks; after a block change: avg {} ms, worst {} ms over 200 ticks", total[0] / 200.0, worst[0], total[1] / 200.0, worst[1]);
                long flushed = System.nanoTime();
                ShipSystems.flushLargeAir(server);
                com.nullandkale.nullspace.NullSpace.LOGGER.info("HAB VESSEL flush of the air and seals took {} ms", (System.nanoTime() - flushed) / 1_000_000);
                // What a block change must not do is work the vessel's air out in full on the server thread: its seals change a cell at a time and its air
                // is worked out on a worker. (The device list may be found again on the server thread: that reads a few thousand cells.) That is asserted
                // by counting full air passes, not milliseconds, which a slow machine would change.
                ctx.assertTrue(rebuilds[0] == 0, "A block change in a large hab works no air out on the server thread: " + rebuilds[0] + " full passes");
                then.run();
                return;
            }
            TestWaits.afterTicks(ctx, 1, "the next tick to measure", () -> tick[0].run());
        };
        tick[0].run();
    }
}
