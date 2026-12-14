package com.nullandkale.nullspace.ui.guide.mock;

import com.nullandkale.nullspace.content.guide.GuideMock;
import com.nullandkale.nullspace.ui.guide.mock.GuideMockData.*;

import java.util.*;
import java.util.regex.Pattern;

import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * The field guide redesign as a working mock (docs/design/field-guide.md), sized for the default window: 854 by 480 at the automatic GUI scale is
 * 427 by 240, and the panel is 400 by 226. Opened by the {@link GuideMock} item. On the home page, S changes the start and P the progress, so
 * every state of the starter guide can be seen in game.
 */
public final class GuideMockScreen extends Screen
{
    public static final int PANEL_WIDTH = 400, PANEL_HEIGHT = 226;
    private static final int BACKGROUND = 0xF0151B24, FRAME = 0xFF4A5566, BAR = 0xFF1E2733, TEXT = 0xFFDCE8F5, DIM = 0xFF8496AA, HEAD = 0xFFB0DDFF, LINK = 0xFF7FD4FF, LINK_HOVER = 0xFFFFFFFF, WORDS = 0xFF2A2C22, WORDS_FRAME = 0xFF5C5A3A, WORDS_TEXT = 0xFFC8B878, CHECK = 0xFF8FD18A;
    private static final int LINE = 12, LIST_WIDTH = 170;
    private static final Pattern TOKEN = Pattern.compile("\\{(entry|howto|item):([^}]+)}");

    public enum Page
    {
        HOME, ITEMS, HOW_TOS, ENTRY, HOW_TO
    }

    private record Nav(Page page, String id, int variant, int scroll)
    {}

    /** A place on screen that answers the mouse: a link, an icon with a tooltip, or both. */
    private record Hit(String key, int x0, int y0, int x1, int y1, Runnable action, ItemStack item, List<Component> text)
    {
        boolean contains(double x, double y)
        {
            return x >= x0 && x < x1 && y >= y0 && y < y1;
        }
    }

    private record Piece(String text, ItemStack icon, String key, Runnable action, boolean space)
    {}

    private Page page = Page.HOME;
    private String id = "";
    private int variant, scroll, contentHeight;
    private Start start = Start.CRASH;
    private Progress progress = Progress.NEW;
    private String query = "";
    private boolean scrollToStage = true;
    private String preview;
    private final Deque<Nav> back = new ArrayDeque<>();
    private final Set<String> expanded = new HashSet<>();
    private final List<Hit> hits = new ArrayList<>();
    private int left, top, mouseX, mouseY;

    public GuideMockScreen()
    {
        super(Component.literal("Field Guide (mock)"));
    }

    public static void initialize()
    {
        UseItemCallback.EVENT.register((player, level, hand) ->
        {
            if (!level.isClientSide() || !player.getItemInHand(hand).is(GuideMock.ITEM))
                return InteractionResult.PASS;
            Minecraft.getInstance().gui.setScreen(new GuideMockScreen());
            return InteractionResult.SUCCESS;
        });
    }

    // Test hooks: the client test drives every mock state through these and screenshots each.

    public void mock(Start start, Progress progress)
    {
        this.start = start;
        this.progress = progress;
        back.clear();
        expanded.clear();
        page = Page.HOME;
        scroll = 0;
        rebuildWidgets();
    }

    public void show(Page page, String id)
    {
        go(page, id, 0);
    }

    public void search(String text)
    {
        query = text;
        scroll = 0;
        rebuildWidgets();
    }

    public void scrollBy(int pixels)
    {
        scroll += pixels;
        clampScroll();
    }

    public Page page()
    {
        return page;
    }

    public String id()
    {
        return id;
    }

    public int contentHeight()
    {
        return contentHeight;
    }

    public int bodyHeight()
    {
        return bodyBottom() - bodyTop();
    }

    /** The centre of the first place with this key, in GUI pixels, as drawn in the last frame. */
    public Optional<int[]> place(String key)
    {
        return hits.stream().filter(h -> h.key().equals(key)).findFirst().map(h -> new int[]{(h.x0() + h.x1()) / 2, (h.y0() + h.y1()) / 2});
    }

    public void press(String key)
    {
        hits.stream().filter(h -> h.key().equals(key) && h.action() != null).findFirst().orElseThrow(() -> new AssertionError("Nothing to press: " + key)).action().run();
    }

