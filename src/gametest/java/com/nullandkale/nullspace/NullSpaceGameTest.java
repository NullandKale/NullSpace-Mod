package com.nullandkale.nullspace;

import java.util.ArrayList;
import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSource;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.permissions.Permissions;

public final class NullSpaceGameTest
{
    @GameTest
    public void versionCommandWorksForOrdinaryPlayersAndConsole(GameTestHelper context) throws Exception
    {
        var server = context.getLevel().getServer();
        var messages = new ArrayList<String>();
        var output = new CommandSource()
        {
            public void sendSystemMessage(Component message)
            {
                messages.add(message.getString());
            }

            public boolean acceptsSuccess()
            {
                return true;
            }

            public boolean acceptsFailure()
            {
                return true;
            }

            public boolean shouldInformAdmins()
            {
                return false;
            }
        };
        var player = context.makeMockServerPlayerInLevel();
        context.assertTrue(!player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER), "Version test uses an ordinary player");
        for (var source : List.of(player.createCommandSourceStack(), server.createCommandSourceStack()))
        {
            messages.clear();
            int result = server.getCommands().getDispatcher().execute("nullspace version", source.withSource(output));
            var metadata = FabricLoader.getInstance().getModContainer(NullSpace.MOD_ID).orElseThrow().getMetadata();
            context.assertTrue(result == 1 && messages.size() == 1, "Command succeeds and prints one response");
            context.assertTrue(messages.getFirst().contains("NullSpace " + metadata.getVersion().getFriendlyString()), "Command reports the loaded mod version");
            context.assertTrue(messages.getFirst().contains(metadata.getCustomValue("nullspace:build").getAsString()), "Command reports the packaged build label");
        }
        context.succeed();
    }

}
