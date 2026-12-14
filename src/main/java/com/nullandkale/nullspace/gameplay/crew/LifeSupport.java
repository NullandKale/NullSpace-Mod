package com.nullandkale.nullspace.gameplay.crew;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.boss.SpaceBoss;
import com.nullandkale.nullspace.gameplay.docking.DockingPorts;
import com.nullandkale.nullspace.gameplay.docking.DockingTunnel;
import com.nullandkale.nullspace.gameplay.docking.StationConstruction;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;
import com.nullandkale.nullspace.gameplay.ownership.CrewRelease;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.RecordJournal;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.air.OxygenStatus;
import com.nullandkale.nullspace.model.air.SpatialAir;

import java.util.*;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.*;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.*;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.phys.Vec3;

public final class LifeSupport
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.lifecycle("life-support");

    public static final int TETHER_RANGE = 72;

    public static double tetherDistance(CompoundTag vessel, Vec3 position)
    {
        if (!StationAccess.station(vessel))
            return position.distanceTo(Vec3.atCenterOf(WorldStore.pos(vessel, "controller")));
        var bounds = WorldStore.bounds(vessel).box();
        return position.distanceTo(new Vec3(Math.clamp(position.x, bounds.minX, bounds.maxX), Math.clamp(position.y, bounds.minY, bounds.maxY), Math.clamp(position.z, bounds.minZ, bounds.maxZ)));
    }

    private static final ServerSystem<Map<UUID, Integer>> AIR = ServerSystems.register(ServerSystem.holding("life-support-air", server -> new HashMap<>()));

    private static Map<UUID, Integer> air(MinecraftServer server)
    {
        return AIR.state(server);
    }

    /** The players breathing from their suit (room air too thin, full suit on), as of their last breath. */
    private static final ServerSystem<Set<UUID>> SUIT = ServerSystems.register(ServerSystem.holding("life-support-suits", server -> new HashSet<>()));

    private static Set<UUID> suitAir(MinecraftServer server)
    {
        return SUIT.state(server);
    }

    /** A player's oxygen meter, 0-100, where life support manages their air (in space and on airless worlds); empty elsewhere. */
    public static OptionalInt oxygen(ServerPlayer player)
    {
        Integer meter = air(player.level().getServer()).get(player.getUUID());
        return meter == null ? OptionalInt.empty() : OptionalInt.of(Math.clamp(meter / 10, 0, 100));
    }

    /** Whether the player is breathing from their suit: the air where they stand is too thin and they wear a full suit. */
    public static boolean onSuitAir(ServerPlayer player)
    {
        return suitAir(player.level().getServer()).contains(player.getUUID());
    }

    private static final ServerSystem<Map<UUID, Vec3>> LAST = ServerSystems.register(ServerSystem.holding("life-support-positions", server -> new HashMap<>()));

    private static Map<UUID, Vec3> last(MinecraftServer server)
    {
        return LAST.state(server);
    }

    public static boolean suited(ServerPlayer p)
    {
        // Plain and armored suit pieces protect the same way; any mix counts as a full suit.
        boolean head = piece(p, EquipmentSlot.HEAD, ModBlocks.HELMET, ModBlocks.ARMORED_HELMET) || p.getItemBySlot(EquipmentSlot.HEAD).is(SpaceBoss.BEACON_HELMET);
        boolean chest = piece(p, EquipmentSlot.CHEST, ModBlocks.CHEST, ModBlocks.ARMORED_CHEST);
        boolean legs = piece(p, EquipmentSlot.LEGS, ModBlocks.LEGS, ModBlocks.ARMORED_LEGS);
        boolean feet = piece(p, EquipmentSlot.FEET, ModBlocks.BOOTS, ModBlocks.ARMORED_BOOTS);
        return head && chest && legs && feet;
    }

    private static boolean piece(ServerPlayer p, EquipmentSlot slot, Item plain, Item armored)
    {
        var stack = p.getItemBySlot(slot);
        return stack.is(plain) || stack.is(armored);
    }

    /** Suited and tethered, the meter never falls below this (player's spec). */
    public static final int SUIT_TETHER_FLOOR = 90;

    /** Running out of air: "ran out of air" rather than vanilla's "drowned". */
    public static final ResourceKey<DamageType> VACUUM = ResourceKey.create(Registries.DAMAGE_TYPE, Identifier.parse("nullspace:vacuum"));

    /** Ticks of full suit air in one Air Canister (2 minutes). */
    public static final int CANISTER_TICKS = 2 * 60 * 20;

    /** A suited player's flying speed in vacuum: about 5 blocks a second, half of creative flight (docs/history/playtest-2026-11-25.md). */
    public static final float SUIT_FLYING_SPEED = .025f;

    /** Vanilla's flying speed, which creative players keep and everyone gets back when they land. */
    public static final float VANILLA_FLYING_SPEED = .05f;

    /** Uses one tick from the emptiest canister that still holds air; false if none do. */
    static boolean drawCanister(ServerPlayer player)
    {
        var inventory = player.getInventory();
        ItemStack best = null;
        for (int i = 0; i < inventory.getContainerSize(); i++)
        {
            var stack = inventory.getItem(i);
            if (stack.is(ModBlocks.AIR_CANISTER) && stack.getDamageValue() < stack.getMaxDamage() && (best == null || stack.getDamageValue() > best.getDamageValue()))
                best = stack;
        }
        if (best == null)
            return false;
        best.setDamageValue(best.getDamageValue() + 1);
        return true;
    }

    /** Air left in all carried canisters, as a percentage of one full canister. */
    static int canisterPercent(ServerPlayer player)
    {
        long left = 0;
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++)
        {
            var stack = inventory.getItem(i);
            if (stack.is(ModBlocks.AIR_CANISTER))
                left += stack.getMaxDamage() - stack.getDamageValue();
        }
        return (int) (left * 100 / CANISTER_TICKS);
    }

    /**
     * What the meter drifts toward: breathable air where the player stands; otherwise, with the full
     * suit, a carried canister (full air) or the ship tether (the 20 floor); otherwise the local air.
     */
    static int suitTarget(ServerPlayer player, int local, boolean tethered)
    {
        if (local >= SpatialAir.percent(Atmosphere.BREATHABLE) || !suited(player))
        {
            suitAir(player.level().getServer()).remove(player.getUUID());
            return local;
        }
        suitAir(player.level().getServer()).add(player.getUUID());
        if (drawCanister(player))
            return 100;
        return tethered ? Math.max(local, SUIT_TETHER_FLOOR) : local;
    }

    /**
     * The ship whose tether a player breathes from: the one they came from, recorded when they boarded another vessel, otherwise the vessel they are
     * crew of. Boarding a derelict or a station never moves the tether to it (the playtest of November 26: a boarded freighter's air line held a
     * player's suit until it ran dry).
     */
    static CompoundTag home(WorldStore store, ServerPlayer player, CompoundTag vessel)
    {
        for (var tag : vessel.getListOrEmpty("crew"))
        {
            var member = (CompoundTag) tag;
            if (member.getStringOr("id", "").equals(player.getUUID().toString()) && member.contains("returnShip"))
            {
                var back = store.repository().find(member.getStringOr("returnShip", ""));
                if (back != null)
                    return back;
            }
        }
        return vessel;
    }

    /** True while a ship is clamped at a port or holds docking links: its tether is off. */
    static boolean docked(CompoundTag ship)
    {
        return ship.getCompoundOrEmpty("dock").getStringOr("state", "").equals("CLAMPED") || !ship.getCompoundOrEmpty("dockLinks").isEmpty();
    }

    /**
     * Standing inside a vessel other than the player's own: a docked ship or station, a wreck, anything. The ship's air line does not reach through
     * another hull, so the tether floor does not hold there: a breached room is dangerous, and only a canister helps (otherwise the tether would make
     * canisters pointless aboard stations and docked ships).
     */
    /**
     * Makes the player crew of {@code vessel} alone, with no ship to return to: they have left the ship they were crew of (a teleport, or claiming the vessel
     * they stand in). Run it inside a record journal.
     */
    public static void joinCrew(WorldStore store, ServerPlayer player, CompoundTag vessel)
    {
        String id = player.getUUID().toString();
        for (var tag : store.ships())
            ((CompoundTag) tag).getListOrEmpty("crew").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(id));
        var member = new CompoundTag();
        member.putString("id", id);
        var list = vessel.getListOrEmpty("crew");
        if (!vessel.contains("crew"))
            vessel.put("crew", list);
        list.add(member);
        store.requestSave();
    }

    static boolean insideOther(WorldStore store, ServerPlayer player, CompoundTag own)
    {
        var here = store.at(player.level(), player.blockPosition());
        return here != null && !here.getStringOr("id", "").equals(own.getStringOr("id", ""));
    }

    /**
     * A canister used on an Air Supply goes into it and fills there, over 30 seconds while the supply has power ({@code MachineBlockEntity.fillCanister});
     * take it out of the supply's screen. A supply that already holds one keeps it.
     */
    public static InteractionResult leaveCanister(ServerPlayer player, InteractionHand hand, BlockPos at)
    {
        var stack = player.getItemInHand(hand);
        if (!stack.is(ModBlocks.AIR_CANISTER) || !player.level().getBlockState(at).is(ModBlocks.AIR_SUPPLY) || !(player.level().getBlockEntity(at) instanceof MachineBlockEntity machine))
            return InteractionResult.PASS;
        if (!machine.canPlaceItem(MachineBlockEntity.CANISTER, stack))
        {
            player.sendOverlayMessage(Component.literal("This Air Supply already holds a canister"));
            return InteractionResult.SUCCESS;
        }
        machine.setItem(MachineBlockEntity.CANISTER, stack.split(1));
        player.sendOverlayMessage(Component.literal("Canister left in the Air Supply: it fills in 30 seconds while the supply has power"));
        return InteractionResult.SUCCESS;
    }

    /**
     * The oxygen meter, 0-100 (stored in tenths). It drifts toward the air where the player's head
     * is: 10 points a second down, 20 up. Vanilla air bubbles show it; at 0 the player drowns at 2
     * health a second, so an unsuited player in vacuum lasts about 20 seconds in total.
     */
    static int breathe(ServerPlayer player, int target, CompoundTag saved)
    {
        var meters = air(player.level().getServer());
        String key = player.getUUID().toString();
        int meter = meters.getOrDefault(player.getUUID(), saved.getIntOr(key, 1000));
        int goal = Math.clamp(target, 0, 100) * 10;
        meter = goal < meter ? meter - Math.min(5, meter - goal) : meter + Math.min(10, goal - meter);
        meters.put(player.getUUID(), meter);
        saved.putInt(key, meter);
        if (player.isUnderWater())
            return meter; // vanilla owns air bubbles underwater
        player.setAirSupply(meter * player.getMaxAirSupply() / 1000);
        if (meter == 0 && SYSTEM.due(player.level().getServer(), 20))
            player.hurtServer(player.level(), player.damageSources().source(VACUUM), 2);
        return meter;
    }

    /** Oxygen at the player's head inside this vessel. Air comes only from working ship systems. */
    private static int localOxygen(ServerPlayer player, CompoundTag ship)
    {
        if (ship == null || !ShipSystems.enabled(ship))
            return 0;
        return ShipAir.oxygen(player.level(), ship, BlockPos.containing(player.getEyePosition()));
    }

    private static void surfaceAir(ServerPlayer player, WorldStore store, CompoundTag savedAir)
    {
        if (!player.isAlive() || TransferLocks.busy(player) || player.isCreative() || player.isSpectator())
            return;
        var ship = store.at(player.level(), player.blockPosition());
        boolean cabin = false, source = false;
        // A ship whose systems are not set up (no generator and Air Supply) has no air to give. The tether works only in space: on a planet a suited
        // player out of breathable air, even in a vented room of the ship, breathes from a canister.
        if (ship != null && ShipSystems.enabled(ship))
            cabin = ShipAir.breathable(player.level(), ship, BlockPos.containing(player.getEyePosition()));
        int local = localOxygen(player, ship);
        int meter = breathe(player, suitTarget(player, local, source), savedAir);
        if (SYSTEM.due(player.level().getServer(), 20))
            showAirStatus(player, cabin, source, local, meter);
    }

    private static void showAirStatus(ServerPlayer player, boolean cabin, boolean source, int local, int meter)
    {
        if (player.isCreative() || player.isSpectator())
            return;
        String text = OxygenStatus.text(meter, local, cabin, source, suited(player), canisterPercent(player));
        if (!text.isEmpty())
            player.sendOverlayMessage(Component.literal(text).withStyle(meter <= 200 ? ChatFormatting.RED : ChatFormatting.GRAY));
    }

    /** A player may break a block unless a tunnel, a move or a lock covers it, and in space only inside a ship's region. */
    private static boolean mayBreak(Level world, ServerPlayer p, BlockPos pos)
    {
        if (DockingTunnel.protectedAt(p.level(), pos) || TransferLocks.busy(p) || TransferLocks.locked(p.level(), pos))
            return false;
        return !world.dimension().equals(TravelService.SPACE) || WorldStore.get(p.level().getServer()).at(p.level(), pos) != null;
    }

    public static void initialize()
    {
        UseBlockCallback.EVENT.register((player, level, hand, hit) -> player instanceof ServerPlayer p ? leaveCanister(p, hand, hit.getBlockPos()) : InteractionResult.PASS);
        SYSTEM.ticking(ServerContext.Phase.SURVIVAL, server ->
        {
            var store = WorldStore.get(server);

            var savedAir = store.section("oxygen");
            Map<String, CompoundTag> crewOf = null;
            for (ServerPlayer player : server.getPlayerList().getPlayers())
            {
                if (!player.level().dimension().equals(TravelService.SPACE))
                {
                    if (PlanetSurfaces.vacuum(player.level()))
                    {
                        surfaceAir(player, store, savedAir);
                        continue;
                    }
                    suitAir(server).remove(player.getUUID());
                    if (air(player.level().getServer()).remove(player.getUUID()) != null && !player.isCreative() && !player.isSpectator())
                    {
                        player.getAbilities().mayfly = false;
                        player.getAbilities().flying = false;
                        player.getAbilities().setFlyingSpeed(VANILLA_FLYING_SPEED);
                        player.onUpdateAbilities();
                    }
                    last(player.level().getServer()).remove(player.getUUID());
                    continue;
                }
                if (!player.isAlive())
                    continue;
                if (TransferLocks.busy(player))
                    continue;
                // Who is crew of which ship is read once per tick for everyone, not once per player.
                if (crewOf == null)
                {
                    crewOf = new HashMap<>();
                    String space = TravelService.SPACE.identifier().toString();
                    for (Tag tag : store.ships())
                    {
                        var candidate = (CompoundTag) tag;
                        if (!candidate.getStringOr("dimension", "").equals(space))
                            continue;
                        for (Tag member : candidate.getListOrEmpty("crew"))
                            crewOf.put(((CompoundTag) member).getStringOr("id", ""), candidate);
                    }
                }
                CompoundTag vessel = crewOf.get(player.getUUID().toString());
                if (vessel == null)
                    vessel = store.at(player.level(), player.blockPosition());
                if (vessel == null)
                {
                    // Rescue an unassociated player to a planet, never generate terrain in space.
                    var overworld = server.overworld();
                    var spawn = overworld.getRespawnData().pos();
                    player.teleportTo(overworld, spawn.getX() + .5, spawn.getY() + 1, spawn.getZ() + .5, Set.of(), 0, 0, true);
                    continue;
                }
                BlockPos anchor = WorldStore.pos(vessel, "controller");
                // A joined dock's arm carries its own air, separate from both vessels', and is never beyond the tether.
                boolean arm = DockingTunnel.walkway(player.level(), player.blockPosition()) || DockingTunnel.walkway(player.level(), BlockPos.containing(player.getEyePosition()));
                var arrived = arm ? null : store.at(player.level(), player.blockPosition());
                if (!arm && arrived != null && arrived != vessel && tetherDistance(vessel, player.position()) > TETHER_RANGE)
                {
                    // Arrived inside another vessel beyond the tether, as a teleport leaves them: they are its crew now, not pulled back (playtest,
                    // December 12).
                    var joined = arrived;
                    RecordJournal.run(server, "join-crew", () ->
                    {
                        joinCrew(store, player, joined);
                        return null;
                    });
                    crewOf.put(player.getUUID().toString(), arrived);
                    vessel = arrived;
                    anchor = WorldStore.pos(vessel, "controller");
                    last(player.level().getServer()).put(player.getUUID(), player.position());
                }
                else if (!arm && tetherDistance(vessel, player.position()) > TETHER_RANGE)
                {
                    var anchorState = player.level().getBlockState(anchor);
                    var boarding = ModBlocks.navigation(anchorState) ? anchor.relative(anchorState.getValue(HorizontalDirectionalBlock.FACING)) : anchor.above();
                    Vec3 last = last(player.level().getServer()).getOrDefault(player.getUUID(), new Vec3(boarding.getX() + .5, boarding.getY(), boarding.getZ() + .5));
                    player.teleportTo(last.x, last.y, last.z);
                    player.setDeltaMovement(Vec3.ZERO);
                    player.sendOverlayMessage(Component.literal("Tether limit: 72 blocks"));
                }
                else
                    last(player.level().getServer()).put(player.getUUID(), player.position());
                boolean source = false, cabin = false;
                // A ship whose systems are not set up has no air: suits are needed until it does.
                if (ShipSystems.enabled(vessel))
                {
                    cabin = ShipAir.breathable(player.level(), vessel, BlockPos.containing(player.getEyePosition()));
                    // The tether is the player's own ship's (the one they came from when they boarded another vessel), only while that ship is not
                    // docked and the player is not inside another vessel.
                    var home = home(store, player, vessel);
                    source = !cabin && suited(player) && !docked(home) && !insideOther(store, player, home) && ShipSystems.enabled(home) && ShipAir.tether(player.level(), home);
                    // Breathing from the tether is a load on the ship's air.
                    if (source)
                        ShipSystems.tetherUsers(player.level(), home, 1);
                }
                boolean construction = StationConstruction.constructionAir(player, vessel) || arm;
                cabin |= arm;
                if (!player.isSpectator())
                {
                    boolean vacuumFlight = (player.isCreative() || suited(player)) && !cabin;
                    // Vanilla lands the client on contact with a floor. Respect that state
                    // instead of forcing flight back on and sending corrections every tick.
                    boolean flight = vacuumFlight && !player.onGround();
                    boolean allowed = player.isCreative() || vacuumFlight;
                    // A suit flies at about half creative speed, 5 blocks a second, and half as fast again sprinting (vanilla doubles a sprint, so the
                    // sprinting speed is three quarters of the base). Creative players keep vanilla's speed.
                    float speed = vacuumFlight && !player.isCreative() ? (player.isSprinting() ? SUIT_FLYING_SPEED * .75f : SUIT_FLYING_SPEED) : VANILLA_FLYING_SPEED;
                    if (player.getAbilities().mayfly != allowed || player.getAbilities().flying != flight || player.getAbilities().getFlyingSpeed() != speed)
                    {
                        player.getAbilities().mayfly = allowed;
                        player.getAbilities().flying = flight;
                        player.getAbilities().setFlyingSpeed(speed);
                        player.onUpdateAbilities();
                    }
                }
                if (!player.isCreative() && !player.isSpectator())
                {
                    int local = localOxygen(player, vessel);
                    if (construction)
                        suitAir(server).remove(player.getUUID());
                    breathe(player, construction ? 100 : suitTarget(player, local, source), savedAir);
                }
                if (SYSTEM.due(server, 20))
                {
                    showAirStatus(player, cabin || construction, source || construction, construction ? 100 : localOxygen(player, vessel), air(server).getOrDefault(player.getUUID(), 1000));
                    // Record offline crew offsets without replacing or refilling their inventories or
                    // air.
                    var members = vessel.getListOrEmpty("crew");
                    CompoundTag member = null;
                    for (Tag tag : members)
                        if (((CompoundTag) tag).getStringOr("id", "").equals(player.getUUID().toString()))
                            member = (CompoundTag) tag;
                    if (member == null)
                    {
                        member = new CompoundTag();
                        member.putString("id", player.getUUID().toString());
                        var joined = member;
                        RecordJournal.run(server, "join-crew", () ->
                        {
                            members.add(joined);
                            return null;
                        });
                    }
                    var base = WorldStore.pos(vessel, "base");
                    member.putDouble("x", player.getX() - base.getX());
                    member.putDouble("y", player.getY() - base.getY());
                    member.putDouble("z", player.getZ() - base.getZ());
                    member.putFloat("yaw", player.getYRot());
                    member.putFloat("pitch", player.getXRot());
                }
            }
            // ShipSystems owns the periodic metadata save; avoid a second gzip/fsync
            // of the same ship/air state on the same tick. Disconnect/stop still flush.
        });
        UseBlockCallback.EVENT.register((player, world, hand, hit) ->
        {
            if (player instanceof ServerPlayer p)
            {
                if (TransferLocks.busy(p) || TransferLocks.locked(p.level(), hit.getBlockPos()))
                    return InteractionResult.FAIL;
                if (world.dimension().equals(TravelService.SPACE))
                {
                    if (player.getItemInHand(hand).getItem() instanceof BucketItem)
                        return InteractionResult.FAIL;
                    var vessel = WorldStore.get(p.level().getServer()).at(p.level(), hit.getBlockPos());
                    if (vessel == null || (player.getItemInHand(hand).getItem() instanceof BlockItem && !WorldStore.bounds(vessel).contains(hit.getBlockPos().relative(hit.getDirection()))))
                        return InteractionResult.FAIL;
                }
            }
            if (player instanceof ServerPlayer p && DockingPorts.useCompactDoor(p, hit.getBlockPos()))
                return InteractionResult.SUCCESS;
            return InteractionResult.PASS;
        });
        AttackBlockCallback.EVENT.register((player, world, hand, pos, face) ->
        {
            if (player instanceof ServerPlayer p && (DockingTunnel.protectedAt(p.level(), pos) || TransferLocks.busy(p) || TransferLocks.locked(p.level(), pos) || (world.dimension().equals(TravelService.SPACE) && WorldStore.get(p.level().getServer()).at(p.level(), pos) == null)))
                return InteractionResult.FAIL;
            return InteractionResult.PASS;
        });
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, be) -> !(player instanceof ServerPlayer p) || mayBreak(world, p, pos));
        UseItemCallback.EVENT.register((player, world, hand) -> player instanceof ServerPlayer p && TransferLocks.busy(p) ? InteractionResult.FAIL : InteractionResult.PASS);
        UseEntityCallback.EVENT.register((player, world, hand, entity, hit) -> player instanceof ServerPlayer p && (TransferLocks.busy(p) || TransferLocks.locked(p.level(), entity.blockPosition())) ? InteractionResult.FAIL : InteractionResult.PASS);
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hit) -> player instanceof ServerPlayer p && (TransferLocks.busy(p) || TransferLocks.locked(p.level(), entity.blockPosition())) ? InteractionResult.FAIL : InteractionResult.PASS);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> WorldStore.get(server).requestSave());
        SYSTEM.onStopping(server -> WorldStore.get(server).requestSave());
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, damage) ->
        {
            if (entity instanceof ServerPlayer p)
            {
                RecordJournal.run(p.level().getServer(), "crew-death", () ->
                {
                    CrewRelease.rememberDeath(p);
                    var store = WorldStore.get(p.level().getServer());
                    for (Tag tag : store.ships())
                        ((CompoundTag) tag).getListOrEmpty("crew").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(p.getUUID().toString()));
                    store.list("targets").removeIf(t -> ((CompoundTag) t).getStringOr("id", "").equals(p.getUUID().toString()));
                    store.section("oxygen").remove(p.getUUID().toString());
                    air(p.level().getServer()).remove(p.getUUID());
                    suitAir(p.level().getServer()).remove(p.getUUID());
                    last(p.level().getServer()).remove(p.getUUID());
                    store.requestSave();
                    return null;
                });
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, player, alive) ->
        {
            if (oldPlayer.level().dimension().equals(TravelService.SPACE) && !player.isCreative() && !player.isSpectator())
            {
                player.getAbilities().mayfly = false;
                player.getAbilities().flying = false;
                player.getAbilities().setFlyingSpeed(VANILLA_FLYING_SPEED);
                player.onUpdateAbilities();
            }
        });
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) ->
        {
            if (entity instanceof ServerPlayer)
                return;
            var store = WorldStore.get(level.getServer());
            for (Tag item : store.list("entityAuthority"))
            {
                var entry = (CompoundTag) item;
                if (entry.getStringOr("id", "").equals(entity.getUUID().toString()) && !entry.getStringOr("dimension", "").equals(level.dimension().identifier().toString()) && entry.getStringOr("obsoleteDimension", "").equals(level.dimension().identifier().toString()))
                {
                    var bounds = new HullScan.Bounds(WorldStore.pos(entry, "min"), WorldStore.pos(entry, "max"));
                    if (bounds.box().inflate(2).contains(entity.position()))
                        entity.discard();
                }
            }
        });
    }

    private LifeSupport()
    {
    }
}
