package com.nullandkale.nullspace.gameplay.ship;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.ControllerBlockEntity;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.systems.SystemsUpgrade;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.UnresolvedJournals;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestPads;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/** The chunk-load check: controllers carry their ship's id and the store is compared with them in both directions. */
public final class ShipIntegrityGameTest
{
    /** A registered ship on its own pad. Returns its controller. */
    private static BlockPos ship(net.minecraft.gametest.framework.GameTestHelper ctx, ServerLevel level, BlockPos base, String pad) throws java.io.IOException
    {
        for (int x = base.getX() >> 4; x <= (base.getX() >> 4) + 2; x++)
            for (int z = base.getZ() >> 4; z <= (base.getZ() >> 4) + 2; z++)
                com.nullandkale.nullspace.testing.TestWaits.hold(ctx, level, x, z);
        ShipTestFixture.build(level, base);
        TestPads.register(level, base.offset(-1, 1, 3), new PadScanner.Pad(base.getX(), base.getX() + 7, base.getY(), base.getZ(), base.getZ() + 7), pad, false);
        var controller = base.offset(6, 3, 3);
        SystemsUpgrade.upgrade(level, ShipTopology.resolve(level, controller));
        return controller;
    }

    /** The integrity flags about this test's ships: other tests share the world and their flags are theirs. */
    private static List<UnresolvedJournals.Entry> checks(net.minecraft.server.MinecraftServer server, String... ships)
    {
        var mine = java.util.Set.of(ships);
        return UnresolvedJournals.all(server).stream().filter(e -> e.kind().equals(ShipIntegrity.CHECK) && e.ships().stream().anyMatch(mine::contains)).toList();
    }

    @GameTest
    public void controllersAreStampedAndRealDisagreementsLockTheShipUntilAnOperatorAccepts(GameTestHelper ctx) throws java.io.IOException
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var base = com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 96);
        var controller = ship(ctx, level, base, "Integrity Pad");
        var other = ship(ctx, level, com.nullandkale.nullspace.testing.TestPlaces.ground(ctx, 96), "Integrity Other");
        var store = WorldStore.get(server);
        String id = store.at(level, controller).getStringOr("id", "");
        String otherId = store.at(level, other).getStringOr("id", "");
        var chunk = level.getChunkAt(controller);
        var be = (ControllerBlockEntity) level.getBlockEntity(controller);

        ctx.assertTrue(be.ship.equals(id), "Registering a ship stamps its controller");
        be.ship = "";
        ShipIntegrity.check(level, chunk);
        ctx.assertTrue(be.ship.equals(id), "A ship from before the upgrade has no id on its controller; the first load where record and controller agree stamps it");
        ctx.assertTrue(checks(server, id, otherId).isEmpty(), "Agreement flags nothing");

        // A controller that is simply gone is an ordinary state of a damaged ship: never flagged.
        level.setBlock(controller, Blocks.AIR.defaultBlockState(), 18);
        ShipIntegrity.check(level, chunk);
        ctx.assertTrue(checks(server, id, otherId).isEmpty(), "A missing controller is not a disagreement");
        level.setBlock(controller, ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST), 18);
        var replaced = (ControllerBlockEntity) level.getBlockEntity(controller);

        // A stamp left by a ship the store no longer has is not a disagreement between ships: the record that stands here wins.
        replaced.ship = "a-ship-the-store-no-longer-has";
        ShipIntegrity.check(level, chunk);
        ctx.assertTrue(replaced.ship.equals(id) && checks(server, id, otherId).isEmpty(), "A stale stamp is replaced with the id of the record that stands at the controller");

        // Two ships that both exist claim the same controller: a real disagreement.
        replaced.ship = otherId;
        ShipIntegrity.check(level, chunk);
        var flagged = checks(server, id, otherId);
        ctx.assertTrue(flagged.size() == 1 && flagged.getFirst().ships().containsAll(List.of(id, otherId)), "A controller that carries another existing ship's id is flagged once, naming both ships");
        ctx.assertTrue(UnresolvedJournals.shipBusy(server, id) && TransferLocks.physicalBusy(server, store.at(level, controller)), "The flagged ship cannot travel, be recalled or be stored");
        ShipIntegrity.check(level, chunk);
        ctx.assertTrue(checks(server, id, otherId).size() == 1, "Checking again does not flag it twice");
        ShipIntegrity.accept(server, flagged.getFirst());
        ctx.assertTrue(replaced.ship.isEmpty() && checks(server, id, otherId).isEmpty() && !UnresolvedJournals.shipBusy(server, id), "Accepting clears the stamp and releases the ship");

        // A controller stamped for a ship the store does not record, with no record placing a controller there: a store older than the world.
        var ghost = base.offset(20, 3, 3);
        level.setBlock(ghost, ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, Direction.WEST), 18);
        String ghostId = "ship-the-store-never-heard-of-" + java.util.UUID.randomUUID();
        ((ControllerBlockEntity) level.getBlockEntity(ghost)).ship = ghostId;
        ShipIntegrity.check(level, level.getChunkAt(ghost));
        flagged = checks(server, ghostId);
        ctx.assertTrue(flagged.size() == 1 && flagged.getFirst().reason().contains("does not record"), "A controller of an unrecorded ship is listed with its position");
        ShipIntegrity.accept(server, flagged.getFirst());
        ctx.assertTrue(((ControllerBlockEntity) level.getBlockEntity(ghost)).ship.isEmpty() && checks(server, ghostId).isEmpty(), "Accepting clears the stale stamp");
        level.setBlock(ghost, Blocks.AIR.defaultBlockState(), 18);
        ctx.succeed();
    }
}
