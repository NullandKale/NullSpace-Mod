package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;

/**
 * The air view's field ({@link AirView}): inside a ship with air, the cells around the player carry their air (full air reads 15), the window stays
 * within the ship, and outside every vessel the field is empty.
 */
public final class AirViewGameTest
{
    @GameTest(maxTicks = 1200)
    public void theAirViewSendsTheAirOfTheVesselAroundThePlayer(GameTestHelper ctx) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, 251);
        var space = f.space;
        var player = f.player;
        player.getAbilities().invulnerable = true;
        var at = StationGameTest.boardingPoint(space, f.ship());
        player.teleportTo(space, at.x, at.y, at.z, Set.of(), 0, 0, true);
        // Step the systems until the cabin is full at the player's eyes, each step adding air.
        TestWaits.stepUntil(ctx, () -> ShipSystems.stepNow(space, f.ship()), () -> ShipAir.breathable(space, f.ship(), BlockPos.containing(player.getEyePosition())) && ShipAir.oxygen(space, f.ship(), BlockPos.containing(player.getEyePosition())) >= 90, () -> ShipAir.rooms(space, f.ship()).stream().mapToLong(ShipAir.RoomReading::quantity).sum(), "the cabin filling");
        {
            var field = AirView.field(player);
            ctx.assertTrue(field.sx() > 0 && field.sy() > 0 && field.sz() > 0, "Inside the ship the field has cells");
            var eye = BlockPos.containing(player.getEyePosition()).subtract(field.origin());
            ctx.assertTrue(field.level(eye.getX(), eye.getY(), eye.getZ()) >= 13, "The cell at the player's eyes, in a full cabin, reads full: " + field.level(eye.getX(), eye.getY(), eye.getZ()));
            var bounds = WorldStore.bounds(f.ship());
            ctx.assertTrue(bounds.contains(field.origin()) && bounds.contains(field.origin().offset(field.sx() - 1, field.sy() - 1, field.sz() - 1)), "The window stays within the vessel");
            var out = f.base.offset(-8, 12, -8);
            player.teleportTo(space, out.getX() + .5, out.getY(), out.getZ() + .5, Set.of(), 0, 0, true);
            ctx.assertTrue(AirView.field(player).sx() == 0, "Outside every vessel the field is empty");
            f.close();
            ctx.succeed();
        }
    }
}
