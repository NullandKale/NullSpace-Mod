package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.model.air.Atmosphere;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

import net.minecraft.nbt.CompoundTag;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AirSystemTest
{
    private static ShipRuntime pending()
    {
        var runtime = new ShipRuntime();
        runtime.air = new int[Atmosphere.CELLS];
        Arrays.fill(runtime.air, -1);
        runtime.seals = new boolean[Atmosphere.CELLS];
        Arrays.fill(runtime.seals, true);
        int cell = Atmosphere.index(6, 6, 6);
        runtime.seals[cell] = false;
        runtime.air[cell] = 1000;
        runtime.atmosphere = Atmosphere.rebuild(runtime.seals, runtime.air, false);
        runtime.rooms = runtime.atmosphere.rooms();
        runtime.pending = CompletableFuture.completedFuture(new AirSystem.Flooded(Atmosphere.prepare(runtime.seals.clone(), runtime.air.clone(), false, Atmosphere.SHIP), runtime.air, runtime.seals));
        runtime.airAt = 100;
        return runtime;
    }

    @Test
    void publishingDoesNotUndoConsumptionSupplyOrExplosionDamage()
    {
        for (int quantity : new int[]{200, 1400, 0})
        {
            var runtime = pending();
            var live = runtime.air;
            runtime.air[Atmosphere.index(6, 6, 6)] = quantity;
            AirSystem.refresh(null, new CompoundTag(), runtime, 100);
            assertSame(live, runtime.air);
            assertEquals(quantity, runtime.air[Atmosphere.index(6, 6, 6)]);
            assertEquals(1, runtime.revision);
            assertNull(runtime.pending);
        }
    }

    @Test
    void changedSealsOrReplacedBuffersRejectTheOldPlan()
    {
        for (int change = 0; change < 3; change++)
        {
            var runtime = pending();
            var topology = runtime.atmosphere;
            if (change == 0)
            {
                runtime.seals[Atmosphere.index(6, 6, 6)] = true;
                runtime.airDirty = true;
            }
            else if (change == 1)
                runtime.air = runtime.air.clone();
            else
                runtime.seals = runtime.seals.clone();
            AirSystem.refresh(null, new CompoundTag(), runtime, 100);
            assertSame(topology, runtime.atmosphere, "A stale result cannot publish, change " + change);
            assertTrue(runtime.airDirty);
            assertEquals(0, runtime.revision);
        }
    }
}
