package com.nullandkale.nullspace.ui.apps;

import com.nullandkale.nullspace.ui.terminal.ControllerApplication;
import com.nullandkale.nullspace.ui.terminal.ControllerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalBuffer;
import com.nullandkale.nullspace.ui.terminal.TerminalField;
import com.nullandkale.nullspace.ui.terminal.TerminalInput;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;
import com.nullandkale.nullspace.ui.terminal.TerminalTheme;

import java.util.*;

/**
 * The helm's Ship Systems page (playtest, December 6: the old engineering page was "programmer art"). It answers what a player asks, a tab each:
 * <ul>
 * <li>Problems: what is wrong, each with Locate to mark it in the world.</li>
 * <li>Endurance: how long the power lasts at this draw, and each room's air.</li>
 * <li>Machines: what draws power, by kind, each with its level (- and +) and its switch; then the turrets, each with its switch.</li>
 * </ul>
 * Below them: close or open every door, and back to the helm. A hab's Station Core opens the same page as HAB SYSTEMS, with its golden apple tree under the
 * title and the button that takes or claims the hab beside the doors' (docs/design/habs-and-rewards.md#the-hab-controller); it closes instead of going back.
 * A station's Station Core opens it as STATION SYSTEMS (docs/design/stations.md#the-station-core), with its warp core under the title, the claim button,
 * and a Station tab for its builders: its name, whether visitors may dock, the way back to the construction ship, the design to choose and the rooms to
 * build next, each for its kits. A derelict ship's core opens it with the button that claims the ship. A ship whose systems are not set up shows only why, and Set up systems once it can.
 * The rows come from the server ({@code SystemsView}) as the terminal's catalog, once a second.
 */
public final class ShipSystemsTerminal implements ControllerApplication
{
    private enum Tab
    {
        PROBLEMS, ENDURANCE, MACHINES, STATION
    }

    /** A control drawn this frame: where it is and what it does. */
    private record Hit(int row, int from, int to, Runnable run)
    {}

    private static final int LIST_TOP = 5, LIST_ROWS = 13;

    private final TerminalBuffer buffer = new TerminalBuffer();
    private final ArrayDeque<ControllerTerminal.Action> actions = new ArrayDeque<>();
    private final List<Hit> hits = new ArrayList<>();
    private List<TerminalPackets.Destination> rows = List.of();
    private String status, notice = "";
    private Tab tab = Tab.PROBLEMS;
    private int selection, scroll, hoverRow = -1, hoverColumn = -1;
    private boolean waiting, close, chosen;

    /** The station's name being edited: typed into while {@link #editing}, else following the station's. */
    private final TerminalField name = new TerminalField("", 32);
    private boolean editing;

    public ShipSystemsTerminal(String status, List<TerminalPackets.Destination> rows)
    {
        this.status = status;
        catalog(rows);
    }

    public void catalog(List<TerminalPackets.Destination> next)
    {
        rows = List.copyOf(next);
        if (!editing)
            row("station_name").ifPresent(n ->
            {
                if (!n.name().equals(name.value()))
                {
                    name.clear();
                    name.input(new TerminalInput.Text(n.name()));
                }
            });
        // Open on what matters: the problems while there are any, else how long the ship lasts. Once the player picks a tab it stays.
        if (!chosen)
            tab = rows(Tab.PROBLEMS).isEmpty() ? Tab.ENDURANCE : Tab.PROBLEMS;
    }

    private List<TerminalPackets.Destination> rows(Tab which)
    {
        return switch (which)
        {
            case PROBLEMS -> rows.stream().filter(r -> r.state().equals("PROBLEM")).toList();
            case ENDURANCE -> rows.stream().filter(r -> r.id().equals("endurance") || r.id().startsWith("room_")).toList();
            case MACHINES -> rows.stream().filter(r -> r.id().startsWith("machine_") || r.id().startsWith("turret_")).toList();
            case STATION -> rows.stream().filter(r -> r.id().startsWith("build_")).toList();
        };
    }

    private Optional<TerminalPackets.Destination> setup()
    {
        return row("setup");
    }

    private Optional<TerminalPackets.Destination> row(String id)
    {
        return rows.stream().filter(r -> r.id().equals(id)).findFirst();
    }

    /** A hab's page: the server sends its tree's row. */
    private boolean hab()
    {
        return row("tree").isPresent();
    }

