package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.worldgen.sites.TerraHarbor;

import java.util.*;

import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.*;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

/** Respawn identity is (vessel, bed placement), never a reusable space allocation. */
public final class ShipRespawns
{
    private static String key(String ship, BlockPos local)
    {
        return ship + "@" + local.asLong();
    }

    public static boolean bind(ServerPlayer player, BlockPos at)
    {
        return com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(player.level().getServer(), "bind-bed", () -> bindRecord(player, at));
    }

    private static boolean bindRecord(ServerPlayer player, BlockPos at)
    {
        var level = player.level();
        var store = WorldStore.get(level.getServer());
        var ship = store.at(level, at);
        var state = level.getBlockState(at);
        if (ship == null || !(state.getBlock() instanceof AbstractBedBlock))
            return false;
        if (!StationAccess.allowed(player, ship))
        {
            player.sendSystemMessage(Component.literal("This station does not allow you to set a bed here"));
            return true;
        }
        if (TransferLocks.busy(player))
            return true;
        var head = state.getValue(AbstractBedBlock.PART) == BedPart.HEAD ? at : at.relative(state.getValue(AbstractBedBlock.FACING));
        var local = head.subtract(WorldStore.pos(ship, "base"));
        String identity = key(ship.getStringOr("id", ""), local);
        var placements = store.section("bedPlacements");
        if (!placements.contains(identity))
            placements.putString(identity, UUID.randomUUID().toString());
        var binding = new CompoundTag();
        binding.putString("ship", ship.getStringOr("id", ""));
        binding.putLong("bed", local.asLong());
        binding.putString("placement", placements.getStringOr(identity, ""));
        binding.putFloat("yaw", player.getYRot());
        store.section("vesselBeds").put(player.getUUID().toString(), binding);
        store.requestSave();
        player.sendSystemMessage(Component.literal("Respawn aboard this ship"));
        return true;
    }

    public static void changed(ServerLevel level, BlockPos at, boolean replaced)
    {
        if (!replaced || TravelService.worldMutation())
            return;
        var store = WorldStore.get(level.getServer());
        var ship = store.at(level, at);
        if (ship == null)
            return;
        // Either half changing invalidates the placement, including break-and-replace in one tick.
        var placements = store.section("bedPlacements");
        var identities = List.of(at, at.north(), at.south(), at.east(), at.west()).stream().map(p -> key(ship.getStringOr("id", ""), p.subtract(WorldStore.pos(ship, "base")))).filter(placements::contains).toList();
        if (identities.isEmpty())
            return;
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(level.getServer(), "remove-bed", () ->
        {
            identities.forEach(placements::remove);
            return null;
        });
        store.requestSave();
    }

    public static void surfaceSpawnChanged(ServerPlayer player, ServerPlayer.RespawnConfig config)
    {
        if (config == null)
            return;
        var level = player.level().getServer().getLevel(config.respawnData().dimension());
        if (level != null && WorldStore.get(level.getServer()).at(level, config.respawnData().pos()) == null)
        {
            com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(level.getServer(), "surface-respawn", () ->
            {
                WorldStore.get(level.getServer()).section("vesselBeds").remove(player.getUUID().toString());
                return null;
            });
            WorldStore.get(level.getServer()).requestSave();
        }
    }

    public static void captureSurface(ServerLevel level, String ship, BlockPos base, Set<BlockPos> blocks)
    {
        var store = WorldStore.get(level.getServer());
        for (var player : level.getServer().getPlayerList().getPlayers())
        {
            var config = player.getRespawnConfig();
            if (config == null || !config.respawnData().dimension().equals(level.dimension()) || !blocks.contains(config.respawnData().pos()))
                continue;
            var at = config.respawnData().pos();
            if (!(level.getBlockState(at).getBlock() instanceof AbstractBedBlock))
                continue;
            var local = at.subtract(base);
            String id = key(ship, local);
            var placements = store.section("bedPlacements");
            if (!placements.contains(id))
                placements.putString(id, UUID.randomUUID().toString());
            var binding = new CompoundTag();
            binding.putString("ship", ship);
            binding.putLong("bed", local.asLong());
            binding.putString("placement", placements.getStringOr(id, ""));
            binding.putFloat("yaw", config.respawnData().yaw());
            store.section("vesselBeds").put(player.getUUID().toString(), binding);
        }
    }