    // Navigation

    private void go(Page page, String id, int variant)
    {
        back.push(new Nav(this.page, this.id, this.variant, scroll));
        open(page, id, variant, 0);
    }

    private void open(Page page, String id, int variant, int scroll)
    {
        this.page = page;
        this.id = id;
        this.variant = variant;
        this.scroll = scroll;
        scrollToStage = page == Page.HOW_TOS;
        rebuildWidgets();
    }

    private void goBack()
    {
        if (back.isEmpty())
        {
            open(Page.HOME, "", 0, 0);
            return;
        }
        var nav = back.pop();
        open(nav.page(), nav.id(), nav.variant(), nav.scroll());
        scrollToStage = false;
    }

    private void tab(Page page)
    {
        this.page = page;
        scroll = 0;
        scrollToStage = page == Page.HOW_TOS;
        rebuildWidgets();
    }

    @Override
    protected void init()
    {
        left = (width - PANEL_WIDTH) / 2;
        top = (height - PANEL_HEIGHT) / 2;
        switch (page)
        {
            case HOME -> addRenderableWidget(Button.builder(Component.literal("Contents"), b -> go(Page.ITEMS, "", 0)).bounds(left + PANEL_WIDTH - 66, top + 4, 60, 16).build());
            case ITEMS, HOW_TOS ->
            {
                addRenderableWidget(Button.builder(Component.literal("Home"), b -> go(Page.HOME, "", 0)).bounds(left + 6, top + 4, 40, 16).build());
                var items = addRenderableWidget(Button.builder(Component.literal("Items and blocks"), b -> tab(Page.ITEMS)).bounds(left + 52, top + 4, 92, 16).build());
                var howTos = addRenderableWidget(Button.builder(Component.literal("How to"), b -> tab(Page.HOW_TOS)).bounds(left + 146, top + 4, 50, 16).build());
                items.active = page != Page.ITEMS;
                howTos.active = page != Page.HOW_TOS;
                var search = new EditBox(font, left + PANEL_WIDTH - 126, top + 4, 120, 16, Component.literal("Search"));
                search.setHint(Component.literal("Search").withColor(DIM));
                search.setValue(query);
                search.setResponder(text ->
                {
                    if (!text.equals(query))
                    {
                        query = text;
                        scroll = 0;
                    }
                });
                addRenderableWidget(search);
            }
            case ENTRY, HOW_TO ->
            {
                addRenderableWidget(Button.builder(Component.literal("< Back"), b -> goBack()).bounds(left + 6, top + 4, 44, 16).build());
                addRenderableWidget(Button.builder(Component.literal("Contents"), b -> go(Page.ITEMS, "", 0)).bounds(left + PANEL_WIDTH - 66, top + 4, 60, 16).build());
            }
        }
    }

    @Override
    public boolean isPauseScreen()
    {
        return false;
    }

    private int bodyLeft()
    {
        return left + 8;
    }

    private int bodyRight()
    {
        return left + PANEL_WIDTH - 8;
    }

    private int bodyTop()
    {
        return top + 26;
    }

    private int bodyBottom()
    {
        return top + PANEL_HEIGHT - 6;
    }

    // Drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta)
    {
        mouseX = mx;
        mouseY = my;
        hits.clear();
        g.fill(left - 1, top - 1, left + PANEL_WIDTH + 1, top + PANEL_HEIGHT + 1, FRAME);
        g.fill(left, top, left + PANEL_WIDTH, top + PANEL_HEIGHT, BACKGROUND);
        g.fill(left, top, left + PANEL_WIDTH, top + 24, BAR);
        switch (page)
        {
            case HOME -> home(g);
            case ITEMS ->
            {
                if (query.isBlank())
                    items(g);
                else
                    results(g);
            }
            case HOW_TOS ->
            {
                if (query.isBlank())
                    howTos(g);
                else
                    results(g);
            }
            case ENTRY -> entry(g);
            case HOW_TO -> howTo(g);
        }
        super.extractRenderState(g, mx, my, delta);
        for (var hit : hits)
            if (hit.contains(mx, my))
            {
                if (!hit.item().isEmpty())
                    g.setTooltipForNextFrame(font, hit.item(), mx, my);
                else if (!hit.text().isEmpty())
                    g.setComponentTooltipForNextFrame(font, hit.text(), mx, my);
                break;
            }
    }

