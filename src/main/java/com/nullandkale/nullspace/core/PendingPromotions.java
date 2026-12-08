package com.nullandkale.nullspace.core;

import java.util.function.LongPredicate;

/**
 * A level's entity manager told which chunks are loaded and waiting for their promotion (EntitySavesMixin, set by PendingPromotionsMixin).
 *
 * <p>A chunk loaded this tick is already full in the chunk map, but its entities stay hidden until the promotion Minecraft hands to the main thread has run,
 * and on a slow machine that is after the work that loaded it. A save with flush (every save barrier: a build journal, a transfer, a recovery) unloads the
 * entities of every hidden chunk to disk, so a ship built and furnished in that tick lost its suit stand, frames and passengers from memory: cleanup and
 * every lookup in the tick missed them, and they came back from disk once the chunk was promoted, beside whatever had been placed there since. The save
 * still writes such a chunk's entities, and keeps them.
 */
public interface PendingPromotions
{
    void nullspace$promoting(LongPredicate promoting);
}
