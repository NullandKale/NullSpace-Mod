package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.operations.NotReady;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.travel.TransferRecovery;
import com.nullandkale.nullspace.model.air.SpatialAir;
import com.nullandkale.nullspace.model.power.MachinePower;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.ShipTestFixture;
import com.nullandkale.nullspace.testing.TestBlocks;
import com.nullandkale.nullspace.testing.TestPlaces;
import com.nullandkale.nullspace.testing.TestPower;
import com.nullandkale.nullspace.testing.TestVessels;
import com.nullandkale.nullspace.ui.terminal.ComputerTerminal;
import com.nullandkale.nullspace.ui.terminal.TerminalPackets;

import java.util.*;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

/** Real native blocks, two independent viewers, durability boundaries and immediate grants. */
public final class EngineeringGameTest
{
    private record Fixture(BlockPos base, BlockPos controller, CompoundTag ship)
    {}

    private static Fixture fixture(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var base = TestPlaces.ground(ctx, 64);
        var helm = ShipTestFixture.build(level, base);
        TestBlocks.set(level, base.offset(0, 3, 1), Blocks.STONE.defaultBlockState());
        TestBlocks.set(level, base.offset(6, 3, 1), Blocks.STONE.defaultBlockState());
        for (int x : new int[]{1, 2, 4, 5})
            level.setBlock(base.offset(x, 3, 6), (switch (x)
            {
                case 1 -> ModBlocks.GENERATOR;
                case 2 -> ModBlocks.BATTERY;
                case 4 -> ModBlocks.AIR_SUPPLY;
                default -> ModBlocks.COMPUTER;
            }).defaultBlockState(), 18);
        level.setBlock(base.offset(6, 5, 4), ModBlocks.WEAPON.defaultBlockState(), 18);
        FuelSystem.provision(level, base.offset(1, 3, 6), 64);
        var ship = new CompoundTag();
        ship.putString("id", UUID.randomUUID().toString());
        ship.putString("dimension", level.dimension().identifier().toString());
        ship.putLong("base", base.above().asLong());
        ship.putLong("controller", helm.asLong());
        ship.putInt("width", 8);
        ship.putInt("depth", 8);
        TestVessels.add(level.getServer(), ship);
        SystemsUpgrade.upgrade(level, ship);
        ShipSystems.stepNow(level, ship);
        return new Fixture(base, helm, ship);
    }