    private void home(GuiGraphicsExtractor g)
    {
        g.text(font, "Field Guide", left + 8, top + 8, HEAD, false);
        g.text(font, start.label, left + 8 + font.width("Field Guide") + 8, top + 8, DIM, false);
        int x = bodyLeft() + 4, width = bodyRight() - bodyLeft() - 12;
        g.enableScissor(bodyLeft(), bodyTop(), bodyRight(), bodyBottom());
        int y0 = bodyTop() + 4 - scroll, y = y0;
        int current = GuideMockData.currentStage(progress);
        if (current < GuideMockData.STARTER_STAGES)
            y += words(g, x, y, width, "the opening, for the " + start.label.toLowerCase(Locale.ROOT));
        for (int s = 0; s < GuideMockData.STARTER_STAGES; s++)
        {
            var stage = GuideMockData.STAGES.get(s);
            var steps = GuideMockData.steps(start, stage.id());
            if (s < current)
            {
                boolean open = expanded.contains(stage.id());
                checkbox(g, x, y + 1, true);
                boolean hovered = inBody(mouseX, mouseY) && mouseX >= x && mouseX < x + 200 && mouseY >= y && mouseY < y + LINE;
                g.text(font, stage.title() + "  " + steps.size() + " of " + steps.size() + " done   " + (open ? "hide" : "show"), x + 14, y + 2, hovered ? TEXT : DIM, false);
                hit("stage:" + stage.id(), x, y, x + 200, y + LINE, () ->
                {
                    if (!expanded.remove(stage.id()))
                        expanded.add(stage.id());
                }, ItemStack.EMPTY, List.of());
                y += LINE + 2;
                if (open)
                {
                    for (var step : steps)
                        y += step(g, x + 10, y, width - 10, step, true);
                    y += 6;
                }
            }
            else if (s == current)
            {
                int done = GuideMockData.doneSteps(progress);
                g.text(font, stage.title().toUpperCase(Locale.ROOT), x, y + 2, HEAD, false);
                String count = done + " of " + steps.size();
                g.text(font, count, x + width - font.width(count), y + 2, DIM, false);
                y += LINE + 4;
                for (int i = 0; i < steps.size(); i++)
                    y += step(g, x, y, width, steps.get(i), i < done);
                y += 4;
            }
            else if (s == current + 1)
            {
                g.text(font, "Then: " + stage.title(), x, y + 2, DIM, false);
                y += LINE;
            }
        }
        if (current >= GuideMockData.STARTER_STAGES)
        {
            y += 6;
            y += words(g, x, y, width, "what a player reads once every stage is done");
        }
        contentHeight = y - y0;
        g.disableScissor();
        scrollbar(g, bodyRight() - 3, bodyTop(), bodyBottom(), contentHeight);
    }

    private int step(GuiGraphicsExtractor g, int x, int y, int width, Step step, boolean done)
    {
        checkbox(g, x, y + 2, done);
        var howTo = GuideMockData.howTo(step.howTo());
        if (howTo.title().equalsIgnoreCase(step.text()))
        {
            rich(g, "{howto:" + howTo.id() + "}", x + 14, y + 1, width - 14, TEXT, "step");
            return LINE + 3;
        }
        int linkWidth = font.width("> " + howTo.title());
        int h = rich(g, step.text(), x + 14, y + 1, width - linkWidth - 24, done ? DIM : TEXT, "step");
        int lx = x + width - linkWidth;
        boolean hovered = inBody(mouseX, mouseY) && mouseX >= lx && mouseX < lx + linkWidth && mouseY >= y && mouseY < y + LINE + 2;
        g.text(font, "> " + howTo.title(), lx, y + 3, hovered ? LINK_HOVER : LINK, false);
        hit("howto:" + howTo.id(), lx, y, lx + linkWidth, y + LINE + 2, () -> go(Page.HOW_TO, howTo.id(), 0), ItemStack.EMPTY, List.of());
        return Math.max(h, LINE) + 3;
    }

    private void checkbox(GuiGraphicsExtractor g, int x, int y, boolean checked)
    {
        g.fill(x, y, x + 9, y + 9, DIM);
        g.fill(x + 1, y + 1, x + 8, y + 8, BACKGROUND);
        if (checked)
            g.fill(x + 2, y + 2, x + 7, y + 7, CHECK);
    }

