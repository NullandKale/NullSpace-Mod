package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.RecordJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination;
import com.nullandkale.nullspace.worldgen.encounters.SiteDefences;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Claiming a station at its Station Core (docs/design/warp-core.md#claims). A station is claimed with a lit warp core, its heart, and its power running;
 * claiming stands its security down, as taking a hab does. A player's own station is claimed for them from the moment it is deployed. The claim ends when
 * its warp core is broken out, burns out or is blown up ({@link ShipClaims}). Claims are for multiplayer: with them off, a station is open to whoever is in
 * the world, as a ship is.
 */
public final class StationClaims
{
    /** The warp core to be the station's heart: the one its claim has while it burns, else the first lit core its systems found. Null with none. */
    static BlockPos core(ServerLevel level, CompoundTag s)
    {
        return WarpCores.heart(level, s);
    }

    /** Why the player cannot claim this station now, or "" when they can. */
    public static String claimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return "Claims are for multiplayer: open this world to LAN to use them";
        if (WarpCores.neutral(s))
            return "This station is neutral ground: nobody can claim it";
        if (!ShipClaims.station(s))
            return "Only a station is claimed at its Station Core";
        if (ShipClaims.claimed(server, s))
            return s.getStringOr("owner", "").equals(p.getUUID().toString()) ? "You hold this station" : "Already claimed by " + ShipClaims.crewName(server, s);
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        if (level == null || core(level, s) == null)
            return "A station is claimed with a lit warp core: relight its core with a nether star, or place a lit one";
        if (!ShipSystems.enabled(s) || ShipSystems.power(level, s, PowerBus.System.CONTROLS) < 1)
            return "Its power is off: put fuel in one of the station's generators first";
        if (!StationAccess.ready(s) || TransferLocks.busy(p) || TransferLocks.busy(server, s))
            return "Wait until construction, travel and docking have finished";
        if (!p.level().dimension().identifier().toString().equals(s.getStringOr("dimension", "")) || !WorldStore.bounds(s).box().inflate(1).contains(p.position()))
            return "Go into the station to claim it";
        return "";
    }

    /** Why the player cannot unclaim this station now, or "" when they can. */
    public static String unclaimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return "Claims are for multiplayer: open this world to LAN to use them";
        if (!ShipClaims.claimed(server, s))
            return "This station is not claimed";
        if (!s.getStringOr("owner", "").equals(p.getUUID().toString()))
            return "Only its owner can unclaim it";
        return "";
    }

    /** Claims the station for the player's crew: its lit core is its heart, and its security answers to them. */
    public static String claim(ServerPlayer p, CompoundTag s)
    {
        String reason = claimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        var server = p.level().getServer();
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        var heart = core(level, s);
        var crew = Crews.ensure(server, p);
        int doors = RecordJournal.run(server, "claim-station", () ->
        {
            hold(server, s, p, heart);
            int unlocked = SiteDefences.standDown(level, s);
            WorldStore.get(server).requestSave();
            return unlocked;
        });
        String name = s.getStringOr("home", "The station");
        String security = SiteDefences.guarded(s) || doors > 0 ? ": its security turrets stand down" + (doors > 0 ? " and " + doors + (doors == 1 ? " door unlocks" : " doors unlock") : "") : "";
        return "You claimed " + name + " for " + crew.getName() + security + ". Taking out its warp core ends the claim";
    }

    /** Makes the player the station's owner with this core as its heart. A player's own station is held this way from its deployment. */
    public static void hold(MinecraftServer server, CompoundTag s, ServerPlayer p, BlockPos heart)
    {
        s.putString("owner", p.getUUID().toString());
        s.putLong("heart", heart.asLong());
        s.putString("access", "private");
        s.putDouble("claimCharge", 1);
        s.remove("unclaimed");
        s.remove("builders");
        s.remove("builderNames");
    }

    public static String unclaim(ServerPlayer p, CompoundTag s)
    {
        String reason = unclaimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        String name = s.getStringOr("home", "The station");
        ShipClaims.end(p.level().getServer(), s, p.getPlainTextName() + " unclaimed " + name + ". It is open to everyone");
        return "Unclaimed. " + name + " is open to everyone";
    }

    /**
     * The Systems page's claim row for this reader ({@code claim}): who holds the station and which button the page shows. Its state is CLAIM (the button,
     * enabled when the detail, why not, is empty), UNCLAIM, or NONE.
     */
    public static Destination row(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (WarpCores.neutral(s))
            return new Destination("claim", "Neutral ground: open to everyone, claimed by nobody", "NONE", "");
        if (!ClaimRules.on(server))
            return new Destination("claim", "Claims are for multiplayer: this station is open to everyone in the world", "NONE", "");
        if (ShipClaims.claimed(server, s))
            return new Destination("claim", clip(ShipClaims.header(p, s)), s.getStringOr("owner", "").equals(p.getUUID().toString()) ? "UNCLAIM" : "NONE", "");
        return new Destination("claim", clip(ShipClaims.header(p, s)), "CLAIM", clip(claimReason(p, s)));
    }

    private static String clip(String text)
    {
        return text.length() > 160 ? text.substring(0, 160) : text;
    }

    private StationClaims()
    {
    }
}
