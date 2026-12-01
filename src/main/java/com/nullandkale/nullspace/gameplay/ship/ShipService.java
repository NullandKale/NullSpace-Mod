package com.nullandkale.nullspace.gameplay.ship;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.combat.ShipCombat;
import com.nullandkale.nullspace.gameplay.navigation.Jumps;
import com.nullandkale.nullspace.gameplay.navigation.NavigationService;
import com.nullandkale.nullspace.gameplay.navigation.Piloting;
import com.nullandkale.nullspace.gameplay.navigation.ShipControl;
import com.nullandkale.nullspace.gameplay.pads.PadRegistry;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.structure.HullScan;
import com.nullandkale.nullspace.gameplay.ship.structure.LooseBlocks;
import com.nullandkale.nullspace.gameplay.ship.structure.Occupants;
import com.nullandkale.nullspace.gameplay.ship.structure.ShipTopology;
import com.nullandkale.nullspace.gameplay.station.StationService;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.systems.SystemsConsole;
import com.nullandkale.nullspace.gameplay.travel.TransferLocks;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;

import java.util.*;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.*;
import net.minecraft.core.*;
import net.minecraft.server.level.*;

import com.mojang.brigadier.arguments.*;

public final class ShipService
{
    private static final com.nullandkale.nullspace.core.systems.ServerSystem<com.nullandkale.nullspace.core.ActionLimit> KEY = com.nullandkale.nullspace.core.systems.ServerSystems.register(com.nullandkale.nullspace.core.systems.ServerSystem.holding("ship-action-limits", server -> new com.nullandkale.nullspace.core.ActionLimit()));

    /** Whether the player's next ship action would be accepted (one every half second). */
    public static boolean ready(net.minecraft.server.MinecraftServer server, java.util.UUID player)
    {
        return requests(server).ready(server, player, 10);
    }

    private static com.nullandkale.nullspace.core.ActionLimit requests(net.minecraft.server.MinecraftServer server)
    {
        return KEY.state(server);
    }

    public record Inspection(HullScan.Result scan, PadRegistry.Pad pad, net.minecraft.nbt.CompoundTag vessel, BlockPos base)
    {}

