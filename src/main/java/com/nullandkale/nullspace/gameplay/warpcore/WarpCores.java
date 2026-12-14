package com.nullandkale.nullspace.gameplay.warpcore;

import com.nullandkale.nullspace.content.entity.Stowaways;
import com.nullandkale.nullspace.core.ServerContext;
import com.nullandkale.nullspace.core.save.WorldStore;
import com.nullandkale.nullspace.core.systems.ServerSystem;
import com.nullandkale.nullspace.core.systems.ServerSystems;
import com.nullandkale.nullspace.gameplay.claims.ShipClaims;
import com.nullandkale.nullspace.gameplay.ship.structure.HullEntities;
import com.nullandkale.nullspace.gameplay.station.StationAccess;
import com.nullandkale.nullspace.gameplay.station.StationService;
import com.nullandkale.nullspace.gameplay.systems.FuelSystem;
import com.nullandkale.nullspace.gameplay.systems.ShipAir;
import com.nullandkale.nullspace.gameplay.systems.ShipSystems;
import com.nullandkale.nullspace.gameplay.travel.TravelService;
import com.nullandkale.nullspace.model.galaxy.LocalSpaces;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BeaconBeamBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;

/**
 * The warp core (docs/design/warp-core.md). A station's heart: crafted around a nether star as a beacon is, it is lit and gives its station
 * {@link #POWER} with no fuel and its crew a beacon's haste and regeneration. Generated stations have a burnt-out one, which a nether star relights.
 * The beam goes straight up through glass; a cell of it holding the station's breathable air is a failed containment, and monsters come through
 * it in the beam's colour as from a monster spawner, until the leak is sealed. A lit core broken out leaves a cracked socket that does the same
 * until a block is put in it. Cores work only in a station, never in a ship or a hab; Sol's station, neutral ground, never lets anything through.
 */
public final class WarpCores
{
    /** A lit core's power: as much as eight first-tier generators. */
    public static final int POWER = 8 * FuelSystem.generatorOutput(0);

    /** The beam's own colour with no stained glass in it, the stowaways' violet. */
    public static final int COLOR = DyeColor.PURPLE.getTextureDiffuseColor();

    /** A monster spawner's rules: monsters come only with a player this near, at most this many in the room, a few at a time, then a pause. */
    public static final int PLAYER_RANGE = 16, MOST_NEARBY = 6, SPAWN_COUNT = 4, SPAWN_RANGE = 4, MIN_DELAY = 200, MAX_DELAY = 800;

    /** How long the beacon effects last, refreshed every 80 ticks as a beacon's are. */
    static final int EFFECT_TICKS = 260;

    public static final BooleanProperty LIT = BlockStateProperties.LIT;

    public static final Block WARP_CORE = block();

    public static final BlockEntityType<WarpCoreBlockEntity> CORE = Registry.register(BuiltInRegistries.BLOCK_ENTITY_TYPE, Identifier.parse("nullspace:warp_core"), new BlockEntityType<>(WarpCoreBlockEntity::new, Set.of(WARP_CORE)));

    /** The time left before each cracked socket lets monsters through, by station and socket. */
    private static final ServerSystem<Map<String, Integer>> CRACKS = ServerSystems.register(ServerSystem.holding("warp-core-cracks", server -> new HashMap<>()));

    /** The cracked sockets' pass, every tick; the cores' Haste and Regeneration are given on its beat, every {@link #EFFECT_EVERY} ticks. */
    private static final ServerSystem<Boolean> SOCKETS = ServerSystem.ticking("warp-core-sockets", ServerContext.Phase.SURVIVAL, WarpCores::crackTick);

    /** How often a lit core gives its effects, in ticks. */
    static final int EFFECT_EVERY = 80;

    private static Block block()
    {
        var id = Identifier.parse("nullspace:warp_core");
        var block = Registry.register(BuiltInRegistries.BLOCK, id, new WarpCoreBlock(BlockBehaviour.Properties.of().mapColor(MapColor.COLOR_PURPLE).strength(5.0F, 1200.0F).requiresCorrectToolForDrops().sound(SoundType.GLASS).lightLevel(state -> state.getValue(LIT) ? 15 : 3).setId(ResourceKey.create(Registries.BLOCK, id))));
        Registry.register(BuiltInRegistries.ITEM, id, new CoreItem(block, new Item.Properties().setId(ResourceKey.create(Registries.ITEM, id)).useBlockDescriptionPrefix()));
        return block;
    }

