package com.nullandkale.nullspace.gameplay.claims;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.crew.LifeSupport;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorage;
import com.nullandkale.nullspace.gameplay.ownership.ShipTitles;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.travel.RecordJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.trees.GoldenTrees;
import com.nullandkale.nullspace.gameplay.warpcore.WarpCores;
import com.nullandkale.nullspace.model.galaxy.EncounterKind;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.DoorBlock;

/**
 * Claims on player ships, habs and stations (docs/design/crews-and-claims.md#claims). A ship is claimed while claims are on, it has an owner and its heart,
 * the Ship Controller, stands; a hab while it has an owner and its heart, the golden apple tree it was claimed with, lives ({@link HabClaims}); a station
 * while it has an owner and its heart, the lit warp core it was claimed with, burns ({@link StationClaims}). A claim belongs to its owner's crew, so a player who changes crew takes their ships along. The crew build, use and fly it; only the owner
 * stores, recalls, scraps, unclaims or signs the title over. A crew with more power than the claim holds at may raid it: for them it is open. To everyone
 * else it is protected: no breaking, placing, containers or machines, and their explosions break none of its blocks. A public ship lets outsiders open
 * its doors. Destroying the controller, or unclaiming, ends the claim and voids the title; whoever claims it next owns it.
 */
public final class ShipClaims
{
    /** How a player stands with a ship. */
    public enum Access
    {
        /** Not claimed: open to everyone, as every ship is with claims off. */
        OPEN,
        /** The owner's crew, or an operator. */
        CREW,
        /** A crew with more power than the claim holds at. */
        RAIDER,
        /** Everyone else. */
        OUTSIDER
    }

    /** Who primed each TNT that has no igniter of its own: the player who placed the block, else the owner of the claim it was primed in. */
    private static final ServerSystem<Map<UUID, UUID>> PRIMED = ServerSystems.register(ServerSystem.holding("claim-primed-tnt", server -> new HashMap<>()));

    /** Who placed TNT where: a TNT block lit by redstone is its placer's. */
    private static final ServerSystem<Map<String, UUID>> PLACED = ServerSystems.register(ServerSystem.holding("claim-placed-tnt", server -> new HashMap<>()));

    /** A player ship: not a station, a hab or debris. */
    public static boolean ship(CompoundTag s)
    {
        return s != null && !StationAccess.station(s) && !s.getStringOr("kind", "").equals("debris") && !s.getBooleanOr("hab", false);
    }

    /** A hab: a placed hab, a gallery hab or one a player made, whose heart is a golden apple tree. */
    public static boolean hab(CompoundTag s)
    {
        return s != null && s.getBooleanOr("hab", false);
    }

    /**
     * A station that is claimed with a warp core: a player's own, a place the world made or a wreck. Not neutral ground (Sol's station), a hab, or a
     * derelict ship (taken at its core as a ship, {@link com.nullandkale.nullspace.gameplay.ownership.Claims}).
     */
    public static boolean station(CompoundTag s)
    {
        return s != null && StationAccess.station(s) && !hab(s) && !WarpCores.neutral(s) && !EncounterKind.shipSalvage(s.getIntOr("encounterKind", 0));
    }

    /** A place whose claim decides who may build and use it: a player ship, a hab or a station. */
    public static boolean governs(CompoundTag s)
    {
        return ship(s) || hab(s) || station(s);
    }

    /** Where the place's heart is: a ship's Ship Controller, the trunk core of the tree a hab was claimed with, or a station's warp core. */
    static String heartKey(CompoundTag s)
    {
        return ship(s) ? "controller" : "heart";
    }

    /** The heart as its crew hear of it. */
    static String heartName(CompoundTag s)
    {
        return hab(s) ? "golden apple tree" : station(s) ? "warp core" : "Ship Controller";
    }

    /** Whether the place's heart stands. An unloaded one is taken as standing: a claim ends only when the heart is seen gone. A tree that stopped growing still lives. */
    static boolean heart(MinecraftServer server, CompoundTag s)
    {
        var level = WorldStore.level(server, s.getStringOr("dimension", ""));
        if (level == null || !s.contains(heartKey(s)))
            return false;
        var at = WorldStore.pos(s, heartKey(s));
        if (!level.hasChunkAt(at))
            return true;
        var state = level.getBlockState(at);
        if (station(s))
            return WarpCores.lit(state);
        return hab(s) ? GoldenTrees.isTrunk(state.getBlock()) : ModBlocks.navigation(state);
    }

    public static boolean claimed(MinecraftServer server, CompoundTag s)
    {
        return ClaimRules.on(server) && !s.getStringOr("owner", "").isEmpty() && (ship(s) && !ShipTitles.stored(s) || hab(s) || station(s) && s.contains("heart"));
    }