    /** The whole of the items and blocks, one row a category: no scrolling at the default size. */
    private void items(GuiGraphicsExtractor g)
    {
        int y0 = bodyTop() + 6, y = y0;
        for (var category : GuideMockData.CATEGORIES)
        {
            g.text(font, category, bodyLeft() + 6, y + 5, DIM, false);
            int x = bodyLeft() + 66;
            for (var entry : GuideMockData.ENTRIES)
                if (entry.category().equals(category))
                {
                    var icon = icon(entry);
                    slot(g, x, y, icon);
                    if (mouseX >= x && mouseX < x + 18 && mouseY >= y && mouseY < y + 18)
                        g.fill(x + 1, y + 1, x + 17, y + 17, 0x60FFFFFF);
                    hit("entry:" + entry.id(), x, y, x + 18, y + 18, () -> go(Page.ENTRY, entry.id(), 0), ItemStack.EMPTY, List.of(Component.literal(name(entry)), Component.literal(variantsNote(entry)).withColor(DIM)));
                    x += 20;
                }
            y += 24;
        }
        contentHeight = y - y0;
    }

    private String variantsNote(Entry entry)
    {
        int count = variants(entry).size();
        return count > 1 ? count + " blocks and items" : "Click to open";
    }

    private record Row(String stage, String howTo, int y)
    {}

    /** One list in a column with the stages as headers, scrolling, and the hovered how-to previewed on the right. */
    private void howTos(GuiGraphicsExtractor g)
    {
        var rows = new ArrayList<Row>();
        int y = 0, stageTop = 0;
        String current = GuideMockData.STAGES.get(Math.min(GuideMockData.currentStage(progress), GuideMockData.STARTER_STAGES - 1)).id();
        for (var stage : GuideMockData.STAGES)
        {
            if (stage.id().equals(current))
                stageTop = y;
            rows.add(new Row(stage.id(), null, y));
            y += LINE + 2;
            for (var howTo : GuideMockData.HOW_TOS)
                if (howTo.stage().equals(stage.id()))
                {
                    rows.add(new Row(stage.id(), howTo.id(), y));
                    y += LINE;
                }
            y += 6;
        }
        contentHeight = y;
        if (scrollToStage)
        {
            scroll = stageTop;
            scrollToStage = false;
        }
        clampScroll();
        int x0 = bodyLeft(), x1 = bodyLeft() + LIST_WIDTH;
        g.enableScissor(x0, bodyTop(), x1, bodyBottom());
        int base = bodyTop() + 2 - scroll;
        for (var row : rows)
        {
            int ry = base + row.y();
            if (row.howTo() != null && mouseX >= x0 && mouseX < x1 - 6 && mouseY >= Math.max(ry, bodyTop()) && mouseY < Math.min(ry + LINE, bodyBottom()))
                preview = row.howTo();
        }
        for (var row : rows)
        {
            int ry = base + row.y();
            if (ry + LINE < bodyTop() || ry > bodyBottom())
                continue;
            if (row.howTo() == null)
            {
                g.text(font, GuideMockData.STAGES.stream().filter(s -> s.id().equals(row.stage())).findFirst().orElseThrow().title().toUpperCase(Locale.ROOT), x0 + 4, ry + 3, HEAD, false);
                continue;
            }
            var howTo = GuideMockData.howTo(row.howTo());
            boolean hovered = mouseX >= x0 && mouseX < x1 - 6 && mouseY >= Math.max(ry, bodyTop()) && mouseY < Math.min(ry + LINE, bodyBottom());
            boolean selected = howTo.id().equals(preview);
            if (selected)
                g.fill(x0 + 2, ry, x1 - 6, ry + LINE, 0xFF26313F);
            g.text(font, howTo.title(), x0 + 12, ry + 2, hovered ? LINK_HOVER : TEXT, false);
            hit("howto:" + howTo.id(), x0, ry, x1 - 6, ry + LINE, () -> go(Page.HOW_TO, howTo.id(), 0), ItemStack.EMPTY, List.of());
        }
        g.disableScissor();
        scrollbar(g, x1 - 4, bodyTop(), bodyBottom(), contentHeight);
        g.fill(x1 + 4, bodyTop(), x1 + 5, bodyBottom(), FRAME);
        if (preview == null)
            preview = rows.stream().filter(r -> r.howTo() != null && r.stage().equals(current)).findFirst().orElseThrow().howTo();
        previewPane(g, GuideMockData.howTo(preview), x1 + 12, bodyRight() - 2);
    }

