package com.nullandkale.nullspace.model.engineering;

import java.util.*;

/** Shared command semantics for authorization and execution. Unknown commands are never reads. */
public final class EngineeringCommands
{
    public static boolean readOnly(String input)
    {
        try
        {
            return ShipCommand.parse(input).readOnly();
        }
        catch (IllegalArgumentException invalid)
        {
            return false;
        }
    }

    private EngineeringCommands()
    {
    }
}