    static UUID owner(CompoundTag s)
    {
        try
        {
            return UUID.fromString(s.getStringOr("owner", ""));
        }
        catch (IllegalArgumentException none)
        {
            return null;
        }
    }

    public static double charge(CompoundTag s)
    {
        return s.getDoubleOr("claimCharge", 1);
    }

    /** The crew's members a claim counts: the owner's crew, or the owner alone in none. */
    static List<UUID> members(MinecraftServer server, CompoundTag s)
    {
        var owner = owner(s);
        if (owner == null)
            return List.of();
        var crew = Crews.of(server, owner);
        return crew == null ? List.of(owner) : Crews.members(server, crew);
    }

    /** What the claim holds at: its crew's power, no more than its charge allows. */
    public static double holds(MinecraftServer server, CompoundTag s)
    {
        var owner = owner(s);
        if (owner == null)
            return 0;
        return ClaimRules.holds(Crews.powerOf(server, owner), members(server, s).size(), charge(s));
    }

    /** The crew a claim belongs to, by name: the owner's crew, or the owner's name in none. */
    public static String crewName(MinecraftServer server, CompoundTag s)
    {
        var owner = owner(s);
        if (owner == null)
            return "";
        var crew = Crews.of(server, owner);
        return crew != null ? crew.getName() : Power.name(server, owner);
    }

    public static Access access(MinecraftServer server, UUID player, boolean operator, CompoundTag s)
    {
        if (!claimed(server, s))
            return Access.OPEN;
        var owner = owner(s);
        if (operator || owner != null && Crews.together(server, owner, player))
            return Access.CREW;
        // A friends' server: every crew is at full power and nothing ever opens.
        if (ClaimRules.fullPower(server))
            return Access.OUTSIDER;
        return ClaimRules.raids(Crews.powerOf(server, player), holds(server, s)) ? Access.RAIDER : Access.OUTSIDER;
    }

