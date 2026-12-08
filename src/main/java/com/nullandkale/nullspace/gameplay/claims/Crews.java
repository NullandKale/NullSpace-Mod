package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.core.save.WorldStore;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.PlayerTeam;
import net.minecraft.world.scores.TeamColor;

/**
 * Crews (docs/design/crews-and-claims.md#crews): a crew is a vanilla scoreboard team, so name colours, the tab list and friendly fire work as vanilla's do,
 * and an operator's {@code /team} acts on the same teams. The records keep what a team does not: each crew's leader and when each member joined (when the
 * leader leaves, the longest-standing member leads), and the invites out. A team made by {@code /team} is a crew too; its leader is its longest-standing
 * member, or its first if none joined through {@code /crew}.
 */
public final class Crews
{
    private static CompoundTag records(MinecraftServer server)
    {
        return WorldStore.get(server).section("crews");
    }

    private static CompoundTag record(MinecraftServer server, String crew)
    {
        var all = records(server);
        if (!all.contains(crew))
            all.put(crew, new CompoundTag());
        return all.getCompoundOrEmpty(crew);
    }

    /** The crew a player is in, or null. */
    public static PlayerTeam of(MinecraftServer server, UUID player)
    {
        String name = Power.name(server, player);
        return name.isEmpty() ? null : server.getScoreboard().getPlayersTeam(name);
    }

    public static PlayerTeam named(MinecraftServer server, String crew)
    {
        return server.getScoreboard().getPlayerTeam(crew);
    }

    /** A crew's members the records know, longest-standing first. */
    public static List<UUID> members(MinecraftServer server, PlayerTeam crew)
    {
        var names = Power.byName(server);
        var joined = record(server, crew.getName()).getCompoundOrEmpty("joined");
        var out = new ArrayList<UUID>();
        for (var name : crew.getPlayers())
            if (names.containsKey(name))
                out.add(names.get(name));
        out.sort(Comparator.comparingLong(id -> joined.getLongOr(id.toString(), Long.MAX_VALUE)));
        return out;
    }

    /** A crew's power: the sum of its members'. */
    public static double power(MinecraftServer server, PlayerTeam crew)
    {
        double total = 0;
        for (var id : members(server, crew))
            total += Power.of(server, id);
        return total;
    }

    /** The power a player raids with: their crew's, or their own when they are in none. */
    public static double powerOf(MinecraftServer server, UUID player)
    {
        var crew = of(server, player);
        return crew == null ? Power.of(server, player) : power(server, crew);
    }

    /** A crew's leader: the one the records name while they are still in it, else its longest-standing member. */
    public static Optional<UUID> leader(MinecraftServer server, PlayerTeam crew)
    {
        var members = members(server, crew);
        String named = record(server, crew.getName()).getStringOr("leader", "");
        for (var id : members)
            if (id.toString().equals(named))
                return Optional.of(id);
        return members.stream().findFirst();
    }

    public static boolean together(MinecraftServer server, UUID a, UUID b)
    {
        if (a.equals(b))
            return true;
        var crew = of(server, a);
        return crew != null && crew == of(server, b);
    }

    /** Makes a crew led by {@code leader}. A crew made this way has friendly fire off. */
    static PlayerTeam create(MinecraftServer server, ServerPlayer leader, String name)
    {
        var scoreboard = server.getScoreboard();
        leave(server, leader.getUUID());
        var team = scoreboard.addPlayerTeam(name);
        team.setAllowFriendlyFire(false);
        team.setDisplayName(Component.literal(name));
        var colours = TeamColor.values();
        team.setColor(Optional.of(colours[1 + Math.floorMod(name.hashCode(), colours.length - 1)]));
        records(server).remove(name);
        record(server, name).putString("leader", leader.getUUID().toString());
        join(server, leader, team);
        return team;
    }

    /** Puts a player in a crew, out of any other, and remembers when they joined. */
    static void join(MinecraftServer server, ServerPlayer player, PlayerTeam crew)
    {
        Power.remember(player);
        leave(server, player.getUUID());
        server.getScoreboard().addPlayerToTeam(player.getScoreboardName(), crew);
        var joined = record(server, crew.getName()).getCompoundOrEmpty("joined");
        joined.putLong(player.getUUID().toString(), server.overworld().getGameTime());
        record(server, crew.getName()).put("joined", joined);
        invites(server).remove(player.getUUID().toString());
        WorldStore.get(server).requestSave();
    }

    /** Takes a player out of their crew; a crew left empty is gone. */
    static void leave(MinecraftServer server, UUID player)
    {
        var crew = of(server, player);
        if (crew == null)
            return;
        String name = Power.name(server, player);
        server.getScoreboard().removePlayerFromTeam(name, crew);
        record(server, crew.getName()).getCompoundOrEmpty("joined").remove(player.toString());
        if (crew.getPlayers().isEmpty())
        {
            server.getScoreboard().removePlayerTeam(crew);
            records(server).remove(crew.getName());
        }
        else if (record(server, crew.getName()).getStringOr("leader", "").equals(player.toString()))
            // The longest-standing member leads now, and keeps leading if the old leader comes back.
            members(server, crew).stream().findFirst().ifPresent(next -> record(server, crew.getName()).putString("leader", next.toString()));
        WorldStore.get(server).requestSave();
    }

    /** The crew a player claims for: theirs, or a crew of one made for them and named after them when they are in none. */
    public static PlayerTeam ensure(MinecraftServer server, ServerPlayer player)
    {
        var crew = of(server, player.getUUID());
        if (crew != null)
            return crew;
        String name = player.getScoreboardName();
        for (int n = 2; server.getScoreboard().getPlayerTeam(name) != null; n++)
            name = player.getScoreboardName() + n;
        return create(server, player, name);
    }

    static CompoundTag invites(MinecraftServer server)
    {
        return WorldStore.get(server).section("crewInvites");
    }

    /** The crew a player has been invited to, or "". */
    static String invitedTo(MinecraftServer server, UUID player)
    {
        return invites(server).getStringOr(player.toString(), "");
    }

    static void invite(MinecraftServer server, UUID player, PlayerTeam crew)
    {
        invites(server).putString(player.toString(), crew.getName());
        WorldStore.get(server).requestSave();
    }

    private Crews()
    {
    }
}
