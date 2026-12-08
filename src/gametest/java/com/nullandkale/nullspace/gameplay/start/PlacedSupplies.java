package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.guide.FieldGuide;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.crew.ShipRespawns;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.portal.TeleportTransition;

/**
 * Checks a start's supplies are placed in the ship (docs/design/first-hour.md): the player's hands and armor slots are empty, a suit stands on an
 * armor stand by the helm for each player, the bread and the field guide are aboard, the orbit start's tools and cobblestone too, coal is only in
 * the generators, an airless crash hangs an empty canister in a frame, and the player respawns aboard.
 */
final class PlacedSupplies
{
    static int suits(ServerLevel level, CompoundTag ship)
    {
        var controller = WorldStore.pos(ship, "controller");
        var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        return (int) com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ArmorStand.class, WorldStore.bounds(ship).box()).stream().filter(s -> s.getItemBySlot(EquipmentSlot.HEAD).is(ModBlocks.HELMET) && s.getItemBySlot(EquipmentSlot.CHEST).is(ModBlocks.CHEST) && s.getItemBySlot(EquipmentSlot.LEGS).is(ModBlocks.LEGS) && s.getItemBySlot(EquipmentSlot.FEET).is(ModBlocks.BOOTS)).filter(s -> s.blockPosition().distManhattan(helm) <= 2 * StartSupplies.NEAR_HELM && ShipAir.breathable(level, ship, s.blockPosition().above())).count();
    }

    /** How many of the item are in the ship's chests and barrels (not its generators). */
    static int stowed(ServerLevel level, CompoundTag ship, Item item)
    {
        int count = 0;
        var bounds = WorldStore.bounds(ship);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if ((level.getBlockState(at).is(Blocks.CHEST) || level.getBlockState(at).is(Blocks.BARREL)) && level.getBlockEntity(at) instanceof Container c)
                count += c.countItem(item);
        return count;
    }

    static boolean guideAboard(ServerLevel level, CompoundTag ship)
    {
        if (stowed(level, ship, FieldGuide.ITEM) > 0)
            return true;
        var bounds = WorldStore.bounds(ship);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
            if (level.getBlockEntity(at) instanceof LecternBlockEntity lectern && lectern.getBook().is(FieldGuide.ITEM))
                return true;
        return false;
    }

    static void check(GameTestHelper ctx, ServerLevel level, CompoundTag ship, ServerPlayer player, int players, boolean orbit, boolean canister)
    {
        boolean emptyHanded = player.getInventory().isEmpty();
        for (var slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET})
            emptyHanded &= player.getItemBySlot(slot).isEmpty();
        ctx.assertTrue(emptyHanded, "The player starts with an empty inventory and no suit on");
        ctx.assertTrue(suits(level, ship) == players, "A suit stands on an armor stand by the helm, in air, for each player: " + suits(level, ship) + " of " + players);
        ctx.assertTrue(stowed(level, ship, Items.BREAD) == 16 * players, "Each player's 16 bread is in the ship's chests: " + stowed(level, ship, Items.BREAD));
        ctx.assertTrue(guideAboard(level, ship), "The field guide is in the bridge's chest or on a lectern by the helm");
        ctx.assertTrue(stowed(level, ship, Items.COAL) == 0, "No coal outside the generators");
        if (orbit)
            ctx.assertTrue(stowed(level, ship, Items.IRON_PICKAXE) == 1 && stowed(level, ship, Items.IRON_AXE) == 1 && stowed(level, ship, Items.COBBLESTONE) == 32, "The orbit start's tools and cobblestone are aboard");
        else
        {
            ctx.assertTrue(stowed(level, ship, Items.IRON_PICKAXE) == 0 && stowed(level, ship, Items.IRON_AXE) == 0, "A crash has no tools");
            long framed = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, WorldStore.bounds(ship).box().inflate(1)).stream().filter(f -> f.getItem().has(net.minecraft.core.component.DataComponents.TOOL)).count();
            ctx.assertTrue(framed == 0, "A crash has no tools hung in frames either: " + framed);
        }
        long canisters = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, WorldStore.bounds(ship).box().inflate(1)).stream().filter(f -> f.getItem().is(ModBlocks.AIR_CANISTER) && f.getItem().getDamageValue() == f.getItem().getMaxDamage()).count();
        if (canister)
            ctx.assertTrue(canisters >= players, "An empty canister hangs in a frame for each player where there is no air: " + canisters);
        int exits = com.nullandkale.nullspace.gameplay.docking.DockingPorts.ports(level, ship).size();
        ctx.assertTrue(canisters <= exits + (canister ? players : 0), "A starting ship keeps one canister frame by each exit door: " + canisters + " frames, " + exits + " exits");
        // The bread and the guide are in other rooms than the bridge, when the ship has another room with a chest.
        var base = WorldStore.pos(ship, "base");
        var rooms = com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.rooms(ship.getStringOr("blueprint", ""));
        boolean others = rooms.stream().anyMatch(r -> r.use() != com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.Use.BRIDGE && StartSupplies.chest(level, ship, base, r) != null);
        var bridge = rooms.stream().filter(r -> r.use() == com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.Use.BRIDGE && r.supplies() != null).map(r -> level.getBlockEntity(base.offset(r.supplies()))).filter(Container.class::isInstance).map(Container.class::cast).findFirst();
        if (others && bridge.isPresent())
            ctx.assertTrue(bridge.get().countItem(Items.BREAD) == 0 && bridge.get().countItem(FieldGuide.ITEM) == 0, "The bridge holds only the suit; the bread and the guide are in other rooms");
        var back = ShipRespawns.resolve(player, TeleportTransition.DO_NOTHING);
        ctx.assertTrue(back != null && back.newLevel() == level && WorldStore.bounds(ship).contains(BlockPos.containing(back.position())), "Dying brings the player back aboard their ship: " + (back == null ? "no binding" : back.newLevel().dimension() + " " + back.position()));
    }

    private PlacedSupplies()
    {
    }
}
