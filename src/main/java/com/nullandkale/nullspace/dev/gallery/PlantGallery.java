package com.nullandkale.nullspace.dev.gallery;

import com.nullandkale.nullspace.NullSpace;
import com.nullandkale.nullspace.content.AlienPlants;
import com.nullandkale.nullspace.dev.gallery.ShipGallery;
import com.nullandkale.nullspace.gameplay.ship.ShipMessages;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.model.galaxy.GalaxyPlan.BodyType;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.CraftingInput;
import net.minecraft.world.item.crafting.RecipeType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/**
 * The alien plants for review (docs/design/planet-resources.md, plants). {@code /nullspace shipyard plants} builds a plot for each airless type, going east
 * (Desert, Ice, Lava, Barren, Toxic), each floored with its world's ground: at the back its tree grown by the same feature the world generates it with, and
 * along the front, each with its name on a sign, the sapling (or fungus), a log and the planks it makes, a leaf block (or stem and wart), the berry bush
 * young and ripe, and its small plants. The plants are on Terra, which is no alien plant's home, so nothing in the gallery grows. It is rebuilt in the same place each visit.
 */
public final class PlantGallery
{
    public static final int MARGIN = 8, PLOT = 18, GAP = 4, DEPTH = 26, CLEAR = 30, WIDTH = MARGIN * 2 + PLOT * 5 + GAP * 4;

    /** The tree each plot grows at its back, as the world's features name them. */
    private static final Map<BodyType, String> TREES = Map.of(BodyType.DESERT, "rustwood_tree", BodyType.ICE, "frostpine_tree", BodyType.LAVA, "cinder_fungus", BodyType.BARREN, "ghostbirch_tree", BodyType.TOXIC, "blightwood_tree");

    /** {@code origin} is the field's north-west corner on the floor's level; {@code trees} the base of each plot's tree, in the order of {@link AlienPlants#KINDS}; {@code shown} the front-row positions of the alien blocks; {@code planks} where each plot's planks stand. */
    public record Built(BlockPos origin, List<BlockPos> trees, List<BlockPos> shown, List<BlockPos> planks)
    {}

