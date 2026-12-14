package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.model.air.Atmosphere;
import com.nullandkale.nullspace.model.air.SpatialAir;
import com.nullandkale.nullspace.model.power.MachinePower;
import com.nullandkale.nullspace.model.power.PowerBus;

import java.util.*;

import net.fabricmc.fabric.api.networking.v1.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.levelgen.structure.BoundingBox;

/**
 * The air view (docs/design/ship-systems-and-viewports.md, seeing the air): a player who switches it on is sent the air of the vessel they stand in,
 * a ship, station or hab, twice a second, as one level from 0 (none) to 15 (full) per cell in a window around them, and the faces air leaks through.
 * The client draws each cell as grey fog and each leak as a red mark. A room's air is even throughout (the simulation spreads it at once), so the fog
 * shows how full a room is and the marks show where it is losing air. It also sends each machine in the window with its power: powered, short (the
 * ship's pool gives its kind less than it draws) or off (switched off or at level 0), which the client draws as a green, amber or red shell (playtest,
 * December 6: power works like air, so it is seen like air). Only a copy for the eye: the simulation never reads it back.
 */
public final class AirView
{
    /** Its place in the server's life (docs/design/lifecycle.md). */
    private static final ServerSystem<Boolean> SYSTEM = ServerSystem.lifecycle("air-view");

    /** How often the field is sent, in server ticks: twice a second. */
    public static final int PERIOD = 10;

    /** The window around the viewer, in blocks each way: across, and up and down. */
    public static final int REACH = 24, HEIGHT = 16;

