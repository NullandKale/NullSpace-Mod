package com.nullandkale.nullspace.core;

import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/**
 * A short hold on a vessel's or an area's chunks, made whole with a ring of two round each: a writer working on them (a dock, a station's build, a ship
 * moving or being delivered) renews it each tick it works, and it lapses {@link #TIMEOUT} ticks after the last. Vanilla's portal ticket, used before,
 * counts down only on ticks when its chunk has no generation or save waiting, which on a busy server is hardly ever: holds piled up for minutes and kept
 * tens of thousands of chunks loaded. This one counts down every tick. It is not saved with the world: what works on the chunks after a restart holds
 * them again.
 */
public final class ChunkHolds
{
    /** Ticks a hold lasts after it was last renewed. */
    public static final int TIMEOUT = 300;

    /** The ring of whole chunks round each held chunk. */
    public static final int RADIUS = 2;

    public static final TicketType HOLD = Registry.register(BuiltInRegistries.TICKET_TYPE, Identifier.parse("nullspace:hold"), new TicketType(TIMEOUT, TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE | TicketType.FLAG_CAN_EXPIRE_IF_UNLOADED));

    /** Holds (or holds again) one chunk and the ring round it. */
    public static void hold(ServerLevel level, int x, int z)
    {
        level.getChunkSource().addTicketWithRadius(HOLD, new ChunkPos(x, z), RADIUS);
    }

    /** Registers the ticket type while the registries are open. */
    public static void initialize()
    {
    }

    private ChunkHolds()
    {
    }
}
