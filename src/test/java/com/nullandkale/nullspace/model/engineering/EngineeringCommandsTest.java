package com.nullandkale.nullspace.model.engineering;

import java.util.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EngineeringCommandsTest
{
    @Test
    void informationalCommandsAreReadsButMutationsAndUnknownCommandsAreNot()
    {
        for (String command : List.of("help", "groups", "rooms", "rooms 1", "room here", "air audit", "devices 2", "doors list", " HELP "))
            assertTrue(EngineeringCommands.readOnly(command), command);
        for (String command : List.of("level 12345678 6", "supply off", "group lock delete", "doors all close", "device 12345678 off", "help emergency", "rooms 1 extra", "unknown", ""))
            assertFalse(EngineeringCommands.readOnly(command), command);
    }

    @Test
    void theHelmsPowerLimitsPriorityAndProfilesAreGone()
    {
        // Power works like air (playtest, December 6): each machine's own level, one pool, a fixed order when short. The old commands are unknown.
        for (String command : List.of("profiles", "profile emergency", "power air 6", "order 0 1 2 3 4 5"))
            assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse(command), command);
    }

    @Test
    void aMachinesLevelIsZeroToEight()
    {
        assertEquals(ShipCommand.Kind.LEVEL, ShipCommand.parse("level 12345678 8").kind());
        assertEquals(ShipCommand.Kind.LEVEL, ShipCommand.parse("level 12345678 0").kind());
        assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse("level 12345678 9"));
        assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse("level 12345678"));
    }

    @Test
    void aTurretIsSwitchedByItsPlaceInHex()
    {
        var command = ShipCommand.parse("turret fffffffffc00402b off");
        assertEquals(ShipCommand.Kind.TURRET, command.kind());
        assertFalse(command.readOnly());
        assertEquals(ShipCommand.Kind.TURRET, ShipCommand.parse("turret 7f on").kind());
        assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse("turret 7g on"));
        assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse("turret 7f"));
        assertThrows(IllegalArgumentException.class, () -> ShipCommand.parse("turret 1fffffffffffffffff on"));
    }
}
