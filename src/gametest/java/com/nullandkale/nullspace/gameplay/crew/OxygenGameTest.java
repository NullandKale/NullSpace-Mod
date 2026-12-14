package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.dev.RecipeLab;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.testing.TestWaits;

import java.util.Set;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.crafting.CraftingInput;

/** P4: the player's oxygen meter drifts toward the local air and runs out in about 20 seconds. */
public final class OxygenGameTest
{
    @GameTest(maxTicks = 200)
    public void theMeterDriftsTenAPointSecondDownAndTwentyUp(GameTestHelper ctx)
    {
        var player = ShipStorageGameTest.player(ctx, 221);
        var saved = new CompoundTag();
        int meter = 1000;
        for (int tick = 0; tick < 100; tick++)
            meter = LifeSupport.breathe(player, 50, saved);
        ctx.assertTrue(meter == 500, "Down 10 points a second: 100 to 50 in 5 s, got " + meter / 10);
        for (int tick = 0; tick < 25; tick++)
            meter = LifeSupport.breathe(player, 100, saved);
        ctx.assertTrue(meter == 750, "Up 20 points a second, got " + meter / 10);
        for (int tick = 0; tick < 400; tick++)
            meter = LifeSupport.breathe(player, Math.max(0, LifeSupport.SUIT_TETHER_FLOOR), saved);
        ctx.assertTrue(meter == LifeSupport.SUIT_TETHER_FLOOR * 10, "Suited and tethered in vacuum the meter rests at the tether floor (" + LifeSupport.SUIT_TETHER_FLOOR + "), got " + meter / 10);
        ctx.assertTrue(player.getAirSupply() == player.getMaxAirSupply() * LifeSupport.SUIT_TETHER_FLOOR / 100, "Air bubbles show the meter");
        ctx.getLevel().getServer().getPlayerList().remove(player);
        ctx.succeed();
    }

