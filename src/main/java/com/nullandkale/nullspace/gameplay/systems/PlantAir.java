package com.nullandkale.nullspace.gameplay.systems;

import com.nullandkale.nullspace.content.AlienPlants;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.gameplay.navigation.PlanetSurfaces;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Plants need oxygen (docs/design/planet-resources.md, plants). In space and on a planet without air nothing grows, unless it stands in a ship or
 * hab room that holds air; everywhere with air, plants grow as in vanilla. The alien plants are the exception: they grow on a world of their own type,
 * with air or without, and nowhere else ({@link AlienPlants#atHome}). Read by the random-tick and bone meal mixins ({@code PlantAirMixin},
 * {@code BoneMealAirMixin}).
 */
public final class PlantAir
{
    /** Blocks that grow: crops, saplings, stems, flowers and mushrooms, grass, cactus, cane, vines, kelp, cocoa and the like. */
    public static boolean plant(BlockState state)
    {
        var block = state.getBlock();
        return block instanceof VegetationBlock || block instanceof BonemealableBlock || block instanceof CactusBlock || block instanceof SugarCaneBlock || block instanceof VineBlock || block instanceof GrowingPlantBlock || block instanceof ChorusFlowerBlock;
    }

    /** True where a plant may grow: anywhere with air, or in a vessel's room that holds air. */
    public static boolean canGrow(ServerLevel level, BlockPos pos)
    {
        if (PlanetSurfaces.breathable(level))
            return true;
        var vessel = WorldStore.get(level.getServer()).at(level, pos);
        return vessel != null && ShipSystems.enabled(vessel) && ShipAir.breathable(level, vessel, pos);
    }

    /** True when a plant at {@code pos} must not grow for want of air. */
    public static boolean starved(ServerLevel level, BlockPos pos, BlockState state)
    {
        if (!plant(state))
            return false;
        if (state.getBlock() instanceof AlienPlants.Alien alien)
            return !AlienPlants.atHome(level, alien);
        return !canGrow(level, pos);
    }

    private PlantAir()
    {
    }
}
