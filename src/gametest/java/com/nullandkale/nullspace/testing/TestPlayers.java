package com.nullandkale.nullspace.testing;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.level.GameType;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;

/**
 * Names for the players tests make (docs/development/test-hygiene.md). The game keeps some things by player name, as the scoreboard does: a crew's
 * members are a team's names. Every vanilla mock player was "test-mock-player", so a mock player in one test was in the crew another test's mock player
 * had made. Each player a test makes has a name no other player on the server has: vanilla mock players get one here (GameTestMockPlayerNameMixin), and a
 * test that builds its own profile takes it from {@link #profile}.
 */
public final class TestPlayers
{
    /** The longest player name the game accepts. */
    private static final int LONGEST = 16;
    private static final AtomicInteger MADE = new AtomicInteger();

    /** A name no other player on this server has: {@code role}, cut short if need be, and a number. */
    public static String name(String role)
    {
        String number = "-" + Integer.toString(MADE.incrementAndGet(), 36);
        String start = role.length() + number.length() > LONGEST ? role.substring(0, LONGEST - number.length()) : role;
        return (start + number).toLowerCase(Locale.ROOT);
    }

    /** A new player's profile, with a new id and a {@link #name} of its own. */
    public static GameProfile profile(String role)
    {
        return profile(UUID.randomUUID(), role);
    }

    /** The profile of a player with this id (one coming back), under a {@link #name} of its own. */
    public static GameProfile profile(UUID id, String role)
    {
        return new GameProfile(id, name(role));
    }

    /**
     * A player who has joined through a connection of its own, in {@code mode}, with a {@link #name} of its own: the game sees a real player, which a
     * vanilla mock player (always creative, never in the player list) is not. The player leaves when the test finishes, unless it has left already.
     */
    public static ServerPlayer join(GameTestHelper ctx, ServerLevel level, String role, GameType mode)
    {
        var server = level.getServer();
        var cookie = CommonListenerCookie.createInitial(profile(role), false);
        var player = new ServerPlayer(server, level, cookie.gameProfile(), cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var channel = new EmbeddedChannel(connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        TestWaits.onFinish(ctx, () ->
        {
            if (server.getPlayerList().getPlayer(player.getUUID()) == player || player.level().players().contains(player))
                server.getPlayerList().remove(player);
            channel.finishAndReleaseAll();
        });
        player.setGameMode(mode);
        return player;
    }

    private TestPlayers()
    {
    }
}