    /** Respawning aboard: the player rejoins the ship's crew at the spot, then arrives there. */
    private static TeleportTransition aboard(ServerPlayer player, CompoundTag ship, ServerLevel level, Vec3 spot, float yaw, TeleportTransition.PostTeleportTransition post)
    {
        var server = level.getServer();
        var member = new CompoundTag();
        member.putString("id", player.getUUID().toString());
        var base = WorldStore.pos(ship, "base");
        member.putDouble("x", spot.x - base.getX());
        member.putDouble("y", spot.y - base.getY());
        member.putDouble("z", spot.z - base.getZ());
        var crew = ship.getListOrEmpty("crew");
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(server, "respawn-crew", () ->
        {
            crew.removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(player.getUUID().toString()));
            crew.add(member);
            ship.put("crew", crew);
            return null;
        });
        WorldStore.get(server).requestSave();
        return new TeleportTransition(level, spot, Vec3.ZERO, yaw, 0, post);
    }

    /**
     * A start's respawn point (docs/design/first-hour.md, the spawn point): the bed nearest the helm, within eight blocks, as if the player had slept
     * in it, or else the spot in front of the helm. Set without a message, so a player who dies before finding a bed comes back to the ship, not to
     * the world spawn (which after a crash may be in another star system). Sleeping in another ship bed replaces it, as usual.
     */
    public static void bindStart(ServerPlayer player, CompoundTag ship)
    {
        var level = player.level();
        var server = level.getServer();
        var store = WorldStore.get(server);
        var controller = WorldStore.pos(ship, "controller");
        var helm = controller.relative(level.getBlockState(controller).getValue(HorizontalDirectionalBlock.FACING));
        var base = WorldStore.pos(ship, "base");
        var bed = ShipSystems.connected(level, ship).stream().filter(p -> level.getBlockState(p).getBlock() instanceof AbstractBedBlock && level.getBlockState(p).getValue(AbstractBedBlock.PART) == BedPart.HEAD && p.distManhattan(helm) <= 8).min(Comparator.comparingDouble((BlockPos p) -> p.distSqr(helm)).thenComparingLong(BlockPos::asLong));
        com.nullandkale.nullspace.gameplay.travel.RecordJournal.run(server, "bind-start", () ->
        {
            var binding = new CompoundTag();
            binding.putString("ship", ship.getStringOr("id", ""));
            if (bed.isPresent())
            {
                var local = bed.get().subtract(base);
                String identity = key(ship.getStringOr("id", ""), local);
                var placements = store.section("bedPlacements");
                if (!placements.contains(identity))
                    placements.putString(identity, UUID.randomUUID().toString());
                binding.putLong("bed", local.asLong());
                binding.putString("placement", placements.getStringOr(identity, ""));
            }
            else
                binding.putLong("spot", helm.subtract(base).asLong());
            binding.putFloat("yaw", player.getYRot());
            store.section("vesselBeds").put(player.getUUID().toString(), binding);
            return null;
        });
        store.requestSave();
    }

    public static TeleportTransition resolve(ServerPlayer player, TeleportTransition.PostTeleportTransition post)
    {
        var server = player.level().getServer();
        var store = WorldStore.get(server);
        var binding = store.section("vesselBeds").getCompoundOrEmpty(player.getUUID().toString());
        if (binding.isEmpty())
            return null; // Ordinary Minecraft players retain vanilla respawn.
        var ship = store.repository().find(binding.getStringOr("ship", ""));
        String reason = "Your ship bed is missing or unsafe";
        if (ship == null)
            reason = "Your ship is no longer available";
        else if (ship.getBooleanOr("stored", false))
            reason = "Your ship is in storage";
        else if (TransferLocks.inTransit(server, ship))
            reason = "Your ship is between locations";
        else if (!StationAccess.allowed(player, ship))
            reason = "You no longer have access to your ship";
        if (ship != null && !ship.getBooleanOr("stored", false) && !TransferLocks.inTransit(server, ship) && StationAccess.allowed(player, ship) && binding.contains("spot"))
        {
            // A start's binding with no bed by the helm: the spot in front of the helm, while it is clear and has air.
            var level = WorldStore.level(server, ship.getStringOr("dimension", ""));
            var at = WorldStore.pos(ship, "base").offset(WorldStore.pos(binding, "spot"));
            level.getChunk(at);
            if (level.getBlockState(at).getCollisionShape(level, at).isEmpty() && level.getBlockState(at.above()).getCollisionShape(level, at.above()).isEmpty() && (PlanetSurfaces.breathable(level) || ShipAir.breathable(level, ship, at.above())))
                return aboard(player, ship, level, new Vec3(at.getX() + .5, at.getY(), at.getZ() + .5), binding.getFloatOr("yaw", 0), post);
            reason = "The spot by your ship's helm is blocked or has no air";
        }
        else if (ship != null && !ship.getBooleanOr("stored", false) && !TransferLocks.inTransit(server, ship) && StationAccess.allowed(player, ship))
        {
            var level = WorldStore.level(server, ship.getStringOr("dimension", ""));
            var local = WorldStore.pos(binding, "bed");
            var at = WorldStore.pos(ship, "base").offset(local);
            level.getChunk(at);
            var state = level.getBlockState(at);
            if (binding.getStringOr("placement", "").equals(store.section("bedPlacements").getStringOr(key(ship.getStringOr("id", ""), local), "missing")) && state.getBlock() instanceof AbstractBedBlock && state.getValue(AbstractBedBlock.PART) == BedPart.HEAD && ShipSystems.connected(level, ship).contains(at))
            {
                var spot = AbstractBedBlock.findStandUpPosition(EntityTypes.PLAYER, level, at, state.getValue(AbstractBedBlock.FACING), binding.getFloatOr("yaw", 0));
                if (spot.isPresent() && (PlanetSurfaces.breathable(level) || ShipAir.breathable(level, ship, BlockPos.containing(spot.get().add(0, 1.6, 0)))))
                    return aboard(player, ship, level, spot.get(), binding.getFloatOr("yaw", 0), post);
            }
        }
        var spot = TerraHarbor.arrival(server);
        player.sendSystemMessage(Component.literal(reason + ". Respawning at Terra Harbor."));
        return new TeleportTransition(server.overworld(), spot, Vec3.ZERO, 0, 0, post);
    }

    /**
     * Ship beds only replace vanilla where the world can never let you sleep (space has no day/night
     * cycle and would destroy a bed). Elsewhere vanilla sleeps and sets the spawn; launch then
     * converts that spawn into a ship-relative one (captureSurface).
     */
    static boolean replacesVanilla(net.minecraft.world.level.Level level, BlockPos at)
    {
        var state = level.getBlockState(at);
        if (!(state.getBlock() instanceof AbstractBedBlock bed))
            return false;
        var rule = bed.getBedRule(level, at);
        return rule.destroyOnUse() || rule.canSleep() == net.minecraft.world.attribute.BedRule.Rule.NEVER;
    }

    public static void initialize()
    {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> player instanceof ServerPlayer p && !p.isShiftKeyDown() && replacesVanilla(level, hit.getBlockPos()) && bind(p, hit.getBlockPos()) ? InteractionResult.SUCCESS : InteractionResult.PASS);
    }

    private ShipRespawns()
    {
    }
}