    /** A station's page: the server sends its warp core's row. */
    private boolean station()
    {
        return row("core").isPresent();
    }

    /** A station whose page has the Station tab: the server sends whether the reader builds there. */
    private boolean stationTab()
    {
        return row("station_rights").isPresent();
    }

    /** A page opened at a Station Core (a hab's, a station's or a derelict's), not from a helm: it closes instead of going back. */
    private boolean core()
    {
        return hab() || station() || row("claim").isPresent();
    }

    @Override
    public int selection()
    {
        return selection;
    }

    @Override
    public String status()
    {
        return status;
    }

    @Override
    public String fieldValue()
    {
        return "";
    }

    @Override
    public ControllerTerminal.Action pollAction()
    {
        return actions.pollFirst();
    }

    @Override
    public void update(String next)
    {
        status = next;
        waiting = false;
        notice = "";
    }

    @Override
    public void refresh(String next)
    {
        if (!next.isBlank())
            status = next;
    }

    @Override
    public void acknowledged()
    {
        waiting = false;
        notice = "";
    }

    @Override
    public void rejected(String reason)
    {
        waiting = false;
        notice = reason;
    }

    private void send(String verb, String argument, String saying)
    {
        if (waiting)
            return;
        waiting = true;
        notice = saying;
        actions.add(new ControllerTerminal.Action(verb, argument));
    }

    @Override
    public boolean closeRequested()
    {
        return close;
    }

    @Override
    public boolean hover(int column, int row)
    {
        hoverColumn = column;
        hoverRow = row;
        return true;
    }

    @Override
    public boolean scrolls()
    {
        return true;
    }

    private void text(int x, int y, String s, int color)
    {
        if (x < 78)
            buffer.put(x, y, s.substring(0, Math.min(s.length(), 78 - x)), color, TerminalTheme.BACKGROUND);
    }

    /** A button: drawn, and listed so the mouse and the keys reach it. */
    private void button(int x, int y, String label, boolean enabled, Runnable run)
    {
        int index = hits.size();
        boolean lit = selection == index || hoverRow == y && hoverColumn >= x && hoverColumn < x + label.length();
        buffer.put(x, y, label, enabled ? TerminalTheme.CYAN : TerminalTheme.MUTED, lit ? TerminalTheme.SELECTED : TerminalTheme.PANEL);
        hits.add(new Hit(y, x, x + label.length(), enabled ? run : () ->
        {}));
    }

    @Override
    public TerminalBuffer display()
    {
        buffer.reset();
        buffer.cursorVisible(false);
        hits.clear();
        for (int y = 0; y < TerminalBuffer.ROWS; y++)
            buffer.put(0, y, " ".repeat(TerminalBuffer.COLUMNS), TerminalTheme.TEXT, TerminalTheme.BACKGROUND);
        text(2, 1, hab() ? "HAB SYSTEMS" : station() ? "STATION SYSTEMS" : "SHIP SYSTEMS", TerminalTheme.BLUE);
        row("station_name").ifPresent(n -> text(19, 1, n.name(), TerminalTheme.TEXT));
        row("core").ifPresent(core -> text(2, 2, core.name(), switch (core.state())
        {
            case "LIT" -> TerminalTheme.GREEN;
            case "BREACH", "CRACKED" -> TerminalTheme.RED;
            case "BURNT" -> TerminalTheme.AMBER;
            default -> TerminalTheme.MUTED;
        }));
        row("tree").ifPresent(tree -> text(2, 2, tree.name(), switch (tree.state())
        {
            case "GROWING", "FULL" -> TerminalTheme.GREEN;
            case "STOPPED" -> TerminalTheme.AMBER;
            default -> TerminalTheme.MUTED;
        }));
        var unset = setup();
        if (unset.isPresent())
            drawSetup(unset.get());
        else
        {
            int problems = rows(Tab.PROBLEMS).size();
            tabButton(2, problems == 0 ? "[ Problems: none ]" : "[ Problems: " + problems + " ]", Tab.PROBLEMS);
            if (stationTab())
            {
                tabButton(21, "[ How long can I last ]", Tab.ENDURANCE);
                tabButton(45, "[ Machines ]", Tab.MACHINES);
                tabButton(58, "[ Station ]", Tab.STATION);
            }
            else
            {
                if (tab == Tab.STATION)
                    tab = Tab.PROBLEMS;
                tabButton(24, "[ How long can I last ]", Tab.ENDURANCE);
                tabButton(50, "[ Machines and power ]", Tab.MACHINES);
            }
            switch (tab)
            {
                case PROBLEMS -> drawProblems();
                case ENDURANCE -> drawEndurance();
                case MACHINES -> drawMachines();
                case STATION -> drawStation();
            }
            button(2, 22, "[ Seal up: close all doors ]", !waiting, () -> send("close_doors", "", "Closing every door..."));
            button(32, 22, "[ Open all doors ]", !waiting, () -> send("open_doors", "", "Opening every door..."));
            row("claim").ifPresent(this::drawClaim);
        }
        // What a button is doing shows while the page waits for it; the reply's status replaces it, and only a refusal stays.
        text(2, 19, waiting && notice.isEmpty() ? (station() ? "Waiting for the station..." : "Waiting for the ship...") : notice, TerminalTheme.AMBER);
        var lines = wrap(status, 76);
        for (int i = 0; i < 2 && i < lines.size(); i++)
            text(2, 20 + i, lines.get(i), TerminalTheme.MUTED);
        if (core())
            button(2, 24, "[ Close ]", true, () -> close = true);
        else
            button(2, 24, "[ Back to helm ]", true, () -> actions.add(new ControllerTerminal.Action("controller_back", "")));
        button(62, 24, "[ Refresh ]", !waiting, () -> send("systems", "", ""));
        selection = Math.clamp(selection, 0, Math.max(0, hits.size() - 1));
        if (editing && tab == Tab.STATION)
            name.draw(buffer, 9, LIST_TOP, 32, true);
        return buffer;
    }

