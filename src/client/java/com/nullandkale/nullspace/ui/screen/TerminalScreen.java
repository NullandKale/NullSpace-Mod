package com.nullandkale.nullspace.ui.screen;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.gameplay.navigation.ControllerPackets;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.ui.apps.MyShipsTerminal;
import com.nullandkale.nullspace.ui.apps.PadTerminal;
import com.nullandkale.nullspace.ui.apps.ShipControlTerminal;
import com.nullandkale.nullspace.ui.apps.StationCoreTerminal;
import com.nullandkale.nullspace.ui.menu.EquipmentMenus;
import com.nullandkale.nullspace.ui.menu.StationMenus;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.ControllerApplication;
import com.nullandkale.nullspace.ui.terminal.ControllerTerminal;
import com.nullandkale.nullspace.ui.terminal.StreamTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;
import com.nullandkale.nullspace.ui.terminal.TerminalDevice;
import com.nullandkale.nullspace.ui.terminal.TerminalInput;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;
import com.nullandkale.nullspace.ui.terminal.TerminalTheme;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.*;
import net.minecraft.network.chat.Component;

import com.mojang.blaze3d.platform.InputConstants;

/** Minecraft adapter for a reusable character terminal. No controller-specific drawing. */
public final class TerminalScreen extends Screen
{
    public static final int COLUMNS = TerminalBuffer.COLUMNS, ROWS = TerminalBuffer.ROWS;
    private static TerminalScreen returning;
    private static Object returnLevel;

    public static void clearReturn()
    {
        returning = null;
        returnLevel = null;
    }

    public static void rememberReturn(TerminalScreen screen)
    {
        returning = screen;
        returnLevel = net.minecraft.client.Minecraft.getInstance().level;
    }

    public static TerminalScreen restore(ControllerPackets.View view)
    {
        var saved = returning;
        if (saved != null && returnLevel == net.minecraft.client.Minecraft.getInstance().level && saved.device instanceof ShipControlTerminal control && control.state().position().equals(view.position()))
        {
            clearReturn();
            control.reopened(view);
            return saved;
        }
        clearReturn();
        return new TerminalScreen(view);
    }

    public static TerminalScreen restore(TerminalPackets.Open view)
    {
        var saved = returning;
        if (saved != null && returnLevel == net.minecraft.client.Minecraft.getInstance().level && saved.state != null && saved.state.position().equals(view.position()) && saved.state.mode().equals(view.mode()))
        {
            clearReturn();
            saved.update(view);
            return saved;
        }
        clearReturn();
        return new TerminalScreen(view);
    }

    private TerminalPackets.Open state;
    private TerminalDevice device;
    private int ticks;
    private Runnable deviceTick = () ->
    {}, deviceClose = () ->
    {};

    private static ControllerApplication application(TerminalPackets.Open state)
    {
        if (state.mode().equals("synth"))
            return new com.nullandkale.nullspace.ui.apps.SynthTerminal(state.message(), state.destinations());
        if (state.mode().equals("systems"))
            return new com.nullandkale.nullspace.ui.apps.ShipSystemsTerminal(state.message(), state.destinations());
        return state.mode().equals("pad") ? new PadTerminal(state.message(), state.value(), state.destinations()) : state.mode().equals("station_core") ? new StationCoreTerminal(state.message(), state.destinations()) : state.mode().equals("recall") ? new MyShipsTerminal(state.message(), state.destinations()) : controller(state);
    }

    private static ControllerTerminal controller(TerminalPackets.Open state)
    {
        var terminal = new ControllerTerminal(state.mode(), state.message(), state.value());
        terminal.catalog(state.destinations());
        return terminal;
    }

    public TerminalScreen(TerminalPackets.Open state)
    {
        super(Component.literal("NullSpace Terminal"));
        this.state = state;
        device = application(state);
    }

    public TerminalScreen(ControllerPackets.View view)
    {
        this(new ShipControlTerminal(view));
    }

