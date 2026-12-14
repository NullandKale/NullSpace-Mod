package com.nullandkale.nullspace.gameplay.computer;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.model.computer.ComputerImageCodec;
import com.nullandkale.nullspace.model.computer.KeyboardPackets;
import com.nullandkale.nullspace.model.computer.VirtualComputer;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;

import io.netty.buffer.Unpooled;

/** Session, range, input-budget and registry boundaries of {@link ComputerService}. */
public final class ComputerServiceBoundaryGameTest
{
    private static final UUID NONE = new UUID(0, 0);

    /** Each test's own square of ground, where all its terminals stand together. */
    private static final Map<GameTestHelper, BlockPos> GROUND = Collections.synchronizedMap(new WeakHashMap<>());

    private static BlockPos terminal(GameTestHelper ctx, int index)
    {
        var pos = GROUND.computeIfAbsent(ctx, test -> TestPlaces.ground(test, 80)).offset(index % 20 * 2, 0, index / 20 * 2);
        ctx.getLevel().setBlock(pos, ModBlocks.TERMINAL.defaultBlockState(), 18);
        return pos;
    }

    /** Opens and immediately closes, so a refused open is never masked by a stale session. */
    private static UUID openAndClose(ServerPlayer player, BlockPos pos)
    {
        player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
        ComputerService.open(player, pos);
        var session = ComputerService.session(player);
        if (!session.equals(NONE))
            ComputerService.input(player, new ComputerService.Input(session, "", true));
        return session;
    }

    private static String key(GameTestHelper ctx, BlockPos pos)
    {
        return ctx.getLevel().dimension().identifier() + "/" + pos.asLong();
    }

    private static VirtualComputer durable(GameTestHelper ctx, String key) throws Exception
    {
        var server = ctx.getLevel().getServer();
        var store = WorldStore.get(server);
        ComputerService.flush(server);
        store.save();
        var record = WorldStore.read(store.storeFile()).getCompoundOrEmpty("standaloneComputers").getCompoundOrEmpty(key);
        var computer = new VirtualComputer((n, a) -> 0);
        computer.restore(ComputerImageCodec.decode(record.get("image")));
        return computer;
    }