    public static boolean lit(BlockState state)
    {
        return state.is(WARP_CORE) && state.getValue(LIT);
    }

    /** Whether an item is a lit core: one not marked burnt out. */
    public static boolean lit(ItemStack stack)
    {
        if (!stack.is(WARP_CORE.asItem()))
            return false;
        var properties = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY);
        return !Boolean.FALSE.equals(properties.get(LIT));
    }

    /** A burnt-out core as an item, as one broken out of a wreck drops. */
    public static ItemStack burnt()
    {
        var stack = new ItemStack(WARP_CORE);
        stack.set(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY.with(LIT, false));
        return stack;
    }

    /** The station a core at {@code pos} belongs to, or null: a core works only in a station, never in a ship or a hab. */
    public static CompoundTag station(ServerLevel level, BlockPos pos)
    {
        var s = WorldStore.get(level.getServer()).at(level, pos);
        return s != null && StationAccess.station(s) && !ShipClaims.hab(s) ? s : null;
    }

    /** Sol's station: neutral ground, which nobody can claim or wreck. */
    public static boolean neutral(CompoundTag s)
    {
        return s != null && StationAccess.station(s) && s.getStringOr("populationRole", "").equals("orbital") && LocalSpaces.address(s).equals(LocalSpaces.HOME);
    }

    /** How much power a vessel's lit cores give: none in anything but a station. */
    public static int power(ServerLevel level, CompoundTag s, List<BlockPos> cores)
    {
        if (!StationAccess.station(s) || ShipClaims.hab(s))
            return 0;
        int lit = 0;
        for (var at : cores)
            if (level.hasChunkAt(at) && lit(level.getBlockState(at)))
                lit++;
        return lit * POWER;
    }

    /** The lit core a station's claim can have as its heart: the one it has while it is lit, else the first lit one its systems found. Null with none. */
    public static BlockPos heart(ServerLevel level, CompoundTag s)
    {
        if (s.contains("heart"))
        {
            var at = WorldStore.pos(s, "heart");
            if (!level.hasChunkAt(at) || lit(level.getBlockState(at)))
                return at;
        }
        for (var at : ShipSystems.cores(level, s))
            if (lit(level.getBlockState(at)))
                return at;
        return null;
    }

    /** The first cell of a core's beam that holds the station's breathable air: where containment has failed. Null while it holds. */
    public static BlockPos leak(ServerLevel level, CompoundTag s, WarpCoreBlockEntity core)
    {
        if (!ShipSystems.enabled(s))
            return null;
        var bounds = WorldStore.bounds(s);
        for (var cell : core.beamCells())
            if (bounds.contains(cell) && ShipAir.breathable(level, s, cell))
                return cell;
        return null;
    }

    static void tick(ServerLevel level, BlockPos pos, WarpCoreBlockEntity core)
    {
        if (!lit(core.getBlockState()))
            return;
        var s = station(level, pos);
        if (s == null)
            return;
        if (SOCKETS.due(level.getServer(), EFFECT_EVERY))
            effects(level, s);
        var leak = neutral(s) ? null : leak(level, s, core);
        if (leak == null)
        {
            core.delay = -1;
            return;
        }
        core.delay = spawner(level, s, leak, core.color(), core.delay);
    }

    /** Haste and regeneration for whoever the station is for: its crew while it is claimed, everyone aboard while it is not. */
    static void effects(ServerLevel level, CompoundTag s)
    {
        var server = level.getServer();
        var box = WorldStore.bounds(s).box().inflate(1);
        boolean claimed = ShipClaims.claimed(server, s);
        for (var p : HullEntities.inBox(level, ServerPlayer.class, box))
            if (!claimed || ShipClaims.access(p, s) == ShipClaims.Access.CREW)
            {
                p.addEffect(new MobEffectInstance(MobEffects.HASTE, EFFECT_TICKS, 0, true, true));
                p.addEffect(new MobEffectInstance(MobEffects.REGENERATION, EFFECT_TICKS, 0, true, true));
            }
    }

    /**
     * One tick of a leak as a monster spawner: nothing with no player within {@link #PLAYER_RANGE}; otherwise the pause runs down, and at its end
     * monsters come through ({@link #breach}) and a new pause starts. Returns the pause left ({@code -1}: not started).
     */
    static int spawner(ServerLevel level, CompoundTag s, BlockPos at, int color, int delay)
    {
        if (!level.hasNearbyAlivePlayer(at.getX() + .5, at.getY() + .5, at.getZ() + .5, PLAYER_RANGE))
            return delay;
        if (delay < 0)
            return pause(level.getRandom());
        if (delay > 0)
            return delay - 1;
        breach(level, s, at, color);
        return pause(level.getRandom());
    }

    private static int pause(RandomSource random)
    {
        return MIN_DELAY + random.nextInt(MAX_DELAY - MIN_DELAY + 1);
    }

    /** The breach monsters that count against a leak: those in its room. One that wanders out no longer counts, so a leak keeps coming until it is sealed. */
    public static int nearby(ServerLevel level, CompoundTag s, BlockPos at)
    {
        int room = ShipAir.roomNumber(level, s, at);
        var box = room < 0 ? new AABB(at).inflate(SPAWN_RANGE) : WorldStore.bounds(s).box();
        int count = 0;
        for (var mob : HullEntities.inBox(level, Mob.class, box))
            if (mob instanceof Stowaways.Breach && mob.isAlive() && (room < 0 || ShipAir.roomNumber(level, s, mob.blockPosition()) == room))
                count++;
        return count;
    }

    /**
     * Monsters come through a leak at {@code at}: up to {@link #SPAWN_COUNT} tries at places near it inside the station, while fewer than
     * {@link #MOST_NEARBY} are in its room. Violet slimes mostly, a violet blaze one time in three, drawn in {@code color}. Returns how many came.
     */
    public static int breach(ServerLevel level, CompoundTag s, BlockPos at, int color)
    {
        var random = level.getRandom();
        var bounds = WorldStore.bounds(s);
        int count = nearby(level, s, at), spawned = 0;
        for (int i = 0; i < SPAWN_COUNT && count < MOST_NEARBY; i++)
        {
            var place = at.offset(random.nextInt(SPAWN_RANGE * 2 + 1) - SPAWN_RANGE, random.nextInt(3) - 1, random.nextInt(SPAWN_RANGE * 2 + 1) - SPAWN_RANGE);
            if (i == 0)
                place = at;
            if (!bounds.contains(place))
                continue;
            Mob mob = random.nextInt(3) == 0 ? Stowaways.VIOLET_BLAZE.create(level, EntitySpawnReason.SPAWNER) : Stowaways.VIOLET_SLIME.create(level, EntitySpawnReason.SPAWNER);
            if (mob == null)
                continue;
            if (mob instanceof Stowaways.VioletSlime slime)
                slime.setSize(1 + random.nextInt(2), true);
            ((Stowaways.Breach) mob).breachColor(color & 0xFFFFFF);
            mob.snapTo(place.getX() + .5, place.getY(), place.getZ() + .5, random.nextFloat() * 360, 0);
            if (!level.noCollision(mob))
                continue;
            level.addFreshEntity(mob);
            level.levelEvent(2004, place, 0);
            count++;
            spawned++;
        }
        return spawned;
    }

    /** A lit core has left its socket: the socket is cracked and lets monsters through until a block is put in it. Not when the world itself moves blocks. */
    static void broken(ServerLevel level, BlockPos pos, int color)
    {
        if (TravelService.worldMutation() || StationService.placing() || level.getBlockState(pos).is(WARP_CORE))
            return;
        var s = station(level, pos);
        if (s == null || neutral(s))
            return;
        var cracks = s.getCompoundOrEmpty("cracks");
        cracks.putInt(Long.toString(pos.subtract(WorldStore.pos(s, "base")).asLong()), color);
        s.put("cracks", cracks);
        WorldStore.get(level.getServer()).requestSave();
    }

    /** The cracked sockets of a station, in the world. */
    public static List<BlockPos> cracks(CompoundTag s)
    {
        var base = WorldStore.pos(s, "base");
        return s.getCompoundOrEmpty("cracks").keySet().stream().map(key -> base.offset(BlockPos.of(Long.parseLong(key)))).toList();
    }

    /** Steps every loaded cracked socket: one with a block put in it is sealed and forgotten; the rest let monsters through as a spawner does. */
    static void crackTick(MinecraftServer server)
    {
        var pauses = CRACKS.state(server);
        for (var tag : WorldStore.get(server).ships())
        {
            var s = (CompoundTag) tag;
            if (!s.contains("cracks"))
                continue;
            var level = WorldStore.level(server, s.getStringOr("dimension", ""));
            if (level == null)
                continue;
            var cracks = s.getCompoundOrEmpty("cracks");
            var base = WorldStore.pos(s, "base");
            for (var key : List.copyOf(cracks.keySet()))
            {
                var at = base.offset(BlockPos.of(Long.parseLong(key)));
                if (!level.isLoaded(at))
                    continue;
                String id = s.getStringOr("id", "") + "/" + key;
                if (!level.getBlockState(at).isAir())
                {
                    cracks.remove(key);
                    pauses.remove(id);
                    WorldStore.get(server).requestSave();
                    continue;
                }
                pauses.put(id, spawner(level, s, at, cracks.getIntOr(key, COLOR), pauses.getOrDefault(id, -1)));
            }
            if (cracks.isEmpty())
                s.remove("cracks");
        }
    }

    /** What a player is told on using a core. */
    static String status(ServerLevel level, BlockPos pos, BlockState state)
    {
        if (!lit(state))
            return "Warp core: burnt out. Use a nether star on it to relight it";
        var s = station(level, pos);
        if (s == null)
            return "Warp core: lit, but it runs only in a station";
        if (!(level.getBlockEntity(pos) instanceof WarpCoreBlockEntity core))
            return "Warp core: lit";
        var leak = neutral(s) ? null : leak(level, s, core);
        return leak == null ? "Warp core: lit, giving " + POWER + " power. Containment holds" : "Warp core: CONTAINMENT FAILED. The beam holds air at " + leak.toShortString() + ": seal it with glass or a block";
    }

    public static void initialize()
    {
        SOCKETS.name();
    }

    /** The core: lit or burnt out. Burnt out it is dark; lit it shines its beam and gives light. */
    static final class WarpCoreBlock extends Block implements EntityBlock, BeaconBeamBlock
    {
        WarpCoreBlock(Properties properties)
        {
            super(properties);
            registerDefaultState(stateDefinition.any().setValue(LIT, true));
        }

        @Override
        protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
        {
            builder.add(LIT);
        }

        @Override
        public DyeColor getColor()
        {
            return DyeColor.PURPLE;
        }

        @Override
        public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
        {
            return new WarpCoreBlockEntity(pos, state);
        }

        @Override
        @SuppressWarnings("unchecked")
        public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type)
        {
            return type != CORE ? null : (BlockEntityTicker<T>) (BlockEntityTicker<WarpCoreBlockEntity>) WarpCoreBlockEntity::tick;
        }

        @Override
        protected InteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
        {
            if (state.getValue(LIT) || !stack.is(Items.NETHER_STAR))
                return InteractionResult.TRY_WITH_EMPTY_HAND;
            if (level instanceof ServerLevel server)
            {
                server.setBlock(pos, state.setValue(LIT, true), Block.UPDATE_ALL);
                stack.consume(1, player);
                server.playSound(null, pos, SoundEvents.BEACON_ACTIVATE, SoundSource.BLOCKS, 1, 1);
                ShipSystems.changed(server, pos, false);
                if (player instanceof ServerPlayer p)
                    p.sendOverlayMessage(Component.literal(station(server, pos) == null ? "Warp core relit. It runs only in a station" : "Warp core relit: the station has its power"));
            }
            return InteractionResult.SUCCESS;
        }

        @Override
        protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit)
        {
            if (level instanceof ServerLevel server && player instanceof ServerPlayer p)
                p.sendOverlayMessage(Component.literal(status(server, pos, state)));
            return InteractionResult.SUCCESS;
        }
    }

    /** The core as an item: named for whether it is lit, and placed only in a station. */
    static final class CoreItem extends BlockItem
    {
        CoreItem(Block block, Properties properties)
        {
            super(block, properties);
        }

        @Override
        public Component getName(ItemStack stack)
        {
            return lit(stack) ? super.getName(stack) : Component.translatable("block.nullspace.warp_core.burnt");
        }

        @Override
        public InteractionResult place(BlockPlaceContext context)
        {
            if (context.getLevel() instanceof ServerLevel level && station(level, context.getClickedPos()) == null)
            {
                if (context.getPlayer() instanceof ServerPlayer p)
                    p.sendOverlayMessage(Component.literal("A warp core runs only in a station"));
                return InteractionResult.FAIL;
            }
            return super.place(context);
        }
    }

    private WarpCores()
    {
    }
}