    public record Toggle(boolean on) implements CustomPacketPayload
    {
        public static final Type<Toggle> TYPE = new Type<>(Identifier.parse("nullspace:air_view_toggle"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Toggle> CODEC = StreamCodec.of((b, p) -> b.writeBoolean(p.on), b -> new Toggle(b.readBoolean()));

        @Override
        public Type<Toggle> type()
        {
            return TYPE;
        }
    }

    /** The most leaking faces sent, the worst first. */
    public static final int MAX_LEAKS = 64;

    /** The most machines sent, the nearest first. */
    public static final int MAX_MACHINES = 128;

    /** A machine's power in the view: it gets all it draws, its kind is short, or it is switched off or at level 0. */
    public static final byte POWERED = 0, SHORT = 1, OFF = 2;

    /**
     * A window of cells from {@code origin} (world position), {@code sx} by {@code sy} by {@code sz}, two 4-bit levels a byte (x fastest, then z, then y);
     * the leaking faces in it, each a cell's world position ({@code leaks}) and the side of it the air passes through ({@code sides}, a direction's index);
     * and the machines in it, each a world position ({@code machines}) and its power ({@code power}: {@link #POWERED}, {@link #SHORT} or {@link #OFF}).
     */
    public record Field(BlockPos origin, int sx, int sy, int sz, byte[] levels, long[] leaks, byte[] sides, long[] machines, byte[] power) implements CustomPacketPayload
    {

        public static final Type<Field> TYPE = new Type<>(Identifier.parse("nullspace:air_view_field"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Field> CODEC = StreamCodec.of((b, p) ->
        {
            b.writeBlockPos(p.origin);
            b.writeVarInt(p.sx);
            b.writeVarInt(p.sy);
            b.writeVarInt(p.sz);
            b.writeByteArray(p.levels);
            b.writeVarInt(p.leaks.length);
            for (int i = 0; i < p.leaks.length; i++)
            {
                b.writeLong(p.leaks[i]);
                b.writeByte(p.sides[i]);
            }
            b.writeVarInt(p.machines.length);
            for (int i = 0; i < p.machines.length; i++)
            {
                b.writeLong(p.machines[i]);
                b.writeByte(p.power[i]);
            }
        }, b ->
        {
            var origin = b.readBlockPos();
            int sx = b.readVarInt(), sy = b.readVarInt(), sz = b.readVarInt();
            if (sx < 0 || sy < 0 || sz < 0 || sx > 2 * REACH + 1 || sy > 2 * HEIGHT + 1 || sz > 2 * REACH + 1)
                throw new IllegalArgumentException("Invalid air view window");
            var levels = b.readByteArray((sx * sy * sz + 1) / 2 + 1);
            int count = b.readVarInt();
            if (count < 0 || count > MAX_LEAKS)
                throw new IllegalArgumentException("Invalid air view leaks");
            var leaks = new long[count];
            var sides = new byte[count];
            for (int i = 0; i < count; i++)
            {
                leaks[i] = b.readLong();
                sides[i] = (byte) Math.floorMod(b.readByte(), 6);
            }
            int machineCount = b.readVarInt();
            if (machineCount < 0 || machineCount > MAX_MACHINES)
                throw new IllegalArgumentException("Invalid air view machines");
            var machines = new long[machineCount];
            var power = new byte[machineCount];
            for (int i = 0; i < machineCount; i++)
            {
                machines[i] = b.readLong();
                power[i] = (byte) Math.clamp(b.readByte(), POWERED, OFF);
            }
            return new Field(origin, sx, sy, sz, levels, leaks, sides, machines, power);
        });

        public static final Field EMPTY = new Field(BlockPos.ZERO, 0, 0, 0, new byte[0], new long[0], new byte[0], new long[0], new byte[0]);

        /** The level, 0 to 15, of the cell at window coordinates. */
        public int level(int x, int y, int z)
        {
            int i = x + z * sx + y * sx * sz;
            int b = levels[i >> 1] & 0xff;
            return (i & 1) == 0 ? b & 15 : b >> 4;
        }

        @Override
        public Type<Field> type()
        {
            return TYPE;
        }
    }

    private static final Set<UUID> VIEWERS = new HashSet<>();

    public static void initialize()
    {
        PayloadTypeRegistry.serverboundPlay().register(Toggle.TYPE, Toggle.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Field.TYPE, Field.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(Toggle.TYPE, (packet, context) -> context.server().execute(() ->
        {
            if (packet.on())
                VIEWERS.add(context.player().getUUID());
            else
                VIEWERS.remove(context.player().getUUID());
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> VIEWERS.remove(handler.getPlayer().getUUID()));
        SYSTEM.ticking(ServerContext.Phase.SESSIONS, server ->
        {
            if (SYSTEM.due(server, PERIOD) && !VIEWERS.isEmpty())
                sendAll(server);
        });
    }

    /** True while the player has the air view on. */
    public static boolean viewing(ServerPlayer player)
    {
        return VIEWERS.contains(player.getUUID());
    }

    static void sendAll(MinecraftServer server)
    {
        for (var player : server.getPlayerList().getPlayers())
            if (VIEWERS.contains(player.getUUID()) && ServerPlayNetworking.canSend(player, Field.TYPE))
                ServerPlayNetworking.send(player, field(player));
    }

    /** The air around the player in the vessel they stand in, or an empty field outside every vessel. */
    public static Field field(ServerPlayer player)
    {
        var level = player.level();
        var eye = BlockPos.containing(player.getEyePosition());
        var vessel = WorldStore.get(level.getServer()).at(level, eye);
        if (vessel == null || !ShipSystems.enabled(vessel))
            return Field.EMPTY;
        var r = ShipSystems.runtime(level, vessel);
        var air = r.air;
        if (air == null)
            return Field.EMPTY;
        var grid = ShipSystems.grid(vessel);
        var base = WorldStore.pos(vessel, "base");
        var local = eye.subtract(base);
        int x0 = Math.max(0, local.getX() - REACH), x1 = Math.min(grid.width() - 1, local.getX() + REACH);
        int y0 = Math.max(0, local.getY() - HEIGHT), y1 = Math.min(grid.height() - 1, local.getY() + HEIGHT);
        int z0 = Math.max(0, local.getZ() - REACH), z1 = Math.min(grid.depth() - 1, local.getZ() + REACH);
        if (x1 < x0 || y1 < y0 || z1 < z0)
            return Field.EMPTY;
        int sx = x1 - x0 + 1, sy = y1 - y0 + 1, sz = z1 - z0 + 1;
        var levels = new byte[(sx * sy * sz + 1) / 2];
        for (int y = 0; y < sy; y++)
            for (int z = 0; z < sz; z++)
                for (int x = 0; x < sx; x++)
                {
                    int cell = grid.index(x0 + x, y0 + y, z0 + z);
                    int value = cell >= 0 && cell < air.length ? Math.clamp((SpatialAir.percent(air[cell]) * 15 + 50) / 100, 0, 15) : 0;
                    int i = x + z * sx + y * sx * sz;
                    levels[i >> 1] |= (byte) ((i & 1) == 0 ? value : value << 4);
                }
        // The leaking faces in the window, the worst first. A flow's direction is the way the air moves, out of the room or into it; the face is on the side
        // of the cell that is not the room's own.
        var flows = r.flows.stream().filter(f -> f.exterior() && f.amount() > 0).sorted(Comparator.comparingInt(SpatialAir.Flow::amount).reversed()).toList();
        var leaks = new ArrayList<Long>();
        var sides = new ArrayList<Byte>();
        for (var flow : flows)
        {
            if (leaks.size() >= MAX_LEAKS)
                break;
            int cell = flow.cell();
            int x = grid.x(cell), y = grid.y(cell), z = grid.z(cell);
            if (x < x0 || x > x1 || y < y0 || y > y1 || z < z0 || z > z1)
                continue;
            var side = leakSide(r, grid, flow);
            if (side == null)
                continue;
            leaks.add(base.offset(x, y, z).asLong());
            sides.add((byte) side.ordinal());
        }
        var leakArray = new long[leaks.size()];
        var sideArray = new byte[sides.size()];
        for (int i = 0; i < leakArray.length; i++)
        {
            leakArray[i] = leaks.get(i);
            sideArray[i] = sides.get(i);
        }
        var window = new BoundingBox(base.getX() + x0, base.getY() + y0, base.getZ() + z0, base.getX() + x1, base.getY() + y1, base.getZ() + z1);
        var shown = machines(level, vessel, r, window, eye);
        var machineArray = new long[shown.size()];
        var powerArray = new byte[shown.size()];
        for (int i = 0; i < machineArray.length; i++)
        {
            machineArray[i] = shown.get(i).getKey().asLong();
            powerArray[i] = shown.get(i).getValue();
        }
        return new Field(base.offset(x0, y0, z0), sx, sy, sz, levels, leakArray, sideArray, machineArray, powerArray);
    }

    /** The machines in the window that draw power (doors aside), the nearest first, each with its power for the view. */
    static List<Map.Entry<BlockPos, Byte>> machines(ServerLevel level, CompoundTag vessel, ShipRuntime r, BoundingBox window, BlockPos eye)
    {
        ShipSystems.power(level, vessel, PowerBus.System.CONTROLS);
        var out = new ArrayList<Map.Entry<BlockPos, Byte>>();
        for (var p : r.equipment)
        {
            if (!window.isInside(p))
                continue;
            var kind = PowerSystem.kind(level.getBlockState(p));
            if (kind == null || kind == MachinePower.Kind.DOORS)
                continue;
            byte power = !ShipSystems.active(r, p) || PowerSystem.level(r, p, kind) == 0 ? OFF : ShipSystems.shortOf(r, kind.system()) ? SHORT : POWERED;
            out.add(Map.entry(p.immutable(), power));
        }
        out.sort(Comparator.comparingDouble(e -> e.getKey().distSqr(eye)));
        return out.size() > MAX_MACHINES ? List.copyOf(out.subList(0, MAX_MACHINES)) : out;
    }

    /**
     * The side of a leaking cell the air passes through. A flow's direction is the way the air moves, out of the room or into it, so the face is the side whose
     * neighbour is not the room's own. Null for a flow with no direction (an Air Supply's).
     */
    static Direction leakSide(ShipRuntime r, Atmosphere.Grid grid, SpatialAir.Flow flow)
    {
        Direction side = null;
        for (var d : Direction.values())
            if (d.getStepX() == flow.dx() && d.getStepY() == flow.dy() && d.getStepZ() == flow.dz())
                side = d;
        if (side == null)
            return null;
        int cell = flow.cell();
        int nx = grid.x(cell) + side.getStepX(), ny = grid.y(cell) + side.getStepY(), nz = grid.z(cell) + side.getStepZ();
        int room = r.atmosphere == null ? -1 : r.atmosphere.roomAt()[cell];
        if (room >= 0 && nx >= 0 && ny >= 0 && nz >= 0 && nx < grid.width() && ny < grid.height() && nz < grid.depth() && r.atmosphere.roomAt()[grid.index(nx, ny, nz)] == room)
            return side.getOpposite();
        return side;
    }

    private AirView()
    {
    }
}
