package com.nullandkale.nullspace.testing;

import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestSingleplayerContext;
import net.fabricmc.fabric.api.client.gametest.v1.world.TestWorldSave;
import net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner;
import net.fabricmc.fabric.impl.client.gametest.context.TestSingleplayerContextImpl;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/**
 * The one plain world the graphical classes marked {@link Shares} run in, one after another, in place of each making and closing its own (about fourteen
 * seconds a class, December 2026). {@link ClientWaits#world(ClientGameTestContext)} hands it out to a marked class; the class's try-with-resources gives
 * it back without closing it. Each handout puts the player back as a new world leaves them: the game mode and the spot and facing they started at, nothing
 * in their inventory, no effects, full health and food, no screen open, clear weather. What a class builds in the world stays, as it does on a server
 * players share: a sharing class takes its ground from {@link TestPlaces} and its galleries from their own once-per-world builders.
 * <p>
 * {@link QueuedClientTests} closes the world before a class that is not marked, after a marked class that failed (its leftovers are not the next class's
 * problem) and at the end of the queue. A world the client has left, or whose player is dead, is closed and the next class gets a new one.
 */
public final class SharedClientWorld extends TestSingleplayerContextImpl
{
    /**
     * A graphical class that runs in the shared world. It uses only {@link ClientWaits#world(ClientGameTestContext)}, takes its places from
     * {@link TestPlaces} or a once-per-world builder, does not depend on being the first in its world, and leaves the client in the world.
     */
    public interface Shares
    {
    }

    private static SharedClientWorld open;

    private final ClientGameTestContext context;
    private final ResourceKey<Level> startDimension;
    private final Vec3 start;
    private final float startYaw;
    private final float startPitch;
    private final GameType startMode;
    private boolean lent;

    private SharedClientWorld(ClientGameTestContext context, TestWorldSave save, MinecraftServer server, Start at)
    {
        super(context, save, server);
        this.context = context;
        startDimension = at.dimension();
        start = at.position();
        startYaw = at.yaw();
        startPitch = at.pitch();
        startMode = at.mode();
    }

    /** Where and how a new world puts its player. */
    private record Start(ResourceKey<Level> dimension, Vec3 position, float yaw, float pitch, GameType mode)
    {}

    /** Whether the class now running is marked to share the world. */
    static boolean sharing()
    {
        var running = FabricClientGameTestRunner.currentlyRunningGameTest;
        return running != null && running.getEntrypoint() instanceof Shares;
    }

    /** Whether the shared world is open (lent out or not). */
    static boolean isOpen()
    {
        return open != null;
    }

    /** Whether a class still holds the shared world: it did not give it back. */
    static boolean lentOut()
    {
        return open != null && open.lent;
    }

    /** The shared world for the running class: the open one with its player put back, or a new one. */
    static TestSingleplayerContext lend(ClientGameTestContext context)
    {
        if (open != null && open.lent)
            throw new IllegalStateException("The shared world is already lent out: a sharing class opens one world");
        if (open != null && !open.usable())
            close(context);
        if (open == null)
        {
            var made = ClientWaits.newWorld(context, builder -> builder);
            var server = context.computeOnClient(Minecraft::getSingleplayerServer);
            var at = made.getServer().computeOnServer(s ->
            {
                var player = made.getConnection().getServerPlayer();
                return new Start(player.level().dimension(), player.position(), player.getYRot(), player.getXRot(), player.gameMode.getGameModeForPlayer());
            });
            open = new SharedClientWorld(context, made.getWorldSave(), server, at);
        }
        else
            open.reset();
        open.lent = true;
        return open;
    }

    /** Closes the shared world if it is open; the client is on the title screen afterwards. */
    static void close(ClientGameTestContext context)
    {
        if (open == null)
            return;
        open = null;
        if (context.computeOnClient(mc -> mc.level != null || mc.getSingleplayerServer() != null))
            ClientWaits.closeWorld(context);
    }

    /** Gives the world back to the queue: the client stays in it. */
    @Override
    public void close()
    {
        lent = false;
    }

    /** The client is still in this world and its player is alive. */
    private boolean usable()
    {
        return context.computeOnClient(mc -> mc.level != null && mc.player != null && mc.player.isAlive() && mc.getSingleplayerServer() != null && mc.getSingleplayerServer().isRunning());
    }

    /** Puts the player back as a new world leaves them and waits until the client is there with its chunks drawn. */
    private void reset()
    {
        context.setScreen(() -> null);
        getServer().runOnServer(server ->
        {
            server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(), "weather clear");
            var player = getConnection().getServerPlayer();
            player.stopRiding();
            player.closeContainer();
            player.setGameMode(startMode);
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
            player.getInventory().clearContent();
            player.removeAllEffects();
            player.clearFire();
            player.setHealth(player.getMaxHealth());
            player.getFoodData().setFoodLevel(20);
            player.getFoodData().setSaturation(5);
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
            player.teleportTo(server.getLevel(startDimension), start.x, start.y, start.z, Set.of(), startYaw, startPitch, true);
        });
        ClientWaits.arrived(context, this);
    }
}
