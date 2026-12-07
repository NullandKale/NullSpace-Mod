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
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.MobCategory;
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
 * The farm blocks (docs/design/planet-farms.md): the charcoal block, compact fuel that burns like a coal block, the Mining Laser, the Tree Farm and its drone
 * (an item at home, an entity out working), and the Drone Bay (registered as {@code cargo_scoop}) whose drones mine rocks for a ship. Their resources are written by {@code scripts/art/build-farm-art.py}; the farm system runs the machines
 * ({@link FarmMachines}).
 */
public final class FarmBlocks
{
    /** Nine charcoal: burns as long as a coal block, in a furnace or a generator, through the item's cooking fuel component. */
    public static final Block CHARCOAL_BLOCK = block("charcoal_block", Block::new, BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_BLACK).requiresCorrectToolForDrops().strength(5.0F, 6.0F), new Item.Properties().cookingFuel(ContextIntProviders.COOKING_TIME_COAL_BLOCK));

    public static final Block MINING_LASER = block("mining_laser", properties -> new MachineBlock(properties, MiningLaserBlockEntity::new), BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.METAL), new Item.Properties());

    public static final BlockEntityType<MiningLaserBlockEntity> LASER = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Identifier.parse("nullspace:mining_laser"), new BlockEntityType<>(MiningLaserBlockEntity::new, Set.of(MINING_LASER)));

    public static final Block TREE_FARM = block("tree_farm", properties -> new MachineBlock(properties, TreeFarmBlockEntity::new), BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.METAL), new Item.Properties());

    public static final BlockEntityType<TreeFarmBlockEntity> TREE_FARM_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Identifier.parse("nullspace:tree_farm"), new BlockEntityType<>(TreeFarmBlockEntity::new, Set.of(TREE_FARM)));

    /** The Drone Bay: a ship block, open to space, whose drones mine rocks and fetch what the cannon breaks (docs/design/planet-farms.md#asteroid-mining). */
    public static final Block CARGO_SCOOP = block("cargo_scoop", properties -> new MachineBlock(properties, com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity::new), BlockBehaviour.Properties.of().mapColor(MapColor.METAL).strength(4.0F, 6.0F).requiresCorrectToolForDrops().sound(SoundType.METAL), new Item.Properties());

    public static final BlockEntityType<com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity> CARGO_SCOOP_ENTITY = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Identifier.parse("nullspace:cargo_scoop"), new BlockEntityType<>(com.nullandkale.nullspace.gameplay.rocks.CargoScoopBlockEntity::new, Set.of(CARGO_SCOOP)));

    /** A drone at home: it stacks to the eight a Tree Farm's slot holds. */
    public static final Item DRONE_ITEM = item("drone", new Item.Properties().stacksTo(TreeFarmBlockEntity.DRONES));

    public static final ResourceKey<EntityType<?>> DRONE_KEY = ResourceKey.create(Registries.ENTITY_TYPE, Identifier.parse("nullspace:drone"));

    /** A drone out working: the repair bot's size, never saved. */
    public static final EntityType<Drone> DRONE = Registry.register(BuiltInRegistries.ENTITY_TYPE, DRONE_KEY, EntityType.Builder.of(Drone::new, MobCategory.MISC).sized(0.6F, 0.6F).eyeHeight(0.3F).clientTrackingRange(8).updateInterval(2).noSave().build(DRONE_KEY));

    public static final MenuType<FarmMenu> MENU = Registry.register(BuiltInRegistries.MENU, Identifier.parse("nullspace:farm_machine"), new MenuType<>(FarmMenu::new, FeatureFlags.DEFAULT_FLAGS));

    private static Block block(String name, java.util.function.Function<BlockBehaviour.Properties, Block> make, BlockBehaviour.Properties properties, Item.Properties item)
    {
        var id = Identifier.parse("nullspace:" + name);
        var block = Registry.register(BuiltInRegistries.BLOCK, id, make.apply(properties.setId(ResourceKey.create(Registries.BLOCK, id))));
        Registry.register(BuiltInRegistries.ITEM, id, new BlockItem(block, item.setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
        return block;
    }

    private static Item item(String name, Item.Properties properties)
    {
        var id = Identifier.parse("nullspace:" + name);
        return Registry.register(BuiltInRegistries.ITEM, id, new Item(properties.setId(ResourceKey.create(Registries.ITEM, id))));
    }

    public static void initialize()
    {
        net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry.register(DRONE, Drone.attributes());
        FarmMachines.initialize();
    }

    /** A farm machine's block: it opens its machine's screen, and the player who places it owns it. */
    private static final class MachineBlock extends Block implements EntityBlock
    {
        private final java.util.function.BiFunction<BlockPos, BlockState, BlockEntity> entity;

        MachineBlock(Properties properties, java.util.function.BiFunction<BlockPos, BlockState, BlockEntity> entity)
        {
            super(properties);
            this.entity = entity;
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
        {
            return entity.apply(pos, state);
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
            if (player instanceof ServerPlayer serverPlayer && level.getBlockEntity(pos) instanceof FarmMachine && level.getBlockEntity(pos) instanceof net.minecraft.world.MenuProvider menu)
                serverPlayer.openMenu(menu);
            return InteractionResult.SUCCESS;
        }
    }

    private FarmBlocks()
    {
    }
}