    private void previewPane(GuiGraphicsExtractor g, HowTo howTo, int x, int right)
    {
        int y = bodyTop() + 4, width = right - x;
        g.text(font, howTo.title(), x, y + 2, TEXT, false);
        y += LINE + 6;
        if (!howTo.needs().isEmpty())
        {
            g.text(font, "Needs:", x, y + 4, DIM, false);
            int ix = x + font.width("Needs:") + 6;
            for (var need : howTo.needs())
            {
                var entry = GuideMockData.entry(need);
                slot(g, ix, y, icon(entry));
                hit("need:" + need, ix, y, ix + 18, y + 18, () -> go(Page.ENTRY, need, 0), ItemStack.EMPTY, List.of(Component.literal(name(entry))));
                ix += 20;
            }
            y += 24;
        }
        if (howTo.words())
            y += words(g, x, y, width, "the opening line");
        else if (howTo.steps().isEmpty())
        {
            g.text(font, "Not written for the mock.", x, y + 2, DIM, false);
            y += LINE + 6;
        }
        if (!howTo.next().isEmpty())
        {
            g.text(font, "Next:", x, y + 2, DIM, false);
            rich(g, links("howto", howTo.next()), x + font.width("Next:") + 6, y, width - 40, DIM, "next");
        }
    }

    private void results(GuiGraphicsExtractor g)
    {
        String q = query.trim().toLowerCase(Locale.ROOT);
        var entries = GuideMockData.ENTRIES.stream().filter(e -> name(e).toLowerCase(Locale.ROOT).contains(q) || variants(e).stream().anyMatch(v -> GuideMockRecipes.stack(v.item(), 1).getHoverName().getString().toLowerCase(Locale.ROOT).contains(q))).toList();
        var howTos = GuideMockData.HOW_TOS.stream().filter(h -> h.title().toLowerCase(Locale.ROOT).contains(q)).toList();
        int x = bodyLeft() + 4;
        g.enableScissor(bodyLeft(), bodyTop(), bodyRight(), bodyBottom());
        int y0 = bodyTop() + 4 - scroll, y = y0;
        if (entries.isEmpty() && howTos.isEmpty())
        {
            g.text(font, "Nothing matches \"" + query.trim() + "\".", x, y + 2, DIM, false);
            y += LINE;
        }
        if (!entries.isEmpty())
        {
            g.text(font, "ITEMS AND BLOCKS", x, y + 2, HEAD, false);
            y += LINE + 4;
            for (int i = 0; i < entries.size(); i++)
            {
                var entry = entries.get(i);
                int ex = x + (i % 2) * 190, ey = y + (i / 2) * 20;
                slot(g, ex, ey, icon(entry));
                boolean hovered = inBody(mouseX, mouseY) && mouseX >= ex && mouseX < ex + 180 && mouseY >= ey && mouseY < ey + 18;
                g.text(font, name(entry), ex + 22, ey + 5, hovered ? LINK_HOVER : TEXT, false);
                hit("result:" + entry.id(), ex, ey, ex + 180, ey + 18, () -> go(Page.ENTRY, entry.id(), 0), ItemStack.EMPTY, List.of());
            }
            y += (entries.size() + 1) / 2 * 20 + 6;
        }
        if (!howTos.isEmpty())
        {
            g.text(font, "HOW TO", x, y + 2, HEAD, false);
            y += LINE + 4;
            for (var howTo : howTos)
            {
                boolean hovered = inBody(mouseX, mouseY) && mouseX >= x && mouseX < x + 200 && mouseY >= y && mouseY < y + LINE;
                g.text(font, howTo.title(), x + 12, y + 2, hovered ? LINK_HOVER : LINK, false);
                hit("result:" + howTo.id(), x, y, x + 200, y + LINE, () -> go(Page.HOW_TO, howTo.id(), 0), ItemStack.EMPTY, List.of());
                y += LINE;
            }
        }
        contentHeight = y - y0;
        g.disableScissor();
        scrollbar(g, bodyRight() - 3, bodyTop(), bodyBottom(), contentHeight);
    }

