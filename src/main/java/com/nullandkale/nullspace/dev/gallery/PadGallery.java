package com.nullandkale.nullspace.dev.gallery;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.dev.gallery.ShipGallery;
import com.nullandkale.nullspace.gameplay.habs.HabPads;
import com.nullandkale.nullspace.gameplay.pads.PadPackages;
import com.nullandkale.nullspace.gameplay.pads.PadScanner;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.start.CrashSites;

import java.util.HashMap;
import java.util.Set;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * The pads of 0.10.0 for review, on a grass field. {@code /nullspace shipyard pads} builds it, going east: a hab's pad as the hab builds it (a 32 by 32
 * floor in a cobblestone ring, its Pad Computer on the west side of the ring, clear sky over it), a post with a Pad Package in a frame, and the same pad
 * after the first ship landed on it, wrecked as a crash wrecks its pad (a third of the ring blown away, the computer broken, craters round it). Neither
 * pad is registered. It is rebuilt in the same place each visit.
 */
public final class PadGallery
{
    public static final int MARGIN = 16, GAP = 20, RING = HabPads.SIDE + 2, WIDTH = MARGIN * 2 + RING * 2 + GAP, DEPTH = MARGIN * 2 + RING, CLEAR = 40;

    public static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(Commands.literal("nullspace").then(Commands.literal("shipyard").requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)).then(Commands.literal("pads").executes(ctx ->
        {
            var player = ctx.getSource().getPlayerOrException();
            try
            {
                var server = player.level().getServer();
                var origin = build(server);
                player.teleportTo(server.overworld(), origin.getX() + MARGIN + RING + GAP / 2 + .5, origin.getY() + 1, origin.getZ() + 4.5, Set.of(), 0, 15, true);
                player.sendSystemMessage(Component.literal("Pad gallery: on the west a hab's pad as it is built, on the east the same pad after a ship landed on it, and a Pad Package between them."));
                return 1;
            }
            catch (Exception error)
            {
                NullSpace.LOGGER.error("The pad gallery failed", error);
                player.sendSystemMessage(Component.literal("Could not build the pad gallery: " + ShipMessages.failure(error)));
                return 0;
            }
        })))));
    }

    /** Builds the field and both pads, replacing any earlier gallery; returns the field's north-west corner, on the floor's level. */
    public static BlockPos build(MinecraftServer server)
    {
        var level = server.overworld();
        int x = 1024 + 3200, z = 2048 + 160;
        for (int cx = x >> 4; cx <= (x + WIDTH) >> 4; cx++)
            for (int cz = z >> 4; cz <= (z + DEPTH) >> 4; cz++)
                level.getChunk(cx, cz);
        // The ground as the world generated it, not as it stands: the gallery's own trees and mound would raise each rebuild over the last.
        var chunks = level.getChunkSource();
        int y = level.getMinY();
        for (int dx = 0; dx < WIDTH; dx += 2)
            for (int dz = 0; dz < DEPTH; dz += 2)
                y = Math.max(y, chunks.getGenerator().getBaseHeight(x + dx, z + dz, Heightmap.Types.WORLD_SURFACE_WG, level, chunks.randomState()));
        y += 2;
        if (y + CLEAR + 2 >= level.getMaxY())
            throw new IllegalArgumentException("No room above the terrain for a gallery.");
        var origin = new BlockPos(x, y, z);
        var box = new AABB(x - 2, y - 6, z - 2, x + WIDTH + 2, y + CLEAR + 2, z + DEPTH + 2);
        HullEntities.inBox(level, ItemFrame.class, box).forEach(ItemFrame::discard);
        // A field of grass over dirt and stone, deep enough that the wreck's craters stay in it.
        for (int dx = 0; dx < WIDTH; dx++)
            for (int dz = 0; dz < DEPTH; dz++)
            {
                var column = origin.offset(dx, 0, dz);
                for (int down = 2; down <= 5; down++)
                    level.setBlock(column.below(down), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(column.below(), Blocks.DIRT.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(column, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int up = 1; up <= CLEAR; up++)
                    level.setBlock(column.above(up), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        pad(level, origin.offset(MARGIN, 0, MARGIN));
        var wrecked = pad(level, origin.offset(MARGIN + RING + GAP, 0, MARGIN));
        var site = new CrashSites.Site(level.dimension().identifier().toString(), wrecked.pad().minX(), wrecked.pad().minZ(), wrecked.pad().y(), true);
        long seed = level.getSeed() ^ wrecked.computer().asLong();
        CrashSites.wreckRing(level, site, wrecked.computer(), seed);
        CrashSites.explode(level, site, seed, null);
        HullEntities.inBox(level, ItemEntity.class, box).forEach(ItemEntity::discard);
        // The package on a post between the pads, facing the visitor.
        var post = origin.offset(MARGIN + RING + GAP / 2, 1, MARGIN + RING / 2);
        for (int up = 0; up < 3; up++)
            level.setBlock(post.above(up), Blocks.STONE_BRICKS.defaultBlockState(), Block.UPDATE_CLIENTS);
        var frame = new ItemFrame(level, post.above().north(), Direction.NORTH);
        frame.setItem(new ItemStack(PadPackages.ITEM), false);
        level.addFreshEntity(frame);
        ShipGallery.label(level, post.north(2), DyeColor.GREEN, "Pad Package", "opens the", "nearest hab or", "village pad");
        ShipGallery.label(level, origin.offset(MARGIN + RING / 2, 1, MARGIN - 2), DyeColor.GREEN, "A hab's pad", "as built");
        ShipGallery.label(level, origin.offset(MARGIN + RING + GAP + RING / 2, 1, MARGIN - 2), DyeColor.GREEN, "The same pad", "after a landing", "wrecked");
        return origin;
    }

    /** A hab's pad as a hab builds it, its ring's north-west corner at {@code ring} on the floor's level. */
    private static HabPads.Place pad(ServerLevel level, BlockPos ring)
    {
        var pad = new PadScanner.Pad(ring.getX() + 1, ring.getX() + HabPads.SIDE, ring.getY(), ring.getZ() + 1, ring.getZ() + HabPads.SIDE);
        var place = new HabPads.Place(pad, new BlockPos(ring.getX(), ring.getY() + 1, ring.getZ() + 1 + HabPads.SIDE / 2));
        var blocks = new HashMap<BlockPos, BlockState>();
        HabPads.blocks(place, (bx, bz) -> ring.getY(), blocks, false);
        blocks.forEach((at, state) -> level.setBlock(at, state, Block.UPDATE_ALL));
        return place;
    }

    private PadGallery()
    {
    }
}
