package com.nullandkale.nullspace.gameplay.scene;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.machine.MachineBlockEntity;
import com.nullandkale.nullspace.content.machine.MachineMenus;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.docking.DockingManeuver;
import com.nullandkale.nullspace.gameplay.docking.DockingTunnel;
import com.nullandkale.nullspace.gameplay.navigation.JourneyService;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.scene.ScenePackets.Definition;
import com.nullandkale.nullspace.gameplay.scene.ScenePackets.Frame;
import com.nullandkale.nullspace.gameplay.scene.ScenePackets.KeepAlive;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationSpace;
import com.nullandkale.nullspace.gameplay.systems.EquipmentPanel;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.flight.ShipHeading;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;
import com.nullandkale.nullspace.model.space.ScenePose;
import com.nullandkale.nullspace.model.space.SpaceDefinitionCodec;

import java.util.*;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.commands.Commands;
import net.minecraft.core.*;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.Vec3;

/**
 * Bounded observation leases. Scene snapshots never change the player's chunk center or spawn fake
 * players.
 */
public final class SceneService
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<Boolean> SYSTEM = com.nullandkale.nullspace.core.systems.ServerSystem.lifecycle("scenes");

    public static final int MAX_SUBJECTS = 12, MAX_RENDER_SECTIONS = 64, INTERVAL = 20;

    /**
     * How far through the scene a ship sees other vessels: its contacts and the subjects of its views. Capturing a subject loads its hull, and a view that took
     * the nearest twelve at any distance loaded hulls millions of blocks away whenever few vessels shared the local space.
     */
    public static final double NEAR = 4096;

    /** The game time, in seconds, a ship's warp bubble last closed (it arrived or reached a signal); the stars slow to a stop for a moment after it. */
    public static final String BUBBLE_CLOSED = "ftlBubbleClosed";

    /** The FTL clock given to a ship slowing after its bubble closed: long enough after the jump that its stars were at full speed. */
    static final double SLOWING_FROM = 1000;

    static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, String>> SENT_DEFINITIONS = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("scene-definitions-sent", server -> new java.util.HashMap<>()));

    static Map<UUID, String> definitions(MinecraftServer server)
    {
        return SENT_DEFINITIONS.state(server);
    }

    static void deliver(ServerPlayer player, Frame frame)
    {
        if (frame.scene().getBooleanOr("universe", false))
        {
            var definition = SceneCatalog.region(player.level().getServer(), frame.scene().getStringOr("region", LocalSpaces.address(observer(player))));
            String key = definition.getStringOr("id", "") + ":" + definition.getLongOr("revision", 0);
            if (!key.equals(definitions(player.level().getServer()).get(player.getUUID())))
            {
                SpaceDefinitionCodec.decode(definition);
                ServerPlayNetworking.send(player, new Definition(definition.copy()));
                definitions(player.level().getServer()).put(player.getUUID(), key);
            }
            frame.scene().remove("catalog");
            frame.scene().putString("sceneId", definition.getStringOr("id", ""));
            frame.scene().putLong("sceneRevision", definition.getLongOr("revision", 0));
            frame.scene().putDouble("simulationTime", player.level().getServer().overworld().getGameTime() / 20.0);
        }
        ServerPlayNetworking.send(player, frame);
    }

    static final class Lease
    {
        final UUID id = UUID.randomUUID();
        final String dimension;
        final BlockPos console;
        final BlockPos freeCamera;
        final float yaw, pitch;
        int expires, revision, selection;
        boolean machinePreview, returnMachine, returnEquipment;
        String pinnedCamera = "";

        Lease(ServerPlayer player, BlockPos console, BlockPos freeCamera, float yaw, float pitch)
        {
            dimension = player.level().dimension().identifier().toString();
            this.console = console;
            this.freeCamera = freeCamera;
            this.yaw = yaw;
            this.pitch = pitch;
        }
    }

    static final com.nullandkale.nullspace.core.systems.ServerSystem<Map<UUID, Lease>> LEASES = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("scene-leases", server -> new java.util.HashMap<>()));

    /** Whether the player holds a scene lease: a camera or monitor view the server is feeding. */
    public static boolean leased(MinecraftServer server, UUID player)
    {
        return leases(server).containsKey(player);
    }

    static Map<UUID, Lease> leases(MinecraftServer server)
    {
        return LEASES.state(server);
    }

    /** True while a player looks through the camera or monitor at {@code pos}: a view leased from it that has not expired. Its power is then in use. */
    public static boolean viewing(MinecraftServer server, net.minecraft.server.level.ServerLevel level, BlockPos pos)
    {
        var leases = LEASES.existing(server);
        if (leases == null || leases.isEmpty())
            return false;
        String dimension = level.dimension().identifier().toString();
        int now = server.getTickCount();
        for (var lease : leases.values())
            if (pos.equals(lease.console) && dimension.equals(lease.dimension) && now <= lease.expires)
                return true;
        return false;
    }

    public static ScenePose pose(CompoundTag ship)
    {
        return ShipRepository.pose(ship);
    }

    public static void setPose(CompoundTag ship, ScenePose pose)
    {
        ShipRepository.setPose(ship, pose);
    }

    /** Moves a vessel in the simulation, leaving its turn. */
    public static void setPosition(CompoundTag ship, net.minecraft.world.phys.Vec3 position)
    {
        ShipRepository.setPosition(ship, position);
    }

    public static void open(ServerPlayer player, BlockPos console)
    {
        open(player, console, false, false, false);
    }

    public static void preview(ServerPlayer player, BlockPos console)
    {
        open(player, console, true, false, false);
    }

    static void open(ServerPlayer player, BlockPos console, boolean preview, boolean returnMachine, boolean returnEquipment)
    {
        if (!usableScreen(player, console))
            throw new IllegalArgumentException("Camera console unavailable, out of range, or in transit");
        var lease = new Lease(player, console, null, 0, 0);
        lease.machinePreview = preview;
        lease.returnMachine = returnMachine;
        lease.returnEquipment = returnEquipment;
        if (player.level().getBlockState(console).is(ModBlocks.MONITOR) && player.level().getBlockEntity(console) instanceof MachineBlockEntity machine)
            lease.pinnedCamera = machine.camera;
        var owner = WorldStore.get(player.level().getServer()).at(player.level(), console);
        if (owner != null)
        {
            var channels = owner.getCompoundOrEmpty("monitorChannels");
            var key = Long.toString(console.subtract(WorldStore.pos(owner, "base")).asLong());
            var level = player.level();
            if (channels.contains(key))
                lease.selection = channels.getIntOr(key, 0);
            else if (level.getBlockState(console).is(ModBlocks.MONITOR))
            {
                // A monitor nobody has set shows the nearest camera.
                var cameras = com.nullandkale.nullspace.gameplay.systems.ShipSystems.connected(level, owner).stream().filter(p -> level.getBlockState(p).is(ModBlocks.CAMERA) && (!com.nullandkale.nullspace.gameplay.systems.ShipSystems.enabled(owner) || com.nullandkale.nullspace.gameplay.systems.ShipSystems.active(owner, p))).sorted(java.util.Comparator.comparingLong(BlockPos::asLong)).toList();
                lease.selection = ViewportDefaults.nearest(cameras, console);
            }
        }
        lease.expires = player.level().getServer().getTickCount() + 100;
        leases(player.level().getServer()).put(player.getUUID(), lease);
        SceneFrames.send(player, lease);
    }

    static boolean valid(ServerPlayer player, Lease lease)
    {
        if (!player.isAlive() || !player.level().dimension().identifier().toString().equals(lease.dimension) || player.level().getServer().getTickCount() > lease.expires || TransferLocks.busy(player))
            return false;
        // An operator's free camera needs only the permission. A camera or monitor needs its console within reach.
        if (lease.freeCamera != null)
            return player.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER);
        return consoleInReach(player, lease);
    }

    private static boolean consoleInReach(ServerPlayer player, Lease lease)
    {
        var level = player.level();
        if (player.distanceToSqr(Vec3.atCenterOf(lease.console)) > 64 || !level.hasChunkAt(lease.console))
            return false;
        var console = level.getBlockState(lease.console);
        boolean screen = console.is(ModBlocks.MONITOR) || console.is(ModBlocks.CAMERA);
        return screen && player.mayInteract(level, lease.console) && !TransferLocks.locked(level, lease.console);
    }

    public static void addSubject(ListTag subjects, ServerLevel level, CompoundTag ship)
    {
        int used = 0;
        for (var tag : subjects)
            used += 1 + ((CompoundTag) tag).getListOrEmpty("sections").size();
        int needed = StationSpace.sections(ship).size() + DockingTunnel.sections(level, ship);
        if (subjects.size() < MAX_SUBJECTS && used + needed <= MAX_RENDER_SECTIONS)
            subjects.add(subject(level, ship));
    }

    public static CompoundTag subject(ServerLevel level, CompoundTag ship)
    {
        var base = WorldStore.pos(ship, "base");
        var data = new CompoundTag();
        data.putString("id", ship.getStringOr("id", ""));
        data.putString("name", ship.getStringOr("home", "Ship"));
        data.putLong("base", base.asLong());
        data.putInt("width", ship.getIntOr("width", 32));
        data.putInt("height", ship.getIntOr("height", 32));
        data.putInt("depth", ship.getIntOr("depth", 32));
        var pose = pose(ship);
        data.putDouble("x", pose.position().x);
        data.putDouble("y", pose.position().y);
        data.putDouble("z", pose.position().z);
        data.putDouble("yaw", ship.getDoubleOr("simYaw", 0));
        data.putDouble("pitch", ship.getDoubleOr("simPitch", 0));
        data.putDouble("roll", ship.getDoubleOr("simRoll", 0));
        var bow = ShipHeading.forward(level, ship);
        data.putString("bow", bow.getName());
        // A thrusting ship's nozzles, for the viewport to draw the exhaust (it never draws the world's particles).
        var exhausts = com.nullandkale.nullspace.gameplay.systems.EngineEffects.exhausts(level, ship);
        if (!exhausts.isEmpty())
        {
            var nozzles = new ListTag();
            for (var exhaust : exhausts)
            {
                var nozzle = new CompoundTag();
                nozzle.putDouble("x", exhaust.origin().x - base.getX());
                nozzle.putDouble("y", exhaust.origin().y - base.getY());
                nozzle.putDouble("z", exhaust.origin().z - base.getZ());
                nozzle.putInt("dx", exhaust.direction().getStepX());
                nozzle.putInt("dz", exhaust.direction().getStepZ());
                nozzle.putInt("tier", exhaust.tier());
                nozzles.add(nozzle);
            }
            data.put("exhausts", nozzles);
            data.putDouble("thrust", ship.getDoubleOr("thrustShare", Math.min(1, ship.getIntOr("thrustDemand", 0) / 8.0)));
            data.putDouble("speed", ship.getDoubleOr("speedShare", 0));
        }
        // The FTL schedule (TravelVisuals): seconds from the jump (the warp bubble opening), and seconds from the jump to arrival (the bubble closing). After
        // arrival the stars slow to a stop for a moment longer, in the new sky.
        var journey = ship.getCompoundOrEmpty("journey");
        boolean cruising = JourneyService.cruising(ship);
        double sinceClosed = level.getServer().overworld().getGameTime() / 20.0 - ship.getDoubleOr(BUBBLE_CLOSED, Double.NEGATIVE_INFINITY);
        boolean slowing = !cruising && sinceClosed >= 0 && sinceClosed < com.nullandkale.nullspace.model.flight.TravelVisuals.FADE_OUT;
        data.putBoolean("ftl", cruising || slowing);
        if (cruising)
        {
            double now = level.getServer().overworld().getGameTime() / 20.0;
            double elapsed = journey.getIntOr("elapsed", 0) / 20.0;
            double visualAge = Math.max(0, now - journey.getDoubleOr("visualStarted", now - elapsed));
            data.putDouble("ftlElapsed", visualAge);
            data.putDouble("ftlDuration", visualAge + JourneyService.secondsLeft(level.getServer(), ship));
        }
        else if (slowing)
        {
            // Long after the bubble opened (full speed), and the bubble closed sinceClosed seconds ago.
            data.putDouble("ftlElapsed", SLOWING_FROM + sinceClosed);
            data.putDouble("ftlDuration", SLOWING_FROM);
        }

        SceneFrames.geometry(data, SceneSnapshots.capture(level, base, WorldStore.bounds(ship)));
        if (ship.getIntOr("width", 32) > 32 || ship.getIntOr("depth", 32) > 32)
        {
            var sections = new ListTag();
            boolean ready = data.getBooleanOr("ready", false);
            for (var offset : StationSpace.sections(ship))
            {
                if (offset.equals(BlockPos.ZERO))
                    continue;
                var section = new CompoundTag();
                section.putString("id", ship.getStringOr("id", "") + "/" + offset.getX() + "_" + offset.getZ());
                section.putString("parent", ship.getStringOr("id", ""));
                section.putLong("base", base.offset(offset).asLong());
                var at = pose.toUniverse(Vec3.atLowerCornerOf(offset));
                section.putDouble("x", at.x);
                section.putDouble("y", at.y);
                section.putDouble("z", at.z);
                section.putDouble("yaw", ship.getDoubleOr("simYaw", 0));
                section.putDouble("pitch", ship.getDoubleOr("simPitch", 0));
                section.putDouble("roll", ship.getDoubleOr("simRoll", 0));
                SceneFrames.geometry(section, SceneSnapshots.capture(level, base.offset(offset), WorldStore.bounds(ship)));
                if (ShipTopology.loaded(level, ship))
                    section.putIntArray("interiorMask", ShipAir.interiorMask(level, ship, offset));
                ready &= section.getBooleanOr("ready", false);
                sections.add(section);
            }
            if (ShipTopology.loaded(level, ship))
                data.putIntArray("interiorMask", ShipAir.interiorMask(level, ship, BlockPos.ZERO));
            data.put("sections", sections);
            data.putBoolean("ready", ready);
        }
        DockingTunnel.render(level, ship, data);
        data.put("players", SceneFrames.players(level, base, WorldStore.bounds(ship).box().inflate(level.dimension().equals(TravelService.SPACE) ? 72 : 2)));
        data.put("entities", SceneFrames.entities(level, base, WorldStore.bounds(ship)));
        return data;
    }

    /** EVA stays in the owner's physical frame, even outside its hull bounds. */
    public static CompoundTag observer(ServerPlayer player)
    {
        String dimension = player.level().dimension().identifier().toString();
        CompoundTag nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (var tag : WorldStore.get(player.level().getServer()).ships())
        {
            var ship = (CompoundTag) tag;
            var box = WorldStore.bounds(ship).box();
            if (!ship.getStringOr("dimension", "").equals(dimension) || !box.inflate(72).contains(player.position()))
                continue;
            double distance = box.getCenter().distanceToSqr(player.position());
            if (distance < nearestDistance)
            {
                nearest = ship;
                nearestDistance = distance;
            }
        }
        return nearest;
    }

    /**
     * Two nearest installed displays share one bounded snapshot. No per-frame readback or recursive
     * feed.
     */
    public static void refresh(MinecraftServer server)
    {
        for (var p : server.getPlayerList().getPlayers())
            SceneFrames.background(p);
    }

    /** The ships in a dimension that share this ship's local space within {@link #NEAR} (and those docked with it), nearest first, up to the most a scene draws. */
    static List<CompoundTag> neighbours(net.minecraft.server.MinecraftServer server, String dimension, CompoundTag ship)
    {
        var near = new ArrayList<CompoundTag>();
        for (var tag : WorldStore.get(server).ships())
        {
            var other = (CompoundTag) tag;
            if (other.getStringOr("dimension", "").equals(dimension) && LocalSpaces.together(ship, other) && DockingManeuver.sceneDistance(ship, other) <= NEAR * NEAR)
                near.add(other);
        }
        near.sort(Comparator.comparingDouble(other -> DockingManeuver.sceneDistance(ship, other)));
        return List.copyOf(near.subList(0, Math.min(near.size(), MAX_SUBJECTS)));
    }

    /** /nullspace viewport <x> <y> <z>: an operator opens a remote view of a block, for development. */
    private static int openViewport(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> c) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var p = c.getSource().getPlayerOrException();
        var at = net.minecraft.commands.arguments.coordinates.BlockPosArgument.getBlockPos(c, "position");
        var l = new Lease(p, p.blockPosition(), at, p.getYRot(), p.getXRot());
        l.expires = p.level().getServer().getTickCount() + 100;
        leases(p.level().getServer()).put(p.getUUID(), l);
        SceneFrames.send(p, l);
        return 1;
    }

    /** The camera or monitor is loaded, in reach, a screen block, and nothing holds it or its player. */
    private static boolean usableScreen(ServerPlayer player, BlockPos console)
    {
        var level = player.level();
        if (!level.hasChunkAt(console))
            return false;
        var state = level.getBlockState(console);
        if (!state.is(ModBlocks.MONITOR) && !state.is(ModBlocks.CAMERA))
            return false;
        return player.distanceToSqr(Vec3.atCenterOf(console)) <= 64 && player.mayInteract(level, console) && !TransferLocks.busy(player) && !TransferLocks.locked(level, console);
    }

    public static void initialize()
    {
        SceneSnapshots.initialize();
        PayloadTypeRegistry.clientboundPlay().register(Definition.TYPE, Definition.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Frame.TYPE, Frame.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(KeepAlive.TYPE, KeepAlive.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(KeepAlive.TYPE, (p, c) -> c.server().execute(() ->
        {
            var lease = leases(c.server()).get(c.player().getUUID());
            if (lease == null || !lease.id.equals(p.lease()))
                return;
            if (p.close())
            {
                leases(c.server()).remove(c.player().getUUID());
                if (lease.returnEquipment)
                {
                    try
                    {
                        EquipmentPanel.openEquipment(c.player(), lease.console);
                    }
                    catch (IllegalArgumentException unavailable)
                    {
                        c.player().sendSystemMessage(net.minecraft.network.chat.Component.literal("View closed: " + unavailable.getMessage()));
                    }
                }
                if (lease.returnMachine && !MachineMenus.open(c.player(), lease.console))
                    c.player().sendSystemMessage(net.minecraft.network.chat.Component.literal("View closed: camera or monitor is no longer reachable"));
                return;
            }
            if (Math.abs((long) p.selection()) > 10000 || !valid(c.player(), lease))
                return;
            lease.expires = c.server().getTickCount() + 100;
            if (lease.selection != p.selection())
                lease.pinnedCamera = "";
            lease.selection = p.selection();
        }));
        SYSTEM.ticking(ServerContext.Phase.SCENES, server ->
        {
            if (!SYSTEM.due(server, INTERVAL))
            {
                if ((NavigationService.moving(server) || com.nullandkale.nullspace.gameplay.navigation.PlanetApproach.moving(server)) && SYSTEM.due(server, 2))
                    refresh(server);
                return;
            }
            SceneSnapshots.expire(server);
            for (var p : server.getPlayerList().getPlayers())
            {
                SceneFrames.background(p);
                ScenePanels.panels(p);
            }
            leases(server).entrySet().removeIf(e ->
            {
                var player = server.getPlayerList().getPlayer(e.getKey());
                if (player == null || !valid(player, e.getValue()))
                    return true;
                SceneFrames.send(player, e.getValue());
                return false;
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
        {
            leases(server).remove(handler.player.getUUID());
            definitions(server).remove(handler.player.getUUID());
        });
        SYSTEM.onStopped(server ->
        {
            SceneSnapshots.clear(server);
        });
        var position = Commands.argument("position", net.minecraft.commands.arguments.coordinates.BlockPosArgument.blockPos()).executes(SceneService::openViewport);
        var viewport = Commands.literal("viewport").requires(source -> source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)).then(position);
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) -> dispatcher.register(Commands.literal("nullspace").then(viewport)));
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
        {
            String[] fields = {"x", "y", "z", "yaw", "pitch", "roll"};
            var last = Commands.argument("roll", com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(-360, 360)).executes(c ->
            {
                var player = c.getSource().getPlayerOrException();
                var ship = observer(player);
                if (ship == null || !player.level().dimension().equals(TravelService.SPACE) || TransferLocks.busy(player) || TransferLocks.locked(player.level(), WorldStore.pos(ship, "base")))
                {
                    c.getSource().sendFailure(net.minecraft.network.chat.Component.literal("Board a ship in space and finish travel before setting its" + " scene pose"));
                    return 0;
                }
                String[] keys = {"simX", "simY", "simZ", "simYaw", "simPitch", "simRoll"};
                WorldStore.get(c.getSource().getServer()).repository().mutate(new ShipRepository.ShipId(ship.getStringOr("id", "")), ShipRepository.Mutation.SIMULATION, candidate ->
                {
                    for (int n = 0; n < fields.length; n++)
                        candidate.putDouble(keys[n], com.mojang.brigadier.arguments.DoubleArgumentType.getDouble(c, fields[n]));
                });
                for (var viewer : c.getSource().getServer().getPlayerList().getPlayers())
                    SceneFrames.background(viewer);
                c.getSource().sendSuccess(() -> net.minecraft.network.chat.Component.literal("Simulated ship pose saved; physical blocks and everyone aboard stay" + " in their storage frame"), false);
                return 1;
            });
            for (int n = 4; n >= 0; n--)
                last = Commands.argument(fields[n], com.mojang.brigadier.arguments.DoubleArgumentType.doubleArg(n < 3 ? -1e12 : -360, n < 3 ? 1e12 : 360)).then(last);
            dispatcher.register(Commands.literal("nullspace").then(Commands.literal("scene").requires(source -> source.permissions().hasPermission(net.minecraft.server.permissions.Permissions.COMMANDS_GAMEMASTER)).then(Commands.literal("pose").then(last))));
        });
    }

    private SceneService()
    {
    }
}