    public boolean shipControl(ControllerPackets.View view)
    {
        if (!(device instanceof ShipControlTerminal control) || !control.state().session().equals(view.session()))
            return false;
        control.update(view);
        return true;
    }

    public boolean shipController()
    {
        return device instanceof ShipControlTerminal;
    }

    /** A future computer supplies its own device without changing this renderer or input adapter. */
    public TerminalScreen(TerminalDevice device)
    {
        super(Component.literal("NullSpace Terminal"));
        this.device = device;
    }

    public TerminalScreen(TerminalDevice device, Runnable tick, Runnable close)
    {
        this(device);
        deviceTick = tick;
        deviceClose = close;
    }

    @Override
    protected void init()
    {
        minecraft.textInputManager().startTextInput(this);
    }

    @Override
    public void removed()
    {
        if (device instanceof ShipControlTerminal control && minecraft.getConnection() != null)
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new ControllerPackets.Input(control.state().session(), ShipControl.Action.CLOSE, ""));
        if (state != null && !state.session().equals(ComputerTerminal.NONE) && minecraft.getConnection() != null)
            net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new TerminalPackets.Close(state.session()));
        deviceClose.run();
        minecraft.textInputManager().stopTextInput(this);
        super.removed();
    }

    public void acknowledged(java.util.UUID session)
    {
        if (sessionId().equals(session) && device instanceof ControllerApplication app)
            app.acknowledged();
    }

    public void refresh(TerminalPackets.Open next)
    {
        if (state == null || !state.session().equals(next.session()))
            return;
        readings++;
        if (device instanceof ControllerApplication app)
            app.refresh(next.message());
        if (device instanceof ControllerTerminal controller)
            controller.catalog(next.destinations());
        if (device instanceof StationCoreTerminal core)
            core.catalog(next.destinations());
        if (device instanceof MyShipsTerminal recall)
            recall.catalog(next.destinations());
        if (device instanceof com.nullandkale.nullspace.ui.apps.SynthTerminal synth)
            synth.catalog(next.destinations());
        if (device instanceof com.nullandkale.nullspace.ui.apps.ShipSystemsTerminal systems)
            systems.catalog(next.destinations());
        state = next;
    }

    public void rejected(TerminalPackets.Rejected packet)
    {
        if (state != null && state.session().equals(packet.session()) && device instanceof ControllerApplication p)
            p.rejected(packet.reason());
    }

    /**
     * How many readings the server has sent this screen's session and it has shown: the automatic refresh of a systems, equipment or station page (a Refresh,
     * once a second) and a shipyard's preview (an Update).
     */
    private int readings;

    public int readings()
    {
        return readings;
    }

    public void reading(TerminalPackets.Update packet)
    {
        if (state == null || !(state.mode().equals("systems") || EquipmentMenus.supports(state.mode()) || StationMenus.supports(state.mode())) || !state.session().equals(packet.session()) || packet.revision() < revision())
            return;
        readings++;
        state = new TerminalPackets.Open(state.position(), packet.message(), state.mode(), Integer.toString(packet.revision()), state.session(), state.destinations());
        if (device instanceof ControllerApplication controller)
            controller.refresh(packet.message());
    }

    public void update(TerminalPackets.Open next)
    {
        if (state == null || !state.mode().equals(next.mode()) || !state.position().equals(next.position()) || !(device instanceof ControllerApplication))
            device = application(next);
        else
            ((ControllerApplication) device).update(next.message());
        if (device instanceof ControllerTerminal controller)
            controller.catalog(next.destinations());
        if (device instanceof StationCoreTerminal core)
            core.catalog(next.destinations());
        if (device instanceof MyShipsTerminal recall)
            recall.catalog(next.destinations());
        if (device instanceof com.nullandkale.nullspace.ui.apps.SynthTerminal synth)
            synth.catalog(next.destinations());
        if (device instanceof com.nullandkale.nullspace.ui.apps.ShipSystemsTerminal systems)
            systems.catalog(next.destinations());
        if (device instanceof PadTerminal pad)
        {
            pad.catalog(next.destinations());
            pad.savedName(next.value());
        }
        state = next;
    }

    public java.util.UUID sessionId()
    {
        return device instanceof ShipControlTerminal c ? c.state().session() : state == null ? ComputerTerminal.NONE : state.session();
    }

    public java.util.List<TerminalPackets.Destination> destinations()
    {
        return state == null ? java.util.List.of() : state.destinations();
    }

    public int revision()
    {
        return state != null && (state.mode().equals("systems") || EquipmentMenus.supports(state.mode()) || StationMenus.supports(state.mode())) ? Integer.parseInt(state.value()) : -1;
    }

    public int selection()
    {
        return device instanceof ShipControlTerminal c ? c.selection() : device instanceof ControllerApplication p ? p.selection() : -1;
    }

    public String status()
    {
        return device instanceof ShipControlTerminal c ? c.status() : device instanceof ControllerApplication p ? p.status() : "";
    }

    public String fieldValue()
    {
        return device instanceof ControllerApplication p ? p.fieldValue() : "";
    }

    public TerminalBuffer buffer()
    {
        return device.display();
    }

    @Override
    public void tick()
    {
        ticks++;
        deviceTick.run();
        if (device instanceof ControllerApplication p)
            p.tick();
        if (device instanceof ShipControlTerminal c)
            c.tick();
        // A click kept while the last request was out is handed over when its answer comes, with no input to carry it: send it from here too.
        sendActions();
    }

    @Override
    public boolean isPauseScreen()
    {
        return false;
    }

    private float scale()
    {
        return Math.max(.01f, Math.min((width - 16) / 480f, (height - (shell() ? 40 : 16)) / 250f));
    }

    private boolean shell()
    {
        return device instanceof StreamTerminal;
    }

    private void input(TerminalInput event)
    {
        device.input(event);
        if (device.closeRequested())
        {
            onClose();
            return;
        }
        sendActions();
    }

    /** Sends what the terminal's application asked for: on input, and each tick for what it kept until an answer came. */
    private void sendActions()
    {
        if (device instanceof ShipControlTerminal control && minecraft.getConnection() != null)
        {
            ControllerPackets.Input action;
            while ((action = control.pollAction()) != null)
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(action);
        }
        if (device instanceof ControllerApplication p && state != null)
        {
            ControllerTerminal.Action action;
            while ((action = p.pollAction()) != null)
            {
                if (minecraft.getConnection() == null)
                {
                    p.update("Not connected to a server.");
                    break;
                }
                String id = "";
                if (action.verb().equals("land"))
                    for (var d : state.destinations())
                        if (d.name().equalsIgnoreCase(action.argument().strip()))
                        {
                            id = d.id();
                            break;
                        }
                int revision = revision();
                net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new TerminalPackets.Request(state.session(), ComputerTerminal.Action.valueOf(action.verb().toUpperCase(java.util.Locale.ROOT)), action.argument(), id, revision));
            }
        }
    }

    private boolean hasParent()
    {
        return state != null && minecraft.level != null && (minecraft.level.getBlockEntity(state.position()) instanceof MachineBlockEntity || state.mode().equals("systems") && (ModBlocks.navigation(minecraft.level.getBlockState(state.position())) || minecraft.level.getBlockState(state.position()).is(ModBlocks.STATION_CORE)));
    }

    private void backToParent()
    {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(new TerminalPackets.Request(state.session(), minecraft.level.getBlockEntity(state.position()) instanceof MachineBlockEntity ? ComputerTerminal.Action.MACHINE_BACK : ComputerTerminal.Action.CONTROLLER_BACK, "", "", revision()));
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick)
    {
        if (event.button() != InputConstants.MOUSE_BUTTON_LEFT)
            return false;
        if (shell() && event.y() >= height - 18 && event.x() >= width - 106)
        {
            onClose();
            return true;
        }
        int col = column(event.x()), row = row(event.y());
        if (col < 0 || col >= COLUMNS || row < 0 || row >= ROWS)
            return false;
        if (hasParent() && row == 24 && col >= 66)
        {
            backToParent();
            return true;
        }
        input(new TerminalInput.Pointer(col, row, doubleClick));
        return true;
    }

    private int column(double x)
    {
        return (int) Math.floor((x - (width - 480 * scale()) / 2) / scale() / 6);
    }

    private int row(double y)
    {
        return (int) Math.floor((y - (height - 250 * scale()) / 2) / scale() / 10);
    }

    /** The wheel scrolls a device that scrolls, and otherwise pages it, a page a notch. */
    @Override
    public boolean mouseScrolled(double x, double y, double scrollX, double scrollY)
    {
        int steps = (int) Math.signum(scrollY);
        if (steps == 0)
            return false;
        int col = column(x), row = row(y);
        if (device.scrolls())
            input(new TerminalInput.Scroll(col, row, steps));
        else
            input(steps > 0 ? TerminalInput.Key.PAGE_UP : TerminalInput.Key.PAGE_DOWN);
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event)
    {
        if (device instanceof ShipControlTerminal c && event.key() == InputConstants.KEY_ESCAPE)
        {
            if (c.picker() && !c.state().scanner())
                input(TerminalInput.Key.ESCAPE);
            else
                onClose();
            return true;
        }
        // Ctrl+Esc belongs to the Windows shell. Reserve a chord delivered to the game instead.
        if (event.key() == InputConstants.KEY_ESCAPE && (state != null || event.hasShiftDown()))
        {
            if (device instanceof StationCoreTerminal core && core.picking())
            {
                input(TerminalInput.Key.ESCAPE);
                return true;
            }
            if (device instanceof MyShipsTerminal)
            {
                input(TerminalInput.Key.ESCAPE);
                return true;
            }
            if (hasParent())
            {
                backToParent();
                return true;
            }
            onClose();
            return true;
        }
        if (state == null)
        {
            if (event.key() == InputConstants.KEY_ESCAPE)
            {
                input(TerminalInput.Key.ESCAPE);
                return true;
            }
            if (event.hasControlDown() && event.key() >= InputConstants.KEY_A && event.key() <= InputConstants.KEY_Z && event.key() != InputConstants.KEY_V)
            {
                input(new TerminalInput.Control(event.key() - InputConstants.KEY_A + 1));
                return true;
            }
        }
        if (event.hasControlDown())
        {
            if (event.key() == InputConstants.KEY_A)
            {
                input(TerminalInput.Key.SELECT_ALL);
                return true;
            }
            if (event.key() == InputConstants.KEY_V)
            {
                input(new TerminalInput.Text(minecraft.keyboardHandler.getClipboard()));
                return true;
            }
        }
        TerminalInput.Key key = switch (event.key())
        {
            case InputConstants.KEY_UP -> TerminalInput.Key.UP;
            case InputConstants.KEY_DOWN -> TerminalInput.Key.DOWN;
            case InputConstants.KEY_LEFT -> TerminalInput.Key.LEFT;
            case InputConstants.KEY_RIGHT -> TerminalInput.Key.RIGHT;
            case InputConstants.KEY_HOME -> TerminalInput.Key.HOME;
            case InputConstants.KEY_END -> TerminalInput.Key.END;
            case InputConstants.KEY_BACKSPACE -> TerminalInput.Key.BACKSPACE;
            case InputConstants.KEY_DELETE -> TerminalInput.Key.DELETE;
            case InputConstants.KEY_RETURN -> TerminalInput.Key.ENTER;
            case InputConstants.KEY_TAB -> TerminalInput.Key.TAB;
            case InputConstants.KEY_PAGEUP -> TerminalInput.Key.PAGE_UP;
            case InputConstants.KEY_PAGEDOWN -> TerminalInput.Key.PAGE_DOWN;
            default -> null;
        };
        if (key != null)
        {
            input(key);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean charTyped(CharacterEvent event)
    {
        input(new TerminalInput.Text(event.codepointAsString()));
        return true;
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mx, int my, float delta)
    {
        int hoverColumn = column(mx), hoverRow = row(my);
        boolean onGrid = hoverColumn >= 0 && hoverColumn < COLUMNS && hoverRow >= 0 && hoverRow < ROWS;
        boolean ownHover = device.hover(onGrid ? hoverColumn : -1, onGrid ? hoverRow : -1);
        var buffer = device.display();
        // A device without its own hover gets the shaded control under the mouse lit: the run of panel cells on that row.
        int litFrom = -1, litTo = -1;
        if (!ownHover && onGrid && buffer.cell(hoverColumn, hoverRow).background() == TerminalTheme.PANEL)
        {
            litFrom = hoverColumn;
            litTo = hoverColumn;
            while (litFrom > 0 && buffer.cell(litFrom - 1, hoverRow).background() == TerminalTheme.PANEL)
                litFrom--;
            while (litTo < COLUMNS - 1 && buffer.cell(litTo + 1, hoverRow).background() == TerminalTheme.PANEL)
                litTo++;
        }
        if (hasParent())
            buffer.put(66, 24, "[ Back ]", TerminalTheme.CYAN, TerminalTheme.PANEL);
        float scale = scale();
        graphics.fill(0, 0, width, height, buffer.cell(0, 0).background());
        graphics.pose().pushMatrix();
        graphics.pose().translate((width - 480 * scale) / 2, (height - 250 * scale) / 2);
        graphics.pose().scale(scale, scale);
        for (int row = 0; row < ROWS; row++)
            for (int col = 0; col < COLUMNS; col++)
            {
                var cell = buffer.cell(col, row);
                int x = col * 6, y = row * 10;
                graphics.fill(x, y, x + 6, y + 10, row == hoverRow && col >= litFrom && col <= litTo ? TerminalTheme.SELECTED : cell.background());
                if (cell.glyph() != ' ')
                {
                    var glyph = Component.literal(String.valueOf(cell.glyph()));
                    if (cell.bold())
                        glyph.withStyle(net.minecraft.ChatFormatting.BOLD);
                    float glyphWidth = font.width(glyph), fit = Math.min(1, 6 / Math.max(1, glyphWidth));
                    graphics.pose().pushMatrix();
                    graphics.pose().translate(x + (6 - glyphWidth * fit) / 2, y);
                    graphics.pose().scale(fit, 1);
                    graphics.text(font, glyph, 0, 0, cell.foreground(), false);
                    graphics.pose().popMatrix();
                }
            }
        if (buffer.cursorVisible() && ticks % 20 < 10)
        {
            int x = buffer.cursorColumn() * 6, y = buffer.cursorRow() * 10;
            graphics.fill(x, y + 9, x + 6, y + 10, buffer.cell(buffer.cursorColumn(), buffer.cursorRow()).foreground());
            minecraft.textInputManager().setTextInputArea((int) ((width - 480 * scale) / 2 + x * scale), (int) ((height - 250 * scale) / 2 + y * scale), (int) ((width - 480 * scale) / 2 + (x + 6) * scale), (int) ((height - 250 * scale) / 2 + (y + 10) * scale));
        }
        graphics.pose().popMatrix();
        if (shell())
        {
            graphics.text(font, "Shift+Esc: close | Esc: program", 8, height - 14, TerminalTheme.MUTED, false);
            graphics.text(font, "[Close terminal]", width - 106, height - 14, TerminalTheme.CYAN, false);
        }
    }
}
