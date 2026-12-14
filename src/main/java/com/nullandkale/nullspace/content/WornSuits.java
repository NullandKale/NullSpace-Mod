package com.nullandkale.nullspace.content;

import java.util.Map;
import java.util.Optional;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.equipment.EquipmentAsset;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;

/**
 * The worn look of the space suit: the suit an enemy wears, grimed and rusted with a blacked-out visor, so players in a fight can tell each other from the
 * enemies (playtest, December 12). It is the same item with another look set on the stack; a piece an enemy drops is cleaned back to the suit as a player
 * has it, so loot is unchanged. The textures come from scripts/art/generate_suit_textures.py.
 */
public final class WornSuits
{
    private static final Map<ResourceKey<EquipmentAsset>, ResourceKey<EquipmentAsset>> WORN = Map.of(look("space_suit"), look("worn_space_suit"), look("armored_space_suit"), look("worn_armored_space_suit"));

    private static ResourceKey<EquipmentAsset> look(String name)
    {
        return ResourceKey.create(EquipmentAssets.ROOT_ID, Identifier.parse("nullspace:" + name));
    }

    /** Gives a suit piece the worn look; any other stack is left as it is. Returns the stack. */
    public static ItemStack wear(ItemStack stack)
    {
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        if (equippable == null || equippable.assetId().isEmpty() || !WORN.containsKey(equippable.assetId().get()))
            return stack;
        var e = equippable;
        stack.set(DataComponents.EQUIPPABLE, new Equippable(e.slot(), e.equipSound(), Optional.of(WORN.get(e.assetId().get())), e.cameraOverlay(), e.allowedEntities(), e.dispensable(), e.swappable(), e.damageOnHurt(), e.equipOnInteract(), e.canBeSheared(), e.shearingSound()));
        return stack;
    }

    /** Whether the stack shows the worn look. */
    public static boolean worn(ItemStack stack)
    {
        var equippable = stack.get(DataComponents.EQUIPPABLE);
        return equippable != null && equippable.assetId().isPresent() && WORN.containsValue(equippable.assetId().get());
    }

    /** The suit's own look again: the item's default, so the stack carries no change of look. */
    public static void clean(ItemStack stack)
    {
        stack.set(DataComponents.EQUIPPABLE, stack.getItem().components().get(DataComponents.EQUIPPABLE));
    }

    public static void initialize()
    {
        // Every way a worn piece reaches the ground (an enemy's death drop, a dropped hand) becomes an item entity first.
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) ->
        {
            if (entity instanceof ItemEntity item && worn(item.getItem()))
            {
                var stack = item.getItem().copy();
                clean(stack);
                item.setItem(stack);
            }
        });
    }

    private WornSuits()
    {
    }
}
