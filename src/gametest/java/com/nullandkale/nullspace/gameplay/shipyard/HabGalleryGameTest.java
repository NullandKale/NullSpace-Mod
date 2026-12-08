package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.testing.TestWaits;
import com.nullandkale.nullspace.worldgen.stations.HabPlanner;
import com.nullandkale.nullspace.worldgen.stations.StationStyle;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;

public final class HabGalleryGameTest
{
    /** One owned gallery replaces overlapping launches of the same coordinates.
     * The thirteen cells cover every supported size/form pair and all makers.
     * The first compact cell also supplies the real-light and unload checks.
     */
    @GameTest(maxTicks = 600000)
    public void theWholeGridGalleryIsBuiltAsTheCommandBuildsItAndEveryHabInItIsChecked(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        int[] checked = {0};
        var first = new HabGallery.Placed[1];
        var large = new HabGallery.Placed[1];
        var job = HabGallery.start(server, com.nullandkale.nullspace.worldgen.stations.StationSpec.Size.STANDARD, HabGallery.EVERYTHING, true).checking(hab ->
        {
            var expected = HabGallery.EVERYTHING.get(checked[0]);
            ctx.assertTrue(hab.build().hab().form() == expected.form(), hab.label() + " has its requested layout form");
            ctx.assertTrue(hab.build().hab().plan().spec().maker() == expected.maker(), hab.label() + " has its requested maker");
            ctx.assertTrue(hab.build().hab().plan().width() <= HabPlanner.MAX_WIDTH, hab.label() + " fits the maximum width");
            check(ctx, level, hab);
            var plan = hab.build().hab().plan();
            var box = new net.minecraft.world.phys.AABB(hab.origin()).expandTowards(plan.width(), plan.height(), plan.depth());
            var crew = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, net.minecraft.world.entity.Mob.class, box).stream().filter(m -> m.isPersistenceRequired() && (m instanceof net.minecraft.world.entity.monster.Enemy || m instanceof com.nullandkale.nullspace.content.entity.RepairBot)).toList();
            ctx.assertTrue(!crew.isEmpty(), hab.label() + " contains its crew");
            int lobbyTop = hab.origin().getY() + hab.build().hab().groundY();
            ctx.assertTrue(crew.stream().noneMatch(m -> m.getY() >= lobbyTop), hab.label() + " keeps crew out of the lobby");
            if (checked[0] == 8)
                large[0] = hab;
            if (checked[0]++ == 0)
            {
                first[0] = hab;
                com.nullandkale.nullspace.gameplay.habs.HabVesselGameTest.checkRegistered(ctx, hab);
            }
        });
        TestWaits.onFinish(ctx, job::release);
        var tick = new Runnable[1];
        tick[0] = () ->
        {
            if (!job.step(HabGallery.PER_TICK))
            {
                TestWaits.afterTicks(ctx, 1, "the next slice of the gallery", () -> tick[0].run());
                return;
            }
            ctx.assertTrue(checked[0] == HabGallery.EVERYTHING.size(), "Every grid cell was checked: " + checked[0]);
            var hab = first[0];
            chunks(ctx, level, hab, true);
            lit(ctx, level, hab, () ->
            {
                chunks(ctx, level, hab, false);
                TestWaits.describing(ctx, () -> "all chunks of the compact hab unloading");
                TestWaits.until(ctx, () -> unloaded(level, hab), () ->
                {
                    chunks(ctx, level, hab, true);
                    lit(ctx, level, hab, () ->
                    {
                        chunks(ctx, level, hab, false);
                        chunks(ctx, level, large[0], true);
                        com.nullandkale.nullspace.gameplay.habs.HabVesselGameTest.checkAirUpdates(ctx, large[0], () -> com.nullandkale.nullspace.gameplay.habs.HabVesselGameTest.checkSleep(ctx, large[0], hold -> chunks(ctx, level, large[0], hold), ctx::succeed));
                    });
                });
            });
        };
        TestWaits.loaded(ctx, tick[0]);
    }

    private static void check(GameTestHelper ctx, ServerLevel level, HabGallery.Placed hab)
    {
        var build = hab.build();
        var plan = hab.build().hab();
        var door = hab.door();
        var outside = build.outside();
        ctx.assertTrue(level.getBlockState(door).is(Blocks.IRON_DOOR) && level.getBlockState(door.above()).getBlock() instanceof DoorBlock, hab.label() + " has an iron door at the surface");
        ctx.assertTrue(level.getBlockState(door.below()).is(Blocks.STONE) || level.getBlockState(door.below()).is(Blocks.GRASS_BLOCK) || level.getBlockState(door.below()).is(Blocks.DIRT) || !level.getBlockState(door.below()).getCollisionShape(level, door.below()).isEmpty(), hab.label() + " stands level with the ground at its door");
        var inside = door.relative(outside.getOpposite());
        // Nothing is glazed under the ground: the glass of the maker's style is only in the surface story.
        var glass = StationStyle.of(plan.plan().spec().maker(), plan.plan().spec().seed()).glass;
        int buried = 0;
        for (var entry : build.plan().blocks().entrySet())
            if (entry.getValue().is(glass) && entry.getKey().getY() < plan.groundY())
                buried++;
        ctx.assertTrue(buried == 0, hab.label() + " has " + buried + " windows under the ground");
        // The tree's spot is on the deepest floor, in a garden.
        var tree = build.plan().points("tree");
        ctx.assertTrue(tree.size() == 1 && tree.getFirst().pos().getY() < 4, hab.label() + " has one tree spot on the deepest floor: " + tree);
        ctx.assertTrue(level.getBlockState(hab.origin().offset(tree.getFirst().pos())).is(com.nullandkale.nullspace.gameplay.trees.GoldenTrees.TRUNK) && level.getBlockState(hab.origin().offset(tree.getFirst().pos()).above(5)).is(Blocks.OAK_LOG) && level.getBlockState(hab.origin().offset(tree.getFirst().pos()).above(6)).is(com.nullandkale.nullspace.gameplay.trees.GoldenTrees.LEAVES), hab.label() + " has a golden apple tree standing at the centre of its grove");
        // The tree has one to three apples on it, put there when the hab was built.
        var treeCore = hab.origin().offset(tree.getFirst().pos());
        ctx.assertTrue(level.getBlockEntity(treeCore) instanceof com.nullandkale.nullspace.gameplay.trees.TreeBlockEntity apples && apples.apples() >= 1 && apples.apples() <= 3 && com.nullandkale.nullspace.gameplay.trees.GoldenTrees.fruitCount(level, treeCore) == apples.apples(), hab.label() + "'s tree has one to three apples on it");
        // One ladder climbs from the lowest floor to the top, in one column, with no gap.
        // (The ladder down a mine head's shaft is another, under the hab.)
        var shafts = build.plan().points("mineshaft").stream().map(p -> p.pos().west()).toList();
        var ladders = build.plan().blocks().entrySet().stream().filter(e -> e.getValue().is(Blocks.LADDER) && shafts.stream().noneMatch(s -> s.getX() == e.getKey().getX() && s.getZ() == e.getKey().getZ())).map(java.util.Map.Entry::getKey).sorted(java.util.Comparator.comparingInt(BlockPos::getY)).toList();
        int rungs = (plan.floors() - 1) * com.nullandkale.nullspace.worldgen.stations.StationPlan.PITCH + 1;
        ctx.assertTrue(ladders.size() == rungs && ladders.stream().allMatch(l -> l.getX() == ladders.getFirst().getX() && l.getZ() == ladders.getFirst().getZ()) && ladders.getLast().getY() - ladders.getFirst().getY() == rungs - 1, hab.label() + " has one ladder of " + rungs + " rungs through every floor: " + ladders.size());
        ctx.assertTrue(level.getBlockState(hab.origin().offset(ladders.getFirst())).is(Blocks.LADDER) && level.getBlockState(hab.origin().offset(ladders.getLast())).is(Blocks.LADDER), hab.label() + "'s ladder is in the world");
        // Cameras look out of the surface hall on all four sides, and one looks over the tree.
        int cameras = 0;
        for (var entry : build.plan().blocks().entrySet())
            if (entry.getValue().is(com.nullandkale.nullspace.content.ModBlocks.CAMERA))
            {
                cameras++;
                ctx.assertTrue(level.getBlockState(hab.origin().offset(entry.getKey())).is(com.nullandkale.nullspace.content.ModBlocks.CAMERA), hab.label() + "'s camera is in the world");
            }
        ctx.assertTrue(cameras >= 5, hab.label() + " has four cameras on its surface hall, one in the grove and more in its machine hall, controller room and plazas: " + cameras + " " + build.plan().blocks().entrySet().stream().filter(e -> e.getValue().is(com.nullandkale.nullspace.content.ModBlocks.CAMERA)).map(java.util.Map.Entry::getKey).toList());
        var groveRoom = plan.groveRoom();
        ctx.assertTrue(groveRoom.levels() == 2 && groveRoom.w() >= 19 && groveRoom.d() >= 19, hab.label() + " has a big two level grove: " + groveRoom.w() + " by " + groveRoom.d());
        // A person can walk from the door to the grove.
        var grove = plan.groveRoom().interior();
        int groveStand = hab.origin().getY() + plan.groveRoom().standY();
        ctx.assertTrue(hab.origin().getY() >= level.getMinY(), hab.label() + " is entirely above the bottom of the world");
        var bounds = new com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds(hab.origin(), hab.origin().offset(plan.plan().width() - 1, plan.plan().height() - 1, plan.plan().depth() - 1));
        var reached = reach(level, inside, hab.origin().offset(grove.x0(), 0, grove.z0()), hab.origin().offset(grove.x1(), 0, grove.z1()), groveStand, bounds);
        ctx.assertTrue(reached, hab.label() + ": no walkway from the surface door to the grove");
    }

    private static void chunks(GameTestHelper ctx, ServerLevel level, HabGallery.Placed hab, boolean hold)
    {
        var plan = hab.build().hab().plan();
        for (int x = hab.origin().getX() >> 4; x <= (hab.origin().getX() + plan.width()) >> 4; x++)
            for (int z = hab.origin().getZ() >> 4; z <= (hab.origin().getZ() + plan.depth()) >> 4; z++)
                if (hold)
                {
                    TestWaits.hold(ctx, level, x, z);
                    level.getChunk(x, z);
                }
                else
                    TestWaits.release(ctx, level, x, z);
    }

    private static boolean unloaded(ServerLevel level, HabGallery.Placed hab)
    {
        var plan = hab.build().hab().plan();
        for (int x = hab.origin().getX() >> 4; x <= (hab.origin().getX() + plan.width()) >> 4; x++)
            for (int z = hab.origin().getZ() >> 4; z <= (hab.origin().getZ() + plan.depth()) >> 4; z++)
                if (level.getChunkSource().hasChunk(x, z))
                    return false;
        return true;
    }

    private static void lit(GameTestHelper ctx, ServerLevel level, HabGallery.Placed hab, Runnable then)
    {
        var origin = hab.origin();
        var plan = hab.build().hab().plan();
        TestWaits.lit(ctx, level, new com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds(origin, origin.offset(plan.width(), 64, plan.depth())), () ->
        {
            int standing = 0, lit = 0;
            for (var room : plan.rooms())
            {
                var i = room.interior();
                for (int story = 0; story < room.levels(); story++)
                {
                    int y = room.y() + story * com.nullandkale.nullspace.worldgen.stations.StationPlan.PITCH + 2;
                    for (int x = i.x0(); x <= i.x1(); x++)
                        for (int z = i.z0(); z <= i.z1(); z++)
                        {
                            var at = origin.offset(x, y, z);
                            if (!level.getBlockState(at).isAir() || !level.getBlockState(at.above()).isAir() || level.getBlockState(at.below()).isAir())
                                continue;
                            standing++;
                            if (level.getBrightness(net.minecraft.world.level.LightLayer.BLOCK, at) >= 8)
                                lit++;
                        }
                }
            }
            ctx.assertTrue(standing > 100 && lit >= standing * 0.95, "At least 95 percent of standing cells have block light 8 before and after unloading: " + lit + " of " + standing);
            then.run();
        });
    }

    /** Checks routes inside this hab only. Wandering into terrain both hid broken internal routes and generated unrelated chunks synchronously. */
    private static boolean reach(ServerLevel level, BlockPos start, BlockPos lo, BlockPos hi, int stand, com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds bounds)
    {
        if (!inside(bounds, start) || !standable(level, start))
            return false;
        var seen = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        var queue = new it.unimi.dsi.fastutil.longs.LongArrayFIFOQueue();
        queue.enqueue(start.asLong());
        seen.add(start.asLong());
        while (!queue.isEmpty())
        {
            var at = BlockPos.of(queue.dequeueLong());
            if (at.getY() == stand && at.getX() >= lo.getX() && at.getX() <= hi.getX() && at.getZ() >= lo.getZ() && at.getZ() <= hi.getZ())
                return true;
            if (ladder(level, at))
                for (int step : new int[]{-1, 1})
                {
                    var next = at.above(step);
                    if (inside(bounds, next) && ladder(level, next) && seen.add(next.asLong()))
                        queue.enqueue(next.asLong());
                }
            for (var side : Direction.Plane.HORIZONTAL)
                for (int step = -1; step <= 1; step++)
                {
                    var next = at.relative(side).above(step);
                    if (!inside(bounds, next) || seen.contains(next.asLong()) || !standable(level, next))
                        continue;
                    // Stepping up needs the head room over the starting cell as well.
                    if (step == 1 && !passable(level, at.above(2)))
                        continue;
                    seen.add(next.asLong());
                    queue.enqueue(next.asLong());
                }
        }
        return false;
    }

    private static boolean inside(com.nullandkale.nullspace.gameplay.ship.structure.HullScan.Bounds bounds, BlockPos at)
    {
        return at.getX() >= bounds.min().getX() && at.getX() <= bounds.max().getX() && at.getY() >= bounds.min().getY() && at.getY() < bounds.max().getY() && at.getZ() >= bounds.min().getZ() && at.getZ() <= bounds.max().getZ();
    }

    private static boolean passable(ServerLevel level, BlockPos pos)
    {
        var state = level.getBlockState(pos);
        return state.isAir() || state.getBlock() instanceof DoorBlock || state.getBlock() instanceof net.minecraft.world.level.block.BasePressurePlateBlock || state.getCollisionShape(level, pos).isEmpty();
    }

    private static boolean ladder(ServerLevel level, BlockPos pos)
    {
        return level.getBlockState(pos).is(Blocks.LADDER);
    }

    private static boolean standable(ServerLevel level, BlockPos pos)
    {
        if (ladder(level, pos))
            return true;
        var below = level.getBlockState(pos.below());
        boolean floor = !below.getCollisionShape(level, pos.below()).isEmpty() || below.getBlock() instanceof net.minecraft.world.level.block.StairBlock;
        return passable(level, pos) && passable(level, pos.above()) && floor;
    }
}
