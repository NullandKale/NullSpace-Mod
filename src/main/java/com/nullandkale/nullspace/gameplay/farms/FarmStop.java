package com.nullandkale.nullspace.gameplay.farms;

/**
 * What a farm machine is doing, or why it stopped, in the words its screen shows (docs/design/player-stories.md#d-outposts-and-farms, D2 and D6: whenever it
 * stops, its screen says why in plain words). The screen is sent the ordinal, so the order is part of the menu's data and new reasons go at the end.
 */
public enum FarmStop
{
    READY, WORKING, NO_TNT, NO_OUTPUT, OUTPUT_FULL, NO_GENERATOR, NO_FUEL, BEDROCK, IN_THE_WAY, ABOARD, NOBODY_NEAR;

    /** The words the screen shows, and the outcome of the machine's operation when it stops for this. */
    public String text()
    {
        return switch (this)
        {
            case READY -> "Ready";
            case WORKING -> "Working";
            case NO_TNT -> "Load TNT: each shot uses one";
            case NO_OUTPUT -> "Put a chest on top: the ore goes into it";
            case OUTPUT_FULL -> "The chest on top is full";
            case NO_GENERATOR -> "Place a generator touching it";
            case NO_FUEL -> "The generator touching it has no fuel";
            case BEDROCK -> "Reached bedrock: the shaft is finished";
            case IN_THE_WAY -> "A ship or station is in the way below";
            case ABOARD -> "Farm machines work on the ground, not aboard a ship or station";
            case NOBODY_NEAR -> "Stopped: nobody is near, and its chunk loading is off";
        };
    }

    /** The reason for an ordinal sent to the screen; READY for one it does not know. */
    public static FarmStop of(int ordinal)
    {
        var values = values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : READY;
    }
}
