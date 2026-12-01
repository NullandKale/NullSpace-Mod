package com.nullandkale.nullspace.core.systems;

import com.nullandkale.nullspace.core.operations.Operations;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;

import com.mojang.brigadier.arguments.StringArgumentType;

/**
 * {@code /nullspace systems} lists every server system with its phase and time per tick; {@code pause} and {@code resume} stop and start one on this server.
 * {@code /nullspace operations} lists the work in progress and what each piece waits for (docs/design/lifecycle.md, docs/design/operations.md).
 */
final class SystemsCommand
{
    static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
        {
            var name = Commands.argument("name", StringArgumentType.word()).suggests((c, builder) ->
            {
                for (var system : ServerSystems.all())
                    if (system.phase() != null)
                        builder.suggest(system.name());
                return builder.buildFuture();
            });
            var systems = Commands.literal("systems").requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)).executes(c ->
            {
                var lines = ServerSystems.report(c.getSource().getServer());
                for (var line : lines)
                    c.getSource().sendSuccess(() -> Component.literal(line), false);
                return lines.size();
            }).then(Commands.literal("pause").then(name.executes(c ->
            {
                String system = StringArgumentType.getString(c, "name");
                boolean paused = ServerSystems.pause(c.getSource().getServer(), system);
                c.getSource().sendSuccess(() -> Component.literal(paused ? "Paused " + system : "No running system " + system), true);
                return paused ? 1 : 0;
            }))).then(Commands.literal("resume").then(Commands.argument("name", StringArgumentType.word()).executes(c ->
            {
                String system = StringArgumentType.getString(c, "name");
                boolean resumed = ServerSystems.resume(c.getSource().getServer(), system);
                c.getSource().sendSuccess(() -> Component.literal(resumed ? "Resumed " + system : "No paused system " + system), true);
                return resumed ? 1 : 0;
            })));
            var operations = Commands.literal("operations").requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)).executes(c ->
            {
                var running = Operations.running(c.getSource().getServer());
                if (running.isEmpty())
                    c.getSource().sendSuccess(() -> Component.literal("No work in progress"), false);
                for (var operation : running)
                    c.getSource().sendSuccess(() -> Component.literal(operation.toString()), false);
                return running.size();
            });
            dispatcher.register(Commands.literal("nullspace").then(systems).then(operations));
        });
    }

    private SystemsCommand()
    {
    }
}
