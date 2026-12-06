package com.nullandkale.nullspace.gameplay.farms;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;

/**
 * A block entity the farm system runs ({@link FarmMachines}): the Mining Laser and the Tree Farm. The system owns the machine's record and ticket and steps
 * its work as an operation; the machine says whether it can work, when its next piece of work is due, and does it.
 */
public interface FarmMachine
{
    /** The kind saved in the machine's record: the block's id path. */
    String kind();

    /** The ticket that keeps its chunks while it works with nobody near: loading only for a laser, simulation for a tree farm. */
    TicketType ticket();

    /** The block area its work reaches, {minX, minZ, maxX, maxZ}: the chunks its ticket holds and that must be loaded for it to work. */
    int[] reach();

    /** Why it cannot work now, from cheap checks (its slots, its output, its power); null when it can. A stop found while working is kept until it clears. */
    FarmStop problem(ServerLevel level);

    /** Whether its next piece of work is due at this game time. */
    boolean due(long time);

    /**
     * Does one piece of work (a shot, or a tick of its drones' flight); returns null when work was done, a reason that does not stop it ({@link FarmStop#stops})
     * when it only waits, or why it stopped.
     */
    FarmStop work(ServerLevel level);

    /** Its work stopped: whatever it had out (drones) comes home. */
    default void stopped(ServerLevel level)
    {
    }

    /** The two numbers its screen shows besides its status: for a laser the shots of fuel left and the shots made, for a tree farm the minutes of fuel and the drones out. */
    int[] readings(ServerLevel level);

    /** What the screen shows: what stopped it last, or WORKING while it runs. */
    FarmStop status();

    void status(FarmStop status);

    /** The player who placed it, for single player's always-loaded machines: their id and name, empty if unknown. */
    String ownerName();

    void owner(java.util.UUID id, String name);
}
