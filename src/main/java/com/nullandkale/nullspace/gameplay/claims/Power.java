package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Every player's power (docs/design/crews-and-claims.md#power), kept in the world's records by player id with the name they last joined under, so a crew's
 * offline members count at their decayed power. Once a minute while the server runs, a player online gains and one offline loses ({@link ClaimRules}),
 * and the claims' charge moves with it ({@link ShipClaims#advance}). A new player starts with none: power comes from playing.
 */
public final class Power
{
    /** A minute of server ticks: how often power and charge move. */
    static final int STEP = 1200;

    /** Its place in the server's life: the minute's step of power and charge. */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.ticking("crew-power", ServerContext.Phase.SURVIVAL, Power::step).every(STEP);

    private static CompoundTag records(MinecraftServer server)
    {
        return WorldStore.get(server).section("crewPower");
    }

    private static CompoundTag record(MinecraftServer server, UUID id)
    {
        var all = records(server);
        if (!all.contains(id.toString()))
            all.put(id.toString(), new CompoundTag());
        return all.getCompoundOrEmpty(id.toString());
    }

    /** A player's power now: full on a friends' server. */
    public static double of(MinecraftServer server, UUID id)
    {
        if (ClaimRules.fullPower(server))
            return ClaimRules.MAX;
        return records(server).getCompoundOrEmpty(id.toString()).getDoubleOr("power", 0);
    }

    /** Sets a player's power, for the tests and operators. */
    public static void set(MinecraftServer server, UUID id, double power)
    {
        record(server, id).putDouble("power", Math.max(0, Math.min(ClaimRules.MAX, power)));
        WorldStore.get(server).requestSave();
    }

    /** The name a player last joined under, or "" for one never seen. */
    public static String name(MinecraftServer server, UUID id)
    {
        var online = server.getPlayerList().getPlayer(id);
        return online != null ? online.getScoreboardName() : records(server).getCompoundOrEmpty(id.toString()).getStringOr("name", "");
    }

    /** Every player the records know, by the name they last joined under (the scoreboard keeps team members by name). */
    public static Map<String, UUID> byName(MinecraftServer server)
    {
        var out = new HashMap<String, UUID>();
        var all = records(server);
        for (var key : all.keySet())
            out.put(all.getCompoundOrEmpty(key).getStringOr("name", ""), UUID.fromString(key));
        for (var p : server.getPlayerList().getPlayers())
            out.put(p.getScoreboardName(), p.getUUID());
        return out;
    }

    /** Remembers a player and their name, as they join (a test's mock player is remembered when it first acts). */
    public static void remember(ServerPlayer player)
    {
        var record = record(player.level().getServer(), player.getUUID());
        if (!record.getStringOr("name", "").equals(player.getScoreboardName()))
        {
            record.putString("name", player.getScoreboardName());
            WorldStore.get(player.level().getServer()).requestSave();
        }
    }

    /** A minute's change, or {@code hours} of it for the tests: power for everyone the records know, then the claims' charge. */
    public static void advance(MinecraftServer server, double hours)
    {
        for (var p : server.getPlayerList().getPlayers())
            remember(p);
        var all = records(server);
        for (var key : all.keySet())
        {
            var record = all.getCompoundOrEmpty(key);
            double power = record.getDoubleOr("power", 0);
            boolean online = server.getPlayerList().getPlayer(UUID.fromString(key)) != null;
            record.putDouble("power", online ? ClaimRules.online(power, hours) : ClaimRules.offline(power, hours));
        }
        ShipClaims.advance(server, hours);
        WorldStore.get(server).requestSave();
    }

    private static void step(MinecraftServer server)
    {
        if (ClaimRules.on(server))
            advance(server, STEP / ClaimRules.HOUR);
    }

    public static void initialize()
    {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> remember(handler.getPlayer()));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damage) ->
        {
            if (entity instanceof ServerPlayer p && ClaimRules.on(p.level().getServer()))
            {
                var server = p.level().getServer();
                remember(p);
                var record = record(server, p.getUUID());
                record.putDouble("power", ClaimRules.died(record.getDoubleOr("power", 0)));
                WorldStore.get(server).requestSave();
            }
        });
    }

    private Power()
    {
    }
}