    private void entry(GuiGraphicsExtractor g)
    {
        var entry = GuideMockData.entry(id);
        var variants = variants(entry);
        var selected = variants.get(Math.min(variant, variants.size() - 1));
        smallItem(g, icon(entry), left + 56, top + 6, 1f);
        g.text(font, name(entry), left + 76, top + 4, TEXT, false);
        g.text(font, entry.category(), left + 76, top + 14, DIM, false);
        int x = bodyLeft() + 4, right = bodyRight() - 8;
        g.enableScissor(bodyLeft(), bodyTop(), bodyRight(), bodyBottom());
        int y0 = bodyTop() + 4 - scroll, y = y0;
        if (variants.size() > 1)
        {
            for (int i = 0; i < variants.size(); i++)
            {
                int vx = x + i * 20, index = i;
                var stack = GuideMockRecipes.stack(variants.get(i).item(), 1);
                slot(g, vx, y, stack);
                if (i == variant)
                    g.outline(vx - 1, y - 1, 20, 20, HEAD);
                hit("variant:" + i, vx, y, vx + 18, y + 18, () -> variant = index, stack, List.of());
            }
            g.text(font, GuideMockRecipes.stack(selected.item(), 1).getHoverName(), x + variants.size() * 20 + 6, y + 5, TEXT, false);
            y += 26;
        }
        int leftBottom;
        var grid = GuideMockRecipes.grid(selected.item());
        if (grid.isPresent())
        {
            for (int cell = 0; cell < 9; cell++)
            {
                int cx = x + cell % 3 * 18, cy = y + cell / 3 * 18;
                var stack = grid.get().shown(cell);
                slot(g, cx, cy, stack);
                if (!stack.isEmpty())
                    hit("cell:" + cell, cx, cy, cx + 18, cy + 18, null, stack, List.of());
            }
            g.text(font, "->", x + 59, y + 23, DIM, false);
            var result = grid.get().result();
            slot(g, x + 76, y + 18, result);
            g.itemDecorations(font, result, x + 77, y + 19);
            hit("result", x + 76, y + 18, x + 94, y + 36, null, result, List.of());
            leftBottom = y + 54;
        }
        else
        {
            var stack = GuideMockRecipes.stack(selected.item(), 1);
            g.fill(x + 9, y, x + 45, y + 36, 0xFF8B8B8B);
            g.fill(x + 10, y + 1, x + 45, y + 36, 0xFFFFFFFF);
            g.fill(x + 10, y + 1, x + 44, y + 35, 0xFF373737);
            smallItem(g, stack, x + 11, y + 2, 2f);
            g.text(font, "Not crafted", x + 27 - font.width("Not crafted") / 2, y + 40, DIM, false);
            leftBottom = y + 50;
        }
        int rx = x + 124, ry = y;
        if (selected.found() != null)
        {
            g.text(font, "Found:", rx, ry + 2, HEAD, false);
            ry += rich(g, selected.found(), rx, ry, right - rx, TEXT, font.width("Found: ")) + 4;
        }
        for (var fact : entry.facts())
            ry += rich(g, fact, rx, ry, right - rx, TEXT, "fact") + 4;
        y = Math.max(leftBottom, ry) + 8;
        if (entry.words())
            y += words(g, x, y, right - x, "");
        if (entry.broken() != null)
        {
            String broken = GuideMockRecipes.stack(entry.broken(), 1).getHoverName().getString();
            y += rich(g, "{item:" + entry.broken() + "} " + broken + " " + entry.brokenText() + "  {howto:repair_machine}", x, y, right - x, TEXT, "broken") + 6;
        }
        if (!entry.usedIn().isEmpty())
        {
            g.text(font, "Used in:", x, y + 2, DIM, false);
            y += rich(g, links("howto", entry.usedIn()), x + font.width("Used in:") + 6, y, right - x - 50, DIM, "used") + 4;
        }
        contentHeight = y - y0;
        g.disableScissor();
        scrollbar(g, bodyRight() - 3, bodyTop(), bodyBottom(), contentHeight);
    }

