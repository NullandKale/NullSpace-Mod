package com.nullandkale.nullspace.ui.screen;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.start.StartDifficulty;
import com.nullandkale.nullspace.gameplay.start.WorldStartSettings;
import com.nullandkale.nullspace.worldgen.blueprint.ShipRooms;
import com.nullandkale.nullspace.worldgen.ships.ShipBlueprints;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.EmptyBlockGetter;

/**
 * Choose the starting ship (the owner, after the playtest of November 26): a list on the left grouped by size, and on the right the selected ship's first
 * deck drawn from above (a cutaway, so its rooms show) with its size, decks, rooms and machines, and what a crash means for a ship of its size. Choosing a ship in the list shows it; Choose takes
 * it. No world, player or network connection is needed.
 */
public final class StartingShipScreen extends Screen
{
    /** A ship seen from above: each column's top block colour and height, and its machine counts. */
    record Picture(int width, int depth, int[] colors, int[] heights, int engines, int generators, int airSupplies)
    {}

    /** Drawing a generated design takes a moment: each is drawn once, in the background, and kept. */
    private static final Map<String, CompletableFuture<Picture>> PICTURES = new HashMap<>();

    private final Screen parent;
    private final WorldStartAccess selection;
    private final Runnable changed;
    private String shown;
    private int scroll;

    public StartingShipScreen(Screen parent, WorldStartAccess selection, Runnable changed)
    {
        super(Component.literal("Choose your starting ship"));
        this.parent = parent;
        this.selection = selection;
        this.changed = changed;
        this.shown = selection.nullspace$start().ship();
    }

    /** The size a design is listed under: Tiny, Small, Medium or Large, from its decks as the crash difficulty reads them. */
    static String group(ShipBlueprints.Preset preset)
    {
        if (preset.tiny())
            return "Tiny";
        return switch (StartDifficulty.shipClass(preset.decks()))
        {
            case 0 -> "Small";
            case 1 -> "Medium";
            default -> "Large";
        };
    }

    /** What a crash means for a ship of this size (docs/design/crash-start.md). */
    static String crash(ShipBlueprints.Preset preset)
    {
        return switch (preset.tiny() ? 0 : StartDifficulty.shipClass(preset.decks()))
        {
            case 0 -> "Crash: rebuild the broken machines";
            case 1 -> "Crash: rebuild, or pull Air Supplies";
            default -> "Crash: pull Air Supplies to fly";
        };
    }

    /** The list's lines: a heading for each size, then its ships, in the catalog's order. */
    private List<Object> lines()
    {
        var out = new ArrayList<Object>();
        for (String size : List.of("Tiny", "Small", "Medium", "Large"))
        {
            var ships = ShipBlueprints.PRESETS.stream().filter(p -> group(p).equals(size)).toList();
            if (ships.isEmpty())
                continue;
            out.add(size);
            out.addAll(ships);
        }
        return out;
    }

    private int listWidth()
    {
        return Math.min(170, (width - 30) * 2 / 5);
    }

    private int visibleRows()
    {
        return Math.max(1, (height - 46 - 40) / 18);
    }

    @Override
    protected void init()
    {
        var lines = lines();
        scroll = Math.clamp(scroll, 0, Math.max(0, lines.size() - visibleRows()));
        int x = 10, w = listWidth();
        for (int row = 0; row < visibleRows() && scroll + row < lines.size(); row++)
        {
            if (!(lines.get(scroll + row) instanceof ShipBlueprints.Preset preset))
                continue;
            boolean current = preset.id().equals(shown);
            addRenderableWidget(Button.builder(Component.literal((current ? "> " : "") + preset.name()), b ->
            {
                shown = preset.id();
                rebuildWidgets();
            }).bounds(x + 8, 46 + row * 18, w - 8, 16).build());
        }
        int half = (width - 30) / 2;
        addRenderableWidget(Button.builder(Component.literal("Choose"), b ->
        {
            var now = selection.nullspace$start();
            selection.nullspace$start(new WorldStartSettings(now.space(), shown, now.crash(), now.multi(), now.planet(), now.derelict()));
            changed.run();
            onClose();
        }).bounds(10, height - 28, half, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose()).bounds(20 + half, height - 28, half, 20).build());
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY)
    {
        int before = scroll;
        scroll = Math.clamp(scroll - (int) Math.signum(scrollY), 0, Math.max(0, lines().size() - visibleRows()));
        if (scroll != before)
            rebuildWidgets();
        return true;
    }

    @Override
    public void onClose()
    {
        minecraft.gui.setScreen(parent);
    }

