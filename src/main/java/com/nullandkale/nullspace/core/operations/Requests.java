package com.nullandkale.nullspace.core.operations;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import net.minecraft.server.level.ServerPlayer;

/**
 * A player's request that depends on work still in progress waits for it, never "try again shortly" (docs/design/operations.md): a pad inspected before its
 * area has loaded is inspected the moment it has, a ship called to a pad whose delivery area is loading is delivered then. Nothing about a request depends on
 * when it is made.
 */
public final class Requests
{
    /**
     * Runs {@code request} for a player now. If it throws {@link NotReady}, having said what it needs ({@link Operations#needs}), {@code waiting} tells the
     * player what it waits for, and the request runs again (for the same player, if they are still here) once all of that has finished. A refusal then
     * reaches {@code refused}, since no caller is left to hand it to; any other failure now is thrown to the caller as before. True if it ran now.
     */
    public static boolean whenReady(ServerPlayer player, Consumer<ServerPlayer> request, Consumer<ServerPlayer> waiting, BiConsumer<ServerPlayer, IllegalArgumentException> refused)
    {
        List<Operation> needed;
        try (var needs = Operations.collect())
        {
            try
            {
                request.accept(player);
                return true;
            }
            catch (NotReady notReady)
            {
                needed = needs.needed();
                if (needed.isEmpty())
                    throw notReady;
            }
        }
        waiting.accept(player);
        var server = player.level().getServer();
        var id = player.getUUID();
        Operations.whenAllFinished(needed, () ->
        {
            var again = server.getPlayerList().getPlayer(id);
            if (again == null || !again.isAlive())
                return;
            try
            {
                whenReady(again, request, waiting, refused);
            }
            catch (IllegalArgumentException refusal)
            {
                refused.accept(again, refusal);
            }
        });
        return false;
    }

    private Requests()
    {
    }
}
