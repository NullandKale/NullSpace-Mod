package com.nullandkale.nullspace.testing;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.scene.SceneService;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.station.StationGameTest;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.ui.screen.TerminalScreen;
import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.input.*;

import com.mojang.blaze3d.platform.InputConstants;

/** Interact with the real controls rather than bypassing them with action packets. */
public final class ShipControlTestUi
{
    public static void click(TerminalScreen screen, int col, int row)
    {
        double scale = Math.min((screen.width - 16) / 480.0, (screen.height - 16) / 250.0);
        double x = (screen.width - 480 * scale) / 2 + (col * 6 + 3) * scale;
        double y = (screen.height - 250 * scale) / 2 + (row * 10 + 5) * scale;
        screen.mouseClicked(new MouseButtonEvent(x, y, new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT, 0)), false);
    }

    /** Clicks the first on-screen control whose text contains {@code label}. */
    public static boolean clickLabel(TerminalScreen screen, String label)
    {
        for (int row = 0; row < TerminalBuffer.ROWS; row++)
        {
            int column = screen.buffer().row(row).indexOf(label);
            if (column >= 0)
            {
                click(screen, column + 1, row);
                return true;
            }
        }
        return false;
    }

    private static boolean visible(TerminalScreen screen, String label)
    {
        for (int row = 0; row < TerminalBuffer.ROWS; row++)
            if (screen.buffer().row(row).contains(label))
                return true;
        return false;
    }

    /** Uses a controller action the way a player does: open its tab, then press its button. */
    public static void action(ClientGameTestContext c, ShipControl.Action action)
    {
        String[] wanted = {""};
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            if (!screen.shipController())
                throw new AssertionError("Expected unified controller");
            if (!screen.buffer().row(1).contains("SHIP CONTROLLER"))
                throw new AssertionError("Close the destination picker before using travel controls");
            String tab = switch (action)
            {
                case LAUNCH, JUMP, LAND, DOCK, UNDOCK -> "[ Manual steps ]";
                case ENGAGE, DISENGAGE, INVESTIGATE, RESUME -> "[ Trip ]";
                case ADVANCED, INSPECT, SHOW_PROBLEM, REVIEW_LOOSE_BLOCKS, CONFIRM_LEAVE_BLOCKS -> "[ More ]";
                default -> "";
            };
            String label = switch (action)
            {
                case ENGAGE -> "[ Engage ]";
                case DISENGAGE -> "[ Stop ]";
                case LAUNCH -> "[ Launch ]";
                case JUMP -> "[ Jump ]";
                case LAND -> "[ Land ]";
                case DOCK -> "[ Dock ]";
                case UNDOCK -> "[ Undock ]";
                case INVESTIGATE -> "[ Visit signal (optional) ]";
                case RESUME -> "[ Continue journey ]";
                case PILOT -> "[ Fly manually ]";
                case CAMERA -> "[ View ship ]";
                case AIRLOCK, CLOSE_DOORS -> "[ Close all doors ]";
                case ADVANCED -> "[ Advanced ]";
                case INSPECT -> "[ Check ship ]";
                case SHOW_PROBLEM -> "[ Locate problem ]";
                case REVIEW_LOOSE_BLOCKS -> "[ Loose blocks ]";
                case CONFIRM_LEAVE_BLOCKS -> "[ Confirm leave blocks ]";
                default -> throw new AssertionError("Unhandled test action " + action);
            };
            if (!tab.isEmpty() && !visible(screen, label))
                clickLabel(screen, tab);
            wanted[0] = label;
        });
        // A committed docking collar can still be waiting for the batched save boundary.
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen screen && visible(screen, wanted[0]));
        c.runOnClient(mc ->
        {
            if (!clickLabel((TerminalScreen) mc.gui.screen(), wanted[0]))
                throw new AssertionError("Controller has no " + wanted[0] + " control");
        });
    }

    /**
     * Chooses a place here on the helm's Trip tab, the way a player does: one click on its row (paging through the list if needed). Places elsewhere are
     * set at the Scanner, with the overload that takes a world.
     */
    public static void destination(ClientGameTestContext c, String name, String kind)
    {
        ClientWaits.withoutOverlay(c);
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            if (!screen.buffer().row(1).contains("SHIP CONTROLLER"))
                throw new AssertionError("Open the ship controller to choose a place here");
            if (!screen.buffer().row(7).contains("NEARBY"))
                clickLabel(screen, "[ Trip ]");
            for (int page = 0; page < 20; page++)
            {
                for (int row = 8; row <= 13; row++)
                    if (screen.buffer().row(row).contains(name))
                    {
                        click(screen, screen.buffer().row(row).indexOf(name) + 1, row);
                        return;
                    }
                if (!screen.buffer().row(7).contains("[ > ]") || !clickLabel(screen, "[ > ]"))
                    break;
            }
            throw new AssertionError("Not a place here; set it at the Scanner: " + name + " (" + kind + ")");
        });
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("SHIP CONTROLLER") && t.buffer().row(14).contains(name));
    }

    /**
     * Sets a farther region from the helm's own session, as the Scanner sets it: the helm lists only places here, and some tests (a dedicated server with
     * no Scanner in reach) still need to jump. The server checks the choice as it checks any.
     */
    public static void farRegion(ClientGameTestContext c, String region, String name)
    {
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            var id = new com.nullandkale.nullspace.gameplay.navigation.ShipDestination(com.nullandkale.nullspace.gameplay.navigation.ShipDestination.Kind.REGION, region, net.minecraft.core.BlockPos.ZERO, region, name, "").id();
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new com.nullandkale.nullspace.gameplay.navigation.ControllerPackets.Input(screen.sessionId(), ShipControl.Action.SELECT, id));
        });
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(14).contains(name.contains(" / ") ? name.substring(name.indexOf(" / ") + 3) : name));
    }

    public static void destination(ClientGameTestContext c, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world, String name, String kind)
    {
        String[] shipId = {""};
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var ship = SceneService.observer(p);
            shipId[0] = ship.getStringOr("id", "");
            var scanner = ShipSystems.connected(p.level(), ship).stream().filter(pos -> p.level().getBlockState(pos).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
            p.teleportTo(scanner.getX() + .5, scanner.getY(), scanner.getZ() + 1.5);
            p.gameMode.useItemOn(p, p.level(), net.minecraft.world.item.ItemStack.EMPTY, net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(scanner), net.minecraft.core.Direction.SOUTH, scanner, false));
        });
        ClientWaits.teleported(world);
        scannerDestination(c, name, kind);
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var ship = WorldStore.get(server).repository().find(shipId[0]);
            var at = StationGameTest.boardingPoint(p.level(), ship);
            p.teleportTo(at.x, at.y, at.z);
            ShipService.open(p, WorldStore.pos(ship, "controller"), "Scanner destination selected");
        });
        ClientWaits.teleported(world);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(1).contains("SHIP CONTROLLER") && t.buffer().row(14).contains(name));
    }

    /** Selects from the existing Scanner session without toggling the physical block again. */
    public static void scannerDestination(ClientGameTestContext c, String name, String kind)
    {
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
        ClientWaits.withoutOverlay(c);
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            search(c, screen, name, kind);
            if (screen.buffer().row(3).isBlank())
                throw new AssertionError("Scanner cannot find " + name);
            click(screen, 3, 3);
            click(screen, 3, 23);
        });
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.status().contains("Destination set:"));
    }

    /** Opens the Scanner, backs out to the star map (P9), screenshots it and closes. */
    public static void starMap(ClientGameTestContext c, net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world)
    {
        String[] shipId = {""};
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var ship = SceneService.observer(p);
            shipId[0] = ship.getStringOr("id", "");
            var scanner = ShipSystems.connected(p.level(), ship).stream().filter(pos -> p.level().getBlockState(pos).is(ModBlocks.LOCAL_SCANNER)).findFirst().orElseThrow();
            p.teleportTo(scanner.getX() + .5, scanner.getY(), scanner.getZ() + 1.5);
            p.gameMode.useItemOn(p, p.level(), net.minecraft.world.item.ItemStack.EMPTY, net.minecraft.world.InteractionHand.MAIN_HAND, new net.minecraft.world.phys.BlockHitResult(net.minecraft.world.phys.Vec3.atCenterOf(scanner), net.minecraft.core.Direction.SOUTH, scanner, false));
        });
        ClientWaits.teleported(world);
        ClientWaits.terminal(c);
        ClientWaits.waitFor(c, mc -> mc.gui.screen() instanceof TerminalScreen t && t.buffer().row(0).contains("SCANNER"));
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            if (!clickLabel(screen, "Star map") || !screen.buffer().row(0).contains("STAR MAP"))
                throw new AssertionError("The Scanner's list ends with the star map");
            boolean you = false;
            for (int y = 3; y <= 20; y++)
                you |= screen.buffer().row(y).contains("@ ");
            if (!you)
                throw new AssertionError("The star map marks where you are");
        });
        ClientWaits.rendered(c);
        c.takeScreenshot("nullspace-star-map");
        c.runOnClient(mc ->
        {
            var screen = (TerminalScreen) mc.gui.screen();
            // Select the first place that is not you, to show its distance and jump fuel.
            for (int y = 3; y <= 20; y++)
            {
                String row = screen.buffer().row(y);
                for (int x = 2; x < 78; x++)
                {
                    char ch = row.charAt(x);
                    if ("*~:o+#".indexOf(ch) >= 0 && x + 1 < 80 && row.charAt(x + 1) == ' ')
                    {
                        click(screen, x, y);
                        return;
                    }
                }
            }
        });
        ClientWaits.rendered(c);
        c.takeScreenshot("nullspace-star-map-selected");
        c.runOnClient(mc -> click((TerminalScreen) mc.gui.screen(), 67, 24));
        ClientWaits.waitFor(c, mc -> mc.gui.screen() == null);
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var ship = WorldStore.get(server).repository().find(shipId[0]);
            var at = StationGameTest.boardingPoint(p.level(), ship);
            p.teleportTo(at.x, at.y, at.z);
        });
        ClientWaits.teleported(world);
    }

    private static void search(ClientGameTestContext c, TerminalScreen screen, String name, String kind)
    {
        click(screen, 11, 2);
        screen.keyPressed(new KeyEvent(InputConstants.KEY_A, 0, InputConstants.MOD_CONTROL));
        for (int i = 0; i < 64; i++)
            screen.keyPressed(new KeyEvent(InputConstants.KEY_BACKSPACE, 0, 0));
        net.minecraft.client.Minecraft.getInstance().keyboardHandler.textInput(net.minecraft.client.Minecraft.getInstance().getWindow().handle(), name);
        String label = kind.equals("Ports") ? "Docking ports" : kind.equals("Pads") ? "Landing pads" : kind.equals("Regions") ? "Planets & moons" : kind.equals("Stations") ? "Stations" : kind.equals("Ships") ? "Ships" : "All";
        view(screen, label);
    }

    public static void view(TerminalScreen screen, String label)
    {
        if (!clickLabel(screen, "[ View:"))
            throw new AssertionError("Missing View selector");
        for (int row = 3; row < 9; row++)
            if (screen.buffer().row(row).substring(50).contains(label))
            {
                click(screen, 52, row);
                return;
            }
        throw new AssertionError("Missing destination category " + label);
    }

    private ShipControlTestUi()
    {
    }

    /**
     * Interstellar courses need an enabled, powered Scanner. Lab ships predate that rule, so give the
     * observer ship one inside its cabin (beside a walkable floor) and power the sensor bus.
     */
    public static void ensureScanner(net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext world)
    {
        world.getServer().runOnServer(server ->
        {
            var p = world.getConnection().getServerPlayer();
            var level = p.level();
            var ship = SceneService.observer(p);
            var blocks = ShipSystems.connected(level, ship);
            boolean has = blocks.stream().anyMatch(b -> level.getBlockState(b).is(ModBlocks.LOCAL_SCANNER));
            if (!has)
            {
                var spot = blocks.stream().map(net.minecraft.core.BlockPos::above).filter(at -> level.getBlockState(at).isAir() && level.getBlockState(at.south()).isAir() && level.getBlockState(at.south().above()).isAir() && level.getBlockState(at.south().below()).isSolidRender() && ShipAir.breathable(level, ship, at.south().above())).sorted(java.util.Comparator.comparingLong(net.minecraft.core.BlockPos::asLong)).findFirst().orElseThrow(() -> new AssertionError("No cabin floor for a test Scanner"));
                level.setBlock(spot, ModBlocks.LOCAL_SCANNER.defaultBlockState(), 3);
            }
            var systems = ship.getCompoundOrEmpty("systems");
            var req = java.util.Arrays.copyOf(systems.getIntArray("requests").orElse(new int[]{1, 2, 1, 3, 1, 0}), 6);
            req[PowerBus.System.CAMERAS.ordinal()] = 8;
            systems.putIntArray("requests", req);
            ShipSystems.stepNow(level, ship);
        });
    }
}