    private static void suit(ServerPlayer player)
    {
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
        player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(ModBlocks.CHEST));
        player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(ModBlocks.LEGS));
        player.setItemSlot(EquipmentSlot.FEET, new ItemStack(ModBlocks.BOOTS));
    }

    @GameTest(maxTicks = 1200)
    public void aCanisterStartsEmptyFillsInThirtySecondsInAnAirSupplyAndGivesTwoMinutesOfAir(GameTestHelper ctx) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, 223);
        var player = f.player;
        var canister = new ItemStack(ModBlocks.AIR_CANISTER);
        ctx.assertTrue(canister.getDamageValue() == canister.getMaxDamage(), "Every canister starts empty");
        player.setItemInHand(InteractionHand.MAIN_HAND, canister);
        suit(player);
        ctx.assertTrue(LifeSupport.suitTarget(player, 0, false) == 0, "An empty canister gives no air");
        var supply = ShipSystems.connected(f.space, f.ship()).stream().filter(p -> f.space.getBlockState(p).is(ModBlocks.AIR_SUPPLY)).findFirst().orElseThrow();
        player.teleportTo(f.space, supply.getX() + .5, supply.getY(), supply.getZ() + 1.5, Set.of(), 0, 0, true);
        LifeSupport.leaveCanister(player, InteractionHand.MAIN_HAND, supply);
        var machine = (MachineBlockEntity) f.space.getBlockEntity(supply);
        ctx.assertTrue(player.getMainHandItem().isEmpty() && machine.getItem(MachineBlockEntity.CANISTER).is(ModBlocks.AIR_CANISTER), "Used on the Air Supply, the canister is left in it");
        long started = ctx.getLevel().getServer().getTickCount();
        // It fills from the supply's power, over 30 seconds of ticks, and takes all of the supply's output: the room gets none meanwhile.
        var roomFed = new boolean[1];
        var stepped = new boolean[1];
        TestWaits.until(ctx, () ->
        {
            // Judge only air steps taken with the canister already in, not the one before it went in: from the air's first step after this one.
            var server = ctx.getLevel().getServer();
            if (stepped[0] && machine.canisterFilling() && ShipSystems.supplyOutput(f.space, f.ship(), supply) > 0)
                roomFed[0] = true;
            if (server.getTickCount() != started && ShipSystems.airStepsNow(server))
                stepped[0] = true;
            return !machine.canisterFilling();
        }, () ->
        {
            ctx.assertTrue(!roomFed[0], "While the canister fills, the Air Supply puts nothing into the room");
            long took = ctx.getLevel().getServer().getTickCount() - started;
            ctx.assertTrue(took >= 30 * 20 - 10, "Filling takes 30 seconds, took " + took + " ticks");
            var full = machine.removeItem(MachineBlockEntity.CANISTER, 1);
            ctx.assertTrue(full.getDamageValue() == 0, "The canister is full");
            player.getInventory().add(full);
            int breaths = 0;
            for (int tick = 0; tick < LifeSupport.CANISTER_TICKS; tick++)
                if (LifeSupport.suitTarget(player, 0, false) == 100)
                    breaths++;
            ctx.assertTrue(breaths == LifeSupport.CANISTER_TICKS, "A full canister gives exactly 2 minutes of full air, gave " + breaths / 20 + " s");
            ctx.assertTrue(LifeSupport.suitTarget(player, 0, true) == LifeSupport.SUIT_TETHER_FLOOR, "With the canister empty, the tether floor remains");
            f.close();
            ctx.succeed();
        });
    }

    /** Armor the equipped items grant (the player's own value only updates when it ticks). */
    private static double armor(ServerPlayer player)
    {
        double total = 0;
        for (var slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
        {
            var modifiers = player.getItemBySlot(slot).getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
            for (var entry : modifiers.modifiers())
                if (entry.attribute().equals(Attributes.ARMOR))
                    total += entry.modifier().amount();
        }
        return total;
    }

    @GameTest(maxTicks = 40)
    public void thePlainSuitHasAlmostNoArmorAndTheArmoredSuitIsCraftedFromIt(GameTestHelper ctx)
    {
        var player = ShipStorageGameTest.player(ctx, 224);
        suit(player);
        ctx.assertTrue(LifeSupport.suited(player), "The plain suit protects against vacuum");
        double plain = armor(player);
        ctx.assertTrue(plain <= 5, "The starting suit is not iron armor, armor " + plain);
        player.setItemSlot(EquipmentSlot.CHEST, new ItemStack(ModBlocks.ARMORED_CHEST));
        ctx.assertTrue(LifeSupport.suited(player), "Plain and armored pieces mix into a full suit");
        player.setItemSlot(EquipmentSlot.HEAD, new ItemStack(ModBlocks.ARMORED_HELMET));
        player.setItemSlot(EquipmentSlot.LEGS, new ItemStack(ModBlocks.ARMORED_LEGS));
        player.setItemSlot(EquipmentSlot.FEET, new ItemStack(ModBlocks.ARMORED_BOOTS));
        double armored = armor(player);
        ctx.assertTrue(armored >= 15, "The armored suit gives real armor, armor " + armored);
        var server = ctx.getLevel().getServer();
        for (var piece : new String[]{"helmet", "chestplate", "leggings", "boots"})
        {
            var recipe = RecipeLab.recipe(server, "armored_space_" + piece);
            var result = recipe.assemble(CraftingInput.EMPTY);
            ctx.assertTrue(BuiltInRegistries.ITEM.getKey(result.getItem()).getPath().equals("armored_space_" + piece), "Armored " + piece + " is craftable");
        }
        server.getPlayerList().remove(player);
        ctx.succeed();
    }

    @GameTest(maxTicks = 700)
    public void withoutAirOrASuitAPlayerDiesInAboutTwentySeconds(GameTestHelper ctx)
    {
        var player = ShipStorageGameTest.player(ctx, 222);
        player.setHealth(player.getMaxHealth());
        var saved = new CompoundTag();
        int[] ticks = {0};
        TestWaits.eachTick(ctx, () ->
        {
            if (!player.isAlive())
            {
                ctx.assertTrue(ticks[0] >= 360 && ticks[0] <= 460, "Death in about 20 s with no air and no suit, took " + ticks[0] / 20.0 + " s");
                ctx.getLevel().getServer().getPlayerList().remove(player);
                ctx.succeed();
                return;
            }
            ticks[0]++;
            int meter = LifeSupport.breathe(player, 0, saved);
            if (ticks[0] == 200)
                ctx.assertTrue(meter == 0, "The meter reaches 0 after about 10 s, got " + meter / 10);
        });
    }
}
