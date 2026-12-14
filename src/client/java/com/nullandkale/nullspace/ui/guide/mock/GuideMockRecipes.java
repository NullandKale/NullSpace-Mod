package com.nullandkale.nullspace.ui.guide.mock;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.*;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Util;
import net.minecraft.world.item.*;

import com.google.gson.*;

/** Reads a shaped recipe from the mod's own recipe files, so the mock draws the grid the game really crafts. */
final class GuideMockRecipes
{
    /** Nine cells, each the items that may go there (a tag has several, shown in turn), and the result. */
    record Grid(List<List<ItemStack>> cells, ItemStack result)
    {
        ItemStack shown(int cell)
        {
            var choices = cells.get(cell);
            return choices.isEmpty() ? ItemStack.EMPTY : choices.get((int) ((Util.getMillis() / 1500) % choices.size()));
        }
    }

    private static final Map<String, Optional<Grid>> CACHE = new HashMap<>();

    static Optional<Grid> grid(String item)
    {
        return CACHE.computeIfAbsent(item, GuideMockRecipes::read);
    }

    private static Optional<Grid> read(String item)
    {
        var id = Identifier.parse(item);
        try (var in = GuideMockRecipes.class.getResourceAsStream("/data/" + id.getNamespace() + "/recipe/" + id.getPath() + ".json"))
        {
            if (in == null)
                return Optional.empty();
            var json = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            if (!json.has("pattern"))
                return Optional.empty();
            var keys = json.getAsJsonObject("key");
            var pattern = json.getAsJsonArray("pattern");
            var cells = new ArrayList<List<ItemStack>>();
            for (int row = 0; row < 3; row++)
                for (int col = 0; col < 3; col++)
                {
                    String line = row < pattern.size() ? pattern.get(row).getAsString() : "";
                    char symbol = col < line.length() ? line.charAt(col) : ' ';
                    cells.add(symbol == ' ' ? List.of() : choices(keys.get(String.valueOf(symbol))));
                }
            var result = json.getAsJsonObject("result");
            int count = result.has("count") ? result.get("count").getAsInt() : 1;
            return Optional.of(new Grid(cells, stack(result.get("id").getAsString(), count)));
        }
        catch (IOException e)
        {
            throw new UncheckedIOException(e);
        }
    }

    private static List<ItemStack> choices(JsonElement key)
    {
        if (key == null)
            return List.of();
        String text = key.isJsonPrimitive() ? key.getAsString() : key.getAsJsonArray().get(0).getAsString();
        if (!text.startsWith("#"))
            return List.of(stack(text, 1));
        var list = new ArrayList<ItemStack>();
        for (Holder<Item> holder : BuiltInRegistries.ITEM.getTagOrEmpty(TagKey.create(Registries.ITEM, Identifier.parse(text.substring(1)))))
            list.add(new ItemStack(holder.value()));
        return list;
    }

    static ItemStack stack(String item, int count)
    {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(item)).map(i -> new ItemStack(i, count)).orElse(ItemStack.EMPTY);
    }

    private GuideMockRecipes()
    {
    }
}
