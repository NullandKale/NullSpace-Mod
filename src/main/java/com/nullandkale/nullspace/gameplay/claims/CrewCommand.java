package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.core.save.WorldStore;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiFunction;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;

/**
 * {@code /crew} (docs/design/crews-and-claims.md#crews): vanilla's {@code /team} needs an operator, so players manage their crew here. Each subcommand is a
 * method that returns what the player reads, so the tests drive the same code.
 */
public final class CrewCommand
{
    static final String OFF = "Crews are for multiplayer: open this world to LAN to use them";

    /** The crew, its members and their power, its total, and every claim with its charge and what it holds at. */
    public static List<String> status(ServerPlayer p)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return List.of(OFF);
        Power.remember(p);
        var crew = Crews.of(server, p.getUUID());
        var lines = new ArrayList<String>();
        if (crew == null)
        {
            lines.add("You are in no crew. Your power: " + ClaimRules.shown(Power.of(server, p.getUUID())) + " of " + ClaimRules.shown(ClaimRules.MAX));
            String invited = Crews.invitedTo(server, p.getUUID());
            lines.add(invited.isEmpty() ? "Make one with /crew create <name>, or ask a leader for an invite" : "You are invited to " + invited + ": /crew join " + invited);
            claims(server, List.of(p.getUUID()), lines);
            return lines;
        }
        var members = Crews.members(server, crew);
        var leader = Crews.leader(server, crew).orElse(null);
        lines.add("Crew " + crew.getName() + ": power " + ClaimRules.shown(Crews.power(server, crew)) + " of " + ClaimRules.shown(ClaimRules.MAX * members.size()));
        for (var id : members)
            lines.add("  " + Power.name(server, id) + ": " + ClaimRules.shown(Power.of(server, id)) + (id.equals(leader) ? " (leader)" : "") + (server.getPlayerList().getPlayer(id) == null ? ", offline" : ""));
        claims(server, members, lines);
        return lines;
    }

    private static void claims(MinecraftServer server, List<UUID> members, List<String> lines)
    {
        var owners = members.stream().map(UUID::toString).toList();
        int count = 0;
        for (var tag : WorldStore.get(server).ships())
        {
            var s = (CompoundTag) tag;
            if (!ShipClaims.claimed(server, s) || !owners.contains(s.getStringOr("owner", "")))
                continue;
            if (count++ == 0)
                lines.add("Claims:");
            lines.add("  " + s.getStringOr("home", "Ship") + ": holds at " + ClaimRules.shown(ShipClaims.holds(server, s)) + " (charge " + Math.round(ShipClaims.charge(s) * 100) + "%)");
        }
        if (count == 0)
            lines.add("No claims");
    }

    /** A crew's name: one word of letters, digits, - or _, as a team's name in vanilla's commands. */
    static boolean validName(String name)
    {
        return name.matches("[A-Za-z0-9_-]{1,16}");
    }

    private static boolean alone(MinecraftServer server, ServerPlayer p)
    {
        var crew = Crews.of(server, p.getUUID());
        return crew == null || crew.getPlayers().size() <= 1;
    }

    public static String create(ServerPlayer p, String name)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return OFF;
        if (!validName(name))
            return "A crew's name is one word of up to 16 letters, digits, - or _";
        if (!alone(server, p))
            return "Leave your crew first: /crew leave";
        var mine = Crews.of(server, p.getUUID());
        if (Crews.named(server, name) != null && Crews.named(server, name) != mine)
            return "There is already a crew named " + name;
        Crews.create(server, p, name);
        return "You lead the crew " + name + ". Your ships are claimed for it. Invite players with /crew invite <player>";
    }

    public static String invite(ServerPlayer p, String player)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return OFF;
        var crew = Crews.of(server, p.getUUID());
        if (crew == null)
            return "Make a crew first: /crew create <name>";
        if (!p.getUUID().equals(Crews.leader(server, crew).orElse(null)))
            return "Only the leader of " + crew.getName() + " can invite";
        var target = server.getPlayerList().getPlayerByName(player);
        if (target == null)
            return player + " must be online to be invited";
        if (crew == Crews.of(server, target.getUUID()))
            return target.getPlainTextName() + " is already in " + crew.getName();
        Crews.invite(server, target.getUUID(), crew);
        target.sendSystemMessage(Component.literal(p.getPlainTextName() + " invited you to the crew " + crew.getName() + ": /crew join " + crew.getName()));
        return "Invited " + target.getPlainTextName() + " to " + crew.getName();
    }

    public static String join(ServerPlayer p, String name)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return OFF;
        var crew = Crews.named(server, name);
        if (crew == null)
            return "There is no crew named " + name;
        if (crew == Crews.of(server, p.getUUID()))
            return "You are already in " + name;
        if (!Crews.invitedTo(server, p.getUUID()).equals(name))
            return "You need an invite from the leader of " + name;
        if (!alone(server, p))
            return "Leave your crew first: /crew leave";
        Crews.join(server, p, crew);
        tell(server, crew.getName(), p, p.getPlainTextName() + " joined the crew");
        return "You joined " + name + ". Your ships are claimed for it";
    }

    public static String leave(ServerPlayer p)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return OFF;
        var crew = Crews.of(server, p.getUUID());
        if (crew == null)
            return "You are in no crew";
        String name = crew.getName();
        Crews.leave(server, p.getUUID());
        var left = Crews.named(server, name);
        if (left != null)
        {
            String leader = Crews.leader(server, left).map(id -> Power.name(server, id)).orElse("");
            tell(server, name, p, p.getPlainTextName() + " left the crew" + (leader.isEmpty() ? "" : ". " + leader + " leads it"));
        }
        return "You left " + name + ". Your ships stay yours and leave with you";
    }

    public static String kick(ServerPlayer p, String player)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return OFF;
        var crew = Crews.of(server, p.getUUID());
        if (crew == null)
            return "You are in no crew";
        if (!p.getUUID().equals(Crews.leader(server, crew).orElse(null)))
            return "Only the leader of " + crew.getName() + " can remove members";
        var target = Crews.members(server, crew).stream().filter(id -> Power.name(server, id).equalsIgnoreCase(player)).findFirst().orElse(null);
        if (target == null)
            return player + " is not in " + crew.getName();
        if (target.equals(p.getUUID()))
            return "Use /crew leave to leave your own crew";
        Crews.leave(server, target);
        var kicked = server.getPlayerList().getPlayer(target);
        if (kicked != null)
            kicked.sendSystemMessage(Component.literal("You were removed from the crew " + crew.getName() + ". Your ships stay yours"));
        return "Removed " + Power.name(server, target) + " from " + crew.getName();
    }

    private static void tell(MinecraftServer server, String crew, ServerPlayer except, String message)
    {
        var team = Crews.named(server, crew);
        if (team == null)
            return;
        for (var id : Crews.members(server, team))
        {
            var member = server.getPlayerList().getPlayer(id);
            if (member != null && member != except)
                member.sendSystemMessage(Component.literal(message));
        }
    }

    private static int reply(CommandContext<CommandSourceStack> c, String message)
    {
        c.getSource().sendSuccess(() -> Component.literal(message), false);
        return 1;
    }

    /** A subcommand that takes one word and answers with one line. */
    private static LiteralArgumentBuilder<CommandSourceStack> word(String literal, String argument, BiFunction<ServerPlayer, String, String> run)
    {
        return Commands.literal(literal).then(Commands.argument(argument, StringArgumentType.word()).executes(c -> reply(c, run.apply(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, argument)))));
    }

    public static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
        {
            var crew = Commands.literal("crew").executes(c ->
            {
                for (var line : status(c.getSource().getPlayerOrException()))
                    c.getSource().sendSuccess(() -> Component.literal(line), false);
                return 1;
            });
            crew.then(word("create", "name", CrewCommand::create));
            crew.then(word("invite", "player", CrewCommand::invite));
            crew.then(word("join", "crew", CrewCommand::join));
            crew.then(word("kick", "player", CrewCommand::kick));
            crew.then(Commands.literal("leave").executes(c -> reply(c, leave(c.getSource().getPlayerOrException()))));
            dispatcher.register(crew);
        });
    }

    private CrewCommand()
    {
    }
}
