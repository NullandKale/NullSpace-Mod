package com.nullandkale.nullspace.testing;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.mojang.authlib.GameProfile;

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

    private TestPlayers()
    {
    }
}
