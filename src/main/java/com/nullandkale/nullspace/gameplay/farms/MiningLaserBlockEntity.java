package com.nullandkale.nullspace.gameplay.farms;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.fabricmc.fabric.api.tag.convention.v2.ConventionalBlockTags;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.ExplosionDamageCalculator;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.ValueInput;
import net.minecraft.world.level.storage.ValueOutput;

/**
 * A Mining Laser (docs/design/planet-farms.md#mining-laser): one stack of TNT, the chest above it as its output, a generator touching it for power. Each shot
 * takes the 3×3×3 core below the shaft's depth and every ore of the slab around it ({@link LaserShot}) into the chest, dropped as by an unenchanted diamond
 * pickaxe, clears the core's fluids, sets off a blast that hurts creatures but breaks no block and spares dropped items, and goes three blocks lower next time.
 * It stops at bedrock, with a full chest, without TNT or without fuel, and says which. The farm system runs it ({@link FarmMachines}).
 */
public final class MiningLaserBlockEntity extends BaseContainerBlockEntity implements FarmMachine
{
    /** Ticks between shots: the beam charges for five seconds, so a stack of TNT lasts about five minutes. */
    public static final int SHOT_TICKS = 100;

    /** Generator fuel a shot costs: an eighth of a coal (a coal is 12,800), so a stack of TNT burns eight coal. */
    public static final int SHOT_FUEL = 1600;

    /** How long the client draws the beam after a shot. */
    public static final int BEAM_TICKS = 20;

    /** The blast's power: a TNT's. */
    public static final float BLAST = 4F;

    /** What blocks drop as: an unenchanted diamond pickaxe, so every ore yields and none is multiplied. */
    private static final ItemStack PICK = new ItemStack(Items.DIAMOND_PICKAXE);

    /** The blast of a shot: it hurts creatures and players, and leaves every block, dropped item and experience orb where it is. */
    private static final ExplosionDamageCalculator CREATURES_ONLY = new ExplosionDamageCalculator()
    {
        @Override
        public boolean shouldBlockExplode(Explosion explosion, BlockGetter level, BlockPos pos, BlockState state, float power)
        {
            return false;
        }

        @Override
        public boolean shouldDamageEntity(Explosion explosion, Entity entity)
        {
            return !(entity instanceof ItemEntity) && !(entity instanceof ExperienceOrb);
        }

        @Override
        public float getKnockbackMultiplier(Entity entity)
        {
            return entity instanceof ItemEntity || entity instanceof ExperienceOrb ? 0F : 1F;
        }
    };

    private NonNullList<ItemStack> items = NonNullList.withSize(1, ItemStack.EMPTY);
    private int shots;
    private boolean bedrock;
    private FarmStop status = FarmStop.READY;
    private long nextShot, firedAt = Long.MIN_VALUE;
    private int beamDepth;
    /** What the output held when the next shot's ore did not fit, so the laser does not try again until it changes. */
    private long fullSignature = Long.MIN_VALUE;
    private UUID ownerId;
    private String ownerName = "";

    public MiningLaserBlockEntity(BlockPos pos, BlockState state)
    {
        super(FarmBlocks.LASER, pos, state);
    }

    /** The shots made so far: the shaft is three times this deep below the laser. */
    public int shots()
    {
        return shots;
    }

    /** The game time of the last shot, for the beam. */
    public long firedAt()
    {
        return firedAt;
    }

    /** How far below the laser the last shot's floor was, for the beam. */
    public int beamDepth()
    {
        return beamDepth;
    }

    @Override
    public String kind()
    {
        return "mining_laser";
    }

    @Override
    public TicketType ticket()
    {
        return FarmMachines.LOADING;
    }

    @Override
    public int[] reach()
    {
        return LaserShot.reach(worldPosition);
    }

    @Override
    public int[] readings(ServerLevel level)
    {
        var generator = FarmMachines.generator(level, worldPosition, SHOT_FUEL);
        return new int[]{generator == null ? -1 : Math.min(9999, generator.available() / SHOT_FUEL), shots};
    }

    @Override
    public FarmStop status()
    {
        return status;
    }