    /** Draws the design from above, once, off the render thread. */
    static CompletableFuture<Picture> picture(ShipBlueprints.Preset preset)
    {
        return PICTURES.computeIfAbsent(preset.id(), id -> CompletableFuture.supplyAsync(() ->
        {
            var blocks = ShipBlueprints.blocks(preset);
            int w = Math.max(1, preset.width()), d = Math.max(1, preset.depth());
            // A cutaway of the first deck, not the roof: each column's highest block up to head height above the lowest floor, so the walls, rooms
            // and machines show.
            int floor = blocks.keySet().stream().mapToInt(BlockPos::getY).min().orElse(0);
            int cut = floor + 2;
            var colors = new int[w * d];
            var heights = new int[w * d];
            Arrays.fill(heights, Integer.MIN_VALUE);
            int engines = 0, generators = 0, airs = 0;
            for (var e : blocks.entrySet())
            {
                var p = e.getKey();
                var state = e.getValue();
                if (state.is(ModBlocks.ENGINE))
                    engines++;
                else if (state.is(ModBlocks.GENERATOR))
                    generators++;
                else if (state.is(ModBlocks.AIR_SUPPLY))
                    airs++;
                if (p.getX() < 0 || p.getZ() < 0 || p.getX() >= w || p.getZ() >= d || state.isAir() || p.getY() > cut)
                    continue;
                int i = p.getX() + p.getZ() * w;
                if (p.getY() > heights[i])
                {
                    heights[i] = p.getY();
                    colors[i] = state.getMapColor(EmptyBlockGetter.INSTANCE, BlockPos.ZERO).col;
                }
            }
            return new Picture(w, d, colors, heights, engines, generators, airs);
        }));
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta)
    {
        super.extractRenderState(g, mouseX, mouseY, delta);
        g.text(font, title, (width - font.width(title)) / 2, 14, 0xffffffff, true);
        var lines = lines();
        for (int row = 0; row < visibleRows() && scroll + row < lines.size(); row++)
            if (lines.get(scroll + row) instanceof String size)
                g.text(font, size, 10, 46 + row * 18 + 4, 0xffb0b0b0, false);
        ShipBlueprints.Preset preset;
        try
        {
            preset = ShipBlueprints.get(shown);
        }
        catch (IllegalArgumentException unknown)
        {
            return;
        }
        int left = 20 + listWidth(), top = 40, right = width - 10, bottom = height - 36;
        g.fill(left, top, right, bottom, 0x90000000);
        g.text(font, preset.name(), left + 6, top + 6, 0xffffffff, true);
        g.text(font, preset.role() + " | " + preset.manufacturer(), left + 6, top + 18, 0xffb0b0b0, false);
        var facts = new ArrayList<String>();
        facts.add(group(preset) + " | " + preset.size() + " | " + preset.decks() + (preset.decks() == 1 ? " deck" : " decks") + " | " + ShipRooms.rooms(preset.id()).size() + " rooms");
        var future = picture(preset);
        int pictureTop = top + 32, pictureBottom = bottom - 6 - 12 * 3;
        if (future.isDone() && !future.isCompletedExceptionally())
        {
            var pic = future.join();
            facts.add(pic.engines() + " engines | " + pic.generators() + " generators | " + pic.airSupplies() + " Air Supplies");
            int areaW = right - left - 12, areaH = pictureBottom - pictureTop;
            int cell = Math.max(1, Math.min(areaW / pic.width(), areaH / pic.depth()));
            int x0 = left + 6 + (areaW - cell * pic.width()) / 2, y0 = pictureTop + (areaH - cell * pic.depth()) / 2;
            int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
            for (int h : pic.heights())
                if (h != Integer.MIN_VALUE)
                {
                    low = Math.min(low, h);
                    high = Math.max(high, h);
                }
            for (int z = 0; z < pic.depth(); z++)
                for (int x = 0; x < pic.width(); x++)
                {
                    int i = x + z * pic.width();
                    if (pic.heights()[i] == Integer.MIN_VALUE)
                        continue;
                    // Higher parts of the hull drawn lighter, so the decks read.
                    double light = high == low ? 1 : .6 + .4 * (pic.heights()[i] - low) / (double) (high - low);
                    int c = pic.colors()[i];
                    int r = (int) (((c >> 16) & 255) * light), gr = (int) (((c >> 8) & 255) * light), b = (int) ((c & 255) * light);
                    g.fill(x0 + x * cell, y0 + z * cell, x0 + (x + 1) * cell, y0 + (z + 1) * cell, 0xff000000 | r << 16 | gr << 8 | b);
                }
        }
        else
            g.text(font, "Drawing the ship...", left + 6, pictureTop + 4, 0xffb0b0b0, false);
        facts.add(crash(preset));
        for (int i = 0; i < facts.size(); i++)
            g.text(font, font.plainSubstrByWidth(facts.get(i), right - left - 12), left + 6, pictureBottom + 4 + i * 12, 0xffe0e0e0, false);
    }
}