    private void tabButton(int x, String label, Tab which)
    {
        int index = hits.size();
        boolean lit = selection == index || hoverRow == 3 && hoverColumn >= x && hoverColumn < x + label.length();
        buffer.put(x, 3, label, tab == which ? TerminalTheme.GREEN : TerminalTheme.CYAN, lit || tab == which ? TerminalTheme.SELECTED : TerminalTheme.PANEL);
        hits.add(new Hit(3, x, x + label.length(), () ->
        {
            tab = which;
            chosen = true;
            scroll = 0;
        }));
    }

    /** Who holds the hab, and the button that takes, claims or unclaims it; with the reason it cannot be taken yet, when there is one. */
    private void drawClaim(TerminalPackets.Destination claim)
    {
        boolean blocked = !claim.detail().isBlank();
        text(2, 23, blocked ? claim.detail() : claim.name(), blocked ? TerminalTheme.AMBER : TerminalTheme.MUTED);
        switch (claim.state())
        {
            case "CLAIM" ->
            {
                String what = hab() ? "hab" : station() ? "station" : "ship";
                button(54, 22, "[ Claim " + what + " ]", !waiting && !blocked, () -> send("claim", "", "Claiming the " + what + "..."));
            }
            case "TAKE" -> button(54, 22, "[ Take control ]", !waiting && !blocked, () -> send("claim", "", "Taking control..."));
            case "UNCLAIM" -> button(54, 22, "[ Unclaim ]", !waiting, () -> send("unclaim", "", "Unclaiming..."));
            default ->
                {
                }
        }
    }