    public static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, env) ->
        {
            var z = Commands.argument("z", IntegerArgumentType.integer());
            for (String action : List.of("inspect", "launch", "destinations"))
                z.then(Commands.literal(action).executes(ctx -> act(ctx, action, "")));
            z.then(Commands.literal("land").then(Commands.argument("destination", StringArgumentType.greedyString()).executes(ctx -> act(ctx, "land", StringArgumentType.getString(ctx, "destination")))));
            dispatcher.register(Commands.literal("nullspace").then(Commands.literal("ship").then(Commands.argument("x", IntegerArgumentType.integer()).then(Commands.argument("y", IntegerArgumentType.integer()).then(z)))));
        });
    }

    private static int act(com.mojang.brigadier.context.CommandContext<CommandSourceStack> ctx, String action, String destination) throws com.mojang.brigadier.exceptions.CommandSyntaxException
    {
        var player = ctx.getSource().getPlayerOrException();
        var pos = new BlockPos(IntegerArgumentType.getInteger(ctx, "x"), IntegerArgumentType.getInteger(ctx, "y"), IntegerArgumentType.getInteger(ctx, "z"));
        return act(player, pos, action, destination);
    }

    public static int act(ServerPlayer player, BlockPos pos, String action, String destination)
    {
        boolean systemAction = java.util.Set.of("systems", "upgrade", "close_doors", "open_doors", "power_air", "power_engines", "power_weapons", "priority", "configure").contains(action);
        if (!player.level().hasChunkAt(pos) || !ModBlocks.navigation(player.level().getBlockState(pos)) || player.distanceToSqr(pos.getX() + .5, pos.getY() + .5, pos.getZ() + .5) > 64 || !player.mayInteract(player.level(), pos))
        {
            feedback(player, pos, "Cannot use this controller. Move within 8 blocks and check it still exists and is" + " accessible.", systemAction);
            return 0;
        }
        if (TransferLocks.busy(player) || TransferLocks.locked(player.level(), pos))
            return 0;
        // One action every half second, a system action every tenth of a second: ten or two server ticks, or that much real time on a server that lags (see ActionLimit).
        if (requests(player.level().getServer()).refuse(player.level().getServer(), player.getUUID(), systemAction ? 2 : 10))
        {
            feedback(player, pos, "Please wait a moment before the next action", systemAction);
            return 0;
        }
        try
        {
            if (action.equals("docks"))
            {
                StationService.open(player, pos, "");
                return 1;
            }
            if (action.equals("pilot") || action.equals("chase"))
            {
                NavigationService.open(player, pos, action.equals("pilot"));
                return 1;
            }
            if (action.equals("navigation"))
            {
                Piloting.navigation(player, pos);
                return 1;
            }
            if (action.equals("fast_travel"))
            {
                Jumps.jump(player, pos, destination);
                return 1;
            }
            if (action.equals("helm"))
            {
                open(player, pos, "Ready");
                return 1;
            }
            if (action.equals("fire"))
            {
                open(player, pos, ShipCombat.fire(player, pos));
                return 1;
            }
            if (systemAction)
            {
                SystemsConsole.action(player, pos, ComputerTerminal.Action.valueOf(action.toUpperCase(Locale.ROOT)), destination);
                return 1;
            }
            if (action.equals("destinations"))
            {
                String names = String.join(" | ", PadRegistry.states(player.level().getServer()).stream().map(p -> p.pad().name() + " [" + p.state() + "] " + p.detail()).toList());
                open(player, pos, names.isEmpty() ? "No pads registered" : names);
                return 1;
            }
            var inspection = preflight(player.level(), pos);
            if (action.equals("inspect"))
            {
                var p = inspection.scan();
                for (BlockPos block : p.blocks())
                    if (player.level().getRandom().nextInt(8) == 0)
                        player.level().sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD, block.getX() + .5, block.getY() + .5, block.getZ() + .5, 1, 0, 0, 0, 0);
                open(player, pos, ShipDiagnostics.summary(player.level(), p));
            }
            else
            {
                var vessel = inspection.vessel();
                if (ShipSystems.enabled(vessel) && ShipSystems.power(player.level(), vessel, PowerBus.System.ENGINES) == 0)
                    throw new IllegalArgumentException("Propulsion has no delivered power");
                TravelService.request(player, pos, destination, inspection);
            }
            return 1;
        }
        catch (Exception error)
        {
            if (error instanceof HullScan.Failure failure)
            {
                ShipDiagnostics.highlight(player, failure);
            }
            if (!(error instanceof IllegalArgumentException))
                NullSpace.LOGGER.error("Ship controller action failed at {}", pos, error);
            feedback(player, pos, ShipMessages.failure(error), systemAction);
            return 0;
        }
    }

    public static Inspection preflight(ServerLevel level, BlockPos controller)
    {
        var inspected = inspect(level, controller);
        Occupants.inspect(level, inspected.scan());
        return inspected;
    }

    public static Inspection inspect(ServerLevel level, BlockPos controller)
    {
        return inspect(level, controller, false);
    }

    public static Inspection inspect(ServerLevel level, BlockPos controller, boolean reviewing)
    {
        if (!ModBlocks.navigation(level.getBlockState(controller)))
            throw new IllegalArgumentException("Helm or ship computer is missing");
        var store = WorldStore.get(level.getServer());
        var vessel = store.at(level, controller);
        if (level.dimension().equals(TravelService.SPACE))
        {
            if (vessel == null)
                throw new IllegalArgumentException("No registered ship occupies this area");
            BlockPos base = WorldStore.pos(vessel, "base");
            // A docked hull's area fits it exactly, with its berth just beyond: the scan stays inside the ship's own area.
            var pad = new PadScanner.Pad(base.getX(), base.getX() + vessel.getIntOr("width", 32) - 1, base.getY() - 1, base.getZ(), base.getZ() + vessel.getIntOr("depth", 32) - 1);
            return new Inspection(HullScan.inspect(level, controller, pad, false, LooseBlocks.approved(level, controller), reviewing), null, vessel, base);
        }
        var pads = PadRegistry.below(level, controller).stream().toList();
        for (var pad : pads)
        {
            var b = pad.bounds();
            if (pad.dimension().equals(level.dimension().identifier().toString()) && controller.getX() >= b.minX() && controller.getX() <= b.maxX() && controller.getZ() >= b.minZ() && controller.getZ() <= b.maxZ() && controller.getY() > b.y() && controller.getY() <= b.y() + 32)
            {
                PadRegistry.validate(level, pad);
                var scan = HullScan.inspect(level, controller, b, true, LooseBlocks.approved(level, controller), reviewing);
                // Resolve the physical hull before transfer; a changed pad registration must not
                // silently discard its identity, computers, battery charge or systems upgrade.
                var owner = vessel != null && WorldStore.pos(vessel, "base").getY() == b.y() + 1 ? ShipTopology.resolve(level, controller) : null;
                return new Inspection(scan, pad, owner, new BlockPos(b.minX(), b.y() + 1, b.minZ()));
            }
        }
        throw new IllegalArgumentException("Register the pad below this ship at its pad computer first");
    }

    private static void feedback(ServerPlayer player, BlockPos pos, String message, boolean systems)
    {
        if (!systems)
        {
            open(player, pos, message);
            return;
        }
        var vessel = WorldStore.get(player.level().getServer()).at(player.level(), pos);
        int revision = vessel == null ? 0 : ShipSystems.revision(player.level(), vessel);
        ComputerTerminal.send(player, pos, message, "systems", Integer.toString(revision));
    }

    public static void open(ServerPlayer player, BlockPos pos, String message)
    {
        ShipControl.open(player, pos, message);
    }

    private ShipService()
    {
    }
}