    @GameTest
    public void journalReplayPreservesDeviceIdentityEnergyAndAir(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var f = fixture(ctx);
        var before = f.ship.getCompoundOrEmpty("systems").copy();
        var bounds = WorldStore.bounds(f.ship);
        var template = new StructureTemplate();
        template.fillFromWorld(level, bounds.min(), new Vec3i(bounds.max().getX() - bounds.min().getX() + 1, bounds.max().getY() - bounds.min().getY() + 1, bounds.max().getZ() - bounds.min().getZ() + 1), false, List.of());
        TransferRecovery.place(level, template, bounds.min());
        ctx.assertTrue(f.ship.getCompoundOrEmpty("systems").equals(before), "Replaying an authoritative journal cannot delete device records, battery energy or stored" + " air");
        ShipSystems.revision(level, f.ship);
        ctx.assertTrue(f.ship.getCompoundOrEmpty("systems").equals(before), "Rebuilding caches after replay must preserve the exact persisted systems state");
        var battery = f.base.offset(2, 3, 6);
        var local = battery.subtract(WorldStore.pos(f.ship, "base")).asLong();
        level.setBlock(battery, Blocks.AIR.defaultBlockState(), 18);
        ctx.assertTrue(f.ship.getCompoundOrEmpty("systems").getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).noneMatch(d -> d.getLongOr("position", Long.MIN_VALUE) == local), "Real destruction outside journal replay must still remove the destroyed device record");
        ctx.succeed();
    }

    @GameTest
    public void telemetryIsPassiveIndependentAndAvailableDuringBlackout(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var f = fixture(ctx);
        var p = ctx.makeMockServerPlayerInLevel();
        var other = ctx.makeMockServerPlayerInLevel();
        p.teleportTo(f.base.getX() + 4.5, f.base.getY() + 3, f.base.getZ() + 3.5);
        other.teleportTo(p.getX(), p.getY(), p.getZ());
        var observer = WorldStore.writeObserver;
        try
        {
            int revision = ShipSystems.revision(level, f.ship);
            var before = f.ship.getCompoundOrEmpty("systems").copy();
            var writes = new int[1];
            WorldStore.writeObserver = progress -> writes[0]++;
            for (String query : List.of("help", "rooms", "room here", "air audit", "devices", "doors list", "groups"))
                SystemsConsole.action(p, f.controller, ComputerTerminal.Action.CONFIGURE, query);
            ctx.assertTrue(writes[0] == 0 && before.equals(f.ship.getCompoundOrEmpty("systems")) && revision == ShipSystems.revision(level, f.ship), "Passive telemetry cannot save, change allocations/air, or advance the editing revision");
            SystemsConsole.action(p, f.controller, ComputerTerminal.Action.CONFIGURE, "rooms");
            SystemsConsole.action(other, f.controller, ComputerTerminal.Action.CONFIGURE, "devices");
            ctx.assertTrue(ComputerTerminal.reading(p, f.controller).startsWith("ROOMS") && ComputerTerminal.reading(other, f.controller).startsWith("DEVICES"), "Each viewer must retain their own live page");
            WorldStore.writeObserver = observer;
            // A blackout: the batteries emptied, then the supply switched off from the console.
            TestPower.blackout(f.ship);
            SystemsConsole.action(p, f.controller, ComputerTerminal.Action.CONFIGURE, "supply off");
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.CONTROLS) == 0, "Switching the supply off must update grants immediately");
            SystemsConsole.action(p, f.controller, ComputerTerminal.Action.CONFIGURE, "room here");
            ctx.assertTrue(ComputerTerminal.reading(p, f.controller).contains("BREATHABLE"), "A blacked-out console must still explain cabin air");
            boolean blocked = false;
            try
            {
                SystemsConsole.action(p, f.controller, ComputerTerminal.Action.CONFIGURE, "supply on");
            }
            catch (NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                blocked = true;
            }
            ctx.assertTrue(blocked, "Read access cannot bypass a control blackout for writes");
            var session = ComputerTerminal.issue(p, f.controller, "", "systems", Integer.toString(revision));
            ComputerTerminal.authorize(p, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.CONFIGURE, "rooms", "", revision));
            boolean stale = false;
            try
            {
                ComputerTerminal.authorize(p, new TerminalPackets.Request(session.session(), ComputerTerminal.Action.CONFIGURE, "supply off", "", revision));
            }
            catch (NotReady loading)
            {
                throw loading;
            }
            catch (IllegalArgumentException expected)
            {
                stale = expected.getMessage().contains("Systems changed");
            }
            ctx.assertTrue(stale, "Stale status reads are safe; stale writes must still reject");
            ctx.succeed();
        }
        finally
        {
            WorldStore.writeObserver = observer;
            level.getServer().getPlayerList().remove(p);
            level.getServer().getPlayerList().remove(other);
        }
    }

    @GameTest
    public void machinesRefreshGrantsWithoutSpendingEnergyAndPreserveSwitches(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var f = fixture(ctx);
        var p = ctx.makeMockServerPlayerInLevel();
        p.teleportTo(f.base.getX() + 4.5, f.base.getY() + 3, f.base.getZ() + 3.5);
        try
        {
            var state = f.ship.getCompoundOrEmpty("systems");
            var battery = state.getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getStringOr("type", "").equals("nullspace:battery")).findFirst().orElseThrow();
            battery.putInt("energy", 100);
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.WEAPONS) == MachinePower.Kind.WEAPONS.normal, "The physical weapon may draw its own level with nothing set at the helm: " + ShipSystems.power(level, f.ship, PowerBus.System.WEAPONS));
            int energy = battery.getIntOr("energy", 0);
            for (int i = 0; i < 40; i++)
                for (var system : PowerBus.System.values())
                    ShipSystems.power(level, f.ship, system);
            ctx.assertTrue(battery.getIntOr("energy", 0) == energy, "Reading refreshed grants cannot charge or discharge batteries");
            EquipmentPanel.equipmentAction(p, f.base.offset(4, 3, 6), ComputerTerminal.Action.DEVICE_DISABLE);
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.AIR) == 0, "A switched-off Air Supply is given nothing");
            EquipmentPanel.equipmentAction(p, f.base.offset(4, 3, 6), ComputerTerminal.Action.DEVICE_ENABLE);
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.AIR) == MachinePower.Kind.AIR.normal, "The re-enabled Air Supply runs at its own normal level: " + ShipSystems.power(level, f.ship, PowerBus.System.AIR));
            EquipmentPanel.allocatePower(p, f.base.offset(4, 3, 6), 8);
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.AIR) == SpatialAir.MAX_SUPPLY_POWER, "The re-enabled Air Supply overclocks to its 8-power cap once it is set to 8: " + ShipSystems.power(level, f.ship, PowerBus.System.AIR));
            EquipmentPanel.equipmentAction(p, f.base.offset(1, 3, 6), ComputerTerminal.Action.DEVICE_DISABLE);
            EquipmentPanel.equipmentAction(p, f.base.offset(2, 3, 6), ComputerTerminal.Action.DEVICE_DISABLE);
            ctx.assertTrue(ShipSystems.power(level, f.ship, PowerBus.System.CONTROLS) == 0, "Removing both physical supplies must invalidate grants before the next tick");
            ctx.assertTrue(battery.getIntOr("energy", 0) == energy, "Switches and grant queries never manufacture or consume stored energy");
            ctx.succeed();
        }
        finally
        {
            level.getServer().getPlayerList().remove(p);
        }
    }

    @GameTest
    public void anotherViewersReadCannotStealOrCancelDoorWork(GameTestHelper ctx)
    {
        var level = ctx.getLevel();
        var f = fixture(ctx);
        var p = ctx.makeMockServerPlayerInLevel();
        var other = ctx.makeMockServerPlayerInLevel();
        p.teleportTo(f.base.getX() + 4.5, f.base.getY() + 3, f.base.getZ() + 3.5);
        other.teleportTo(p.getX(), p.getY(), p.getZ());
        try
        {
            SystemsConsole.action(p, f.controller, ComputerTerminal.Action.OPEN_DOORS);
            SystemsConsole.action(other, f.controller, ComputerTerminal.Action.CONFIGURE, "rooms");
            var session = ComputerTerminal.issue(other, f.controller, "", "systems", "");
            ComputerTerminal.close(other, session.session());
            ShipSystems.stepNow(level, f.ship);
            ctx.assertTrue(level.getBlockState(f.base.offset(3, 3, 0)).getValue(DoorBlock.OPEN), "Closing a second viewer's status page cannot cancel the first player's door queue");
            ctx.succeed();
        }
        finally
        {
            level.getServer().getPlayerList().remove(p);
            level.getServer().getPlayerList().remove(other);
        }
    }
}