    /**
     * The Station tab: the name and its Rename, visitors, the way back to the construction ship; then where the design stands (the three designs to
     * choose while it is open) and the rooms that can be built next, each with its kits and Build.
     */
    private void drawStation()
    {
        boolean builder = row("station_rights").map(r -> r.name().equals("BUILDER")).orElse(false);
        int y = LIST_TOP;
        text(2, y, "Name", TerminalTheme.MUTED);
        if (builder)
        {
            int index = hits.size();
            boolean lit = selection == index || hoverRow == y && hoverColumn >= 9 && hoverColumn < 41;
            name.draw(buffer, 9, y, 32, false);
            if (lit && !editing)
                buffer.put(9, y, name.value().isEmpty() ? " " : name.value().substring(0, Math.min(32, name.value().length())), TerminalTheme.TEXT, TerminalTheme.SELECTED);
            hits.add(new Hit(y, 9, 41, () -> editing = true));
            button(43, y, "[ Rename ]", !waiting, this::rename);
        }
        else
            text(9, y, row("station_name").map(TerminalPackets.Destination::name).orElse(""), TerminalTheme.TEXT);
        y++;
        boolean open = row("station_access").map(r -> r.name().equals("PUBLIC")).orElse(false);
        text(2, y, open ? "Visitors may dock and walk in." : "Only the station's crew may dock.", TerminalTheme.TEXT);
        if (builder)
            button(43, y, open ? "[ Crew only ]" : "[ Let visitors in ]", !waiting, () -> send("station_access", "", open ? "Closing the station to visitors..." : "Opening the station to visitors..."));
        y++;
        if (row("construction_return").isPresent())
            button(2, y, "[ Back to my ship ]", !waiting, () -> send("dock_return", "", "Returning to your ship..."));
        y += 2;
        if (!builder)
        {
            text(2, y, "You are visiting: the station's crew build here.", TerminalTheme.MUTED);
            return;
        }
        var plan = row("plan");
        if (plan.isEmpty())
            return;
        switch (plan.get().state())
        {
            case "CHOOSE" ->
            {
                text(2, y++, "Choose what this station grows into: planned once, built a room at a time.", TerminalTheme.TEXT);
                button(2, y, "[ Rivet: 4 cargo piers ]", !waiting, () -> send("station_design", "rivet", "Planning the station..."));
                button(27, y, "[ Halcyon: ring of 8 ]", !waiting, () -> send("station_design", "halcyon", "Planning the station..."));
                button(51, y, "[ Bastion: 8 arm docks ]", !waiting, () -> send("station_design", "bastion", "Planning the station..."));
                y++;
                if (!plan.get().detail().isBlank())
                    text(2, y, plan.get().detail(), TerminalTheme.AMBER);
            }
            case "READY" ->
            {
                text(2, y++, plan.get().name(), TerminalTheme.BLUE);
                var rooms = rows(Tab.STATION);
                if (rooms.isEmpty())
                {
                    text(2, y, "Every planned room is built.", TerminalTheme.GREEN);
                    return;
                }
                int space = LIST_TOP + LIST_ROWS - y;
                scroll = Math.clamp(scroll, 0, Math.max(0, rooms.size() - space));
                for (int i = 0; i < space && scroll + i < rooms.size(); i++)
                {
                    var room = rooms.get(scroll + i);
                    String id = room.id().substring("build_".length());
                    int kits = parse(room.detail());
                    text(2, y + i, String.format(Locale.ROOT, "%-50.50s %d %s", room.name(), kits, kits == 1 ? "kit " : "kits"), TerminalTheme.TEXT);
                    button(64, y + i, "[ Build ]", !waiting, () -> send("station_room", id, "Building the room..."));
                }
            }
            default -> text(2, y, plan.get().name(), TerminalTheme.MUTED);
        }
    }

    /** Whether the station's name is being typed: Escape then stops typing instead of closing the page. */
    public boolean editing()
    {
        return editing;
    }

    private void rename()
    {
        editing = false;
        send("station_rename", name.value().strip(), "Renaming the station...");
    }

    private void drawSetup(TerminalPackets.Destination setup)
    {
        boolean ready = setup.state().equals("READY");
        text(2, 3, "This ship's systems are not set up: no finite power or air yet.", TerminalTheme.TEXT);
        var lines = wrap(setup.detail(), 76);
        for (int i = 0; i < lines.size() && i < 12; i++)
            text(2, LIST_TOP + i, lines.get(i), ready ? TerminalTheme.GREEN : TerminalTheme.AMBER);
        button(2, 18, "[ Set up systems ]", ready && !waiting, () -> send("upgrade", "", "Setting up systems..."));
    }

    private void drawProblems()
    {
        var problems = rows(Tab.PROBLEMS);
        if (problems.isEmpty())
        {
            text(2, LIST_TOP, "Nothing is wrong.", TerminalTheme.GREEN);
            return;
        }
        scroll = Math.clamp(scroll, 0, Math.max(0, problems.size() - LIST_ROWS));
        for (int i = 0; i < LIST_ROWS && scroll + i < problems.size(); i++)
        {
            var problem = problems.get(scroll + i);
            String index = problem.id().substring("problem_".length());
            text(2, LIST_TOP + i, problem.name().length() > 64 ? problem.name().substring(0, 63) + "~" : problem.name(), TerminalTheme.TEXT);
            button(67, LIST_TOP + i, "[ Locate ]", !waiting, () -> send("systems_locate", index, "Marking it..."));
        }
    }

