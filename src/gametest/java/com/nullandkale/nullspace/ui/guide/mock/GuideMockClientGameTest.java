package com.nullandkale.nullspace.ui.guide.mock;

import com.nullandkale.nullspace.content.guide.GuideMock;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.ui.guide.mock.GuideMockData.*;
import com.nullandkale.nullspace.ui.guide.mock.GuideMockScreen.Page;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * Opens the field guide mock with its item and photographs every page and starter guide state at the default window's GUI size (240 GUI pixels
 * tall), for the owner's review of the layout (docs/design/field-guide.md). It checks the two size claims the design makes: the items and blocks
 * fit one screen, and a long how-to scrolls.
 */
public final class GuideMockClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    private static GuideMockScreen screen(Minecraft mc)
    {
        return (GuideMockScreen) mc.gui.screen();
    }

    private static void shown(ClientGameTestContext c, String key)
    {
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof GuideMockScreen s && s.place(key).isPresent());
    }

    /** Puts the real cursor on a place, so the screenshot shows its hover state. */
    private static void point(ClientGameTestContext c, String key)
    {
        shown(c, key);
        double[] at = c.computeOnClient(mc ->
        {
            int[] place = screen(mc).place(key).orElseThrow();
            double scale = mc.getWindow().getGuiScale();
            return new double[]{place[0] * scale, place[1] * scale};
        });
        c.getInput().setCursorPos(at[0], at[1]);
    }

    private static void press(ClientGameTestContext c, String key)
    {
        shown(c, key);
        c.runOnClient(mc -> screen(mc).press(key));
    }

    @Override
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            ClientWaits.chunksRendered(world.getConnection());
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(GuideMock.ITEM));
                p.inventoryMenu.broadcastChanges();
            });
            ClientWaits.waitFor(c, mc -> mc.player.getMainHandItem().is(GuideMock.ITEM));
            c.runOnClient(mc -> mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof GuideMockScreen);
            c.getInput().setCursorPos(0, 0);
            c.runOnClient(mc ->
            {
                if (screen(mc).height != 240)
                    throw new AssertionError("The mock is reviewed at the default window's GUI height of 240, but the screen is " + screen(mc).width + " by " + screen(mc).height);
            });

            // The starter guide: each start, and the three states of progress.
            shown(c, "howto:go_outside");
            c.takeScreenshot("nullspace-guide-mock-home-crash-new");
            c.runOnClient(mc -> screen(mc).mock(Start.CRASH, Progress.PARTWAY));
            shown(c, "stage:start");
            c.takeScreenshot("nullspace-guide-mock-home-crash-partway");
            press(c, "stage:start");
            shown(c, "howto:repair_machine");
            c.takeScreenshot("nullspace-guide-mock-home-crash-partway-unfolded");
            c.runOnClient(mc -> screen(mc).mock(Start.CRASH, Progress.DONE));
            shown(c, "stage:bosses");
            c.takeScreenshot("nullspace-guide-mock-home-done");
            c.runOnClient(mc -> screen(mc).mock(Start.SHIP, Progress.NEW));
            shown(c, "howto:travel_planet");
            c.takeScreenshot("nullspace-guide-mock-home-ship-new");
            c.runOnClient(mc -> screen(mc).mock(Start.VANILLA, Progress.NEW));
            shown(c, "howto:seal_room");
            c.takeScreenshot("nullspace-guide-mock-home-vanilla-new");
            c.runOnClient(mc -> screen(mc).mock(Start.CRASH, Progress.NEW));

            // Contents: every item and block on one screen, and the how-tos scrolled to the player's stage.
            c.runOnClient(mc -> screen(mc).show(Page.ITEMS, ""));
            point(c, "entry:generator");
            c.runOnClient(mc ->
            {
                if (screen(mc).contentHeight() > screen(mc).bodyHeight())
                    throw new AssertionError("Every item and block must fit one screen at the default size: " + screen(mc).contentHeight() + " of " + screen(mc).bodyHeight());
            });
            c.takeScreenshot("nullspace-guide-mock-items");
            c.runOnClient(mc -> screen(mc).show(Page.HOW_TOS, ""));
            point(c, "howto:build_pad");
            c.takeScreenshot("nullspace-guide-mock-howtos");
            c.runOnClient(mc -> screen(mc).scrollBy(1000));
            point(c, "howto:script");
            c.takeScreenshot("nullspace-guide-mock-howtos-end");
            c.getInput().setCursorPos(0, 0);

            // Search, with results and with none.
            c.runOnClient(mc -> screen(mc).search("pad"));
            shown(c, "result:pad_computer");
            c.takeScreenshot("nullspace-guide-mock-search");
            c.runOnClient(mc -> screen(mc).search("zzz"));
            ClientWaits.waitFor(c, mc -> screen(mc).place("result:pad_computer").isEmpty());
            c.takeScreenshot("nullspace-guide-mock-search-none");
            c.runOnClient(mc -> screen(mc).search(""));

            // Entries: crafted with a broken version, found, a family, and several recipes.
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "generator"));
            shown(c, "cell:0");
            c.takeScreenshot("nullspace-guide-mock-entry-generator");
            // A link opens the how-to, and the real Back button returns to the entry it came from.
            press(c, "howto:repair_machine");
            ClientWaits.waitFor(c, mc -> screen(mc).page() == Page.HOW_TO && screen(mc).id().equals("repair_machine"));
            shown(c, "entry:ship_computer");
            c.takeScreenshot("nullspace-guide-mock-howto-repair");
            double[] back = c.computeOnClient(mc ->
            {
                var s = screen(mc);
                double scale = mc.getWindow().getGuiScale();
                return new double[]{((s.width - GuideMockScreen.PANEL_WIDTH) / 2 + 28) * scale, ((s.height - GuideMockScreen.PANEL_HEIGHT) / 2 + 12) * scale};
            });
            c.getInput().setCursorPos(back[0], back[1]);
            c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_LEFT);
            ClientWaits.waitFor(c, mc -> screen(mc).page() == Page.ENTRY && screen(mc).id().equals("generator"));
            c.getInput().setCursorPos(0, 0);
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "green_gem"));
            shown(c, "variant:2");
            c.takeScreenshot("nullspace-guide-mock-entry-found");
            press(c, "variant:2");
            shown(c, "cell:0");
            c.takeScreenshot("nullspace-guide-mock-entry-found-crafted");
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "rustwood"));
            press(c, "variant:4");
            point(c, "variant:4");
            c.takeScreenshot("nullspace-guide-mock-entry-family");
            c.getInput().setCursorPos(0, 0);
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "space_suit"));
            press(c, "variant:1");
            shown(c, "cell:0");
            c.takeScreenshot("nullspace-guide-mock-entry-suit");
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "system_upgrades"));
            press(c, "variant:2");
            shown(c, "cell:0");
            c.takeScreenshot("nullspace-guide-mock-entry-upgrades");
            c.runOnClient(mc -> screen(mc).show(Page.ENTRY, "pad_computer"));
            shown(c, "cell:0");
            c.takeScreenshot("nullspace-guide-mock-entry-pad-computer");

            // How-tos: a short one, and a long one that scrolls.
            c.runOnClient(mc -> screen(mc).show(Page.HOW_TO, "build_pad"));
            point(c, "entry:pad_computer");
            c.takeScreenshot("nullspace-guide-mock-howto-pad");
            c.getInput().setCursorPos(0, 0);
            c.runOnClient(mc -> screen(mc).show(Page.HOW_TO, "power_ship"));
            shown(c, "entry:generator");
            c.runOnClient(mc ->
            {
                if (screen(mc).contentHeight() <= screen(mc).bodyHeight())
                    throw new AssertionError("The long sample how-to must be long enough to show scrolling: " + screen(mc).contentHeight() + " of " + screen(mc).bodyHeight());
            });
            c.takeScreenshot("nullspace-guide-mock-howto-long");
            c.runOnClient(mc -> screen(mc).scrollBy(1000));
            shown(c, "howto:find_fuel");
            c.takeScreenshot("nullspace-guide-mock-howto-long-end");
            c.runOnClient(mc -> mc.gui.setScreen(null));
        }
        ClientTestEvidence.passed(getClass());
    }
}
