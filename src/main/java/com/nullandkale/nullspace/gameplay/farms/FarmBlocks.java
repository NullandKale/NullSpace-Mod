package com.nullandkale.nullspace.gameplay.farms;

import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.providers.number.ints.ContextIntProviders;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The farm blocks (docs/design/planet-farms.md): the charcoal block, compact fuel that burns like a coal block, and the Mining Laser. Their resources are
 * written by {@code scripts/art/build-farm-art.py}; the farm system runs the machines ({@link FarmMachines}).
 */
public final class FarmBlocks
{
    /** Nine charcoal: burns as long as a coal block, in a furnace or a generator, through the item's cooking fuel component. */
    public static final Block CHARCOAL_BLOCK = block("charcoal_block", Block::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_BLACK).requiresCorrectToolForDrops().strength(5.0F, 6.0F), new Item.Properties().cookingFuel(ContextIntProviders.COOKING_TIME_COAL_BLOCK));

    public static final Block MINING_LASER = block("mining_laser", MachineBlock::new, BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.METAL), new Item.Properties());

    public static final BlockEntityType<MiningLaserBlockEntity> LASER = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Identifier.parse("nullspace:mining_laser"), new BlockEntityType<>(MiningLaserBlockEntity::new, Set.of(MINING_LASER)));

    public static final MenuType<FarmMenu> MENU = Registry.register(BuiltInRegistries.MENU, Identifier.parse("nullspace:farm_machine"), new MenuType<>(FarmMenu::new, FeatureFlags.DEFAULT_FLAGS));

    private static Block block(String name, java.util.function.Function<BlockBehaviour.Properties, Block> make, BlockBehaviour.Properties properties, Item.Properties item)
    {
        var id = Identifier.parse("nullspace:" + name);
        var block = Registry.register(BuiltInRegistries.BLOCK, id, make.apply(properties.setId(ResourceKey.create(Registries.BLOCK, id))));
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, item.setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
        return block;
    }

    public static void initialize()
    {
        FarmMachines.initialize();
    }

    /** A farm machine's block: it opens its machine's screen, and the player who places it owns it. */
    private static final class MachineBlock extends Block implements EntityBlock
    {
        MachineBlock(Properties properties)
        {
            super(properties);
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
        {
            return new MiningLaserBlockEntity(pos, state);
        }

        @Override
        public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer, ItemStack stack)
        {
            super.setPlacedBy(level, pos, state, placer, stack);
            if (level instanceof ServerLevel server && placer instanceof ServerPlayer player)
                FarmMachines.placed(server, pos, player.getUUID(), player.getPlainTextName());
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit)
        {
            if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof MiningLaserBlockEntity laser)
                serverPlayer.openMenu(laser);
            return InteractionResult.SUCCESS;
        }
    }

    private FarmBlocks()
    {
    }
}