    private void drawEndurance()
    {
        var shown = rows(Tab.ENDURANCE);
        int y = LIST_TOP;
        for (var row : shown)
            if (row.id().equals("endurance"))
            {
                text(2, y++, row.name(), TerminalTheme.TEXT);
                if (!row.detail().isBlank())
                    text(2, y++, row.detail(), TerminalTheme.MUTED);
                y++;
            }
        var rooms = shown.stream().filter(r -> r.id().startsWith("room_")).toList();
        if (rooms.isEmpty())
        {
            text(2, y, "No rooms hold air yet: close the hull around the Air Supply.", TerminalTheme.AMBER);
            return;
        }
        int space = LIST_TOP + LIST_ROWS - y;
        scroll = Math.clamp(scroll, 0, Math.max(0, rooms.size() - space));
        for (int i = 0; i < space && scroll + i < rooms.size(); i++)
        {
            var room = rooms.get(scroll + i);
            var parts = room.detail().split("\\|");
            int air = parts.length > 0 ? parse(parts[0]) : 0, leaks = parts.length > 1 ? parse(parts[1]) : 0;
            int color = leaks > 0 || air < 50 ? TerminalTheme.RED : air < 90 ? TerminalTheme.AMBER : TerminalTheme.GREEN;
            text(2, y + i, String.format(Locale.ROOT, "%-28s %3d%% air  %s", room.name(), air, leaks == 0 ? "sealed" : "leaking through " + leaks + (leaks == 1 ? " hole" : " holes")), color);
        }
    }

    private void drawMachines()
    {
        var shown = rows(Tab.MACHINES);
        var machines = shown.stream().filter(r -> r.id().startsWith("machine_")).toList();
        var turrets = shown.stream().filter(r -> r.id().startsWith("turret_")).toList();
        if (shown.isEmpty())
        {
            text(2, LIST_TOP, "No machine draws power.", TerminalTheme.MUTED);
            return;
        }
        // A heading per kind with its total draw, then its machines; then the turrets.
        var lines = new ArrayList<Object>();
        String kind = "";
        for (var m : machines)
        {
            var parts = m.detail().split("\\|");
            if (!parts[0].equals(kind))
            {
                kind = parts[0];
                String heading = kind;
                int total = machines.stream().filter(o -> o.detail().startsWith(heading + "|")).mapToInt(o -> parse(o.detail().split("\\|")[3])).sum();
                lines.add(heading.charAt(0) + heading.substring(1).toLowerCase(Locale.ROOT) + ": drawing " + total);
            }
            lines.add(m);
        }
        if (!turrets.isEmpty())
            lines.add("Turrets: " + turrets.size());
        lines.addAll(turrets);
        scroll = Math.clamp(scroll, 0, Math.max(0, lines.size() - LIST_ROWS));
        for (int i = 0; i < LIST_ROWS && scroll + i < lines.size(); i++)
        {
            int y = LIST_TOP + i;
            if (lines.get(scroll + i) instanceof String heading)
            {
                text(2, y, heading, TerminalTheme.BLUE);
                continue;
            }
            var m = (TerminalPackets.Destination) lines.get(scroll + i);
            if (m.id().startsWith("turret_"))
            {
                drawTurret(m, y);
                continue;
            }
            var parts = m.detail().split("\\|");
            int level = parse(parts[1]), most = parse(parts[2]), draw = parse(parts[3]);
            String id = m.id().substring("machine_".length());
            boolean on = parts.length < 5 || parts[4].equals("1");
            int color = switch (m.state())
            {
                case "OFF" -> TerminalTheme.RED;
                case "SHORT" -> TerminalTheme.AMBER;
                case "WORKING" -> TerminalTheme.GREEN;
                default -> TerminalTheme.TEXT;
            };
            text(4, y, String.format(Locale.ROOT, "%-30.30s draws %-2d %-7s", m.name(), draw, m.state().toLowerCase(Locale.ROOT)), color);
            button(54, y, "[-]", !waiting && level > 0, () -> send("configure", "level " + id + " " + (level - 1), "Level " + (level - 1)));
            text(58, y, level + "/" + most, TerminalTheme.TEXT);
            button(62, y, "[+]", !waiting && level < most, () -> send("configure", "level " + id + " " + (level + 1), "Level " + (level + 1)));
            button(67, y, on ? "[ Turn off ]" : "[ Turn on ]", !waiting, () -> send("configure", "device " + id + (on ? " off" : " on"), on ? "Switching off..." : "Switching on..."));
        }
    }

