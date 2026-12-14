package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.content.machine.PadComputerBlock;
import com.nullandkale.nullspace.core.save.PadRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestInfo;
import net.minecraft.gametest.framework.GameTestTicker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.Container;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

/**
 * Registers the pad a test stands its fixture on. {@link PadComputers#register} refuses, and says why only in the text it returns, when another pad has the
 * name or overlaps the ring; every batch of tests is laid out over the same ground and registered pads outlive their tests, so a pad that an earlier test left
 * behind could make a later test's registration quietly fail and the test then fail somewhere else. Use this in a test, not {@code PadComputers.register}
 * (see {@code GameTestHygieneTest}).
 *
 * <p>A pad in the way is removed when the test that made it has finished. Which test that was is not known, but it was one of the tests running when the pad
 * first appeared: each pad is noted with those tests (by a tick hook, from the first time this class is used, and at once by a registration here), and once
 * all of them are done its owner is done. Batches run one after another, so a pad left by an earlier batch is always free to remove, even when that test left
 * its chunk forced and its computer standing. A pad is also free when its computer is gone from a loaded chunk (a pad that appeared before this class was
 * first used is noted late, with tests that may not include its owner); a pad in a chunk that is not loaded is never taken for free. A pad of a test that is still running is never
 * removed: the registration is then refused and this throws, naming why.
 */
public final class TestPads
{
    /** The tests that were running when each pad first appeared, by dimension and computer position. */
    private static final Map<String, List<WeakReference<GameTestInfo>>> SEEN = new ConcurrentHashMap<>();

    static
    {
        ServerTickEvents.END_SERVER_TICK.register(TestPads::observe);
    }

