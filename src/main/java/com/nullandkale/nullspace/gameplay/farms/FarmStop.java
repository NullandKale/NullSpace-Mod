package com.nullandkale.nullspace.gameplay.farms;

/**
 * What a farm machine is doing, or why it stopped, in the words its screen shows (docs/design/player-stories.md#d-outposts-and-farms, D2 and D6: whenever it
 * stops, its screen says why in plain words). The screen is sent the ordinal, so the order is part of the menu's data and new reasons go at the end.
 */
public enum FarmStop
{
    READY, WORKING, NO_TNT, NO_OUTPUT, OUTPUT_FULL, NO_GENERATOR, NO_FUEL, BEDROCK, IN_THE_WAY, ABOARD, NOBODY_NEAR, RING_BROKEN, PAD_RING, NO_AIR, NO_DRONES, NO_SAPLINGS, NO_CONTAINER, GROWING, NOT_ABOARD, NO_ROCKS, NOBODY_ABOARD, NO_POWER, NO_MINERS, NO_HOLD, SEALED_IN;

    /** The words the screen shows, and the outcome of the machine's operation when it stops for this. */
    public String text()
    {
        return switch (this)
        {
            case READY -> "Ready";
            case WORKING -> "Working";
            case NO_TNT -> "Load TNT: each shot uses one";
            case NO_OUTPUT -> "Put a chest on top: the ore goes into it";
            case OUTPUT_FULL -> "Its chest is full: empty it and it goes on";
            case NO_GENERATOR -> "Place a generator touching it";
            case NO_FUEL -> "The generator touching it has no fuel";
            case BEDROCK -> "Reached bedrock: the shaft is finished";
            case IN_THE_WAY -> "A ship or station is in the way below";
            case ABOARD -> "Farm machines work on the ground, not aboard a ship or station";
            case NOBODY_NEAR -> "Stopped: nobody is near, and its chunk loading is off";
            case RING_BROKEN -> "Place it on a cobblestone ring round a dirt or grass floor (or this world's own ground), and keep the ring whole";
            case PAD_RING -> "This ring is a registered landing pad: build the farm its own ring";
            case NO_AIR -> "Nothing grows here: plants need air, except this world's own alien saplings";
            case NO_DRONES -> "Load drones: they plant and fell the trees";
            case NO_SAPLINGS -> "Nothing to plant: put saplings that grow here in a chest touching it (dark and pale oak need four; a cinder fungus needs bone meal)";
            case NO_CONTAINER -> "Put a chest touching it: saplings come from it and the wood goes into it";
            case GROWING -> "Waiting for its saplings to grow";
            case NOT_ABOARD -> "Build it into a ship or station: its drones mine rocks in space";
            case NO_ROCKS -> "No rock within 400 blocks: park the ship beside an asteroid field";
            case NOBODY_ABOARD -> "A ship's drones mine only while someone is aboard";
            case NO_POWER -> "No power for its drones: the ship's generators and batteries are all in use";
            case NO_MINERS -> "Load drones to mine rocks; rocks you shoot fill it without them";
            case NO_HOLD -> "Put a chest touching it: what the rocks hold goes into it";
            case SEALED_IN -> "Build it into the hull with one side open to space: its drones launch from there";
        };
    }

    /** Whether the machine stops for this; a machine that is ready, working or waiting for its saplings goes on. */
    public boolean stops()
    {
        return this != READY && this != WORKING && this != GROWING;
    }

    /** The reason for an ordinal sent to the screen; READY for one it does not know. */
    public static FarmStop of(int ordinal)
    {
        var values = values();
        return ordinal >= 0 && ordinal < values.length ? values[ordinal] : READY;
    }
}