    private static void cleanUp(GameTestHelper ctx, Collection<String> keys, Collection<BlockPos> blocks, ServerPlayer... players)
    {
        var server = ctx.getLevel().getServer();
        var section = WorldStore.get(server).section("standaloneComputers");
        for (var key : keys)
            section.remove(key);
        for (var pos : blocks)
            ctx.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
        ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);
        for (var player : players)
            server.getPlayerList().remove(player);
    }

    @GameTest
    public void theWorldComputerLimitRefusesNewTerminalsButKeepsExistingOnesUsable(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var player = ctx.makeMockServerPlayerInLevel();
        var keys = new ArrayList<String>();
        var blocks = new ArrayList<BlockPos>();
        try
        {
            ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);
            BlockPos first = null;
            int refusedAt = -1;
            for (int i = 0; i < 300; i++)
            {
                var pos = terminal(ctx, i);
                blocks.add(pos);
                keys.add(key(ctx, pos));
                if (first == null)
                    first = pos;
                if (openAndClose(player, pos).equals(NONE))
                {
                    refusedAt = i;
                    break;
                }
                ctx.assertTrue(ComputerService.usage(server).machines() <= 256, "The registry never exceeds its documented bound");
            }
            ctx.assertTrue(refusedAt > 0, "A finite limit must eventually refuse a new terminal");
            ctx.assertTrue(ComputerService.usage(server).machines() == 256, "The refusal happens exactly at the limit: " + ComputerService.usage(server).machines());
            ctx.assertTrue(!openAndClose(player, first).equals(NONE), "An existing computer still opens when the registry is full");
        }
        finally
        {
            cleanUp(ctx, keys, blocks, player);
        }
        ctx.succeed();
    }

    /** Broken terminals must release registry capacity; this regression previously had its annotation removed. */
    @GameTest
    public void brokenTerminalsReleaseTheirComputerSlots(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var player = ctx.makeMockServerPlayerInLevel();
        var keys = new ArrayList<String>();
        var blocks = new ArrayList<BlockPos>();
        try
        {
            ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);
            int created = 0;
            for (int i = 0; i < 300; i++)
            {
                var pos = terminal(ctx, i);
                blocks.add(pos);
                keys.add(key(ctx, pos));
                if (openAndClose(player, pos).equals(NONE))
                    break;
                created++;
            }
            for (var pos : blocks)
                ctx.getLevel().setBlock(pos, Blocks.AIR.defaultBlockState(), 18);
            ctx.assertTrue(ComputerService.usage(server).machines() == 256, "The regression must begin with a full runtime registry");
            ComputerService.flush(server);
            var section = WorldStore.get(server).section("standaloneComputers");
            var mine = keys.subList(0, created).stream().map(k -> section.getCompoundOrEmpty(k).getStringOr("id", "")).toList();
            ctx.assertTrue(created > 0 && mine.stream().noneMatch(String::isEmpty) && mine.stream().noneMatch(m -> ComputerService.running(server, m)), "Confirmed removals retire every machine of this fixture");
            // A broken terminal's computer keeps its disk, marked as standing nowhere (ComputerService's "terminalRemoved"), for a terminal placed there again.
            ctx.assertTrue(keys.subList(0, created).stream().allMatch(k -> section.getCompoundOrEmpty(k).getBooleanOr("terminalRemoved", false) && section.getCompoundOrEmpty(k).get("image") instanceof CompoundTag), "Removed computers keep their saved disks, marked as without a terminal");
            String firstId = section.getCompoundOrEmpty(keys.get(0)).getStringOr("id", "");
            ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);
            var fresh = terminal(ctx, 299);
            blocks.add(fresh);
            keys.add(key(ctx, fresh));
            ctx.assertTrue(!openAndClose(player, fresh).equals(NONE), "Slots of broken terminals must be reusable by new terminals");
            ctx.assertTrue(ComputerService.running(server, section.getCompoundOrEmpty(key(ctx, fresh)).getStringOr("id", "")) && mine.stream().noneMatch(m -> ComputerService.running(server, m)), "Rehydration loads no computer whose terminal was broken");
            // A terminal placed back where the first one stood gets that computer, its disk included.
            var again = terminal(ctx, 0);
            ctx.assertTrue(!openAndClose(player, again).equals(NONE), "A terminal placed where a broken one stood opens");
            ctx.assertTrue(ComputerService.running(server, firstId), "It takes one slot again");
            ctx.assertTrue(section.getCompoundOrEmpty(keys.get(0)).getStringOr("id", "").equals(firstId) && !section.getCompoundOrEmpty(keys.get(0)).getBooleanOr("terminalRemoved", false), "It is the same computer, no longer marked as removed");
        }
        finally
        {
            cleanUp(ctx, keys, blocks, player);
        }
        ctx.succeed();
    }

    @GameTest
    public void inputBeyondAFullQueueIsRefusedUntilTheComputerTakesIt(GameTestHelper ctx) throws Exception
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var pos = TestPlaces.ground(ctx, 80);
        level.setBlock(pos, ModBlocks.TERMINAL.defaultBlockState(), 18);
        var player = ctx.makeMockServerPlayerInLevel();
        String key = key(ctx, pos);
        try
        {
            ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);
            player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            ComputerService.open(player, pos);
            var session = ComputerService.session(player);
            ctx.assertTrue(!session.equals(NONE), "The terminal must open");
            // Fill the session's queue to exactly 32768 characters: 32000, then a line that writes a file, then spaces to the brim.
            for (int i = 0; i < 16; i++)
                ComputerService.input(player, new ComputerService.Input(session, "x".repeat(2000), false));
            ComputerService.input(player, new ComputerService.Input(session, "\u0003", false));
            ComputerService.input(player, new ComputerService.Input(session, "echo ok > ok\r", false));
            ComputerService.input(player, new ComputerService.Input(session, " ".repeat(32768 - 32014), false));
            ctx.assertTrue(ComputerService.queuedInput(player) == 32768, "The queue holds everything typed up to its size: " + ComputerService.queuedInput(player));
            ComputerService.input(player, new ComputerService.Input(session, "echo late > late\r", false));
            ctx.assertTrue(ComputerService.queuedInput(player) == 32768, "A full queue refuses more input");
            // The computer takes the queue a part at a time; each take must shorten it.
            TestWaits.stepUntil(ctx, () -> ComputerService.takeInput(server), () -> ComputerService.queuedInput(player) == 0, () -> ComputerService.queuedInput(player), "the computer taking the queued input");
            ComputerService.input(player, new ComputerService.Input(session, "\u0003echo again > again\r", false));
            ComputerService.takeInput(server);
            var disk = durable(ctx, key).files.files();
            ctx.assertTrue(disk.containsKey("/home/crew/ok"), "Input that fit in the queue is processed");
            ctx.assertTrue(!disk.containsKey("/home/crew/late"), "Input sent while the queue was full was refused, not kept");
            ctx.assertTrue(disk.containsKey("/home/crew/again"), "Once the computer has taken the queue, input is accepted again");
        }
        finally
        {
            cleanUp(ctx, List.of(key), List.of(pos), player);
        }
        ctx.succeed();
    }

    @GameTest
    public void distantPlayersAndForgedSessionsCannotDriveAComputer(GameTestHelper ctx) throws Exception
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var pos = TestPlaces.ground(ctx, 80);
        level.setBlock(pos, ModBlocks.TERMINAL.defaultBlockState(), 18);
        var player = ctx.makeMockServerPlayerInLevel();
        var bystander = ctx.makeMockServerPlayerInLevel();
        String key = key(ctx, pos);
        try
        {
            ComputerService.replaced(server, ShipRepository.Mutation.RECOVERY);

            player.teleportTo(pos.getX() + 20.5, pos.getY(), pos.getZ() + .5);
            ComputerService.open(player, pos);
            ctx.assertTrue(ComputerService.session(player).equals(NONE), "A player more than eight blocks away cannot open the terminal");

            player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            ComputerService.open(player, pos);
            var session = ComputerService.session(player);
            ctx.assertTrue(!session.equals(NONE), "A nearby player opens the terminal");

            ComputerService.input(player, new ComputerService.Input(UUID.randomUUID(), "echo forged > forged\r", false));
            ComputerService.input(bystander, new ComputerService.Input(session, "echo stolen > stolen\r", false));
            ComputerService.input(player, new ComputerService.Input(session, "echo real > real\r", false));
            ComputerService.takeInput(server);

            var disk = durable(ctx, key).files.files();
            ctx.assertTrue(disk.containsKey("/home/crew/real"), "The real session works");
            ctx.assertTrue(!disk.containsKey("/home/crew/forged"), "A forged session id is ignored");
            ctx.assertTrue(!disk.containsKey("/home/crew/stolen"), "Another player cannot reuse someone else's session id");

            player.teleportTo(pos.getX() + 20.5, pos.getY(), pos.getZ() + .5);
            ComputerService.input(player, new ComputerService.Input(session, "echo far > far\r", false));
            player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            ComputerService.takeInput(server);
            ctx.assertTrue(!durable(ctx, key).files.files().containsKey("/home/crew/far"), "Input from beyond the interaction range is ignored");
        }
        finally
        {
            cleanUp(ctx, List.of(key), List.of(pos), player, bystander);
        }
        ctx.succeed();
    }

    @GameTest
    public void pastedSupplementaryCharactersSurviveTheInputPacketCodec(GameTestHelper ctx) throws Exception
    {
        var level = ctx.getLevel();
        var server = level.getServer();
        var pos = terminal(ctx, 0);
        var player = ctx.makeMockServerPlayerInLevel();
        String key = key(ctx, pos);
        try
        {
            player.teleportTo(pos.getX() + .5, pos.getY(), pos.getZ() + .5);
            ComputerService.open(player, pos);
            var session = ComputerService.session(player);
            ctx.assertTrue(!session.equals(NONE), "The real terminal session must open");
            String expected = "a".repeat(250) + "\uD83D\uDE80".repeat(20);
            for (var packet : KeyboardPackets.split("echo " + expected + " > unicode\r"))
            {
                var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), level.registryAccess());
                try
                {
                    ComputerService.Input.CODEC.encode(buffer, new ComputerService.Input(session, packet, false));
                    ComputerService.input(player, ComputerService.Input.CODEC.decode(buffer));
                }
                finally
                {
                    buffer.release();
                }
            }
            ComputerService.takeInput(server);
            ctx.assertTrue(durable(ctx, key).files.read("/home/crew/unicode").equals(expected + "\n"), "Packet encoding and the real guest shell must preserve the pasted characters exactly");
        }
        finally
        {
            cleanUp(ctx, List.of(key), List.of(pos), player);
        }
        ctx.succeed();
    }
}
