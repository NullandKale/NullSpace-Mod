package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.testing.TestBlocks;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.worldgen.shipgen.Spec;
import com.nullandkale.nullspace.worldgen.stations.*;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

/** A player walks up the stairs of generated builds without jumping: every flight of a planned ship's hall and of the station tiles. */
public final class StairWalkGameTest
{
    @GameTest(maxTicks = 600)
    public void aPlayerWalksUpEveryFlightOfPlannedMultideckShipsWithoutJumping(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().overworld();
        var ground = TestPlaces.ground(ctx, 150);
        int walked = 0, ships = 0;
        for (var spec : new ShipSpec[]{new ShipSpec(Spec.Maker.BASTION, ShipSpec.Size.MEDIUM, Spec.Role.SCOUT, 1), new ShipSpec(Spec.Maker.HALCYON, ShipSpec.Size.LARGE, Spec.Role.FREIGHTER, 2)})
        {
            var ship = ShipStructure.build(spec);
            var hall = ship.plan().rooms().stream().filter(r -> r.use() == StationPlan.Use.ARRIVAL && r.levels() >= 2 && r.climb() != null).findFirst();
            ctx.assertTrue(hall.isPresent(), "A multideck ship has a tall arrival hall with flights: " + spec);
            var at = ground.offset(ships * 96, 0, 0);
            ships++;
            place(level, at, ship.blueprint().blocks(), ship.width(), ship.height(), ship.depth());
            var feet = feet(ship.blueprint().blocks(), hall.get().interior().shift(0, ShipPlanner.RAMP));
            ctx.assertTrue(feet.size() == 3 * (hall.get().levels() - 1), "Every flight of the hall has three lanes: " + feet.size() + " feet for " + hall.get().levels() + " levels on " + spec);
            for (var foot : feet.entrySet())
            {
                walk(ctx, level, at.offset(foot.getKey()), foot.getValue(), StationPlan.PITCH, spec + " lane at " + foot.getKey());
                walked++;
            }
        }
        ctx.assertTrue(walked >= 6, "Walked the flights of both ships: " + walked);
        ctx.succeed();
    }

    @GameTest(maxTicks = 600)
    public void aPlayerWalksUpEveryStationTileStairWithoutJumping(GameTestHelper ctx)
    {
        var level = ctx.getLevel().getServer().overworld();
        int tested = 0;
        var ground = TestPlaces.ground(ctx, 150);
        for (var piece : StationPieces.ALL)
        {
            if (piece.windows() != 1 || piece.role() == StationLayout.Role.CORRIDOR && !piece.id().equals("tunnel_cross"))
                continue;
            var at = ground.offset(tested * 24, 0, 0);
            var plan = StationBlueprint.build(new StationLayout.Layout(List.of(new StationLayout.Room("t", piece.id(), 0, 0, 0)), List.of()));
            place(level, at, plan.blocks(), 18, 18, 18);
            tested++;
            // Both flights: the landing in front of each, then straight along the wall.
            for (int z : new int[]{14, 1})
            {
                var player = ctx.makeMockServerPlayerInLevel();
                var start = at.offset(4, 2, z);
                player.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(), 270, 0, true);
                for (int tick = 0; tick < 200; tick++)
                    player.move(MoverType.SELF, new Vec3(0.2, -0.08, Math.clamp(start.getZ() + 0.5 - player.getZ(), -0.05, 0.05)));
                ctx.assertTrue(player.getY() >= start.getY() + 6.9 && player.getX() > at.getX() + 11.5, "Walked up the station stair without jumping: " + piece.id() + " flight at z " + z + " ended at " + player.position() + " from y " + start.getY());
            }
        }
        ctx.assertTrue(tested >= 5, "Tested the tiles: " + tested);
        ctx.succeed();
    }

    /** Clears a box two blocks larger than the build, then places the build's blocks at {@code at}. */
    private static void place(ServerLevel level, BlockPos at, Map<BlockPos, BlockState> blocks, int width, int height, int depth)
    {
        for (int dx = -2; dx < width + 2; dx++)
            for (int dy = -1; dy < height + 2; dy++)
                for (int dz = -2; dz < depth + 2; dz++)
                    TestBlocks.set(level, at.offset(dx, dy, dz), Blocks.AIR.defaultBlockState(), 18);
        blocks.forEach((pos, state) -> TestBlocks.set(level, at.offset(pos), state, 18));
    }

    /** The lowest step of every flight lane inside {@code box}, with the way it climbs: a stair whose next step up is another stair facing the same way, and whose cell below and behind is not. */
    private static Map<BlockPos, Direction> feet(Map<BlockPos, BlockState> blocks, StationPlan.Box box)
    {
        var out = new TreeMap<BlockPos, Direction>();
        blocks.forEach((pos, state) ->
        {
            if (!(state.getBlock() instanceof StairBlock) || pos.getX() < box.x0() || pos.getX() > box.x1() || pos.getZ() < box.z0() || pos.getZ() > box.z1() || pos.getY() < box.y0() - 1 || pos.getY() > box.y1())
                return;
            var climb = state.getValue(StairBlock.FACING);
            if (facing(blocks.get(pos.relative(climb).above()), climb) && !facing(blocks.get(pos.relative(climb.getOpposite()).below()), climb))
                out.put(pos, climb);
        });
        return out;
    }

    private static boolean facing(BlockState state, Direction climb)
    {
        return state != null && state.getBlock() instanceof StairBlock && state.getValue(StairBlock.FACING) == climb;
    }

    /** Stands on the landing in front of {@code foot} and walks straight up the lane; the player must rise {@code rise} rows. */
    private static void walk(GameTestHelper ctx, ServerLevel level, BlockPos foot, Direction climb, int rise, String what)
    {
        var start = foot.relative(climb.getOpposite());
        var player = ctx.makeMockServerPlayerInLevel();
        player.teleportTo(level, start.getX() + 0.5, start.getY(), start.getZ() + 0.5, Set.of(), climb.toYRot(), 0, true);
        double laneX = start.getX() + 0.5, laneZ = start.getZ() + 0.5;
        var trace = new StringBuilder();
        for (int tick = 0; tick < 200; tick++)
        {
            double dx = climb.getAxis() == Direction.Axis.X ? climb.getStepX() * 0.2 : Math.clamp(laneX - player.getX(), -0.05, 0.05);
            double dz = climb.getAxis() == Direction.Axis.Z ? climb.getStepZ() * 0.2 : Math.clamp(laneZ - player.getZ(), -0.05, 0.05);
            player.move(MoverType.SELF, new Vec3(dx, -0.08, dz));
            if (tick % 20 == 0)
                trace.append(String.format(Locale.ROOT, "(%.2f,%.2f,%.2f) ", player.getX(), player.getY(), player.getZ()));
        }
        ctx.assertTrue(player.getY() >= start.getY() + rise - 0.1, "Walked up without jumping: " + what + " climbing " + climb + " ended at y " + player.getY() + " from " + start.getY() + "; " + trace);
    }
}
