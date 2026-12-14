package com.nullandkale.nullspace.ui.screen;

import com.nullandkale.nullspace.gameplay.farms.FarmMenu;
import com.nullandkale.nullspace.gameplay.farms.FarmStop;

import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

/**
 * A farm machine's own screen (docs/design/player-stories.md#d-outposts-and-farms): its slot, what it is doing or why it stopped, its two readings (a
 * laser's shots of fuel left and depth, a tree farm's minutes of fuel and drones out, a Drone Bay's drones out and room left), and its chunk loading switch. Drawn in the machine screen's flat panels.
 */
public final class FarmScreen extends AbstractContainerScreen<FarmMenu>
{
    private Button keep;

    public FarmScreen(FarmMenu menu, Inventory inventory, Component title)
    {
        super(menu, inventory, title, 176, 166);
        inventoryLabelY = 73;
    }

    @Override
    protected void init()
    {
        super.init();
        keep = addRenderableWidget(Button.builder(Component.empty(), b -> minecraft.gameMode.handleInventoryButtonClick(menu.containerId, FarmMenu.SWITCH_BUTTON)).bounds(leftPos + 64, topPos + 50, 104, 18).build());
    }

    /** The switch's label: whether it keeps running with nobody near, and for single player that it always does. */
    private String switchText()
    {
        return switch (menu.data(FarmMenu.SWITCH))
        {
            case 1 -> "Keep loaded: On";
            case 2 -> "On, over the limit";
            case 3 -> "Always loaded";
            default -> "Keep loaded: Off";
        };
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta)
    {
        keep.setMessage(Component.literal(switchText()));
        keep.active = menu.data(FarmMenu.SWITCH) != 3;
        g.fill(leftPos - 2, topPos - 2, leftPos + imageWidth + 2, topPos + imageHeight + 2, 0xff343434);
        g.fill(leftPos + 4, topPos + 14, leftPos + imageWidth - 4, topPos + 72, 0xff262626);
        g.fill(leftPos + 4, topPos + 80, leftPos + imageWidth - 4, topPos + imageHeight - 4, 0xff292929);
        for (var slot : menu.slots)
        {
            g.fill(leftPos + slot.x - 1, topPos + slot.y - 1, leftPos + slot.x + 17, topPos + slot.y + 17, 0xff777777);
            g.fill(leftPos + slot.x, topPos + slot.y, leftPos + slot.x + 16, topPos + slot.y + 16, 0xff373737);
        }
        g.nextStratum();
        super.extractRenderState(g, mx, my, delta);
        if (keep.isHovered())
            g.setComponentTooltipForNextFrame(font, List.of(Component.literal("Keeps this machine running while nobody is near"), Component.literal("Your loaded machines: " + menu.data(FarmMenu.MINE) + " of " + menu.data(FarmMenu.LIMIT))), mx, my);
    }

    @Override
    protected void extractLabels(GuiGraphicsExtractor g, int mx, int my)
    {
        g.text(font, title, 8, 4, 0xffe0e0e0, false);
        var status = FarmStop.of(menu.data(FarmMenu.STATUS));
        int color = status.stops() ? 0xffdbad55 : 0xff9fdc8a;
        int y = 18;
        for (var line : font.split(Component.literal(status.text()), imageWidth - 16))
        {
            g.text(font, line, 8, y, color, false);
            y += 10;
        }
        int kind = menu.data(FarmMenu.KIND), first = menu.data(FarmMenu.FIRST), second = menu.data(FarmMenu.SECOND);
        if (kind == FarmMenu.DRONE_BAY)
        {
            // The Drone Bay draws ship power, so its readings are the drones out and the room left for what the rocks hold.
            g.text(font, "Drones out: " + first, 8, 40, 0xffdddddd, false);
            g.text(font, "Room: " + second + (second == 1 ? " slot" : " slots"), 92, 40, 0xffdddddd, false);
        }
        else
        {
            boolean trees = kind == FarmMenu.TREE_FARM;
            g.text(font, first < 0 ? "No generator" : "Fuel: " + first + (trees ? " min" : " shots"), 8, 40, 0xffdddddd, false);
            g.text(font, trees ? "Drones out: " + second : "Depth: " + second * 3 + " blocks", 92, 40, 0xffdddddd, false);
        }
        g.text(font, kind == FarmMenu.LASER ? "TNT" : "Drones", 28, 57, 0xffaaaaaa, false);
        g.text(font, playerInventoryTitle, inventoryLabelX, inventoryLabelY, 0xffaaaaaa, false);
    }
}
