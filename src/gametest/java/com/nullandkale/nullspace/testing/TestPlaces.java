package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;

import java.util.HashSet;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;

/**
 * Where a test builds (docs/development/test-hygiene.md). Tests share one world, and a test that picked its own coordinates sooner or later picked
 * another's: two ship fixtures on the same blocks were set aside by ship integrity and neither could dock. A test never names a world position; it asks
 * here and the place is its own for the rest of the run:
 * <ul>
 * <li>{@link #space} takes a slot in space from the game's own reservation ({@link TransferLocks#freeSpace}), the one launches and station builds use. The
 * slot's column (4096 blocks along x, the whole height) is the test's.</li>
 * <li>{@link #ground} gives a square of {@link #GROUND} blocks in a region beside the test plots that nothing else uses, at the height asked for, in any
 * level.</li>
 * </ul>
 */
public final class TestPlaces
{
    /** The side of a square of ground a test is given. */
    public static final int GROUND = 1024;
    /** Squares in a row of the ground region. */
    private static final int ROW = 32;

    /** The places handed out on one server: slots taken before their vessels' records exist, and how many squares of ground. */
    private static final class Given
    {
        final Set<Integer> slots = new HashSet<>();
        int squares, farPoints;
    }

    private static final ServerSystem<Given> GIVEN = ServerSystems.register(ServerSystem.holding("test-places", server -> new Given()));

    /** A slot in space for a vessel up to 64 blocks across, at the game's vessel height (96). */
    public static BlockPos space(MinecraftServer server)
    {
        return space(server, 64, 64);
    }

    /** As {@link #space(MinecraftServer)}, at height {@code y} in the slot's column. */
    public static BlockPos space(MinecraftServer server, int y)
    {
        var base = space(server);
        return new BlockPos(base.getX(), y, base.getZ());
    }

    /**
     * A place in space whose chunks nothing has loaded, for a test about cold chunks: in a slot taken from the reservation, but a thousand blocks off the slot
     * itself, whose blocks the reservation looked at. The slot's column is the test's, and nothing else stands there.
     */
    public static BlockPos coldSpace(MinecraftServer server, int y)
    {
        return space(server, y).offset(1024, 0, 1024);
    }

    public static BlockPos space(GameTestHelper ctx)
    {
        return space(ctx.getLevel().getServer());
    }

    /** A slot in space whose first {@code width} by {@code depth} blocks are clear, from the game's reservation. */
    public static synchronized BlockPos space(MinecraftServer server, int width, int depth)
    {
        var given = GIVEN.state(server);
        int first = 0;
        while (true)
        {
            var base = TransferLocks.freeSpace(server, width, depth, first).orElseThrow(() -> new IllegalStateException("No free slot left in space for a test"));
            int slot = TransferLocks.slotOf(base);
            // A slot handed out this tick has no record yet, so the game still sees it free: never give it twice.
            if (given.slots.add(slot))
                return base;
            first = slot + 1;
        }
    }

    /** A square of ground of {@link #GROUND} blocks no other test is given, its corner at height {@code y}. */
    public static synchronized BlockPos ground(MinecraftServer server, int y)
    {
        var given = GIVEN.state(server);
        int index = given.squares++;
        var plots = QueuedServerTests.plotOrigin();
        // Beside the test plots, on the side away from the world's edge; a client test's world has none, and its own corner.
        int x0 = plots == null ? 200_000 : plots.getX() > 0 ? plots.getX() - 200_000 : plots.getX() + 200_000;
        // Never near z = 0, where the slots of space lie: a square used in space must not meet a vessel's slot.
        int z0 = plots == null ? 200_000 : plots.getZ() > 0 ? Math.max(plots.getZ() - 200_000, 100_000) : Math.min(plots.getZ() + 200_000, -100_000);
        return new BlockPos(x0 + index % ROW * GROUND, y, z0 + index / ROW * GROUND);
    }

    public static BlockPos ground(GameTestHelper ctx, int y)
    {
        return ground(ctx.getLevel().getServer(), y);
    }

    /**
     * Puts a vessel at a point of the shared scene within this test's lane (QueuedServerTests.laneHeight is added to {@code y}), keeping its turn, through the
     * game's own pose (SceneService.setPose). Tests share Terra's space as they share the world, and a vessel placed at a point of its own choosing sat in
     * another test's way.
     */
    public static void scene(GameTestHelper ctx, net.minecraft.nbt.CompoundTag vessel, double x, double y, double z)
    {
        sceneAt(vessel, new net.minecraft.world.phys.Vec3(x, y + QueuedServerTests.laneHeight(ctx), z));
    }

    /** Puts a vessel at a point of the scene that is already in this test's lane (one read from another of its vessels), keeping its turn. */
    public static void sceneAt(net.minecraft.nbt.CompoundTag vessel, net.minecraft.world.phys.Vec3 at)
    {
        var pose = com.nullandkale.nullspace.gameplay.scene.SceneService.pose(vessel);
        com.nullandkale.nullspace.gameplay.scene.SceneService.setPose(vessel, new com.nullandkale.nullspace.model.space.ScenePose(at, pose.orientation()));
    }

    /**
     * A point of Terra's space far from every vessel of every other test, for a vessel that must meet no other (a ship storage fixture): each asked for is a
     * thousand blocks from the last, ten million out.
     */
    public static synchronized net.minecraft.world.phys.Vec3 farScene(MinecraftServer server)
    {
        int n = GIVEN.state(server).farPoints++;
        return new net.minecraft.world.phys.Vec3(10_000_000 + n * 1000, 0, 10_000_000);
    }

    /**
     * Whether {@code call} loaded the chunk at {@code at}, which must not be loaded before it. Which chunks are loaded is server-wide state that other tests
     * and the game change between any two ticks (a ship's docking list loads the hull of every vessel near it), so a test that its code loads nothing judges
     * each call this way, within the call, where no other test's code runs, and never compares what it saw in one tick with a later one. The place must be
     * the test's own and out of every other test's reach (a fresh {@link #ground} square or {@link #coldSpace}, a vessel at {@link #farScene}): a chunk
     * already loaded throws, as a place that was not cold.
     */
    public static boolean loads(net.minecraft.server.level.ServerLevel level, BlockPos at, Runnable call)
    {
        if (level.hasChunkAt(at))
            throw new IllegalStateException("The chunk at " + at.toShortString() + " is already loaded: a test about cold chunks needs a place of its own that nothing else reaches");
        call.run();
        return level.hasChunkAt(at);
    }

    /** Moves a vessel across the scene to {@code x}, {@code z}, keeping its height (and so its lane) and its turn. */
    public static void sceneXZ(net.minecraft.nbt.CompoundTag vessel, double x, double z)
    {
        var pose = com.nullandkale.nullspace.gameplay.scene.SceneService.pose(vessel);
        sceneAt(vessel, new net.minecraft.world.phys.Vec3(x, pose.position().y, z));
    }

    private TestPlaces()
    {
    }
}
