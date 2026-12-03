package com.nullandkale.nullspace.worldgen.sites;

import com.nullandkale.nullspace.testing.TestPlaces;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/** A raised Terra pad on sloped ground, built on a square of ground the test is given ({@link TestPlaces#ground}); {@code x} and {@code z} are its corner. */
record TerrainPadFixture(int x, int z)
{
    static final int TOP = 80, GROUND = 60;

    static TerrainPadFixture build(ServerLevel level)
    {
        var square = TestPlaces.ground(level.getServer(), GROUND);
        // The ground reaches 70 blocks north of the pad's corner and the stairs run down it: keep both inside the square.
        var pad = new TerrainPadFixture(square.getX() + 100, square.getZ() + 100);
        for (int x = -4; x <= 36; x++)
            for (int z = -70; z <= 36; z++)
            {
                int height = z < 0 ? GROUND : GROUND + Math.max(0, x) / 4;
                for (int y = GROUND; y <= height; y++)
                    level.setBlock(new BlockPos(pad.x + x, y, pad.z + z), Blocks.STONE.defaultBlockState(), 18);
            }
        TerraLandingSite.buildPlatform(level, pad.x, pad.z, TOP);
        return pad;
    }
}