    /** A turret's line: its state, and its switch, which a security turret of a site nobody has taken does not have. */
    private void drawTurret(TerminalPackets.Destination turret, int y)
    {
        String id = turret.id().substring("turret_".length());
        boolean on = turret.detail().startsWith("1");
        int color = switch (turret.state())
        {
            case "ON" -> TerminalTheme.GREEN;
            case "SECURITY" -> TerminalTheme.RED;
            case "NO POWER" -> TerminalTheme.AMBER;
            default -> TerminalTheme.TEXT;
        };
        String state = turret.state().equals("SECURITY") ? "hostile" : turret.state().toLowerCase(Locale.ROOT);
        text(4, y, String.format(Locale.ROOT, "%-40.40s %-9s", turret.name(), state), color);
        if (!turret.state().equals("SECURITY"))
            button(67, y, on ? "[ Turn off ]" : "[ Turn on ]", !waiting, () -> send("configure", "turret " + id + (on ? " off" : " on"), on ? "Switching off..." : "Switching on..."));
    }

    private static int parse(String number)
    {
        try
        {
            return Integer.parseInt(number.strip());
        }
        catch (NumberFormatException e)
        {
            return 0;
        }
    }

    private static List<String> wrap(String text, int width)
    {
        var out = new ArrayList<String>();
        for (var paragraph : text.replaceAll("[^ -~\\n]", "?").split("\\n"))
        {
            var line = new StringBuilder();
            for (var word : paragraph.split(" "))
            {
                if (line.length() + word.length() + 1 > width && !line.isEmpty())
                {
                    out.add(line.toString());
                    line.setLength(0);
                }
                if (!line.isEmpty())
                    line.append(' ');
                line.append(word.length() > width ? word.substring(0, width) : word);
            }
            if (!line.isEmpty())
                out.add(line.toString());
        }
        return out;
    }

    @Override
    public void input(TerminalInput input)
    {
        // Typing the station's name: text and editing keys go to the field, Enter renames, Escape stops editing.
        if (editing)
        {
            if (input instanceof TerminalInput.Text || input instanceof TerminalInput.Key k && EnumSet.of(TerminalInput.Key.BACKSPACE, TerminalInput.Key.DELETE, TerminalInput.Key.LEFT, TerminalInput.Key.RIGHT, TerminalInput.Key.HOME, TerminalInput.Key.END, TerminalInput.Key.SELECT_ALL).contains(k))
            {
                name.input(input);
                return;
            }
            if (input == TerminalInput.Key.ENTER)
            {
                rename();
                return;
            }
            if (input == TerminalInput.Key.ESCAPE)
            {
                editing = false;
                return;
            }
            if (input instanceof TerminalInput.Pointer p && p.row() == LIST_TOP && p.column() >= 9 && p.column() < 41)
            {
                name.click(p.column() - 9);
                return;
            }
            editing = false;
        }
        if (input instanceof TerminalInput.Pointer p)
        {
            for (int i = 0; i < hits.size(); i++)
            {
                var hit = hits.get(i);
                if (hit.row() == p.row() && p.column() >= hit.from() && p.column() < hit.to())
                {
                    selection = i;
                    hit.run().run();
                    return;
                }
            }
        }
        else if (input instanceof TerminalInput.Scroll s)
            scroll = Math.max(0, scroll + s.steps());
        else if (input instanceof TerminalInput.Key k)
            switch (k)
            {
                case UP, LEFT -> selection = Math.floorMod(selection - 1, Math.max(1, hits.size()));
                case DOWN, RIGHT, TAB -> selection = (selection + 1) % Math.max(1, hits.size());
                case ENTER ->
                {
                    if (selection < hits.size())
                        hits.get(selection).run().run();
                }
                // Escape always closes locally, so a lost server session can never trap the player.
                case ESCAPE -> close = true;
                case PAGE_UP -> scroll = Math.max(0, scroll - LIST_ROWS);
                case PAGE_DOWN -> scroll += LIST_ROWS;
                default ->
                    {
                    }
            }
    }
}
