package com.nullandkale.nullspace.gameplay.start;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;

import java.util.Random;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.TorchBlock;
import net.minecraft.world.level.block.WallTorchBlock;

/**
 * The derelict start (the owner, after the playtest of November 26): the middle difficulty. The player wakes on the bridge of their chosen ship in orbit,
 * found as a derelict that still flies. Its engines, generators (with their starting coal) and Air Supplies work and its hull is whole, so nothing about
 * it can soft-lock; but outside the bridge it has been stripped: most of its furnishings gone, half its lights out, cobwebs under the ceilings. Aboard
 * are the suit on its stand by the bridge door, an empty canister and an axe on the bridge, and the field guide. No food, tools or coal: the player
 * flies down to a planet for those.
 */
public final class DerelictStart
{
    /** How far around the helm the bridge is left as it was. */
    static final int BRIDGE = 8;

    /** Shares of what the stripping takes outside the bridge: furnishings, and lights. */
    static final double FURNISHINGS = .4, LIGHTS = .5;

    /** The share of open cells under a ceiling that get a cobweb. */
    static final double WEBS = .03;

    /** Marks a ship already stripped, so an interrupted start that resumes does not strip it twice. */
    static final String STRIPPED = "derelictStripped";

    /** Strips the ship outside its bridge, once. */
    public static void strip(ServerLevel level, CompoundTag ship, long seed)
    {
        if (ship.getBooleanOr(STRIPPED, false))
            return;
        ship.putBoolean(STRIPPED, true);
        var random = new Random(seed ^ 0xDE7E1C7L);
        var controller = WorldStore.pos(ship, "controller");
        var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        var bounds = WorldStore.bounds(ship);
        for (var at : BlockPos.betweenClosed(bounds.min(), bounds.max()))
        {
            if (at.distManhattan(helm) <= BRIDGE)
                continue;
            var state = level.getBlockState(at);
            if (CrashDamage.fixture(state) && random.nextDouble() < FURNISHINGS)
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 18);
            else if ((state.getBlock() instanceof TorchBlock || state.getBlock() instanceof WallTorchBlock || state.getBlock() instanceof LanternBlock) && random.nextDouble() < LIGHTS)
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 18);
            else if (state.isAir() && level.getBlockState(at.above()).isCollisionShapeFullBlock(level, at.above()) && level.getBlockState(at.below()).isAir() && ShipAir.breathable(level, ship, at) && random.nextDouble() < WEBS)
                level.setBlock(at, Blocks.COBWEB.defaultBlockState(), 18);
        }
        com.nullandkale.nullspace.worldgen.blueprint.ChestPairs.settle(level, bounds.min(), bounds.max());
    }

    /**
     * The derelict start's supplies, once: the suit on its stand by the bridge door, the empty canister and the axe in frames on the bridge wall, and
     * the field guide in the crew quarters as for the other starts. Returns false, placing nothing, when the player is not standing in air.
     */
    public static boolean stow(ServerPlayer player, ServerLevel level, CompoundTag ship)
    {
        if (!ShipAir.breathable(level, ship, BlockPos.containing(player.getEyePosition())))
            return false;
        var controller = WorldStore.pos(ship, "controller");
        var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        var spot = StartSupplies.standSpot(level, ship, helm);
        if (spot == null)
            return false;
        var suit = net.minecraft.world.entity.EntityTypes.ARMOR_STAND.create(level, net.minecraft.world.entity.EntitySpawnReason.STRUCTURE);
        if (suit == null)
            return false;
        suit.setItemSlot(net.minecraft.world.entity.EquipmentSlot.HEAD, new ItemStack(ModBlocks.HELMET));
        suit.setItemSlot(net.minecraft.world.entity.EquipmentSlot.CHEST, new ItemStack(ModBlocks.CHEST));
        suit.setItemSlot(net.minecraft.world.entity.EquipmentSlot.LEGS, new ItemStack(ModBlocks.LEGS));
        suit.setItemSlot(net.minecraft.world.entity.EquipmentSlot.FEET, new ItemStack(ModBlocks.BOOTS));
        suit.snapTo(spot.cell().getX() + .5, spot.cell().getY(), spot.cell().getZ() + .5, spot.facing().toYRot(), 0);
        level.addFreshEntity(suit);
        StartSupplies.trimCanisters(level, ship);
        // The canister and the axe hang side by side on the bridge wall nearest the helm.
        var spots = StartSupplies.wallSpots(level, ship, helm);
        var items = new ItemStack[]{new ItemStack(ModBlocks.AIR_CANISTER), new ItemStack(Items.IRON_AXE)};
        for (int i = 0; i < items.length; i++)
        {
            if (i < spots.cells().size() && spots.cells().get(i).distManhattan(helm) <= BRIDGE)
            {
                var cell = spots.cells().get(i);
                var frame = new ItemFrame(level, cell, spots.faces().getOrDefault(cell, Direction.NORTH));
                frame.setItem(items[i]);
                level.addFreshEntity(frame);
            }
            else
                level.addFreshEntity(new ItemEntity(level, helm.getX() + .5, helm.getY() + .5, helm.getZ() + .5, items[i]));
        }
        var guide = new ItemStack(com.nullandkale.nullspace.content.guide.FieldGuide.ITEM);
        com.nullandkale.nullspace.content.guide.FieldGuide.refresh(guide, level);
        var guideRoom = StartSupplies.choose(level, ship, new java.util.HashSet<>(), java.util.List.of(com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.Use.CREW, com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.Use.LAB, com.nullandkale.nullspace.worldgen.blueprint.ShipRooms.Use.CARGO));
        if (guideRoom == null || !StartSupplies.onLectern(player, level, ship, guideRoom.walk(), guide))
            StartSupplies.put(level, guideRoom == null ? null : guideRoom.chest(), guide, helm);
        return true;
    }

    private DerelictStart()
    {
    }
}