    @Override
    public void status(FarmStop status)
    {
        if (this.status != status)
        {
            this.status = status;
            changed();
        }
    }

    @Override
    public String ownerName()
    {
        return ownerName;
    }

    public UUID ownerId()
    {
        return ownerId;
    }

    @Override
    public void owner(UUID id, String name)
    {
        ownerId = id;
        ownerName = name == null ? "" : name;
        setChanged();
    }

    /** The container directly above, a chest or a double chest; null if there is none. */
    public Container output(ServerLevel level)
    {
        return HopperBlockEntity.getContainerAt(level, worldPosition.above());
    }

    @Override
    public FarmStop problem(ServerLevel level)
    {
        if (FarmMachines.aboard(level, worldPosition))
            return FarmStop.ABOARD;
        if (bedrock)
            return FarmStop.BEDROCK;
        if (!items.getFirst().is(Items.TNT))
            return FarmStop.NO_TNT;
        var output = output(level);
        if (output == null)
            return FarmStop.NO_OUTPUT;
        if (signature(output) == fullSignature)
            return FarmStop.OUTPUT_FULL;
        var generator = FarmMachines.generator(level, worldPosition, SHOT_FUEL);
        if (generator == null)
            return FarmStop.NO_GENERATOR;
        if (generator.available() < SHOT_FUEL)
            return FarmStop.NO_FUEL;
        return null;
    }

    @Override
    public boolean due(long time)
    {
        return time >= nextShot;
    }

