package com.nullandkale.nullspace.worldgen.stations;

import com.nullandkale.nullspace.content.ModBlocks;
import com.nullandkale.nullspace.gameplay.farms.FarmBlocks;
import com.nullandkale.nullspace.worldgen.stations.RoomKit.Side;
import com.nullandkale.nullspace.worldgen.stations.RoomKit.Spec;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CocoaBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.FarmlandBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.PointedDripstoneBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SpeleothemThickness;

/**
 * The rooms of the endgame testbed ship (see {@code docs/design/endgame-testbed.md}): a farm, a pen, a lava farm and a vault with the ship's Drone Bay. Each is built for
 * a small ship's side room (about 7 across and 11 deep), and each marks its chests as {@code stock} points, which the shipyard fills with
 * endgame items when the ship is delivered ({@code TestbedStock}).
 */
final class RoomsTestbed
{
    /** A bed of crops: soil with a crop standing on each cell and one water cell, which reaches four cells every way. */
    private static void bed(RoomKit k, int u0, int v0, int width, int length, BlockState crop, int waterU, int waterV)
    {
        var soil = Blocks.FARMLAND.defaultBlockState().setValue(FarmlandBlock.MOISTURE, 7);
        for (int u = u0; u < u0 + width; u++)
            for (int v = v0; v < v0 + length; v++)
            {
                boolean water = u == waterU && v == waterV;
                k.floor(u, v, water ? Blocks.WATER.defaultBlockState() : soil);
                if (!water)
                    k.put(u, v, 0, crop);
            }
    }

    private static BlockState grown(Block crop)
    {
        return crop.defaultBlockState().setValue(CropBlock.AGE, 7);
    }

    /**
     * The food farm: wheat and carrots in beds on one side; on the other, cocoa pods ripe on a wall of jungle logs and sugar cane on sand beside
     * water. A chest of seeds and bone meal is at the back, with composters beside it.
     */
    static void farm(RoomKit k)
    {
        k.air();
        int c = k.doorU;
        k.floorFill(Blocks.MOSS_BLOCK);
        bed(k, 0, 2, 3, 4, grown(Blocks.WHEAT), 1, 3);
        bed(k, 0, 6, 3, 4, grown(Blocks.CARROTS), 1, 7);
        var pod = Blocks.COCOA.defaultBlockState().setValue(CocoaBlock.AGE, 2).setValue(CocoaBlock.FACING, k.right);
        for (int v = 2; v <= 5; v++)
            for (int row = 0; row <= 2; row++)
            {
                k.put(k.w - 1, v, row, Blocks.JUNGLE_LOG.defaultBlockState());
                k.put(k.w - 2, v, row, pod);
            }
        for (int v = 6; v <= 9; v++)
        {
            k.floor(k.w - 2, v, Blocks.SAND);
            k.floor(k.w - 1, v, Blocks.WATER.defaultBlockState());
            for (int row = 0; row <= 2; row++)
                k.put(k.w - 2, v, row, Blocks.SUGAR_CANE.defaultBlockState());
        }
        if (k.put(c, k.d - 1, 0, Fx.CHEST.get(k.back)))
            k.mark(c, k.d - 1, 0, "stock", "seeds");
        k.run(Side.BACK, 1, k.w - 2, Fx.COMPOSTER);
        k.frame(Side.DOOR, c + 2, 1, "minecraft:iron_hoe");
    }

    /**
     * The pen: one fenced pen with a gate toward the path, hay and a water trough just outside its back fence, and inside it six chickens,
     * two cows, two sheep and two pigs. Nothing else is inside the fence, since animals jump onto any block and over the fence from it.
     * A chest of food is by the door.
     */
    static void pen(RoomKit k)
    {
        k.air();
        int c = k.doorU;
        k.floorFill(Blocks.GRASS_BLOCK);
        int u0 = 1, u1 = k.w - 2, v0 = 3, v1 = k.d - 2;
        for (int u = u0; u <= u1; u++)
            for (int v = v0; v <= v1; v++)
                if (u == u0 || u == u1 || v == v0 || v == v1)
                    k.put(u, v, 0, k.fence.defaultBlockState());
        k.put(c, v0, 0, k.gate.defaultBlockState().setValue(FenceGateBlock.FACING, k.fwd));
        // Hay and trough stand behind the back fence, outside it: animals jump onto any block, and one inside the fence is a step over it.
        k.put(u1 - 1, v1 + 1, 0, Blocks.HAY_BLOCK.defaultBlockState());
        k.put(u0 + 1, v1 + 1, 0, Fx.waterCauldron().get(k.fwd));
        String[] kinds = {"chicken", "chicken", "chicken", "chicken", "chicken", "chicken", "cow", "cow", "sheep", "sheep", "pig", "pig"};
        int i = 0;
        for (int v = v0 + 1; v < v1 - 1 && i < kinds.length; v++)
            for (int u = u0 + 1; u < u1 && i < kinds.length; u++)
            {
                k.animal(u, v, kinds[i++]);
                k.keep(u, v, 0);
            }
        if (k.put(k.w - 1, 2, 0, Fx.CHEST.get(k.left)))
            k.mark(k.w - 1, 2, 0, "stock", "food");
        k.frame(Side.DOOR, c + 2, 1, "minecraft:egg");
    }