    public static Access access(ServerPlayer p, CompoundTag s)
    {
        Power.remember(p);
        return access(p.level().getServer(), p.getUUID(), p.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER), s);
    }

    public static boolean mayEdit(ServerPlayer p, CompoundTag s)
    {
        return access(p, s) != Access.OUTSIDER;
    }

    /** Whether the player may use this block of the ship: anything for its crew and raiders, and the doors of a public ship for anyone. */
    public static boolean mayUse(ServerPlayer p, CompoundTag s, BlockPos at)
    {
        if (access(p, s) != Access.OUTSIDER)
            return true;
        return s.getStringOr("access", "private").equals("public") && p.level().getBlockState(at).getBlock() instanceof DoorBlock;
    }

    /** The claim line of a controller's header, for this reader: who holds it and at what, then after " | " the reader's crew and whether it could raid or claim it. */
    public static String header(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server) || !governs(s))
            return "";
        double mine = Crews.powerOf(server, p.getUUID());
        if (!claimed(server, s))
            return "Unclaimed: open to everyone" + (ShipTitles.stored(s) ? "" : " | Your crew: " + ClaimRules.shown(mine) + ". You can claim this");
        double holds = holds(server, s);
        String line = "Claimed by " + crewName(server, s) + ": holds at " + ClaimRules.shown(holds) + " (charge " + Math.round(charge(s) * 100) + "%)";
        var access = access(p, s);
        if (access == Access.RAIDER)
            line += " | Your crew: " + ClaimRules.shown(mine) + ". You can raid it";
        else if (access == Access.OUTSIDER)
            line += " | Your crew: " + ClaimRules.shown(mine);
        return line;
    }

    /** Why the player cannot claim this ship now, or "" when they can. */
    public static String claimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return "Claims are for multiplayer: open this world to LAN to use them";
        if (!ship(s))
            return "Only ships can be claimed here";
        if (claimed(server, s))
            return ShipTitles.owner(p, s) ? "You own this ship" : "Already claimed by " + crewName(server, s);
        if (ShipTitles.stored(s))
            return "This ship is stored";
        if (!heart(server, s))
            return "Its Ship Controller is destroyed: place one aboard first";
        if (TransferLocks.busy(p) || TransferLocks.busy(server, s) || ShipStorage.active(server, s.getStringOr("id", "")))
            return "Wait until travel and docking have finished";
        if (!p.level().dimension().identifier().toString().equals(s.getStringOr("dimension", "")) || !WorldStore.bounds(s).box().inflate(1).contains(p.position()))
            return "Step aboard to claim this ship";
        return "";
    }

    /** Why the player cannot unclaim this ship now, or "" when they can. */
    public static String unclaimReason(ServerPlayer p, CompoundTag s)
    {
        var server = p.level().getServer();
        if (!ClaimRules.on(server))
            return "Claims are for multiplayer: open this world to LAN to use them";
        if (!claimed(server, s))
            return "This ship is not claimed";
        if (!ShipTitles.owner(p, s))
            return "Only its owner can unclaim it";
        if (TransferLocks.busy(p) || TransferLocks.busy(server, s) || ShipStorage.active(server, s.getStringOr("id", "")))
            return "Wait until travel and docking have finished";
        return "";
    }

    /** Claims the ship for the player's crew: they own it and carry its new title. */
    public static String claim(ServerPlayer p, CompoundTag s)
    {
        String reason = claimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        var server = p.level().getServer();
        var crew = Crews.ensure(server, p);
        return RecordJournal.run(server, "claim-ship", () ->
        {
            s.putString("owner", p.getUUID().toString());
            var users = new CompoundTag();
            users.putBoolean(p.getUUID().toString(), true);
            s.put("recallUsers", users);
            s.putString("access", "private");
            s.putDouble("claimCharge", 1);
            s.remove("unclaimed");
            s.remove("titleSigned");
            // A claimer standing aboard is its crew now, with no other ship to go back to (as claiming a derelict).
            if (p.level().dimension().identifier().toString().equals(s.getStringOr("dimension", "")) && WorldStore.bounds(s).box().inflate(1).contains(p.position()))
                LifeSupport.joinCrew(WorldStore.get(server), p, s);
            ShipTitles.ensureHeld(p, s);
            WorldStore.get(server).requestSave();
            return "You claimed " + s.getStringOr("home", "this ship") + " for " + crew.getName() + ". Its title is in your inventory";
        });
    }

    public static String unclaim(ServerPlayer p, CompoundTag s)
    {
        String reason = unclaimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        end(p.level().getServer(), s, p.getPlainTextName() + " unclaimed " + s.getStringOr("home", "a ship") + ". It is open to everyone and its title is void");
        return "Unclaimed. " + s.getStringOr("home", "This ship") + " is open to everyone; its title is void";
    }

    /** Ends a claim: no owner, a void title (a ship's), no heart (a hab's or a station's), open to everyone until someone claims it. Its crew hear why. */
    public static void end(MinecraftServer server, CompoundTag s, String why)
    {
        var members = members(server, s);
        RecordJournal.run(server, "end-claim", () ->
        {
            s.putString("owner", "");
            s.put("recallUsers", new CompoundTag());
            s.putInt("titleAuth", s.getIntOr("titleAuth", 0) + 1);
            s.remove("titleSigned");
            s.putString("access", "public");
            s.putBoolean("unclaimed", true);
            s.remove("claimCharge");
            s.remove("heart");
            WorldStore.get(server).requestSave();
            return null;
        });
        for (var id : members)
        {
            var member = server.getPlayerList().getPlayer(id);
            if (member != null)
                member.sendSystemMessage(Component.literal(why));
        }
    }

    /**
     * Whether a pilot may become a ship's owner by flying it, as a player-built ship is claimed. A ship whose claim ended is claimed with the Claim button
     * only, so the first stranger at its helm does not own it.
     */
    public static boolean takesOwnerByFlying(MinecraftServer server, CompoundTag s)
    {
        return !(ClaimRules.on(server) && s.getBooleanOr("unclaimed", false));
    }

    /** {@code hours} of every claim's charge: it fills with a member of its crew aboard and online, and runs down without. */
    static void advance(MinecraftServer server, double hours)
    {
        for (var tag : List.copyOf(WorldStore.get(server).ships()))
            if (claimed(server, (CompoundTag) tag))
                advance(server, (CompoundTag) tag, hours);
    }

    /** {@code hours} of one claim: it ends when its heart is seen gone, else its charge moves. An online owner in no crew gets a crew of one. */
    static void advance(MinecraftServer server, CompoundTag s, double hours)
    {
        if (!heart(server, s))
        {
            end(server, s, ended(s, " is gone"));
            return;
        }
        boolean tended = false;
        var bounds = WorldStore.bounds(s).box().inflate(1);
        for (var id : members(server, s))
        {
            var member = server.getPlayerList().getPlayer(id);
            if (member != null && member.level().dimension().identifier().toString().equals(s.getStringOr("dimension", "")) && bounds.contains(member.position()))
                tended = true;
        }
        s.putDouble("claimCharge", ClaimRules.charge(charge(s), hours, tended));
        var owner = server.getPlayerList().getPlayer(owner(s));
        if (owner != null)
            Crews.ensure(server, owner);
    }

    /** The player a primed TNT is charged to, or null: for the tests. */
    static UUID primedBy(MinecraftServer server, UUID tnt)
    {
        return PRIMED.state(server).get(tnt);
    }

    /** The player an explosion is charged to: its igniter, or whoever placed or primed the TNT that made it. Null for a mob's or nobody's. */
    static UUID attacker(ServerExplosion explosion)
    {
        var indirect = explosion.getIndirectSourceEntity();
        if (indirect instanceof ServerPlayer p)
            return p.getUUID();
        if (indirect != null)
            return null;
        var direct = explosion.getDirectSourceEntity();
        return direct == null ? null : PRIMED.state(explosion.level().getServer()).get(direct.getUUID());
    }

    /**
     * Takes out of an explosion the blocks of claims it may not break: everything claimed, for a mob's explosion or an outsider's; nothing, for its crew or
     * a crew raiding it. An explosion with no source at all is the world's own (a crash landing, a bed) and breaks what it breaks. A blast that takes a
     * claim's controller ends that claim.
     */
    public static void filter(ServerExplosion explosion, List<BlockPos> blocks)
    {
        var level = explosion.level();
        var server = level.getServer();
        if (blocks.isEmpty() || explosion.getDirectSourceEntity() == null && explosion.getIndirectSourceEntity() == null)
            return;
        var store = WorldStore.get(server);
        // Neutral ground breaks for nobody's explosion, with claims on or off.
        blocks.removeIf(pos -> WarpCores.neutral(store.at(level, pos)));
        if (!ClaimRules.on(server) || blocks.isEmpty())
            return;
        var attacker = attacker(explosion);
        var verdicts = new HashMap<String, Boolean>();
        var ended = new HashMap<String, CompoundTag>();
        blocks.removeIf(pos ->
        {
            var s = store.at(level, pos);
            if (s == null || !claimed(server, s))
                return false;
            boolean allowed = verdicts.computeIfAbsent(s.getStringOr("id", ""), id -> attacker != null && access(server, attacker, false, s) != Access.OUTSIDER);
            if (allowed && s.contains(heartKey(s)) && pos.equals(WorldStore.pos(s, heartKey(s))))
                ended.put(s.getStringOr("id", ""), s);
            return !allowed;
        });
        for (var s : ended.values())
            end(server, s, ended(s, " was blown up"));
    }

    /** What a claim's crew hear when its heart goes: "Kestrel's Ship Controller was blown up. The claim has ended and its title is void". */
    static String ended(CompoundTag s, String how)
    {
        String place = hab(s) ? "hab" : station(s) ? "station" : "ship";
        return s.getStringOr("home", "Your " + place) + "'s " + heartName(s) + how + ". The claim has ended" + (ship(s) ? " and its title is void" : " and the " + place + " is open to everyone");
    }

    private static String placedKey(ServerLevel level, BlockPos pos)
    {
        return level.dimension().identifier() + "/" + pos.asLong();
    }

    /** Charges a TNT with no igniter to whoever placed its block, or to the owner of the claim it was primed in. */
    public static void primed(PrimedTnt tnt, ServerLevel level)
    {
        if (!ClaimRules.on(level.getServer()))
            return;
        var server = level.getServer();
        var at = BlockPos.containing(tnt.position());
        UUID by = PLACED.state(server).remove(placedKey(level, at));
        if (by == null)
        {
            var s = WorldStore.get(server).at(level, at);
            if (s != null && claimed(server, s))
                by = owner(s);
        }
        if (by != null)
            PRIMED.state(server).put(tnt.getUUID(), by);
    }

    public static void initialize()
    {
        PlayerBlockBreakEvents.AFTER.register((world, player, pos, state, be) ->
        {
            if (!(world instanceof ServerLevel level) || !ModBlocks.navigation(state) && !GoldenTrees.isTrunk(state.getBlock()) && !state.is(WarpCores.WARP_CORE))
                return;
            var s = WorldStore.get(level.getServer()).at(level, pos);
            if (s != null && claimed(level.getServer(), s) && s.contains(heartKey(s)) && pos.equals(WorldStore.pos(s, heartKey(s))))
                end(level.getServer(), s, ended(s, (hab(s) ? " was cut down by " : station(s) ? " was taken out by " : " was destroyed by ") + player.getPlainTextName()));
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) ->
        {
            if (world instanceof ServerLevel level && player instanceof ServerPlayer && player.getItemInHand(hand).is(Items.TNT) && ClaimRules.on(level.getServer()))
            {
                var clicked = hit.getBlockPos();
                var at = level.getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(hit.getDirection());
                PLACED.state(level.getServer()).put(placedKey(level, at), player.getUUID());
            }
            return InteractionResult.PASS;
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) ->
        {
            if (entity instanceof PrimedTnt)
                PRIMED.state(level.getServer()).remove(entity.getUUID());
        });
    }

    private ShipClaims()
    {
    }
}
