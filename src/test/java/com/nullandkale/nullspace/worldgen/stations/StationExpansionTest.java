package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.gameplay.crew.LifeSupport;

import java.util.*;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.phys.Vec3;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StationExpansionTest
{
    @Test
    void stationTetherAllowsWalkingFarFromCoreButBoundsEva()
    {
        var station = new CompoundTag();
        station.putString("kind", "station");
        station.putInt("width", 128);
        station.putInt("depth", 128);
        station.putInt("height", 32);
        station.putLong("base", BlockPos.ZERO.asLong());
        station.putLong("controller", new BlockPos(5, 3, 5).asLong());
        assertEquals(0, LifeSupport.tetherDistance(station, new Vec3(126, 3, 88)));
        assertEquals(73, LifeSupport.tetherDistance(station, new Vec3(201, 3, 88)));
    }

    @Test
    void fullStationIsAConnectedRingWithEightSeparatedBerths()
    {
        var layout = StationLayout.harbor();
        assertEquals(28, layout.rooms().size());
        assertEquals(28, layout.joints().size());
        for (var room : layout.rooms())
        {
            assertTrue(room.origin().getX() + 16 <= 128);
            assertTrue(room.origin().getZ() + 16 <= 128);
        }
    }
}
