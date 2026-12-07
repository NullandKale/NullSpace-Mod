package com.nullandkale.nullspace.content.entity;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.crew.LifeSupport;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.gameplay.systems.Weightless;
import com.nullandkale.nullspace.testing.TestWaits;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

/**
 * Movement in space after the playtest of November 25: a suited player flies at the suit's speed (about 5 blocks a second, half of creative flight),
 * and our suited crews drift after a player they can see through vacuum instead of falling away. Runs beside a ship in space.
 */
public final class SpaceMovementGameTest
{
    @GameTest(maxTicks = 1450)
    public void aSuitFliesAtHalfCreativeSpeedAndSuitedCrewsDriftAfterThePlayer(GameTestHelper ctx) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, 241);
        // Wait for the fixture's chunks to have their entities before anything moves in them.
        TestWaits.loaded(ctx, () ->
        {
            var space = f.space;
            var player = f.player;
            // Not invulnerable: mobs drop a target they cannot hurt. The suit and the ship's tether keep the player breathing out there.
            // Out on EVA from their own ship: life support sends a player who is neither crew nor aboard back to a planet.
            var member = new net.minecraft.nbt.CompoundTag();
            member.putString("id", player.getUUID().toString());
            f.ship().getListOrEmpty("crew").add(member);
            player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
            player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(ModBlocks.CHEST));
            player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(ModBlocks.LEGS));
            player.setItemSlot(EquipmentSlot.FEET, new ItemStack(ModBlocks.BOOTS));
            // Outside the hull, in vacuum.
            var out = f.base.offset(-8, 12, -8);
            player.teleportTo(space, out.getX() + .5, out.getY(), out.getZ() + .5, java.util.Set.of(), 0, 0, true);
            // A wait that never finishes says what it saw: the test's limit fails it with this.
            var state = new String[]{"starting"};
            TestWaits.describing(ctx, () -> state[0]);
            TestWaits.until(ctx, () ->
            {
                state[0] = "player in " + player.level().dimension().identifier() + " at " + player.blockPosition() + ", suited " + LifeSupport.suited(player) + ", mayfly " + player.getAbilities().mayfly + ", flying speed " + player.getAbilities().getFlyingSpeed();
                return player.getAbilities().mayfly && player.getAbilities().getFlyingSpeed() == LifeSupport.SUIT_FLYING_SPEED;
            }, () ->
            {
                var zombie = SuitedCrew.ZOMBIE.create(space, EntitySpawnReason.MOB_SUMMONED);
                ctx.assertTrue(zombie != null, "A suited zombie can be made");
                zombie.snapTo(out.getX() + 12.5, out.getY(), out.getZ() + .5, 0, 0);
                space.addFreshEntity(zombie);
                zombie.setTarget(player);
                double start = zombie.distanceTo(player);
                TestWaits.until(ctx, () ->
                {
                    zombie.setTarget(player);
                    state[0] = "zombie alive " + zombie.isAlive() + " removed " + zombie.isRemoved() + " at " + zombie.blockPosition() + ", distance " + zombie.distanceTo(player) + " from " + start + ", no gravity " + zombie.isNoGravity() + ", in vacuum " + VacuumPursuit.inVacuum(space, zombie) + ", target " + zombie.getTarget() + ", player at " + player.blockPosition();
                    return zombie.distanceTo(player) < start - 4;
                }, () ->
                {
                    ctx.assertTrue(zombie.isNoGravity() && VacuumPursuit.inVacuum(space, zombie), "In vacuum the suited zombie floats, without gravity");
                    ctx.assertTrue(Math.abs(zombie.getY() - out.getY()) < 3, "It drifts toward the player instead of falling away: y " + zombie.getY() + " against " + out.getY());
                    zombie.discard();
                    f.close();
                    ctx.succeed();
                });
            });
        });
    }

    /**
     * One gravity for everything (the live session of November 27, "items don't float when the player floats"): an item dropped outside the hull hangs where
     * it is, without gravity, and one dropped in the ship's air falls to the deck.
     */
    @GameTest(maxTicks = 400)
    public void anItemFloatsInVacuumAndFallsInTheShipsAir(GameTestHelper ctx) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, 242);
        // The fixture holds its chunks; an item in a chunk whose entities have not loaded does not move (the release check of December 6).
        TestWaits.loaded(ctx, () ->
        {
            var space = f.space;
            var out = f.base.offset(-8, 12, -8);
            ctx.assertTrue(Weightless.at(space, out), "Outside the hull is weightless");
            // A cell of the ship's own air, two above a floor so the item has somewhere to fall.
            BlockPos inside = null;
            var bounds = WorldStore.bounds(f.ship());
            for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
                if (inside == null && space.getBlockState(at).isAir() && space.getBlockState(at.below()).isAir() && space.getBlockState(at.below(2)).isFaceSturdy(space, at.below(2), Direction.UP) && !Weightless.at(space, at))
                    inside = at.immutable();
            ctx.assertTrue(inside != null, "The ship has a cell of breathable air over a floor");
            var floating = new ItemEntity(space, out.getX() + .5, out.getY() + .5, out.getZ() + .5, new ItemStack(Items.DIAMOND));
            floating.setDeltaMovement(Vec3.ZERO);
            space.addFreshEntity(floating);
            var falling = new ItemEntity(space, inside.getX() + .5, inside.getY() + .5, inside.getZ() + .5, new ItemStack(Items.EMERALD));
            falling.setDeltaMovement(Vec3.ZERO);
            space.addFreshEntity(falling);
            double floatY = floating.getY(), fallY = falling.getY();
            var floor = inside.getY() - 1;
            // Both items move under the same physics each tick: once the falling one has landed, the floating one has had as long to drift or fall.
            TestWaits.until(ctx, falling::onGround, () ->
            {
                ctx.assertTrue(floating.isNoGravity() && Math.abs(floating.getY() - floatY) < .05, "The item in vacuum hangs where it was dropped: y " + floating.getY() + " from " + floatY + ", no gravity " + floating.isNoGravity());
                ctx.assertTrue(!falling.isNoGravity() && falling.getY() < fallY - .5 && falling.getY() >= floor - .01, "The item in the ship's air falls to the deck: y " + falling.getY() + " from " + fallY);
                floating.discard();
                falling.discard();
                f.close();
                ctx.succeed();
            });
        });
    }
}