    private void howTo(GuiGraphicsExtractor g)
    {
        var howTo = GuideMockData.howTo(id);
        g.text(font, howTo.title(), left + 56, top + 8, TEXT, false);
        int x = bodyLeft() + 4, right = bodyRight() - 8;
        g.enableScissor(bodyLeft(), bodyTop(), bodyRight(), bodyBottom());
        int y0 = bodyTop() + 4 - scroll, y = y0;
        if (howTo.words())
            y += words(g, x, y, right - x, "");
        if (howTo.steps().isEmpty())
        {
            g.text(font, "Not written for the mock.", x, y + 2, DIM, false);
            y += LINE + 6;
        }
        for (int i = 0; i < howTo.steps().size(); i++)
        {
            g.text(font, (i + 1) + ".", x, y + 2, HEAD, false);
            y += rich(g, howTo.steps().get(i), x + 16, y, right - x - 16, TEXT, "step" + i) + 4;
        }
        y += 4;
        if (!howTo.needs().isEmpty())
        {
            g.text(font, "Needs:", x, y + 2, DIM, false);
            y += rich(g, links("entry", howTo.needs()), x + 44, y, right - x - 44, DIM, "needs") + 4;
        }
        if (!howTo.next().isEmpty())
        {
            g.text(font, "Next:", x, y + 2, DIM, false);
            y += rich(g, links("howto", howTo.next()), x + 44, y, right - x - 44, DIM, "next") + 4;
        }
        contentHeight = y - y0;
        g.disableScissor();
        scrollbar(g, bodyRight() - 3, bodyTop(), bodyBottom(), contentHeight);
    }

    /** The owner's prose slot: marked, so the mock shows where their words go and how much room they have. */
    private int words(GuiGraphicsExtractor g, int x, int y, int width, String what)
    {
        g.fill(x, y, x + width, y + 24, WORDS_FRAME);
        g.fill(x + 1, y + 1, x + width - 1, y + 23, WORDS);
        g.text(font, what.isEmpty() ? "(your words)" : "(your words: " + what + ")", x + 6, y + 8, WORDS_TEXT, false);
        return 30;
    }

    // Text with icons and links

    private static String links(String kind, List<String> ids)
    {
        return String.join(", ", ids.stream().map(id -> "{" + kind + ":" + id + "}").toList());
    }

    private List<Piece> parse(String markup)
    {
        var pieces = new ArrayList<Piece>();
        var matcher = TOKEN.matcher(markup);
        int at = 0;
        while (matcher.find())
        {
            words(pieces, markup.substring(at, matcher.start()));
            String kind = matcher.group(1), target = matcher.group(2);
            switch (kind)
            {
                case "entry" ->
                {
                    var entry = GuideMockData.entry(target);
                    pieces.add(new Piece(name(entry), icon(entry), "entry:" + target, () -> go(Page.ENTRY, target, 0), false));
                }
                case "howto" -> pieces.add(new Piece(GuideMockData.howTo(target).title(), ItemStack.EMPTY, "howto:" + target, () -> go(Page.HOW_TO, target, 0), false));
                default -> pieces.add(new Piece("", GuideMockRecipes.stack(target, 1), "item:" + target, null, false));
            }
            at = matcher.end();
        }
        words(pieces, markup.substring(at));
        return pieces;
    }

    private static void words(List<Piece> pieces, String text)
    {
        int i = 0;
        while (i < text.length())
        {
            if (text.charAt(i) == ' ')
            {
                pieces.add(new Piece(" ", ItemStack.EMPTY, null, null, true));
                i++;
                continue;
            }
            int end = text.indexOf(' ', i);
            end = end < 0 ? text.length() : end;
            pieces.add(new Piece(text.substring(i, end), ItemStack.EMPTY, null, null, false));
            i = end;
        }
    }

    private int pieceWidth(Piece piece)
    {
        if (piece.icon().isEmpty())
            return font.width(piece.text());
        return 13 + (piece.text().isEmpty() ? 0 : font.width(piece.text()) + 1);
    }

    /** Lays out and draws text with icons and links, wrapping at spaces; returns the height used. */
    private int rich(GuiGraphicsExtractor g, String markup, int x, int y, int width, int color, String keyPrefix)
    {
        return rich(g, markup, x, y, width, color, 0);
    }

