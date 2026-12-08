package com.nullandkale.nullspace.gameplay.shipyard;

import com.nullandkale.nullspace.content.BrokenMachines;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.pads.PadComputers;
import com.nullandkale.nullspace.gameplay.pads.PadPackages;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

public final class PadGalleryGameTest
{
    /** The cobblestone of a ring whose north-west corner is {@code ring}, on the floor's level. */
    private static int ring(ServerLevel level, BlockPos ring)
    {
        int stones = 0;
        for (int x = 0; x < PadGallery.RING; x++)
            for (int z = 0; z < PadGallery.RING; z++)
                if ((x == 0 || z == 0 || x == PadGallery.RING - 1 || z == PadGallery.RING - 1) && level.getBlockState(ring.offset(x, 0, z)).is(Blocks.COBBLESTONE))
                    stones++;
        return stones;
    }

    /** Where a ring's computer stands: on its west side, halfway along. */
    private static BlockPos computer(BlockPos ring)
    {
        return ring.offset(0, 1, 1 + HabPads.SIDE / 2);
    }

    @GameTest(maxTicks = 600)
    public void thePadGalleryShowsAPadAsBuiltTheSamePadWreckedAndAPadPackage(GameTestHelper ctx)
    {
        var server = ctx.getLevel().getServer();
        var level = server.overworld();
        var origin = PadGallery.build(server);
        var fresh = origin.offset(PadGallery.MARGIN, 0, PadGallery.MARGIN);
        var wrecked = origin.offset(PadGallery.MARGIN + PadGallery.RING + PadGallery.GAP, 0, PadGallery.MARGIN);
        int whole = 4 * (PadGallery.RING - 1);
        ctx.assertTrue(ring(level, fresh) == whole, "The pad as built has its whole ring: " + ring(level, fresh) + " of " + whole);
        ctx.assertTrue(level.getBlockState(computer(fresh)).is(PadComputers.BLOCK), "The pad as built has its computer on the west side: " + level.getBlockState(computer(fresh)));
        ctx.assertTrue(level.getBlockState(fresh.offset(PadGallery.RING / 2, 1, PadGallery.RING / 2)).isAir(), "Clear sky over the pad as built");
        int left = ring(level, wrecked);
        ctx.assertTrue(left < whole - 8 && left > whole / 3, "The wrecked pad has lost part of its ring: " + left + " of " + whole);
        ctx.assertTrue(level.getBlockState(computer(wrecked)).is(BrokenMachines.PAD_COMPUTER), "The wrecked pad's computer is broken: " + level.getBlockState(computer(wrecked)));
        var box = new AABB(origin.getX(), origin.getY() - 6, origin.getZ(), origin.getX() + PadGallery.WIDTH, origin.getY() + PadGallery.CLEAR, origin.getZ() + PadGallery.DEPTH);
        var frames = com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box);
        ctx.assertTrue(frames.size() == 1 && frames.getFirst().getItem().is(PadPackages.ITEM), "A Pad Package hangs in a frame between the pads: " + frames.size() + " frames");
        ctx.assertTrue(PadGallery.build(server).equals(origin) && com.nullandkale.nullspace.gameplay.ship.structure.HullEntities.inBox(level, ItemFrame.class, box).size() == 1 && ring(level, fresh) == whole && level.getBlockState(computer(wrecked)).is(BrokenMachines.PAD_COMPUTER), "A second build replaces the first");
        ctx.succeed();
    }
}
