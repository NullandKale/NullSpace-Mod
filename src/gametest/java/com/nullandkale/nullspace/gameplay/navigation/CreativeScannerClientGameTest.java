package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.ui.screen.MachineScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.worldgen.condition.DerelictHistory;

import java.util.Set;
import java.util.stream.Stream;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.platform.InputConstants;

/**
 * The Scanner's upgrades screen with a Creative System Upgrade installed: a screenshot of the builder, then the real buttons.
 * The test cycles the danger and the story, types a seed, presses Start FTL, and waits for the ship to reach a signal made
 * with exactly those settings, so the buttons, their wire format and the server's reading of them are all exercised.
 */
public final class CreativeScannerClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    /** Presses the visible button with exactly this label, as a click at its middle. */
    private static void press(MachineScreen screen, String label)
    {
        var button = screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast).filter(b -> b.visible && b.getMessage().getString().equals(label)).findFirst().orElseThrow(() -> new AssertionError("No button labelled " + label));
        if (!button.active)
            throw new AssertionError("The button " + label + " is not active");
        screen.mouseClicked(new MouseButtonEvent(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
    }

    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            BlockPos[] scanner = {BlockPos.ZERO};
            String[] shipId = {""};
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                var ship = StationGameTest.fixture(level, true);
                shipId[0] = ship.getStringOr("id", "");
                scanner[0] = ShipSystems.connected(level, ship).stream().filter(pos -> level.getBlockState(pos).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
                ((MachineBlockEntity) level.getBlockEntity(scanner[0])).setItem(0, new ItemStack(ModBlocks.CREATIVE_UPGRADE));
                var stand = Stream.of(Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST).flatMap(d -> Stream.of(scanner[0].relative(d), scanner[0].relative(d).below())).filter(at -> level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir() && level.getBlockState(at.below()).isSolidRender()).findFirst().orElseThrow();
                world.getConnection().getServerPlayer().teleportTo(level, stand.getX() + .5, stand.getY(), stand.getZ() + .5, Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.waitFor(c, mc -> mc.player != null && mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(scanner[0])) < 3);
            c.getInput().lookAt(scanner[0]);
            ClientWaits.waitFor(c, mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(scanner[0]));
            c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.terminal(c);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
            c.runOnClient(mc -> ShipControlTestUi.click((TerminalScreen) mc.gui.screen(), 32, 23));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof MachineScreen m && m.getMenu().reading.getStringOr("mode", "").equals("local_scanner"));
            ClientWaits.rendered(c);
            c.takeScreenshot("nullspace-scanner-creative-upgrade");
            // Salvage ship, danger 1, story by seed: cycle to danger 3 and the breach story, and type a seed.
            c.runOnClient(mc ->
            {
                var screen = (MachineScreen) mc.gui.screen();
                press(screen, "Danger 1");
                press(screen, "Danger 2");
                press(screen, "Story: by seed");
                press(screen, "Evacuated");
                var seed = screen.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).filter(b -> b.getMessage().getString().equals("Seed")).findFirst().orElseThrow(() -> new AssertionError("The builder has a seed field"));
                seed.setValue("777");
                press(screen, "Start FTL");
            });
            ClientWaits.waitFor(world.getServer(), server ->
            {
                var ship = WorldStore.get(server).repository().find(shipId[0]);
                var journey = ship == null ? new CompoundTag() : ship.getCompoundOrEmpty("journey");
                return journey.getBooleanOr("autoVisit", false) && journey.getIntOr("kind", -1) == 2 && journey.getIntOr("danger", -1) == 3 && journey.getLongOr("seed", 0) == 777 && journey.getCompoundOrEmpty("custom").getIntOr("history", -1) == DerelictHistory.BREACH.ordinal();
            });
            // The ship goes to the signal by itself once the wreck is built; the site keeps every setting the buttons sent.
            ClientWaits.waitFor(world.getServer(), server ->
            {
                var ship = WorldStore.get(server).repository().find(shipId[0]);
                if (ship == null || !ship.getCompoundOrEmpty("journey").getBooleanOr("visited", false))
                    return false;
                var site = WorldStore.get(server).section("encounters").getCompoundOrEmpty(ship.getCompoundOrEmpty("journey").getStringOr("encounter", ""));
                return site.getIntOr("danger", -1) == 3 && site.getIntOr("kind", -1) == 2 && site.getLongOr("seed", 0) == 777 && site.getIntOr("history", -1) == DerelictHistory.BREACH.ordinal() && !site.getStringOr("vessel", "").isEmpty();
            });
        }
        ClientTestEvidence.passed(getClass());
    }
}
