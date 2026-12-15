package com.nullandkale.nullspace.gameplay.navigation;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.testing.ClientTestEvidence;
import com.nullandkale.nullspace.testing.ClientWaits;
import com.nullandkale.nullspace.testing.SharedClientWorld;
import com.nullandkale.nullspace.testing.ShipControlTestUi;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.ui.screen.MachineScreen;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;

import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.components.AbstractButton;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

import com.mojang.blaze3d.platform.InputConstants;

/** The actual block interaction must open the browser, not the machine inventory. */
public final class ScannerBlockClientGameTest implements FabricClientGameTest, SharedClientWorld.Shares
{
    public void runTest(ClientGameTestContext c)
    {
        if (!ClientTestEvidence.begin(getClass()))
            return;
        try (var world = ClientWaits.world(c))
        {
            BlockPos[] scanner = {BlockPos.ZERO}, helm = {BlockPos.ZERO};
            String[] id = {""};
            world.getServer().runOnServer(server ->
            {
                var level = server.getLevel(TravelService.SPACE);
                var ship = StationGameTest.fixture(level, true);
                id[0] = ship.getStringOr("id", "");
                helm[0] = WorldStore.pos(ship, "controller");
                scanner[0] = ShipSystems.connected(level, ship).stream().filter(pos -> level.getBlockState(pos).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
                // Stand on whichever side of the Scanner has a floor and headroom, facing it,
                // so the click is an ordinary in-reach right-click with nothing in the way.
                var stand = Stream.of(Direction.SOUTH, Direction.NORTH, Direction.EAST, Direction.WEST)
                    // Wall-mounted Scanners sit at head height, so also try one block lower.
                    .flatMap(d -> Stream.of(scanner[0].relative(d), scanner[0].relative(d).below())).filter(at -> level.getBlockState(at).isAir() && level.getBlockState(at.above()).isAir() && level.getBlockState(at.below()).isSolidRender()).findFirst().orElseThrow(() ->
                    {
                        var around = new StringBuilder();
                        for (var at : BlockPos.betweenClosed(scanner[0].offset(-1, -2, -1), scanner[0].offset(1, 1, 1)))
                            around.append(at.subtract(scanner[0]).toShortString()).append('=').append(level.getBlockState(at).getBlock().getDescriptionId()).append("; ");
                        return new AssertionError("Scanner has no open side to use: " + around);
                    });
                var p = world.getConnection().getServerPlayer();
                p.teleportTo(level, stand.getX() + .5, stand.getY(), stand.getZ() + .5, Set.of(), 0, 0, true);
            });
            ClientWaits.teleported(world);
            ClientWaits.chunksRendered(world.getConnection());
            ClientWaits.waitFor(c, mc ->
            // The server may nudge the player off the exact spot; being within reach is enough.
            mc.player != null && mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(scanner[0])) < 3);
            c.getInput().lookAt(scanner[0]);
            ClientWaits.waitFor(c, mc -> mc.hitResult instanceof BlockHitResult hit && hit.getBlockPos().equals(scanner[0]));
            c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
            ClientWaits.terminal(c);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
            c.takeScreenshot("nullspace-scanner-block-browser");
            c.runOnClient(mc ->
            {
                var screen = (TerminalScreen) mc.gui.screen();
                if (!screen.buffer().row(3).contains("HERE"))
                    throw new AssertionError("The Scanner starts with the places here");
                ShipControlTestUi.clickLabel(screen, "Star map");
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("STAR MAP"));
            c.takeScreenshot("nullspace-scanner-approved-full-width-map");

            ClientWaits.withoutOverlay(c);
            c.runOnClient(mc ->
            {
                var screen = (TerminalScreen) mc.gui.screen();
                ShipControlTestUi.click(screen, 11, 2);
                mc.keyboardHandler.textInput(mc.getWindow().handle(), "Sol / Luna");
                ShipControlTestUi.view(screen, "Planets & moons");
                ShipControlTestUi.click(screen, 3, 3);
                ShipControlTestUi.click(screen, 3, 23);
            });
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.status().contains("Destination set:"));
            world.getServer().runOnServer(server ->
            {
                var ship = WorldStore.get(server).repository().find(id[0]);
                if (!ShipDestination.selected(ship).region().equals("sol_luna") || CourseService.active(ship) || NavigationService.pending(server))
                    throw new AssertionError("Scanner directly sets the shared destination and starts no movement");
            });
            c.runOnClient(mc -> ShipControlTestUi.click((TerminalScreen) mc.gui.screen(), 32, 23));
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof MachineScreen m && m.getMenu().reading.getStringOr("mode", "").equals("local_scanner"));
            c.takeScreenshot("nullspace-scanner-upgrades");
            c.runOnClient(mc ->
            {
                var screen = (MachineScreen) mc.gui.screen();
                var buttons = screen.children().stream().filter(AbstractButton.class::isInstance).map(AbstractButton.class::cast).toList();
                if (buttons.stream().anyMatch(b -> Set.of("Nearby", "Destinations", "Set destination").contains(b.getMessage().getString())))
                    throw new AssertionError("Upgrades must not expose a second scanner destination browser");
                var open = buttons.stream().filter(b -> b.getMessage().getString().equals("Open scanner")).findFirst().orElseThrow();
                screen.mouseClicked(new MouseButtonEvent(open.getX() + open.getWidth() / 2.0, open.getY() + open.getHeight() / 2.0, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
            });
            ClientWaits.terminal(c);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
            c.takeScreenshot("nullspace-scanner-return-from-upgrades");
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.closeContainer();
                var ship = WorldStore.get(server).repository().find(id[0]);
                var at = StationGameTest.boardingPoint(p.level(), ship);
                p.teleportTo(at.x, at.y, at.z);
                ShipControl.open(p, helm[0], "Scanner destination selected");
            });
            ClientWaits.teleported(world);
            ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("SHIP CONTROLLER") && t.buffer().row(14).contains("Luna"));
            c.runOnClient(mc ->
            {
                var screen = (TerminalScreen) mc.gui.screen();
                if (screen.buffer().row(11).contains("Browse scanner") || screen.buffer().row(6).contains("Marked:"))
                    throw new AssertionError("Controller must not expose the Scanner feed or a mark handoff");
            });
            c.takeScreenshot("nullspace-scanner-destination-at-controller");
            c.runOnClient(mc -> mc.gui.screen().onClose());
            var before = world.getServer().computeOnServer(server -> WorldStore.get(server).ships().stream().map(t -> ((CompoundTag) t).getStringOr("id", "")).collect(Collectors.toSet()));
            String owner = world.getServer().computeOnServer(server -> world.getConnection().getServerPlayer().getUUID().toString());
            world.getServer().runOnServer(server ->
            {
                var p = world.getConnection().getServerPlayer();
                p.setGameMode(GameType.CREATIVE);
                p.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(ModBlocks.STATION_CORE));
                // A slot of space of its own: the world is shared with other test classes, whose vessels may stand anywhere else.
                var spot = TestPlaces.space(server, 112);
                p.teleportTo(server.getLevel(TravelService.SPACE), spot.getX() + 5.5, 112, spot.getZ() + 5.5, Set.of(), p.getYRot(), p.getXRot(), true);
            });
            ClientWaits.arrived(c, world);
            c.getInput().lookAt(0, -90);
            c.getInput().holdKey(InputConstants.KEY_LSHIFT);
            try
            {
                ClientWaits.waitFor(c, mc -> mc.player.isShiftKeyDown());
                c.getInput().pressMouse(InputConstants.MOUSE_BUTTON_RIGHT);
                ClientWaits.waitFor(world.getServer(), server -> WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).anyMatch(t -> !before.contains(t.getStringOr("id", "")) && StationAccess.station(t) && t.getStringOr("owner", "").equals(owner)));
            }
            finally
            {
                c.getInput().releaseKey(InputConstants.KEY_LSHIFT);
            }
        }
        ClientTestEvidence.passed(getClass());
    }
}
