package com.nullandkale.nullspace.gameplay.computer;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.content.synth.Synths;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.ShipRepository;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.combat.ShipCombat;
import com.nullandkale.nullspace.gameplay.navigation.Jumps;
import com.nullandkale.nullspace.gameplay.navigation.Piloting;
import com.nullandkale.nullspace.gameplay.ownership.ShipTitles;
import com.nullandkale.nullspace.gameplay.ship.ShipDiagnostics;
import com.nullandkale.nullspace.gameplay.ship.ShipService;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSensors;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsConsole;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.computer.ComputerImageCodec;
import com.nullandkale.nullspace.model.computer.FairScheduler;
import com.nullandkale.nullspace.model.computer.ScriptLanguage;
import com.nullandkale.nullspace.model.computer.VirtualComputer;
import com.nullandkale.nullspace.model.flight.FlightDynamics;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.fabricmc.fabric.api.event.lifecycle.v1.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.*;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;

/**
 * Authoritative virtual computers. The only guest/world crossing is the explicit device dispatcher.
 */
public final class ComputerService
{
    public static final int MAX_SCREEN_LENGTH = 131072; // A bounded 80x25 snapshot with per-cell RGB styles.

    public record Screen(UUID session, String text, boolean open) implements CustomPacketPayload
    {

