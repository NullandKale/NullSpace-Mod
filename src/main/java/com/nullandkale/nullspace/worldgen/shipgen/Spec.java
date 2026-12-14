package com.nullandkale.nullspace.worldgen.shipgen;

/** What a generated ship or station tile is built from: its maker (materials), its role and its seed. */
public record Spec(Maker maker, Role role, long seed)
{
    /** What the ship is for, which decides the rooms it gets. */
    public enum Role
    {
        SCOUT, FREIGHTER, EXPLORER
    }

    /** The makers, each with its own materials. */
    public enum Maker
    {
        RIVET("Rivet Works"), HALCYON("Halcyon Aerospace"), BASTION("Bastion Shipbuilding");

        public final String label;

        Maker(String label)
        {
            this.label = label;
        }
    }
}