    @Override
    public FarmStop work(ServerLevel level)
    {
        var problem = problem(level);
        if (problem != null)
            return problem;
        int top = LaserShot.top(worldPosition.getY(), shots), bottom = top - LaserShot.LAYERS + 1;
        if (bottom < level.getMinY())
        {
            bedrock = true;
            return FarmStop.BEDROCK;
        }
        var vessels = FarmMachines.vessels(level, worldPosition, LaserShot.REACH, bottom, top);
        var taken = new ArrayList<BlockPos>();
        var cleared = new ArrayList<BlockPos>();
        var drops = new ArrayList<ItemStack>();
        for (var cell : LaserShot.core(worldPosition, top))
        {
            var state = level.getBlockState(cell);
            if (state.isAir())
                continue;
            if (vessels.stream().anyMatch(b -> b.contains(cell)))
                return FarmStop.IN_THE_WAY;
            if (state.getDestroySpeed(level, cell) < 0)
            {
                bedrock = true;
                return FarmStop.BEDROCK;
            }
            if (state.getBlock() instanceof LiquidBlock)
                cleared.add(cell);
            else
            {
                take(level, cell, state, drops);
                taken.add(cell);
            }
        }
        for (var cell : LaserShot.sweep(worldPosition, top))
        {
            var state = level.getBlockState(cell);
            if (state.is(ConventionalBlockTags.ORES) && state.getDestroySpeed(level, cell) >= 0 && vessels.stream().noneMatch(b -> b.contains(cell)))
            {
                take(level, cell, state, drops);
                taken.add(cell);
            }
        }
        var output = output(level);
        if (!fits(output, drops))
        {
            fullSignature = signature(output);
            return FarmStop.OUTPUT_FULL;
        }
        // The ore is taken, the core's fluids cleared and the shaft three blocks deeper before the blast, so nothing it does can fall back in.
        for (var cell : taken)
        {
            if (level.getBlockEntity(cell) instanceof Container held)
                held.clearContent();
            level.setBlock(cell, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (var cell : cleared)
            level.setBlock(cell, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        for (var drop : drops)
            HopperBlockEntity.addItem(null, output, drop, null);
        output.setChanged();
        items.getFirst().shrink(1);
        FarmMachines.generator(level, worldPosition, SHOT_FUEL).draw(SHOT_FUEL);
        shots++;
        beamDepth = worldPosition.getY() - bottom;
        firedAt = level.getGameTime();
        nextShot = firedAt + SHOT_TICKS;
        level.explode(null, Explosion.getDefaultDamageSource(level, null), CREATURES_ONLY, worldPosition.getX() + .5, bottom + 1.5, worldPosition.getZ() + .5, BLAST, false, Level.ExplosionInteraction.NONE);
        changed();
        return null;
    }

    /** What a block drops when the laser takes it, with whatever a container there held. */
    private static void take(ServerLevel level, BlockPos cell, BlockState state, List<ItemStack> drops)
    {
        var entity = level.getBlockEntity(cell);
        drops.addAll(Block.getDrops(state, level, cell, entity, null, PICK));
        if (entity instanceof Container held)
            for (int i = 0; i < held.getContainerSize(); i++)
                if (!held.getItem(i).isEmpty())
                    drops.add(held.getItem(i).copy());
    }

    /** Whether every drop fits into the output, tried on a copy of it. */
    static boolean fits(Container output, List<ItemStack> drops)
    {
        var copy = new SimpleContainer(output.getContainerSize());
        for (int i = 0; i < output.getContainerSize(); i++)
            copy.setItem(i, output.getItem(i).copy());
        for (var drop : drops)
            if (!HopperBlockEntity.addItem(null, copy, drop.copy(), null).isEmpty())
                return false;
        return true;
    }

    /** A cheap fingerprint of a container's contents: it changes when anything is taken out or put in. */
    static long signature(Container container)
    {
        long sum = container.getContainerSize();
        for (int i = 0; i < container.getContainerSize(); i++)
        {
            var stack = container.getItem(i);
            sum = sum * 31 + (stack.isEmpty() ? 0 : stack.getItem().hashCode() * 64L + stack.getCount());
        }
        return sum;
    }

    /** Saves the change and tells the clients near it, which draw the beam from it. */
    private void changed()
    {
        setChanged();
        if (level != null)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_CLIENTS);
    }

    @Override
    public int getContainerSize()
    {
        return 1;
    }

    @Override
    protected NonNullList<ItemStack> getItems()
    {
        return items;
    }

    @Override
    protected void setItems(NonNullList<ItemStack> items)
    {
        this.items = items;
    }

    @Override
    public boolean canPlaceItem(int slot, ItemStack stack)
    {
        return stack.is(Items.TNT);
    }

    @Override
    protected Component getDefaultName()
    {
        return Component.translatable("block.nullspace.mining_laser");
    }

    @Override
    protected AbstractContainerMenu createMenu(int id, Inventory inventory)
    {
        return new FarmMenu(id, inventory, this);
    }

    @Override
    public void preRemoveSideEffects(BlockPos pos, BlockState state)
    {
        super.preRemoveSideEffects(pos, state);
        if (level instanceof ServerLevel server)
            FarmMachines.removed(server, pos);
    }

    @Override
    protected void loadAdditional(ValueInput input)
    {
        super.loadAdditional(input);
        items = NonNullList.withSize(1, ItemStack.EMPTY);
        ContainerHelper.loadAllItems(input, items);
        shots = Math.max(0, input.getIntOr("Shots", 0));
        bedrock = input.getBooleanOr("Bedrock", false);
        status = FarmStop.of(input.getIntOr("Status", 0));
        firedAt = input.getLongOr("FiredAt", Long.MIN_VALUE);
        beamDepth = input.getIntOr("BeamDepth", 0);
        ownerName = input.getStringOr("OwnerName", "");
        ownerId = input.getString("Owner").map(text ->
        {
            try
            {
                return UUID.fromString(text);
            }
            catch (IllegalArgumentException bad)
            {
                return null;
            }
        }).orElse(null);
    }

    @Override
    protected void saveAdditional(ValueOutput output)
    {
        super.saveAdditional(output);
        ContainerHelper.saveAllItems(output, items);
        output.putInt("Shots", shots);
        output.putBoolean("Bedrock", bedrock);
        output.putInt("Status", status.ordinal());
        output.putLong("FiredAt", firedAt);
        output.putInt("BeamDepth", beamDepth);
        output.putString("OwnerName", ownerName);
        if (ownerId != null)
            output.putString("Owner", ownerId.toString());
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries)
    {
        return saveCustomOnly(registries);
    }
}
