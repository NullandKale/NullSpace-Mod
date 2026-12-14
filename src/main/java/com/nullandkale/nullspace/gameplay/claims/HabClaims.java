package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.RecordJournal;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination;
import com.nullandkale.nullspace.worldgen.encounters.SiteDefences;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

/**
 * Taking a hab at its Station Core (docs/design/crews-and-claims.md#hearts). A hab is taken with a living golden apple tree, its heart, and its power
 * running; taking it secures it, so its security turrets stand down and its locked doors open. With claims on (multiplayer) that is a claim for the
 * player's crew, which ends when the tree is cut down or blown up ({@link ShipClaims}); with claims off the hab is simply the player's.
 */
public final class HabClaims
{
    /** The tree to be the hab's heart: the one its claim has while it lives, else the first its systems found. Null with none. */
    static BlockPos tree(ServerLevel level, CompoundTag s)
    {
        if (s.contains("heart") && ShipClaims.heart(level.getServer(), s))
            return WorldStore.pos(s, "heart");
        var trees = ShipSystems.trees(level, s);
        return trees.isEmpty() ? null : trees.getFirst();
    }

    /** True when this player took the hab with claims off: it is theirs and its security answers to them. */
    static boolean taken(ServerPlayer p, CompoundTag s)
    {
        return s.getStringOr("owner", "").equals(p.getUUID().toString()) && !SiteDefences.guarded(s);
    }

    /** Why the player cannot take this hab now, or "" when they can. */
    public static String claimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        boolean on = ClaimRules.on(server);
        if (!ShipClaims.hab(s))
            return "Only a hab is taken at its Station Core";
        if (on && ShipClaims.claimed(server, s))
            return s.getStringOr("owner", "").equals(p.getUUID().toString()) ? "You hold this hab" : "Already claimed by " + ShipClaims.crewName(server, s);
        if (!on && taken(p, s))
            return "This hab is yours";
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        if (level == null || tree(level, s) == null)
            return "A hab is taken with a living golden apple tree: plant a golden apple sapling where the hab holds air";
        if (!ShipSystems.enabled(s) || ShipSystems.power(level, s, PowerBus.System.CONTROLS) < 1)
            return "Its power is off: put fuel in one of the hab's generators first";
        if (!p.level().dimension().identifier().toString().equals(s.getStringOr("dimension", "")) || !WorldStore.bounds(s).box().inflate(1).contains(p.position()))
            return "Go into the hab to take it";
        return "";
    }

    /** Why the player cannot unclaim this hab now, or "" when they can. */
    public static String unclaimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return "Claims are for multiplayer: open this world to LAN to use them";
        if (!ShipClaims.claimed(server, s))
            return "This hab is not claimed";
        if (!s.getStringOr("owner", "").equals(p.getUUID().toString()))
            return "Only its owner can unclaim it";
        return "";
    }

    /** Takes the hab for the player (and their crew, with claims on): its tree is its heart, and its security answers to them. */
    public static String claim(ServerPlayer p, CompoundTag s)
    {
        String reason = claimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        var server = p.level().getServer();
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        boolean on = ClaimRules.on(server);
        var heart = tree(level, s);
        var crew = on ? Crews.ensure(server, p) : null;
        int doors = RecordJournal.run(server, "claim-hab", () ->
        {
            s.putString("owner", p.getUUID().toString());
            s.putLong("heart", heart.asLong());
            s.putBoolean("salvage", false);
            s.remove("unclaimed");
            if (on)
            {
                s.putString("access", "private");
                s.putDouble("claimCharge", 1);
            }
            int unlocked = SiteDefences.standDown(level, s);
            WorldStore.get(server).requestSave();
            return unlocked;
        });
        String name = s.getStringOr("home", "The hab");
        String security = "its security turrets stand down" + (doors > 0 ? " and " + doors + (doors == 1 ? " door unlocks" : " doors unlock") : "");
        return crew != null ? "You claimed " + name + " for " + crew.getName() + ": " + security + ". Cutting down its tree ends the claim" : name + " is yours: " + security;
    }

    public static String unclaim(ServerPlayer p, CompoundTag s)
    {
        String reason = unclaimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        String name = s.getStringOr("home", "The hab");
        ShipClaims.end(p.level().getServer(), s, p.getPlainTextName() + " unclaimed " + name + ". It is open to everyone");
        return "Unclaimed. " + name + " is open to everyone";
    }

    /**
     * The Systems page's claim row for this reader ({@code claim}): what the page says of who holds the hab, and which button it shows. Its state is CLAIM or
     * TAKE (the button, enabled when the detail, why not, is empty), UNCLAIM, or NONE.
     */
    public static Destination row(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        boolean on = ClaimRules.on(server);
        if (on && ShipClaims.claimed(server, s))
            return new Destination("claim", clip(ShipClaims.header(p, s)), s.getStringOr("owner", "").equals(p.getUUID().toString()) ? "UNCLAIM" : "NONE", "");
        if (!on && taken(p, s))
            return new Destination("claim", "This hab is yours: its security answers to you", "NONE", "");
        String name = on ? ShipClaims.header(p, s) : "Take control here and the hab is yours: its security turrets stand down";
        return new Destination("claim", clip(name), on ? "CLAIM" : "TAKE", clip(claimReason(p, s)));
    }

    private static String clip(String text)
    {
        return text.length() > 160 ? text.substring(0, 160) : text;
    }

    private HabClaims()
    {
    }
}