    public static void initialize()
    {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(Commands.literal("nullspace").then(Commands.literal("shipyard").requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)).then(Commands.literal("plants").executes(ctx ->
        {
            var player = ctx.getSource().getPlayerOrException();
            try
            {
                var server = player.level().getServer();
                var built = build(server);
                player.teleportTo(server.overworld(), built.origin().getX() + MARGIN + PLOT / 2 + .5, built.origin().getY() + 1, built.origin().getZ() + 1.5, Set.of(), -30, 15, true);
                player.sendSystemMessage(Component.literal("Plant gallery, going east: the alien plants of the Desert, Ice, Lava, Barren and Toxic worlds, each plot on its world's ground with its tree behind. They grow only on their own worlds, so nothing here grows."));
                return 1;
            }
            catch (Exception error)
            {
                NullSpace.LOGGER.error("The plant gallery failed", error);
                player.sendSystemMessage(Component.literal("Could not build the plant gallery: " + ShipMessages.failure(error)));
                return 0;
            }
        })))));
    }

    /** Builds the plots, replacing any earlier gallery. */
    public static Built build(MinecraftServer server)
    {
        var level = server.overworld();
        int x = 1024 + 3200, z = 2048 + 256;
        for (int cx = x >> 4; cx <= (x + WIDTH) >> 4; cx++)
            for (int cz = z >> 4; cz <= (z + DEPTH) >> 4; cz++)
                level.getChunk(cx, cz);
        // The ground as the world generated it, not as it stands: the gallery's own trees would raise each rebuild over the last.
        var chunks = level.getChunkSource();
        int y = level.getMinY();
        for (int dx = 0; dx < WIDTH; dx += 2)
            for (int dz = 0; dz < DEPTH; dz += 2)
                y = Math.max(y, chunks.getGenerator().getBaseHeight(x + dx, z + dz, Heightmap.Types.WORLD_SURFACE_WG, level, chunks.randomState()));
        y += 2;
        if (y + CLEAR + 2 >= level.getMaxY())
            throw new IllegalArgumentException("No room above the terrain for a gallery.");
        var origin = new BlockPos(x, y, z);
        var box = new AABB(x - 2, y - 4, z - 2, x + WIDTH + 2, y + CLEAR + 2, z + DEPTH + 2);
        for (int dx = 0; dx < WIDTH; dx++)
            for (int dz = 0; dz < DEPTH; dz++)
            {
                var column = origin.offset(dx, 0, dz);
                for (int up = CLEAR; up >= 1; up--)
                    level.setBlock(column.above(up), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int down = 1; down <= 3; down++)
                    level.setBlock(column.below(down), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                level.setBlock(column, Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
            }
        var trees = new ArrayList<BlockPos>();
        var shown = new ArrayList<BlockPos>();
        var planks = new ArrayList<BlockPos>();
        for (int i = 0; i < AlienPlants.KINDS.size(); i++)
        {
            var kind = AlienPlants.KINDS.get(i);
            var plot = origin.offset(MARGIN + i * (PLOT + GAP), 0, 0);
            for (int dx = 0; dx < PLOT; dx++)
                for (int dz = 0; dz < DEPTH; dz++)
                    level.setBlock(plot.offset(dx, 0, dz), AlienPlants.GROUND.get(kind.home()).defaultBlockState(), Block.UPDATE_CLIENTS);
            ShipGallery.label(level, plot.offset(PLOT / 2, 1, 1), DyeColor.LIME, kind.name(), "world", "alien plants");
            var row = new ArrayList<BlockState>();
            row.add(kind.sapling().defaultBlockState());
            row.add(kind.log().defaultBlockState());
            row.add(planks(level, kind.log()).defaultBlockState());
            row.add(kind.crown().defaultBlockState().hasProperty(LeavesBlock.PERSISTENT) ? kind.crown().defaultBlockState().setValue(LeavesBlock.PERSISTENT, true) : kind.crown().defaultBlockState());
            if (kind.bush() != null)
            {
                row.add(kind.bush().defaultBlockState().setValue(SweetBerryBushBlock.AGE, 1));
                row.add(kind.bush().defaultBlockState().setValue(SweetBerryBushBlock.AGE, SweetBerryBushBlock.MAX_AGE));
            }
            for (var small : kind.small())
                row.add(small.defaultBlockState());
            for (int n = 0; n < row.size(); n++)
            {
                var at = plot.offset(3 + n * 2, 1, 6);
                level.setBlock(at, row.get(n), Block.UPDATE_CLIENTS);
                (n == 2 ? planks : shown).add(at);
                String name = name(row.get(n).getBlock());
                if (row.get(n).hasProperty(SweetBerryBushBlock.AGE))
                    name += row.get(n).getValue(SweetBerryBushBlock.AGE) == SweetBerryBushBlock.MAX_AGE ? " ripe" : " young";
                ShipGallery.label(level, at.north(2), DyeColor.WHITE, name.split(" "));
            }
            // The tree, grown by the world's own feature with a fixed seed, so each rebuild grows the same one.
            var base = plot.offset(PLOT / 2, 1, 17);
            grow(level, TREES.get(kind.home()), base, 0x9A1E9L + i);
            trees.add(base);
        }
        HullEntities.inBox(level, ItemEntity.class, box).forEach(ItemEntity::discard);
        return new Built(origin, List.copyOf(trees), List.copyOf(shown), List.copyOf(planks));
    }

    /** The planks a log makes, as the crafting recipes have it. */
    public static Block planks(ServerLevel level, Block log)
    {
        var input = CraftingInput.of(1, 1, List.of(new ItemStack(log)));
        var made = level.getServer().getRecipeManager().getRecipeFor(RecipeType.CRAFTING, input, level).map(recipe -> recipe.value().assemble(input)).orElseThrow(() -> new IllegalStateException("No planks from " + log));
        return ((BlockItem) made.getItem()).getBlock();
    }

    /** A block's English name from its id ({@code rust_berry_bush} is "Rust Berry Bush"), as the lang file has it; the server has no lang of its own. */
    static String name(Block block)
    {
        var out = new StringBuilder();
        for (var word : BuiltInRegistries.BLOCK.getKey(block).getPath().split("_"))
            out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        return out.toString();
    }

    /** Places one of the alien features at {@code at}. */
    static void grow(ServerLevel level, String feature, BlockPos at, long seed)
    {
        var holder = level.registryAccess().lookupOrThrow(Registries.FEATURE).get(AlienPlants.feature(feature)).orElseThrow(() -> new IllegalStateException("No feature nullspace:alien/" + feature));
        if (!holder.value().place(level, level.getChunkSource().getGenerator(), RandomSource.create(seed), at))
            throw new IllegalStateException("The " + feature + " did not grow at " + at.toShortString());
    }

    private PlantGallery()
    {
    }
}
