package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.worldgen.sites.TerraHarbor;

import java.util.*;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/** Rescue owns a player-location intent, never a second copy of their inventory. */
public final class PlayerRescue
{
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, Integer>> PROTECTION = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("rescue-protection", server -> new java.util.HashMap<>()));

    public record Request(boolean cancel) implements CustomPacketPayload
    {
        public static final Type<Request> TYPE = new Type<>(Identifier.parse("nullspace:rescue"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of((b, p) -> b.writeBoolean(p.cancel), b -> new Request(b.readBoolean()));

        public Type<Request> type()
        {
            return TYPE;
        }
    }

    public static String request(ServerPlayer player, boolean cancel)
    {
        var store = WorldStore.get(player.level().getServer());
        String id = player.getUUID().toString();
        if (cancel)
        {
            if (!store.section("rescues").contains(id))
                return "No rescue is pending";
            store.section("rescues").remove(id);
            store.requestSave();
            return "Rescue cancelled";
        }
        if (!player.isAlive())
            return "Respawn before calling rescue";
        if (store.section("rescues").contains(id))
            return "Rescue is already on its way";
        var intent = new CompoundTag();
        intent.putInt("remaining", 60);
        store.section("rescues").put(id, intent);
        store.requestSave();
        com.nullandkale.nullspace.core.operations.Operations.start(player.level().getServer(), RESCUE, id, id);
        return "Rescue takes you to Terra Harbor. You keep what you are carrying. Your ship and its" + " cargo stay here.";
    }

    public static boolean protectedPlayer(ServerPlayer player)
    {
        var until = PROTECTION.existing(player.level().getServer());
        return until != null && until.getOrDefault(player.getUUID(), 0) > player.level().getServer().getTickCount();
    }

    public static void arrive(ServerPlayer player)
    {
        var server = player.level().getServer();
        var at = TerraHarbor.arrival(server);
        var store = WorldStore.get(server);
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(server, "rescue-crew", () ->
        {
            for (var tag : store.ships())
                ((CompoundTag) tag).getListOrEmpty("crew").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(player.getUUID().toString()));
            store.list("targets").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(player.getUUID().toString()));
            // Remove stale crew/arrival anchors before teleport. A retry can only move the same player.
            store.requestSave();
            return null;
        });
        player.stopRiding();
        player.closeContainer();
        player.teleportTo(server.overworld(), at.x, at.y, at.z, Set.of(), 0, 0, true);
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0;
        player.setAirSupply(player.getMaxAirSupply());
        if (!player.isCreative() && !player.isSpectator())
        {
            player.getAbilities().mayfly = false;
            player.getAbilities().flying = false;
            player.onUpdateAbilities();
        }
        PROTECTION.state(server).put(player.getUUID(), server.getTickCount() + 200);
    }

    public static void initialize()
    {
        PayloadTypeRegistry.serverboundPlay().register(Request.TYPE, Request.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Request.TYPE, (packet, context) -> context.server().execute(() -> context.player().sendSystemMessage(Component.literal(request(context.player(), packet.cancel())))));
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(Commands.literal("nullspace").then(Commands.literal("rescue").executes(c ->
        {
            var p = c.getSource().getPlayerOrException();
            p.sendSystemMessage(Component.literal(request(p, false)));
            return 1;
        }).then(Commands.literal("cancel").executes(c ->
        {
            var p = c.getSource().getPlayerOrException();
            p.sendSystemMessage(Component.literal(request(p, true)));
            return 1;
        })))));
        com.nullandkale.nullspace.core.operations.Operations.register(RESCUE);
    }

    /**
     * A rescue to Terra Harbor (docs/design/operations.md): a three-second countdown, kept across reconnects, then the move, which waits for any transfer the
     * player is in. Done when they arrive; failed if it was cancelled or they died. Its subject is the player's id.
     */
    public static final com.nullandkale.nullspace.core.operations.OperationKind<String> RESCUE = new com.nullandkale.nullspace.core.operations.OperationKind<>("rescue", ServerContext.Phase.SESSIONS, Integer.MAX_VALUE)
    {
        @Override
        protected Step step(MinecraftServer server, com.nullandkale.nullspace.core.operations.Operation operation, String id)
        {
            var store = WorldStore.get(server);
            var rescues = store.section("rescues");
            if (!rescues.contains(id))
            {
                operation.failed("cancelled");
                return Step.FINISHED;
            }
            var p = server.getPlayerList().getPlayer(UUID.fromString(id));
            if (p == null)
            {
                // Kept across a reconnect; no other player or inventory is made.
                operation.waiting("the player reconnecting");
                return Step.WAITING;
            }
            if (!p.isAlive())
            {
                rescues.remove(id);
                store.requestSave();
                operation.failed("the player died");
                return Step.FINISHED;
            }
            var intent = rescues.getCompoundOrEmpty(id);
            int remaining = intent.getIntOr("remaining", 0);
            if (remaining > 0)
            {
                intent.putInt("remaining", remaining - 1);
                if (remaining % 20 == 0)
                    p.sendOverlayMessage(Component.literal("Rescue: " + (remaining / 20) + "..."));
                operation.running("counting down");
                return Step.PROGRESSED;
            }
            if (TransferLocks.busy(p))
            {
                // Never split an in-progress boarding or transfer.
                operation.waiting("the player's transfer finishing");
                return Step.WAITING;
            }
            try
            {
                arrive(p);
                rescues.remove(id);
                store.requestSave();
                p.sendSystemMessage(Component.literal("Arrived at Terra Harbor. Your ship and cargo remain where you left them."));
                operation.done("arrived at Terra Harbor");
                return Step.FINISHED;
            }
            catch (RuntimeException error)
            {
                intent.putInt("remaining", 100);
                NullSpace.LOGGER.warn("Rescue arrival delayed for {}: {}", id, error.getMessage());
                operation.waiting("a delayed arrival: " + error.getMessage());
                return Step.WAITING;
            }
        }

        @Override
        protected void restore(MinecraftServer server)
        {
            for (var id : List.copyOf(WorldStore.get(server).section("rescues").keySet()))
                com.nullandkale.nullspace.core.operations.Operations.start(server, this, id, id);
        }
    };

    /** The rescue of a player in progress, if one is. */
    public static java.util.Optional<com.nullandkale.nullspace.core.operations.Operation> rescueOf(MinecraftServer server, java.util.UUID player)
    {
        return com.nullandkale.nullspace.core.operations.Operations.current(server, RESCUE, player.toString());
    }

    private PlayerRescue()
    {
    }
}
