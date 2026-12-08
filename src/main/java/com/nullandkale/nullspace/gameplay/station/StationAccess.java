package com.nullandkale.nullspace.gameplay.station;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.claims.ShipClaims;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipDoors;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;

import java.util.*;

import net.fabricmc.fabric.api.event.player.*;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;

/** Who may use, build on or visit a station, and the doors visitors may open. */
public final class StationAccess
{

    public static boolean station(CompoundTag s)
    {
        return s != null && s.getStringOr("kind", "").equals("station");
    }

    public static boolean ready(CompoundTag s)
    {
        return !s.contains("stationBuild");
    }

    /**
     * Whether a station build is under way anywhere: one that is placing blocks. An unpaid build waits for its owner and places nothing (StationBuilds skips
     * it), so it must not hold up the rest of the server; one left unpaid would otherwise stop new signals for everyone until the next restart.
     */
    public static boolean building(MinecraftServer server)
    {
        return WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).anyMatch(s -> s.contains("stationBuild") && s.getBooleanOr("buildPaid", true));
    }

    /**
     * Whether the world itself is building a place (a signal's site or an orbital place) that is placing blocks: the world builds one at a time. A player's
     * own construction does not count; it made every other player's signal wait at contact for as long as it took (a journey stood still for 17 minutes).
     */
    public static boolean worldBuilding(MinecraftServer server)
    {
        return WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).anyMatch(s -> s.contains("stationBuild") && s.getBooleanOr("buildPaid", true) && s.getBooleanOr("worldGenerated", false));
    }

    /** Aggregate status for administrative maintenance, never a lock on unrelated player ships. */
    public static boolean exclusiveConstruction(MinecraftServer server)
    {
        return WorldStore.get(server).ships().stream().map(t -> (CompoundTag) t).anyMatch(s -> s.contains("stationBuild") && !s.getBooleanOr("worldGenerated", false));
    }

    public static boolean buildingAt(ServerLevel level, BlockPos at)
    {
        if (StationService.PLACING.get())
            return false;
        var s = WorldStore.get(level.getServer()).at(level, at);
        return s != null && !ready(s);
    }

    public static boolean owner(ServerPlayer p, CompoundTag s)
    {
        return s.getStringOr("owner", "").equals(p.getUUID().toString()) || p.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
    }

    public static boolean builder(ServerPlayer p, CompoundTag s)
    {
        return !station(s) || owner(p, s) || s.getCompoundOrEmpty("builders").getBooleanOr(p.getUUID().toString(), false);
    }

    public static boolean allowed(ServerPlayer p, CompoundTag s)
    {
        return !station(s) || s.getStringOr("access", "private").equals("public") || builder(p, s);
    }

    public static boolean returningVisitor(ServerPlayer p, CompoundTag s)
    {
        return s.getListOrEmpty("crew").stream().map(t -> (CompoundTag) t).anyMatch(m -> m.getStringOr("id", "").equals(p.getUUID().toString()) && !m.getStringOr("returnShip", "").isEmpty());
    }

    public static void requireBuilder(ServerPlayer p, CompoundTag s)
    {
        if (!builder(p, s))
            throw new IllegalArgumentException("Station building is restricted to its owner and invited builders");
    }

    /**
     * Nobody's station: a derelict, or a place the world generated that no player owns, such as a station orbiting a planet. Anyone may open, use, break
     * and build in it. Orbital stations were protected like a player's station, so a visitor found every chest, machine and block refused (0.9.0).
     */
    public static boolean unowned(CompoundTag s)
    {
        return s.getBooleanOr("salvage", false) || s.getBooleanOr("worldGenerated", false) && s.getStringOr("owner", "").isEmpty();
    }

    /** Whether the player may break and place here. A player ship or a hab is its claim's to decide ({@link ShipClaims}). */
    public static boolean mayEdit(ServerPlayer p, BlockPos at)
    {
        var s = WorldStore.get(p.level().getServer()).at(p.level(), at);
        if (ShipClaims.governs(s))
            return ShipClaims.mayEdit(p, s);
        return s == null || (!station(s) || builder(p, s) || unowned(s)) && ready(s);
    }

    public static boolean mayUse(ServerPlayer p, BlockPos at)
    {
        var s = WorldStore.get(p.level().getServer()).at(p.level(), at);
        if (ShipClaims.governs(s))
            return ShipClaims.mayUse(p, s, at);
        if (!station(s))
            return true;
        if (!ready(s))
            return false;
        if (unowned(s))
            return true;
        var state = p.level().getBlockState(at);
        if (!builder(p, s) && (allowed(p, s) || returningVisitor(p, s)) && state.getBlock() instanceof DoorBlock)
        {
            var door = state.getValue(DoorBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER ? at.below() : at;
            if (p.level().getBlockState(door.below()).is(ModBlocks.DOCKING_BASE))
                return true;
            return ShipDoors.framed(p.level(), door);
        }
        return builder(p, s) || (allowed(p, s) || returningVisitor(p, s)) && (state.is(ModBlocks.DOCKING_BASE) || state.is(ModBlocks.STATION_CORE) || state.is(Blocks.CRAFTING_TABLE) || state.is(Blocks.STONECUTTER));
    }

    /** Whether the player may hit this entity here: players aboard a ship are PvP's to decide, not its claim's; anything else is as editing. */
    public static boolean mayAttack(ServerPlayer p, net.minecraft.world.entity.Entity entity)
    {
        if (entity instanceof net.minecraft.world.entity.player.Player && ShipClaims.governs(WorldStore.get(p.level().getServer()).at(p.level(), entity.blockPosition())))
            return true;
        return mayEdit(p, entity.blockPosition());
    }

    /** Tells a player refused by a ship's claim why, above the hotbar: who holds it and at what. */
    public static void refused(ServerPlayer p, BlockPos at)
    {
        var s = WorldStore.get(p.level().getServer()).at(p.level(), at);
        if (ShipClaims.governs(s) && ShipClaims.claimed(p.level().getServer(), s))
            p.sendOverlayMessage(Component.literal(ShipClaims.header(p, s)));
    }

    public static boolean useDoor(ServerPlayer p, BlockPos at)
    {
        var level = p.level();
        if (TransferLocks.busy(p) || TransferLocks.locked(level, at))
            return false;
        var state = level.getBlockState(at);
        if (!station(WorldStore.get(level.getServer()).at(level, at)) || !(state.getBlock() instanceof DoorBlock) || !mayUse(p, at))
            return false;
        var door = state.getValue(DoorBlock.HALF) == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER ? at.below() : at;
        if (DockingPorts.ownsDoor(level, door))
            return false;
        if (!ShipDoors.powered(level, door))
            ShipDoors.setOpen(level, door, !ShipDoors.open(state));
        else
            p.sendOverlayMessage(Component.literal("Redstone is controlling this door"));
        return true;
    }

    private StationAccess()
    {
    }
}
