package com.nullandkale.nullspace.gameplay.ownership;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;

/**
 * Taking over a derelict ship (docs/design/warp-core.md#derelict-ships): an unclaimed salvage vessel becomes the claimant's ship at its Station Core, once
 * its power runs. Its identity, blocks and depleted supplies are kept, so its generation site never produces a fresh copy; claiming refills no fuel, hull or
 * cargo. A derelict whose core is destroyed is taken with a Ship Controller placed aboard ({@link #claimWreck}).
 */
public final class Claims
{
    /** An unowned, found salvage vessel. */
    public static boolean derelict(CompoundTag s)
    {
        return s != null && StationAccess.station(s) && s.getBooleanOr("salvage", false) && com.nullandkale.nullspace.model.galaxy.EncounterKind.shipSalvage(s.getIntOr("encounterKind", 0)) && s.getStringOr("owner", "").isEmpty() && StationAccess.ready(s);
    }

    public static boolean claimable(net.minecraft.server.MinecraftServer server, CompoundTag s)
    {
        return derelict(s);
    }

    /** Why the player cannot take this derelict now, or "" when they can. */
    public static String claimReason(ServerPlayer p, CompoundTag s)
    {
        if (!derelict(s))
            return "This vessel is not an unclaimed derelict";
        String name = s.getStringOr("home", "This vessel");
        var level = p.level();
        if (TransferLocks.busy(p) || TransferLocks.busy(level.getServer(), s))
            return "Wait until travel and docking have finished";
        if (!level.dimension().identifier().toString().equals(s.getStringOr("dimension", "")) || !WorldStore.bounds(s).box().inflate(1).contains(p.position()))
            return "Step aboard " + name + " to claim it";
        if (!level.getBlockState(WorldStore.pos(s, "controller")).is(ModBlocks.STATION_CORE))
            return name + " is damaged: its controller is destroyed. Place a Ship Controller aboard and open it to claim the wreck";
        if (!com.nullandkale.nullspace.gameplay.systems.ShipSystems.enabled(s) || com.nullandkale.nullspace.gameplay.systems.ShipSystems.power(level, s, com.nullandkale.nullspace.model.power.PowerBus.System.CONTROLS) < 1)
            return "Its power is off: put fuel in one of its generators first";
        return "";
    }

    /** The Systems page's claim row of a derelict: CLAIM, enabled when the detail (why not) is empty. */
    public static com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination row(ServerPlayer p, CompoundTag s)
    {
        String reason = claimReason(p, s);
        return new com.nullandkale.nullspace.ui.terminal.TerminalPackets.Destination("claim", "A derelict ship: claim it and it is yours to fly", "CLAIM", reason.length() > 160 ? reason.substring(0, 160) : reason);
    }

    public static String claim(ServerPlayer p, CompoundTag s)
    {
        String reason = claimReason(p, s);
        if (!reason.isEmpty())
            return reason;
        String name = s.getStringOr("home", "This vessel");
        var level = p.level();
        var controller = WorldStore.pos(s, "controller");
        var state = level.getBlockState(controller);
        // Take command: the derelict's core becomes an ordinary ship controller facing the same way.
        var job = com.nullandkale.nullspace.gameplay.travel.BuildJournal.begin(level, "claim-derelict", java.util.List.of(s.getStringOr("id", "")), java.util.List.of(controller));
        try
        {
            String result = job.step(() ->
            {
                level.setBlock(controller, ModBlocks.COMPUTER.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, state.getValue(HorizontalDirectionalBlock.FACING)), 3);
                var claimed = take(p, s, name);
                com.nullandkale.nullspace.gameplay.ship.ShipIntegrity.stamp(level, controller, s.getStringOr("id", ""));
                return claimed;
            });
            // Hand control over only after the new ownership and core are durable and unlocked.
            job.commitNow();
            return result;
        }
        catch (RuntimeException | Error failure)
        {
            job.abort();
            throw failure;
        }
    }

    /** An unclaimed derelict whose controller has been destroyed. */
    public static boolean damaged(net.minecraft.server.level.ServerLevel level, CompoundTag s)
    {
        return claimable(level.getServer(), s) && level.hasChunkAt(WorldStore.pos(s, "controller")) && !level.getBlockState(WorldStore.pos(s, "controller")).is(ModBlocks.STATION_CORE);
    }

    /**
     * Claim wreck: a Ship Controller the player placed aboard a damaged derelict becomes its
     * controller, and the vessel becomes theirs as with an ordinary claim.
     */
    public static String claimWreck(ServerPlayer p, CompoundTag s, net.minecraft.core.BlockPos at)
    {
        if (!damaged(p.level(), s))
            return "";
        String name = s.getStringOr("home", "This vessel");
        if (TransferLocks.busy(p) || TransferLocks.busy(p.level().getServer(), s))
            return "Wait until travel and docking have finished";
        if (!WorldStore.bounds(s).contains(at) || !p.level().getBlockState(at).is(ModBlocks.COMPUTER))
            return "";
        if (!WorldStore.bounds(s).box().inflate(1).contains(p.position()))
            return "Step aboard " + name + " to claim the wreck";
        return com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(p.level().getServer(), "claim-wreck", () ->
        {
            s.putLong("controller", at.asLong());
            return take(p, s, name);
        });
    }

    private static String take(ServerPlayer p, CompoundTag s, String name)
    {
        var server = p.level().getServer();
        s.putString("kind", "ship");
        s.putString("owner", p.getUUID().toString());
        var users = new CompoundTag();
        users.putBoolean(p.getUUID().toString(), true);
        s.put("recallUsers", users);
        s.putString("access", "private");
        s.putBoolean("claimed", true);
        ShipTitles.ensureHeld(p, s);
        WorldStore.get(server).requestSave();
        return "You claimed " + name + ". Its title is in your inventory; fuel, cargo and damage are unchanged. Your previous ship stays where you left it. Return through the dock to use it, or recover either ship from a surface Pad Computer's My ships list.";
    }

    private Claims()
    {
    }
}
