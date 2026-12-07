package com.nullandkale.nullspace.gameplay.rocks;

import java.util.*;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;

/**
 * A Drone Bay's drones as players see them (playtest, December 6: "are they visible when they mine?"). The bay's trips are timers on the server
 * ({@link CargoScoopBlockEntity}); each time they change it sends them to the players near it, and each client draws every drone from its trip alone:
 * leaving through the bay's open side, flying to its rock, a beam while it mines, and flying home. Only a picture: the server never reads it back.
 */
public final class DroneTrips
{
    /** How near the bay a player must be to be sent its trips. */
    public static final double RANGE = 512;

    /** The most trips one update carries: a bay's drones. */
    public static final int MAX = CargoScoopBlockEntity.DRONES;

    /** One drone's trip: the point it flies to (world coordinates), when it left (game time), its flight each way and its time there, in ticks. */
    public record Flight(double x, double y, double z, long start, int out, int work, boolean fetch)
    {}

    /** A bay's trips now, and the side its drones leave through; no trips clears its picture. */
    public record Update(BlockPos bay, Direction side, List<Flight> flights) implements CustomPacketPayload
    {

        public static final Type<Update> TYPE = new Type<>(Identifier.parse("nullspace:drone_trips"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Update> CODEC = StreamCodec.of((b, p) ->
        {
            b.writeBlockPos(p.bay);
            b.writeByte(p.side.ordinal());
            b.writeVarInt(p.flights.size());
            for (var f : p.flights)
            {
                b.writeDouble(f.x);
                b.writeDouble(f.y);
                b.writeDouble(f.z);
                b.writeLong(f.start);
                b.writeVarInt(f.out);
                b.writeVarInt(f.work);
                b.writeBoolean(f.fetch);
            }
        }, b ->
        {
            var bay = b.readBlockPos();
            var side = Direction.values()[Math.floorMod(b.readByte(), 6)];
            int count = b.readVarInt();
            if (count < 0 || count > MAX)
                throw new IllegalArgumentException("Invalid drone trips");
            var flights = new ArrayList<Flight>();
            for (int i = 0; i < count; i++)
                flights.add(new Flight(b.readDouble(), b.readDouble(), b.readDouble(), b.readLong(), b.readVarInt(), b.readVarInt(), b.readBoolean()));
            return new Update(bay, side, List.copyOf(flights));
        });

        @Override
        public Type<Update> type()
        {
            return TYPE;
        }
    }

    public static void initialize()
    {
        PayloadTypeRegistry.clientboundPlay().register(Update.TYPE, Update.CODEC);
    }

    /** Sends a bay's trips to the players in its level within {@link #RANGE}. */
    static void send(ServerLevel level, BlockPos bay, Direction side, List<Flight> flights)
    {
        var update = new Update(bay.immutable(), side, List.copyOf(flights.subList(0, Math.min(MAX, flights.size()))));
        for (var player : level.players())
            if (player.blockPosition().distSqr(bay) <= RANGE * RANGE && ServerPlayNetworking.canSend(player, Update.TYPE))
                ServerPlayNetworking.send(player, update);
    }

    private DroneTrips()
    {
    }
}
