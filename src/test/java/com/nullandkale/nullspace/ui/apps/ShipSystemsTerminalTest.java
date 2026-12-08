package com.nullandkale.nullspace.ui.apps;

import com.nullandkale.nullspace.ui.terminal.ControllerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalInput;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;

import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ShipSystemsTerminalTest
{
    private static final TerminalPackets.Destination ENDURANCE = new TerminalPackets.Destination("endurance", "Fuel for 2 hours at this draw", "", "Generators can give 16, machines draw 7");
    private static final TerminalPackets.Destination ROOM = new TerminalPackets.Destination("room_0", "Room 1", "SEALED", "100|0");
    private static final TerminalPackets.Destination SCANNER = new TerminalPackets.Destination("machine_abcd1234", "Local Scanner at 3, 1, 4", "IDLE", "CAMERAS|4|8|0|1");

    @Test
    void opensOnProblemsAndLocatesOneWithoutSendingTwiceWhileWaiting()
    {
        var page = new ShipSystemsTerminal("", List.of(ENDURANCE, ROOM, new TerminalPackets.Destination("problem_0", "Room 1 is leaking through 2 holes", "PROBLEM", "")));
        assertTrue(page.display().row(5).contains("Room 1 is leaking"));
        page.input(new TerminalInput.Pointer(68, 5));
        assertEquals(new ControllerTerminal.Action("systems_locate", "0"), page.pollAction());
        page.display();
        page.input(new TerminalInput.Pointer(68, 5));
        assertNull(page.pollAction());
        page.update("Marked");
        page.display();
        page.input(new TerminalInput.Pointer(68, 5));
        assertEquals(new ControllerTerminal.Action("systems_locate", "0"), page.pollAction());
    }

    @Test
    void withNothingWrongItOpensOnHowLongTheShipLasts()
    {
        var page = new ShipSystemsTerminal("", List.of(ENDURANCE, ROOM, SCANNER));
        var screen = page.display();
        assertTrue(screen.row(5).contains("Fuel for 2 hours"));
        assertTrue(screen.row(8).contains("Room 1") && screen.row(8).contains("100% air") && screen.row(8).contains("sealed"));
        // A refresh keeps the page the player is on.
        page.catalog(List.of(ENDURANCE, ROOM, SCANNER, new TerminalPackets.Destination("problem_0", "No fuel", "PROBLEM", "")));
        page.input(new TerminalInput.Pointer(51, 3));
        page.catalog(List.of(ENDURANCE, ROOM, SCANNER));
        assertTrue(page.display().row(5).contains("Cameras: drawing 0"));
    }

    @Test
    void machinesChangeTheirOwnLevelAndSwitch()
    {
        var page = new ShipSystemsTerminal("", List.of(ENDURANCE, SCANNER));
        page.display();
        page.input(new TerminalInput.Pointer(51, 3));
        var screen = page.display();
        assertTrue(screen.row(6).contains("Local Scanner") && screen.row(6).contains("4/8"));
        page.input(new TerminalInput.Pointer(63, 6));
        assertEquals(new ControllerTerminal.Action("configure", "level abcd1234 5"), page.pollAction());
        page.acknowledged();
        page.display();
        page.input(new TerminalInput.Pointer(70, 6));
        assertEquals(new ControllerTerminal.Action("configure", "device abcd1234 off"), page.pollAction());
    }

    @Test
    void anUnsetShipOffersSetUpOnlyOnceItCan()
    {
        var blocked = new ShipSystemsTerminal("", List.of(new TerminalPackets.Destination("setup", "Set up systems", "BLOCKED", "Connect an Air Supply to the hull")));
        assertTrue(blocked.display().row(5).contains("Connect an Air Supply"));
        blocked.input(new TerminalInput.Pointer(4, 18));
        assertNull(blocked.pollAction());
        var ready = new ShipSystemsTerminal("", List.of(new TerminalPackets.Destination("setup", "Set up systems", "READY", "Ready to set up")));
        ready.display();
        ready.input(new TerminalInput.Pointer(4, 18));
        assertEquals(new ControllerTerminal.Action("upgrade", ""), ready.pollAction());
    }

    @Test
    void aHabsPageShowsItsTreeItsTurretsAndTheButtonThatTakesIt()
    {
        var tree = new TerminalPackets.Destination("tree", "Golden apple tree: 3 of 8 apples, the next in 12 minutes", "GROWING", "");
        var turret = new TerminalPackets.Destination("turret_7f", "Salvage turret at 11 1 1", "ON", "1|0");
        var security = new TerminalPackets.Destination("turret_80", "Security turret at 4 1 9", "SECURITY", "1|0");
        var take = new TerminalPackets.Destination("claim", "Take control here and the hab is yours", "TAKE", "");
        var page = new ShipSystemsTerminal("", List.of(ENDURANCE, ROOM, tree, turret, security, take));
        var screen = page.display();
        assertTrue(screen.row(1).contains("HAB SYSTEMS"));
        assertTrue(screen.row(2).contains("3 of 8 apples, the next in 12 minutes"));
        assertTrue(screen.row(22).contains("[ Take control ]") && screen.row(23).contains("Take control here"));
        assertTrue(screen.row(24).contains("[ Close ]") && !screen.row(24).contains("Back to helm"));
        page.input(new TerminalInput.Pointer(56, 22));
        assertEquals(new ControllerTerminal.Action("claim", ""), page.pollAction());
        page.acknowledged();
        // The turrets follow the machines, each with its switch, but a security turret of a site nobody has taken has none.
        page.input(new TerminalInput.Pointer(51, 3));
        screen = page.display();
        assertTrue(screen.row(5).contains("Turrets: 2"));
        assertTrue(screen.row(6).contains("Salvage turret at 11 1 1") && screen.row(6).contains("[ Turn off ]"));
        assertTrue(screen.row(7).contains("Security turret") && screen.row(7).contains("hostile") && !screen.row(7).contains("[ Turn"));
        page.input(new TerminalInput.Pointer(70, 6));
        assertEquals(new ControllerTerminal.Action("configure", "turret 7f off"), page.pollAction());
        // Its tree's reason to stop, and a hab that cannot be taken yet, say why.
        var blocked = new ShipSystemsTerminal("", List.of(ENDURANCE, new TerminalPackets.Destination("tree", "Golden apple tree: 2 of 8 apples. Stopped: no air reaches it", "STOPPED", ""), new TerminalPackets.Destination("claim", "Unclaimed: open to everyone", "CLAIM", "Its power is off: put fuel in one of the hab's generators first")));
        screen = blocked.display();
        assertTrue(screen.row(2).contains("Stopped: no air") && screen.row(23).contains("Its power is off") && screen.row(22).contains("[ Claim hab ]"));
        blocked.input(new TerminalInput.Pointer(56, 22));
        assertNull(blocked.pollAction());
    }
}