    /** Registers the 8 x 8 pad of the reference ship {@link ShipTestFixture} builds at {@code base}, under {@code name}. */
    public static String fixture(ServerLevel level, BlockPos base, String name) throws IOException
    {
        return register(level, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), name);
    }

    /** As {@link #fixture(ServerLevel, BlockPos, String)}; {@code pruneMissing} false keeps registrations whose computer is gone. */
    public static String fixture(ServerLevel level, BlockPos base, String name, boolean pruneMissing) throws IOException
    {
        return register(level, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), name, pruneMissing);
    }

    public static String register(ServerLevel level, BlockPos computer, PadScanner.Pad pad, String name) throws IOException
    {
        return register(level, computer, pad, name, true);
    }

    /** As {@link PadComputers#register(ServerLevel, BlockPos, PadScanner.Pad, String, boolean)}: {@code pruneMissing} false keeps registrations whose computer is gone. */
    public static String register(ServerLevel level, BlockPos computer, PadScanner.Pad pad, String name, boolean pruneMissing) throws IOException
    {
        var server = level.getServer();
        var repository = PadRepository.get(server);
        String dimension = level.dimension().identifier().toString();
        var kept = new ArrayList<>(repository.all());
        kept.removeIf(entry -> !entry.computer().equals(computer) && (entry.name().equalsIgnoreCase(name.strip()) || entry.dimension().equals(dimension) && pad.overlaps(entry.bounds())) && finished(server, entry));
        if (kept.size() != repository.all().size())
            repository.replace(kept);
        String result = PadComputers.register(level, computer, pad, name, pruneMissing);
        if (!result.startsWith("Registered"))
            throw new AssertionError("The pad " + name + " did not register: " + result);
        // Fresh owners even when a pad of an earlier batch had this computer position: later batches are laid out on the same ground.
        SEEN.put(key(dimension, computer), running());
        return result;
    }

    private static String key(String dimension, BlockPos computer)
    {
        return dimension + "|" + computer.asLong();
    }

    /** Notes every pad not yet seen with the tests running now, and forgets pads that are gone, so a pad made later at the same computer is noted afresh. */
    private static void observe(MinecraftServer server)
    {
        List<PadRegistry.Pad> pads;
        try
        {
            pads = PadRepository.get(server).all();
        }
        catch (RuntimeException unavailable)
        {
            return;
        }
        var present = new HashSet<String>();
        List<WeakReference<GameTestInfo>> running = null;
        for (var pad : pads)
        {
            String key = key(pad.dimension(), pad.computer());
            present.add(key);
            if (SEEN.containsKey(key))
                continue;
            if (running == null)
                running = running();
            SEEN.put(key, running);
        }
        SEEN.keySet().retainAll(present);
    }

    /**
     * Whether the test that made this pad has finished: all the tests running when it appeared are done, or its computer is gone from a loaded chunk. A pad in
     * a chunk that is not loaded is not taken for finished: a running test's pad on cold ground is that test's (PadLifecycleGameTest's queued inspection),
     * and which chunks are loaded is other tests' business.
     */
    private static boolean finished(MinecraftServer server, PadRegistry.Pad entry)
    {
        var owners = SEEN.get(key(entry.dimension(), entry.computer()));
        if (owners != null && !owners.isEmpty() && owners.stream().map(WeakReference::get).allMatch(info -> info == null || info.isDone()))
            return true;
        var level = WorldStore.level(server, entry.dimension());
        return level == null || level.hasChunkAt(entry.computer()) && !level.getBlockState(entry.computer()).is(PadComputers.BLOCK);
    }

    @SuppressWarnings("unchecked")
    private static List<WeakReference<GameTestInfo>> running()
    {
        try
        {
            for (var field : GameTestTicker.class.getDeclaredFields())
                if (Collection.class.isAssignableFrom(field.getType()))
                {
                    field.setAccessible(true);
                    var out = new ArrayList<WeakReference<GameTestInfo>>();
                    for (var info : List.copyOf((Collection<GameTestInfo>) field.get(GameTestTicker.SINGLETON)))
                        out.add(new WeakReference<>(info));
                    return out;
                }
        }
        catch (ReflectiveOperationException | RuntimeException unreadable)
        {
            // Without the list of running tests a pad falls back to the world.
        }
        return List.of();
    }

    /**
     * Mends a pad that a landing wrecked from its repair kit, as a player would: the ring blocks the wreck took are set again with the kit's cobblestone, taken
     * out of the kit, and the kit's Pad Computer replaces the broken one. Fails the test when the kit holds too little. Returns what the mended ring scans as.
     */
    public static PadScanner.Result mendFromKit(GameTestHelper ctx, ServerLevel level, PadScanner.Pad pad, BlockPos computer, BlockPos kitAt)
    {
        ctx.assertTrue(level.getBlockEntity(kitAt) instanceof Container, "The pad's repair kit is a container at " + kitAt.toShortString());
        var kit = (Container) level.getBlockEntity(kitAt);
        var missing = new ArrayList<BlockPos>();
        for (int x = pad.minX() - 1; x <= pad.maxX() + 1; x++)
            for (int z = pad.minZ() - 1; z <= pad.maxZ() + 1; z++)
                if (pad.onRing(x, z) && !level.getBlockState(new BlockPos(x, pad.y(), z)).is(Blocks.COBBLESTONE))
                    missing.add(new BlockPos(x, pad.y(), z));
        ctx.assertTrue(!missing.isEmpty(), "The landing broke part of the ring");
        ctx.assertTrue(TestCounts.items(kit, Items.COBBLESTONE) >= missing.size(), "The kit holds cobblestone for every ring block the wreck took: " + TestCounts.items(kit, Items.COBBLESTONE) + " for " + missing.size());
        ctx.assertTrue(TestCounts.items(kit, PadComputers.BLOCK.asItem()) == 1, "The kit holds a Pad Computer");
        take(kit, Items.COBBLESTONE, missing.size());
        take(kit, PadComputers.BLOCK.asItem(), 1);
        for (var at : missing)
            level.setBlock(at, Blocks.COBBLESTONE.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(computer, PadComputers.BLOCK.defaultBlockState().setValue(PadComputerBlock.FACING, Direction.WEST), Block.UPDATE_ALL);
        return PadComputers.inspect(level, computer);
    }

    /** Whether every block of a pad's ring is cobblestone: no landing has broken it. */
    public static boolean ringWhole(ServerLevel level, PadScanner.Pad pad)
    {
        for (int x = pad.minX() - 1; x <= pad.maxX() + 1; x++)
            for (int z = pad.minZ() - 1; z <= pad.maxZ() + 1; z++)
                if (pad.onRing(x, z) && !level.getBlockState(new BlockPos(x, pad.y(), z)).is(Blocks.COBBLESTONE))
                    return false;
        return true;
    }

    /** Takes {@code count} of {@code item} out of a container, as a player emptying its slots. */
    private static void take(Container container, Item item, int count)
    {
        for (int slot = 0; slot < container.getContainerSize() && count > 0; slot++)
            if (container.getItem(slot).is(item))
                count -= container.removeItem(slot, count).getCount();
        container.setChanged();
    }

    private TestPads()
    {
    }
}
