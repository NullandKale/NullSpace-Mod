package com.nullandkale.nullspace.worldgen.shipgen;

import java.util.*;

import net.minecraft.core.*;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FrameTest
{
    @Test
    void functionalFlooringWinsOverLightsFromEitherFurnishingOrder()
    {
        var lower = Space.box("lower", RoomUse.CREW, 0, 0, 4, 0, 6, 0, 6, Direction.NORTH, 0);
        var upper = Space.box("upper", RoomUse.HYDROPONICS, 1, 5, 4, 0, 6, 0, 6, Direction.NORTH, 2);
        for (var kind : List.of(Kind.FARMLAND, Kind.WATER, Kind.MOSS))
        {
            var grid = new Grid();
            var slab = upper.at(2, 2, -1);
            grid.set(slab, Kind.FLOOR);
            var lowerFrame = new Frame(lower, grid, List.of());
            var upperFrame = new Frame(upper, grid, List.of());
            lowerFrame.light(2, 2);
            assertEquals(Kind.LIGHT, grid.kind(slab));
            upperFrame.floor(2, 2, kind);
            assertEquals(kind, grid.kind(slab));
            lowerFrame.light(2, 2);
            lowerFrame.roofLight(2, 2);
            assertEquals(kind, grid.kind(slab));
        }
    }
}