        public static final Type<Screen> TYPE = new Type<>(Identifier.parse("nullspace:computer_screen"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Screen> CODEC = StreamCodec.of((b, p) ->
        {
            b.writeUUID(p.session);
            b.writeUtf(p.text, MAX_SCREEN_LENGTH);
            b.writeBoolean(p.open);
        }, b -> new Screen(b.readUUID(), b.readUtf(MAX_SCREEN_LENGTH), b.readBoolean()));

        @Override
        public Type<Screen> type()
        {
            return TYPE;
        }
    }

    public record Input(UUID session, String text, boolean close) implements CustomPacketPayload
    {

        public static final Type<Input> TYPE = new Type<>(Identifier.parse("nullspace:computer_input"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Input> CODEC = StreamCodec.of((b, p) ->
        {
            b.writeUUID(p.session);
            b.writeUtf(p.text, 2048);
            b.writeBoolean(p.close);
        }, b -> new Input(b.readUUID(), b.readUtf(2048), b.readBoolean()));

        @Override
        public Type<Input> type()
        {
            return TYPE;
        }
    }

    private static final class Machine
    {
        final MinecraftServer server;
        final String id;
        String ship, dimension;
        long position;
        final UUID owner;
        final VirtualComputer computer;
        boolean powered = true, imageFault;
        String lastImage = "";
        int callTick, calls;

        Machine(MinecraftServer server, String ship, String dimension, long position, CompoundTag data)
        {
            this.server = server;
            this.ship = ship;
            this.dimension = dimension;
            this.position = position;
            id = data.getStringOr("id", UUID.randomUUID().toString());
            powered = data.getBooleanOr("powered", true);
            UUID savedOwner;
            try
            {
                savedOwner = UUID.fromString(data.getStringOr("owner", new UUID(0, 0).toString()));
            }
            catch (IllegalArgumentException invalid)
            {
                savedOwner = new UUID(0, 0);
                imageFault = true;
            }
            owner = savedOwner;
            computer = new VirtualComputer((name, args) -> device(this, name, args));
            try
            {
                if (imageFault)
                    throw new IllegalArgumentException("Invalid saved computer owner");
                String image = ComputerImageCodec.decode(data.get("image"));
                if (!image.isEmpty())
                {
                    computer.restore(image);
                    lastImage = image;
                }
            }
            catch (RuntimeException invalid)
            {
                imageFault = true;
                computer.write("\r\nSaved computer image is preserved but cannot be restored: " + invalid.getMessage() + "\r\nThis computer is read-only until its saved image is repaired.\r\n");
            }
        }
    }

    /**
     * A player's terminal session: it lives while the screen is open and the player can use the computer ({@link #valid}), and ends on the close packet, on
     * disconnect, or when that check fails. Typed input waits in {@link #queued}, at most {@link #QUEUE} characters (the client's own limit); the computer
     * takes up to {@link #TAKEN} of it each tick, and a full queue refuses more until it has.
     */
    private static final class Session
    {
        static final int QUEUE = 32768, TAKEN = 512;
        final UUID id = UUID.randomUUID();
        final Machine machine;
        final StringBuilder queued = new StringBuilder();
        int lastRevision = -1;

        Session(Machine m)
        {
            machine = m;
        }
    }

    private static final class State
    {
        boolean hydrated;
        int deviceTick, deviceCalls, inspections;
        int executionTick, instructions;
        final FairScheduler<Machine> scheduler = new FairScheduler<>();
        final Map<String, Machine> machines = new LinkedHashMap<>();
        final Map<UUID, Session> sessions = new HashMap<>();
    }

    private static final ServerSystem<State> KEY = ServerSystems.register(ServerSystem.holding("computers", server -> new State()));

    private static State state(MinecraftServer s)
    {
        return KEY.state(s);
    }

    private static CompoundTag ship(Machine m)
    {
        return WorldStore.get(m.server).repository().find(m.ship);
    }

    private record Location(ServerLevel level, BlockPos position, CompoundTag ship)
    {}

    private static final class RemovedTerminal extends IllegalArgumentException
    {
        RemovedTerminal()
        {
            super("Computer block was removed");
        }
    }

    private static Location locate(Machine m)
    {
        var ship = ship(m);
        if (!m.ship.isEmpty() && ship == null)
            throw new ScriptLanguage.Unavailable("Ship metadata is unavailable");
        if (ship != null && ShipTitles.stored(ship))
            throw new ScriptLanguage.Unavailable("Ship is stored");
        String dim = ship == null ? m.dimension : ship.getStringOr("dimension", "");
        var level = WorldStore.level(m.server, dim);
        var pos = ship == null ? BlockPos.of(m.position) : WorldStore.pos(ship, "base").offset(BlockPos.of(m.position));
        if (!level.hasChunkAt(pos) || ship != null && !ShipTopology.loaded(level, ship))
            throw new ScriptLanguage.Unavailable("Ship chunks are not fully loaded");
        if (TransferLocks.locked(level, pos))
            throw new ScriptLanguage.Unavailable("Ship is in transit");
        if (!level.getBlockState(pos).is(ModBlocks.TERMINAL))
            throw new RemovedTerminal();
        return new Location(level, pos, ship);
    }

    private static CompoundTag record(Machine m)
    {
        var vessel = ship(m);
        String field = vessel == null ? "standaloneComputers" : "computers";
        var parent = vessel == null ? null : vessel;
        if (parent != null && !parent.contains(field))
            parent.put(field, new CompoundTag());
        String key = vessel == null ? m.dimension + "/" + m.position : Long.toString(m.position);
        var map = parent == null ? WorldStore.get(m.server).section(field) : parent.getCompoundOrEmpty(field);
        if (!map.contains(key))
            map.put(key, new CompoundTag());
        return map.getCompoundOrEmpty(key);
    }

    private static void save(Machine m)
    {
        if (m.imageFault)
            return;
        var r = record(m);
        boolean changed = !r.getStringOr("id", "").equals(m.id) || !r.getStringOr("owner", "").equals(m.owner.toString()) || !r.contains("powered") || r.getBooleanOr("powered", true) != m.powered;
        r.putString("id", m.id);
        r.putString("owner", m.owner.toString());
        if (!m.imageFault)
        {
            String image = m.computer.save();
            if (!image.equals(m.lastImage) || !(r.get("image") instanceof CompoundTag))
            {
                r.put("image", ComputerImageCodec.encode(image));
                m.lastImage = image;
                changed = true;
            }
        }
        r.putBoolean("powered", m.powered);
        if (changed)
            WorldStore.get(m.server).requestSave();
    }

    public static void replaced(MinecraftServer server, ShipRepository.Mutation mutation)
    {
        if (mutation != ShipRepository.Mutation.RECOVERY)
            return;
        var runtime = KEY.existing(server);
        if (runtime == null)
            return;
        for (var entry : runtime.sessions.entrySet())
        {
            var player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null && ServerPlayNetworking.canSend(player, Screen.TYPE))
                ServerPlayNetworking.send(player, new Screen(entry.getValue().id, "", false));
        }
        runtime.sessions.clear();
        runtime.machines.clear();
        runtime.hydrated = false;
    }

    /** Keep running guests at the same physical terminal when a ground allocation origin changes. */
    public static void rebase(MinecraftServer server, String ship, BlockPos delta)
    {
        var runtime = KEY.existing(server);
        if (runtime == null || delta.equals(BlockPos.ZERO))
            return;
        for (var machine : runtime.machines.values())
            if (machine.ship.equals(ship))
                machine.position = BlockPos.of(machine.position).offset(delta).asLong();
    }

    private static void hydrate(MinecraftServer server)
    {
        var r = state(server);
        if (r.hydrated)
            return;
        r.hydrated = true;
        var store = WorldStore.get(server);
        for (var t : store.ships())
        {
            var s = (CompoundTag) t;
            var map = s.getCompoundOrEmpty("computers");
            for (String key : map.keySet())
            {
                if (r.machines.size() >= 256)
                    break;
                var data = map.getCompoundOrEmpty(key);
                // A computer whose terminal was broken keeps its disk, but takes no slot until a terminal stands there again (open).
                if (data.getBooleanOr(REMOVED, false))
                    continue;
                try
                {
                    var m = new Machine(server, s.getStringOr("id", ""), "", Long.parseLong(key), data);
                    r.machines.put(m.id, m);
                }
                catch (RuntimeException error)
                {
                    NullSpace.LOGGER.warn("Computer image unavailable", error);
                }
            }
        }
        var map = store.section("standaloneComputers");
        for (String key : map.keySet())
        {
            if (r.machines.size() >= 256)
                break;
            int slash = key.lastIndexOf('/');
            if (slash < 0 || map.getCompoundOrEmpty(key).getBooleanOr(REMOVED, false))
                continue;
            try
            {
                var m = new Machine(server, "", key.substring(0, slash), Long.parseLong(key.substring(slash + 1)), map.getCompoundOrEmpty(key));
                r.machines.put(m.id, m);
            }
            catch (RuntimeException error)
            {
                NullSpace.LOGGER.warn("Standalone computer image unavailable", error);
            }
        }
    }

    public static void open(ServerPlayer player, BlockPos position)
    {
        var level = player.level();
        if (!canUseTerminal(player, level, position))
            return;
        var server = level.getServer();
        hydrate(server);
        var r = state(server);
        var vessel = WorldStore.get(server).at(level, position);
        if (vessel == null)
            try
            {
                vessel = ShipTopology.resolve(level, position);
            }
            catch (IllegalArgumentException ignored)
            {
            }
        retireRemoved(r);
        String shipId = vessel == null ? "" : vessel.getStringOr("id", "");
        long local = vessel == null ? position.asLong() : position.subtract(WorldStore.pos(vessel, "base")).asLong();
        String dim = vessel == null ? level.dimension().identifier().toString() : "";
        Machine machine = r.machines.values().stream().filter(m -> m.ship.equals(shipId) && m.dimension.equals(dim) && m.position == local).findFirst().orElse(null);
        if (machine == null)
        {
            if (r.machines.size() >= 256)
            {
                player.sendSystemMessage(Component.literal("World computer limit reached"));
                return;
            }
            // A terminal placed where a broken one stood gets that computer back, its files and jobs included.
            var records = vessel == null ? WorldStore.get(server).section("standaloneComputers") : vessel.getCompoundOrEmpty("computers");
            String key = vessel == null ? dim + "/" + local : Long.toString(local);
            var saved = records.getCompoundOrEmpty(key);
            if (saved.getBooleanOr(REMOVED, false) && !saved.getStringOr("id", "").isEmpty())
            {
                saved.remove(REMOVED);
                machine = new Machine(server, shipId, dim, local, saved);
                WorldStore.get(server).requestSave();
            }
            else
            {
                var data = new CompoundTag();
                data.putString("id", UUID.randomUUID().toString());
                data.putString("owner", player.getUUID().toString());
                machine = new Machine(server, shipId, dim, local, data);
            }
            r.machines.put(machine.id, machine);
            save(machine);
        }
        var session = new Session(machine);
        r.sessions.put(player.getUUID(), session);
        ServerPlayNetworking.send(player, new Screen(session.id, snapshot(machine.computer), true));
        session.lastRevision = machine.computer.revision();
    }

    private static boolean valid(ServerPlayer p, Session s)
    {
        if (p == null || !p.isAlive() || TransferLocks.busy(p))
            return false;
        try
        {
            var l = locate(s.machine);
            return p.level() == l.level && p.distanceToSqr(l.position.getX() + .5, l.position.getY() + .5, l.position.getZ() + .5) <= 64 && p.mayInteract(l.level, l.position);
        }
        catch (RuntimeException e)
        {
            return false;
        }
    }

    public static void input(ServerPlayer p, Input input)
    {
        var s = state(p.level().getServer()).sessions.get(p.getUUID());
        if (s == null || !s.id.equals(input.session) || !valid(p, s))
            return;
        if (input.close)
        {
            save(s.machine);
            state(p.level().getServer()).sessions.remove(p.getUUID());
            return;
        }
        if (s.machine.imageFault || s.queued.length() + input.text.length() > Session.QUEUE)
            return;
        s.queued.append(input.text);
    }

    /** Typed input of a player's session the computer has not taken yet, in characters; 0 without a session. */
    public static int queuedInput(ServerPlayer player)
    {
        var s = state(player.level().getServer()).sessions.get(player.getUUID());
        return s == null ? 0 : s.queued.length();
    }

    /**
     * Each computer takes the next part of its sessions' typed input, up to {@link Session#TAKEN} characters each. The system does this every tick, before
     * the computers run; a test that types calls it to have the input taken now.
     */
    public static void takeInput(MinecraftServer server)
    {
        for (var e : state(server).sessions.entrySet())
        {
            var s = e.getValue();
            if (s.queued.isEmpty() || s.machine.imageFault || !valid(server.getPlayerList().getPlayer(e.getKey()), s))
                continue;
            int n = Math.min(s.queued.length(), Session.TAKEN);
            // Never split a character outside the basic plane between two takes.
            if (n < s.queued.length() && Character.isHighSurrogate(s.queued.charAt(n - 1)))
                n--;
            String text = s.queued.substring(0, n);
            s.queued.delete(0, n);
            s.machine.computer.input(text);
        }
    }

    private static String snapshot(VirtualComputer c)
    {
        return c.display.snapshot();
    }

    public static UUID session(ServerPlayer player)
    {
        var s = state(player.level().getServer()).sessions.get(player.getUUID());
        return s != null && valid(player, s) ? s.id : new UUID(0, 0);
    }

    private static void adopt(Machine m)
    {
        if (!m.ship.isEmpty())
            return;
        ServerLevel level;
        try
        {
            level = WorldStore.level(m.server, m.dimension);
        }
        catch (IllegalArgumentException absent)
        {
            return;
        }
        var old = BlockPos.of(m.position);
        var vessel = WorldStore.get(m.server).at(level, old);
        if (vessel == null)
            return;
        var savedRecord = record(m).copy();
        String key = m.dimension + "/" + m.position;
        WorldStore.get(m.server).section("standaloneComputers").remove(key);
        m.ship = vessel.getStringOr("id", "");
        m.dimension = "";
        m.position = old.subtract(WorldStore.pos(vessel, "base")).asLong();
        record(m).merge(savedRecord);
        save(m);
    }

    /** Per-server execution counters for diagnostics; reading them does not create runtime state. */
    public record Usage(int tick, int instructions, int deviceCalls, int inspections, int machines)
    {}

    /** Whether the computer with this id is in the live registry. Reading it does not create runtime state. */
    public static boolean running(MinecraftServer server, String id)
    {
        var r = KEY.existing(server);
        return r != null && r.machines.containsKey(id);
    }

    public static Usage usage(MinecraftServer server)
    {
        var r = KEY.existing(server);
        if (r == null)
            return new Usage(server.getTickCount(), 0, 0, 0, 0);
        return new Usage(r.executionTick, r.instructions, r.deviceTick == r.executionTick ? r.deviceCalls : 0, r.deviceTick == r.executionTick ? r.inspections : 0, r.machines.size());
    }

    private static Object device(Machine m, String name, List<Object> args)
    {
        int tick = m.server.getTickCount();
        if (m.callTick != tick)
        {
            m.callTick = tick;
            m.calls = 0;
        }
        if (++m.calls > 32)
            throw new ScriptLanguage.Unavailable("Device call budget reached", 1);
        if (args.size() > 16 || args.stream().anyMatch(a -> ScriptLanguage.text(a).length() > 256))
            throw new IllegalArgumentException("Device arguments exceed limit");
        var l = locate(m);
        var ship = l.ship;
        if (ship == null)
            throw new ScriptLanguage.Unavailable("Connect this terminal to a registered ship");
        if (!ShipSystems.connected(l.level, ship).contains(l.position) || !ShipSystems.active(ship, l.position))
            throw new IllegalArgumentException("Computer is disconnected or disabled");
        if (ShipSystems.power(l.level, ship, PowerBus.System.CONTROLS) == 0)
            throw new ScriptLanguage.Unavailable("Controls have no power");
        var runtime = state(m.server);
        if (runtime.deviceTick != tick)
        {
            runtime.deviceTick = tick;
            runtime.deviceCalls = 0;
            runtime.inspections = 0;
        }
        if (runtime.deviceCalls >= 64 || name.equals("inspect") && runtime.inspections >= 2)
            throw new ScriptLanguage.Unavailable("Server device budget reached", 1);
        runtime.deviceCalls++;
        if (name.equals("inspect"))
            runtime.inspections++;
        String argument = String.join(" ", args.stream().map(ScriptLanguage::text).toList());
        var helm = WorldStore.pos(ship, "controller");
        return switch (name)
        {
            case "status" -> SystemsConsole.summary(l.level, ship);
            case "synth" -> Synths.command(l.level, ship, l.position, args.stream().map(ScriptLanguage::text).toList());
            case "rooms" -> ShipAir.rooms(l.level, ship).stream().limit(128).map(r -> Map.of("id", r.number(), "oxygen", r.oxygenPercent(), "volume", r.volume(), "leaks", r.leaks())).toList();
            case "pressure" ->
            {
                if (args.size() != 3)
                    throw new IllegalArgumentException("ship.pressure(x,y,z)");
                int x = (int) ScriptLanguage.number(args.get(0)), y = (int) ScriptLanguage.number(args.get(1)), z = (int) ScriptLanguage.number(args.get(2));
                yield ShipAir.pressure(l.level, ship, x, y, z);
            }
            case "targets" -> ShipSensors.targets(l.level, ship);
            case "contacts" -> ShipSensors.contacts(l.level, ship);
            case "scan" -> ShipSensors.scan(l.level, ship, argument.equals("long") || argument.equals("long_range"));
            case "fire" -> ShipCombat.fire(l.level, ship, l.position, null);
            case "stop" ->
            {
                Piloting.automate(l.level, ship, l.position, m.id, FlightDynamics.BRAKE, 1);
                Piloting.stop(ship);
                yield "Stopped";
            }
            case "thrust", "pilot" ->
            {
                if (args.size() != 2)
                    throw new IllegalArgumentException("ship.thrust('forward left', ticks)");
                int buttons = 0;
                for (String word : ScriptLanguage.text(args.getFirst()).toLowerCase(Locale.ROOT).split(" +"))
                    buttons |= switch (word)
                    {
                        case "forward" -> FlightDynamics.FORWARD;
                        case "reverse" -> FlightDynamics.REVERSE;
                        case "left" -> FlightDynamics.LEFT;
                        case "right" -> FlightDynamics.RIGHT;
                        case "up" -> FlightDynamics.UP;
                        case "down" -> FlightDynamics.DOWN;
                        case "roll_left" -> FlightDynamics.ROLL_LEFT;
                        case "roll_right" -> FlightDynamics.ROLL_RIGHT;
                        case "pitch_up" -> FlightDynamics.PITCH_UP;
                        case "pitch_down" -> FlightDynamics.PITCH_DOWN;
                        case "brake" -> FlightDynamics.BRAKE;
                        default -> throw new IllegalArgumentException("Unknown flight control: " + word);
                    };
                yield Piloting.automate(l.level, ship, l.position, m.id, buttons, (int) ScriptLanguage.number(args.get(1)));
            }
            case "inspect" -> ShipDiagnostics.summary(l.level, ShipService.preflight(l.level, helm).scan());
            case "launch", "land", "jump" ->
            {
                var actor = crewAtHelm(m.server, l.level, helm);
                if (name.equals("jump"))
                    Jumps.jump(actor, helm, argument);
                else
                    TravelService.request(actor, helm, name.equals("land") ? argument : "", ShipService.preflight(l.level, helm));
                yield "Travel requested";
            }
            case "cameras" -> ShipSystems.connected(l.level, ship).stream().filter(p -> l.level.getBlockState(p).is(ModBlocks.CAMERA)).map(p -> p.subtract(WorldStore.pos(ship, "base")).toShortString()).toList();
            case "camera" ->
            {
                int channel = (int) ScriptLanguage.number(args.getFirst());
                long count = ShipSystems.connected(l.level, ship).stream().filter(p -> l.level.getBlockState(p).is(ModBlocks.CAMERA)).count();
                if (channel < 0 || channel >= count)
                    throw new IllegalArgumentException("Camera channel out of range");
                if (!ship.contains("monitorChannels"))
                    ship.put("monitorChannels", new CompoundTag());
                for (var p : ShipSystems.connected(l.level, ship))
                    if (l.level.getBlockState(p).is(ModBlocks.MONITOR))
                        ship.getCompoundOrEmpty("monitorChannels").putInt(Long.toString(p.subtract(WorldStore.pos(ship, "base")).asLong()), channel);
                yield "Selected camera " + channel;
            }
            case "level", "doors", "devices", "device", "groups", "group", "supply", "air" -> SystemsConsole.automation(l.level, ship, l.position, name + (argument.isBlank() ? "" : " " + argument));
            default -> throw new IllegalArgumentException("Unknown ship API: " + name);
        };
    }

    public static void flush(MinecraftServer server)
    {
        var s = KEY.existing(server);
        if (s != null)
        {
            retireRemoved(s);
            for (var m : s.machines.values())
            {
                adopt(m);
                save(m);
            }
        }
    }

    /** Marks a saved computer whose terminal was broken: it keeps its disk, takes no slot, and comes back when a terminal is placed at its spot. */
    private static final String REMOVED = "terminalRemoved";

    /**
     * Retire only a loaded terminal confirmed gone, never a cold, stored or moving computer. It leaves the running registry (its slot is free at once) and its
     * sessions end; its saved disk stays, marked, for a terminal placed at the same spot.
     */
    private static void retireRemoved(State runtime)
    {
        if (TravelService.worldMutation())
            return;
        for (var iterator = runtime.machines.values().iterator(); iterator.hasNext();)
        {
            var machine = iterator.next();
            adopt(machine);
            // A ship that no longer exists took its computers' disks with its record: its machines leave the registry and their slots are free.
            if (!machine.ship.isEmpty() && ship(machine) == null)
            {
                iterator.remove();
                endSessions(runtime, machine);
                continue;
            }
            try
            {
                locate(machine);
            }
            catch (RemovedTerminal gone)
            {
                save(machine);
                var vessel = ship(machine);
                var records = machine.ship.isEmpty() ? WorldStore.get(machine.server).section("standaloneComputers") : vessel.getCompoundOrEmpty("computers");
                String key = machine.ship.isEmpty() ? machine.dimension + "/" + machine.position : Long.toString(machine.position);
                if (records.getCompoundOrEmpty(key).getStringOr("id", "").equals(machine.id))
                {
                    records.getCompoundOrEmpty(key).putBoolean(REMOVED, true);
                    WorldStore.get(machine.server).requestSave();
                }
                iterator.remove();
                endSessions(runtime, machine);
            }
            catch (ScriptLanguage.Unavailable | IllegalArgumentException unavailable)
            {
                // Missing dimensions/metadata and unloaded or locked hulls are not destruction.
            }
        }
    }

    /** Ends the sessions on a machine that left the registry, closing their screens. */
    private static void endSessions(State runtime, Machine machine)
    {
        runtime.sessions.entrySet().removeIf(entry ->
        {
            if (entry.getValue().machine != machine)
                return false;
            var player = machine.server.getPlayerList().getPlayer(entry.getKey());
            if (player != null && ServerPlayNetworking.canSend(player, Screen.TYPE))
                ServerPlayNetworking.send(player, new Screen(entry.getValue().id, "", false));
            return true;
        });
    }

    /** The terminal is loaded and still a terminal, within reach, and neither it nor the player is held by a move. */
    private static boolean canUseTerminal(ServerPlayer player, ServerLevel level, BlockPos position)
    {
        if (!level.hasChunkAt(position) || !level.getBlockState(position).is(ModBlocks.TERMINAL))
            return false;
        if (player.distanceToSqr(position.getX() + .5, position.getY() + .5, position.getZ() + .5) > 64 || !player.mayInteract(level, position))
            return false;
        return !TransferLocks.busy(player) && !TransferLocks.locked(level, position);
    }

    /** A crew member standing at the helm, who travel is done on behalf of. */
    private static ServerPlayer crewAtHelm(MinecraftServer server, ServerLevel level, BlockPos helm)
    {
        for (var player : server.getPlayerList().getPlayers())
            if (player.level() == level && player.distanceToSqr(helm.getX() + .5, helm.getY() + .5, helm.getZ() + .5) <= 64 && player.mayInteract(level, helm))
                return player;
        throw new ScriptLanguage.Unavailable("Someone aboard must take the helm before travel");
    }

    public static void initialize()
    {
        PayloadTypeRegistry.clientboundPlay().register(Screen.TYPE, Screen.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Input.TYPE, Input.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Input.TYPE, (p, c) -> c.server().execute(() -> input(c.player(), p)));
        KEY.ticking(ServerContext.Phase.COMPUTERS, server ->
        {
            hydrate(server);
            retireRemoved(state(server));
            takeInput(server);
            var r = state(server);
            r.executionTick = server.getTickCount();
            int budget = 4096, remaining = r.machines.size();
            var machines = r.scheduler.order(r.machines.values());
            for (var m : machines)
            {
                boolean loaded = false;
                try
                {
                    var l = locate(m);
                    loaded = true;
                    m.powered = l.ship == null || ShipSystems.connected(l.level, l.ship).contains(l.position) && ShipSystems.active(l.ship, l.position) && ShipSystems.power(l.level, l.ship, PowerBus.System.CONTROLS) > 0;
                }
                catch (ScriptLanguage.Unavailable waiting)
                {
                }
                catch (IllegalArgumentException removed)
                {
                    m.powered = false;
                }
                boolean attended = r.sessions.entrySet().stream().anyMatch(e -> e.getValue().machine == m && valid(server.getPlayerList().getPlayer(e.getKey()), e.getValue()));
                budget -= m.computer.tick(attended && loaded, m.powered && !m.imageFault, FairScheduler.quantum(budget, remaining--, 256));
            }
            r.instructions = 4096 - budget;
            var sessions = r.sessions.entrySet().iterator();
            while (sessions.hasNext())
            {
                var e = sessions.next();
                var p = server.getPlayerList().getPlayer(e.getKey());
                var s = e.getValue();
                if (!valid(p, s))
                {
                    if (p != null && ServerPlayNetworking.canSend(p, Screen.TYPE))
                        ServerPlayNetworking.send(p, new Screen(s.id, "", false));
                    sessions.remove();
                    continue;
                }
                if (KEY.due(server, 2) && s.lastRevision != s.machine.computer.revision())
                {
                    ServerPlayNetworking.send(p, new Screen(s.id, snapshot(s.machine.computer), false));
                    s.lastRevision = s.machine.computer.revision();
                }
            }
        }).alsoEvery(20, ComputerService::flush);
        KEY.onStopping(server ->
        {
            flush(server);
            WorldStore.get(server).requestSave();
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
        {
            var r = KEY.existing(server);
            if (r != null)
            {
                var s = r.sessions.remove(handler.player.getUUID());
                if (s != null)
                    save(s.machine);
            }
        });
    }

    private ComputerService()
    {
    }
}
