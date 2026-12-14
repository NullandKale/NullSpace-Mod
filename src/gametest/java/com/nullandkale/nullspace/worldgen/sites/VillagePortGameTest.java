package com.nullandkale.nullspace.worldgen.sites;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/** P8: some villages get a registered landing pad with a Pad Computer and a service hut. */
public final class VillagePortGameTest
{
    @GameTest(maxTicks = 40)
    public void someVillagesGetARegisteredPortWithAServiceHut(GameTestHelper ctx) throws Exception
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        int chosen = 0;
        for (int i = 0; i < 3000; i++)
            if (VillagePorts.chosen(level.getSeed(), new ChunkPos(i, i * 7)))
                chosen++;
        ctx.assertTrue(chosen > 850 && chosen < 1150, "About one village in three gets a port: " + chosen);

        var square = TestPlaces.ground(server, 0);
        var village = new BoundingBox(square.getX() + 100, 0, square.getZ() + 100, square.getX() + 160, 40, square.getZ() + 160);
        var before = PadRegistry.read(server);
        BlockPos computer = null;
        var store = WorldStore.get(server);
        // A village start in this test's own ground that the world has not decided on yet and that gets a port: the port is the game's to build and record.
        var start = new ChunkPos(square.getX() >> 4, square.getZ() >> 4);
        for (int step = 1; !VillagePorts.chosen(level.getSeed(), start) || store.section("villagePorts").contains(Long.toString(start.pack())); step++)
            start = new ChunkPos((square.getX() >> 4) + step, square.getZ() >> 4);
        CompoundTag record = null;
        try
        {
            record = VillagePorts.consider(level, start, village);
            computer = record.getStringOr("state", "").equals("built") ? BlockPos.of(record.getLongOr("computer", 0)) : null;
            ctx.assertTrue(computer != null, "A flat site beside the village takes a port");
            ctx.assertTrue(level.getBlockState(computer).is(PadComputers.BLOCK), "The port has a Pad Computer");
            var at = computer;
            var pad = PadRegistry.read(server).stream().filter(p -> p.computer().equals(at)).findFirst().orElse(null);
            ctx.assertTrue(pad != null && pad.name().contains(" Port"), "Its pad is registered as a port");
            ctx.assertTrue(pad.bounds().minX() > village.maxX() || pad.bounds().maxX() < village.minX() || pad.bounds().minZ() > village.maxZ() || pad.bounds().maxZ() < village.minZ(), "The pad stands outside the village");
            boolean craft = false, door = false;
            for (var p : BlockPos.betweenClosed(computer.offset(-6, -1, -6), computer.offset(1, 3, 6)))
            {
                craft |= level.getBlockState(p).is(Blocks.CRAFTING_TABLE);
                door |= level.getBlockState(p).getBlock() instanceof DoorBlock;
            }
            ctx.assertTrue(craft && door, "The service hut has a door and a crafting table");
            // A crashed tiny ship stands on the pad, nobody's: its controller whole, some machines broken, and the pad blocked until it is cleared.
            ctx.assertTrue(record.contains("wreckMin") && ShipBlueprints.get(record.getStringOr("wreck", "")).tiny(), "The port's pad holds a crashed tiny ship: " + record);
            var wreck = new HullScan.Bounds(BlockPos.of(record.getLongOr("wreckMin", 0)), BlockPos.of(record.getLongOr("wreckMax", 0)));
            boolean helm = false, brokenMachine = false, registered = false;
            for (var p : BlockPos.betweenClosed(wreck.min(), wreck.max()))
            {
                helm |= level.getBlockState(p).is(ModBlocks.COMPUTER);
                brokenMachine |= BuiltInRegistries.BLOCK.getKey(level.getBlockState(p).getBlock()).getPath().startsWith("broken_");
                registered |= store.at(level, p) != null;
            }
            ctx.assertTrue(helm && brokenMachine && !registered, "The wreck keeps its Ship Controller, has broken machines and belongs to nobody");
            var blocked = PadRegistry.inspectState(server, pad);
            ctx.assertTrue(blocked.state() == PadRegistry.State.OCCUPIED, "Nothing lands on the port while the wreck stands on it: " + blocked.state() + " " + blocked.detail());
            var port = record;
            ctx.assertTrue(VillagePorts.clearWreck(level, computer) && !port.contains("wreckMin"), "A Pad Package clears the wreck from orbit, once");
            ctx.assertTrue(!VillagePorts.clearWreck(level, computer), "A cleared port has no wreck left to clear");
            for (int y = 1; y <= 24; y++)
                ctx.assertTrue(level.getBlockState(new BlockPos(pad.bounds().minX() + 8, pad.bounds().y() + y, pad.bounds().minZ() + 8)).isAir(), "The sky over the cleared pad is clear");
            ctx.assertTrue(PadRegistry.inspectState(server, pad).state() == PadRegistry.State.READY, "The cleared pad takes a landing: " + PadRegistry.inspectState(server, pad).detail());
        }
        finally
        {
            PadRepository.get(server).replace(before);
            if (computer != null)
                for (var p : BlockPos.betweenClosed(computer.offset(-8, -2, -12), computer.offset(22, 26, 12)))
                    level.setBlock(p, Blocks.AIR.defaultBlockState(), 18);
        }
        ctx.succeed();
    }
}
