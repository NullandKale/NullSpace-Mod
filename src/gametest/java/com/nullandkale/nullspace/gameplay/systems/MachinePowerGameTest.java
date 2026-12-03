package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.ownership.ShipStorageGameTest;
import com.nullandkale.nullspace.model.power.MachinePower;
import com.nullandkale.nullspace.model.power.PowerBus;
import com.nullandkale.nullspace.testing.TestWaits;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;

/**
 * The machine power model (docs/design/ship-fuel-and-power-design.md): a ship at rest with its rooms full draws only its idle loads; an Air Supply at level
 * 0 draws nothing; the helm draws its level while the ship flies and the engines theirs while they thrust; a suited player on the tether adds to the air;
 * the helm's level is the most a machine of its kind may use; and the fuel lasts the time the countdown shows. Runs on a ship in space.
 */
public final class MachinePowerGameTest
{
    private static int count(CompoundTag ship, net.minecraft.server.level.ServerLevel level, net.minecraft.world.level.block.Block block)
    {
        return (int) ShipSystems.connected(level, ship).stream().filter(p -> level.getBlockState(p).is(block)).count();
    }

    private static CompoundTag device(CompoundTag ship, BlockPos pos)
    {
        long local = pos.subtract(WorldStore.pos(ship, "base")).asLong();
        return ShipSystems.state(ship).getListOrEmpty("devices").stream().map(t -> (CompoundTag) t).filter(d -> d.getLongOr("position", Long.MIN_VALUE) == local).findFirst().orElseThrow();
    }

    @GameTest(maxTicks = 1200)
    public void machinesIdleCheaplyDrawTheirLevelInUseAndTheHelmCapsThem(GameTestHelper ctx) throws Exception
    {
        var f = new ShipStorageGameTest.Fixture(ctx, 231);
        var space = f.space;
        var ship = f.ship();
        ShipSystems.state(ship).putIntArray("requests", ShipSystems.defaultRequests());
        int supplies = count(ship, space, ModBlocks.AIR_SUPPLY);
        ctx.assertTrue(supplies > 0, "The fixture ship has Air Supplies");
        // Let the rooms fill: step the systems until the Air Supplies idle, each step adding air.
        TestWaits.stepUntil(ctx, () -> ShipSystems.stepNow(space, ship), () -> ShipSystems.demand(space, ship, PowerBus.System.AIR) == supplies * MachinePower.Kind.AIR.idle, () -> ShipAir.rooms(space, ship).stream().mapToLong(ShipAir.RoomReading::quantity).sum(), "the rooms filling");
        {
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.DOORS) == 0, "Doors that do not move draw nothing");
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.CAMERAS) == 0, "Cameras and scanners nobody looks through draw nothing");
            int controlsAtRest = ShipSystems.demand(space, ship, PowerBus.System.CONTROLS);
            int enginesAtRest = ShipSystems.demand(space, ship, PowerBus.System.ENGINES);
            ctx.assertTrue(enginesAtRest == count(ship, space, ModBlocks.ENGINE) * MachinePower.Kind.ENGINES.idle, "Engines at rest idle at 1 each: " + enginesAtRest);
            long left = FuelSystem.secondsLeft(space, ship);
            ctx.assertTrue(left > 0, "The countdown shows how long the fuel lasts at this draw: " + left + " s");

            // An Air Supply at level 0 is off.
            var supply = ShipSystems.connected(space, ship).stream().filter(p -> space.getBlockState(p).is(ModBlocks.AIR_SUPPLY)).findFirst().orElseThrow();
            device(ship, supply).putInt("level", 0);
            ShipSystems.stepNow(space, ship);
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.AIR) == (supplies - 1) * MachinePower.Kind.AIR.idle, "An Air Supply at level 0 draws nothing");
            device(ship, supply).putInt("level", MachinePower.Kind.AIR.normal);

            // Flying: the helm draws its level, the engines theirs while they thrust.
            ship.putInt("thrustDemand", 1);
            ShipSystems.stepNow(space, ship);
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.CONTROLS) > controlsAtRest, "The helm draws more while the ship flies");
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.ENGINES) > enginesAtRest, "Engines draw their level while they thrust");
            ship.putInt("thrustDemand", 0);

            // The tether: a suited player breathing from it adds to the air.
            ShipSystems.tetherUsers(space, ship, 1);
            ShipSystems.stepNow(space, ship);
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.AIR) == supplies * MachinePower.Kind.AIR.idle + MachinePower.TETHER_DRAW, "A tether user adds " + MachinePower.TETHER_DRAW + " to the air");

            // The helm's level is the most a machine may use: an engine set to 8 runs at the helm's 4, and at 8 once the helm allows it.
            var engine = ShipSystems.connected(space, ship).stream().filter(p -> space.getBlockState(p).is(ModBlocks.ENGINE)).findFirst().orElseThrow();
            device(ship, engine).putInt("level", 8);
            ship.putInt("thrustDemand", 1);
            ShipSystems.stepNow(space, ship);
            int capped = ShipSystems.demand(space, ship, PowerBus.System.ENGINES);
            var requests = ShipSystems.state(ship).getIntArray("requests").orElseThrow();
            requests[PowerBus.System.ENGINES.ordinal()] = 8;
            ShipSystems.state(ship).putIntArray("requests", requests);
            ShipSystems.stepNow(space, ship);
            ctx.assertTrue(ShipSystems.demand(space, ship, PowerBus.System.ENGINES) == capped + 4, "Raising the helm's level lets the overclocked engine draw 8: " + capped + " then " + ShipSystems.demand(space, ship, PowerBus.System.ENGINES));
            ship.putInt("thrustDemand", 0);
            f.close();
            ctx.succeed();
        }
    }
}