    /**
     * The lava farm, the ship's fuel: three columns at the back, each a source of lava over a block of dripstone with a pointed dripstone
     * hanging from it over a cauldron. The dripstone drips lava into the cauldron, which fills again after every bucket taken; a bucket of lava
     * burns in a generator for a hundred items' worth. The lava is walled in stone. A chest of buckets, lava and coal blocks is by the door.
     */
    static void lavaFarm(RoomKit k)
    {
        k.air();
        int c = k.doorU;
        k.floorFill(Blocks.STONE_BRICKS);
        k.floorBorder(Blocks.BLACKSTONE);
        int v = k.d - 3;
        int[] columns = {1, k.w / 2, k.w - 2};
        var tip = Blocks.POINTED_DRIPSTONE.defaultBlockState().setValue(PointedDripstoneBlock.TIP_DIRECTION, Direction.DOWN).setValue(PointedDripstoneBlock.THICKNESS, SpeleothemThickness.TIP);
        for (int u : columns)
        {
            k.put(u, v, 4, Blocks.LAVA.defaultBlockState());
            k.put(u, v, 3, Blocks.DRIPSTONE_BLOCK.defaultBlockState());
            k.put(u, v, 2, tip);
            k.put(u, v, 0, Blocks.LAVA_CAULDRON.defaultBlockState());
        }
        // The lava is in a trough in the stone at the top of the room: the stone goes round the lava, which is already in place.
        for (int u = 0; u < k.w; u++)
            for (int vv = v - 1; vv <= v + 1; vv++)
                k.put(u, vv, 4, Blocks.STONE_BRICKS.defaultBlockState());
        if (k.put(0, 2, 0, Fx.CHEST.get(k.right)))
            k.mark(0, 2, 0, "stock", "fuel");
        k.frame(Side.DOOR, c + 2, 1, "minecraft:lava_bucket");
    }

    /**
     * The vault, the testbed's store of everything: down the left wall a chest of materials and four of every item of this mod, then gear and magic,
     * and behind them a bank of bookshelves; an enchanting table two cells from the shelves on two sides (sixteen shelves, so the table has its full
     * power); down the right wall the treasure chest by the door, the air supply, then smithing, anvil, grindstone, stonecutter and two brewing stands,
     * and after them any chest the left wall had no room for.
     * In the back right corner the ship's Drone Bay, set into the hull so its drones launch into space, with four drones in its slot and a double chest in
     * front of it, which takes what the drones bring from rocks. The shipyard fills the marked chests when the ship is delivered ({@code TestbedStock}); the
     * bay's chest stays empty for the rocks.
     */
    static void vault(RoomKit k)
    {
        int c = k.doorU, right = k.w - 1, back = k.d - 1;
        k.floorFill(k.planks);
        // The bay in the hull at the back right and its chest first, so nothing else takes the corner: in the back wall, else the right wall.
        var bay = FarmBlocks.DRONE_BAY.defaultBlockState();
        if (k.outerWall(right, k.d, 0, bay))
        {
            k.mark(right, k.d, 0, "drones", "4");
            k.doubleChest(right - 1, back, k.right, k.back);
        }
        else if (k.outerWall(k.w, back, 0, bay))
        {
            k.mark(k.w, back, 0, "drones", "4");
            k.doubleChest(right, back - 1, k.fwd, k.left);
        }
        else
        {
            if (k.put(right, back, 0, bay))
                k.mark(right, back, 0, "drones", "4");
            k.put(right, back - 1, 0, Fx.CHEST.get(k.left));
            k.put(right - 1, back, 0, Fx.CHEST.get(k.back));
        }
        // The air supply by the door, breathing into the room.
        k.put(right, 1, 0, ModBlocks.AIR_SUPPLY.defaultBlockState().setValue(HorizontalDirectionalBlock.FACING, k.left));
        k.keep(right - 1, 1, 0);
        // The table two cells in from the shelves: the cells between stay clear, or the shelves give it no power.
        int tableU = 2, tableV = back - 2;
        k.put(tableU, tableV, 0, Blocks.ENCHANTING_TABLE.defaultBlockState());
        for (int[] between : new int[][]{{1, tableV - 1}, {1, tableV}, {1, tableV + 1}, {2, tableV + 1}, {3, tableV + 1}})
            k.keep(between[0], between[1], 0);
        for (int row = 0; row <= 1; row++)
        {
            for (int v = back - 4; v <= back; v++)
                k.put(0, v, row, Blocks.BOOKSHELF.defaultBlockState());
            for (int u = 1; u <= 3; u++)
                k.put(u, back, row, Blocks.BOOKSHELF.defaultBlockState());
        }
        Spec[] benches = {Fx.SMITH, Fx.ANVIL, Fx.GRIND, Fx.CUTTER, Fx.BREW, Fx.BREW};
        for (int i = 0; i < benches.length; i++)
            k.put(right, 2 + i, 0, benches[i].get(k.left));
        if (k.put(right, 0, 0, Fx.CHEST.get(k.left)))
            k.mark(right, 0, 0, "stock", "treasure");
        String[] left = {"materials", "space1", "space2", "space3", "space4", "gear", "magic"};
        // Down the left wall as far as the bookshelves; what does not fit there goes on down the right wall, after the brewing stands.
        int placed = 0;
        for (int v = 0; v < k.d && placed < left.length; v++)
            if (k.put(0, v, 0, Fx.CHEST.get(k.right)))
                k.mark(0, v, 0, "stock", left[placed++]);
        for (int v = 2 + benches.length; v < k.d && placed < left.length; v++)
            if (k.put(right, v, 0, Fx.CHEST.get(k.left)))
                k.mark(right, v, 0, "stock", left[placed++]);
        k.frame(Side.DOOR, c + 2, 1, "minecraft:enchanted_book");
    }

    private RoomsTestbed()
    {
    }
}
