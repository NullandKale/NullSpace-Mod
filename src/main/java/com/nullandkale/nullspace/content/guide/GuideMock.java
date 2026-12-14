package com.nullandkale.nullspace.content.guide;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.*;
import net.minecraft.resources.*;
import net.minecraft.world.item.Item;

/**
 * A test item for the field guide redesign (docs/design/field-guide.md): using it opens the mock guide screen on the client, so the layout can be
 * judged in game at the default window size. It has no recipe and holds no content of its own.
 */
public final class GuideMock
{
    private static final Identifier ID = Identifier.parse("nullspace:guide_mock");
    public static final Item ITEM = Registry.register(BuiltInRegistries.ITEM, ID, new Item(new Item.Properties().setId(ResourceKey.create(Registries.ITEM, ID)).stacksTo(1)));

    public static void initialize()
    {
    }

    private GuideMock()
    {
    }
}