    /** As above, with the first line starting {@code indent} pixels in, after a label drawn there. */
    private int rich(GuiGraphicsExtractor g, String markup, int x, int y, int width, int color, int indent)
    {
        int cx = indent, line = 0;
        boolean pendingSpace = false;
        for (var piece : parse(markup))
        {
            if (piece.space())
            {
                pendingSpace = cx > 0 && (line > 0 || cx > indent);
                continue;
            }
            int w = pieceWidth(piece), space = pendingSpace ? font.width(" ") : 0;
            if (cx > indent && cx + space + w > width)
            {
                line++;
                cx = 0;
                space = 0;
            }
            cx += space;
            pendingSpace = false;
            int px = x + cx, py = y + line * LINE;
            boolean link = piece.action() != null;
            boolean hovered = inBody(mouseX, mouseY) && mouseX >= px && mouseX < px + w && mouseY >= py && mouseY < py + LINE;
            int tx = px;
            if (!piece.icon().isEmpty())
            {
                smallItem(g, piece.icon(), px, py, .75f);
                tx += 13;
            }
            if (!piece.text().isEmpty())
            {
                g.text(font, piece.text(), tx, py + 2, link ? hovered ? LINK_HOVER : LINK : color, false);
                if (link && hovered)
                    g.horizontalLine(tx, tx + font.width(piece.text()) - 1, py + 11, LINK_HOVER);
            }
            if (piece.key() != null)
                hit(piece.key(), px, py, px + w, py + LINE, piece.action(), piece.text().isEmpty() ? piece.icon() : ItemStack.EMPTY, List.of());
            cx += w;
        }
        return (line + 1) * LINE;
    }

    // Small parts

    private void smallItem(GuiGraphicsExtractor g, ItemStack stack, int x, int y, float scale)
    {
        g.pose().pushMatrix();
        g.pose().translate(x, y);
        g.pose().scale(scale, scale);
        g.item(stack, 0, 0);
        g.pose().popMatrix();
    }

    private void slot(GuiGraphicsExtractor g, int x, int y, ItemStack stack)
    {
        g.fill(x, y, x + 18, y + 18, 0xFF8B8B8B);
        g.fill(x + 1, y + 1, x + 18, y + 18, 0xFFFFFFFF);
        g.fill(x + 1, y + 1, x + 17, y + 17, 0xFF373737);
        if (!stack.isEmpty())
            g.item(stack, x + 1, y + 1);
    }

    private void scrollbar(GuiGraphicsExtractor g, int x, int y0, int y1, int content)
    {
        int view = y1 - y0;
        if (content <= view)
            return;
        g.fill(x, y0, x + 2, y1, 0xFF2A3340);
        int h = Math.max(12, view * view / content);
        int t = y0 + (view - h) * scroll / Math.max(1, content - view);
        g.fill(x, t, x + 2, t + h, DIM);
    }

    private void hit(String key, int x0, int y0, int x1, int y1, Runnable action, ItemStack item, List<Component> text)
    {
        // Content scrolled out of the body cannot be pointed at.
        int top = Math.max(y0, bodyTop()), bottom = Math.min(y1, bodyBottom());
        if (bottom > top)
            hits.add(new Hit(key, x0, top, x1, bottom, action, item, text));
    }

    private boolean inBody(int x, int y)
    {
        return x >= bodyLeft() && x < bodyRight() && y >= bodyTop() && y < bodyBottom();
    }

    private void clampScroll()
    {
        scroll = Math.max(0, Math.min(scroll, Math.max(0, contentHeight - bodyHeight())));
    }

    private static List<Variant> variants(Entry entry)
    {
        return entry.variants().stream().filter(v -> !GuideMockRecipes.stack(v.item(), 1).isEmpty()).toList();
    }

    private static ItemStack icon(Entry entry)
    {
        return GuideMockRecipes.stack(variants(entry).getFirst().item(), 1);
    }

    private static String name(Entry entry)
    {
        return entry.name() != null ? entry.name() : icon(entry).getHoverName().getString();
    }

    // Input

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick)
    {
        if (super.mouseClicked(event, doubleClick))
            return true;
        for (var hit : hits)
            if (hit.action() != null && hit.contains(event.x(), event.y()))
            {
                hit.action().run();
                return true;
            }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY)
    {
        if (!inBody((int) x, (int) y))
            return false;
        scroll -= (int) (scrollY * LINE * 2);
        clampScroll();
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent key)
    {
        if (page == Page.HOME && key.key() == InputConstants.KEY_S)
        {
            mock(Start.values()[(start.ordinal() + 1) % Start.values().length], progress);
            return true;
        }
        if (page == Page.HOME && key.key() == InputConstants.KEY_P)
        {
            mock(start, Progress.values()[(progress.ordinal() + 1) % Progress.values().length]);
            return true;
        }
        return super.keyPressed(key);
    }
}
