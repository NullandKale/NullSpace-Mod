package com.nullandkale.nullspace.gameplay.farms;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * A farm machine's screen (docs/design/player-stories.md#d-outposts-and-farms): its slot, why it stopped in plain words, and its chunk loading switch. The
 * screen reads plain numbers ({@link #STATUS} and the rest), and its switch is a menu button ({@link #SWITCH_BUTTON}), so the menu needs no packets of its own.
 */
public final class FarmMenu extends AbstractContainerMenu
{
    /** What the screen is sent: the status ({@link FarmStop} ordinal), the switch ({@link FarmMachines#switchState}), the viewer's loaded machines and the limit, the shots made, and the shots of fuel left (-1 with no generator). */
    public static final int STATUS = 0, SWITCH = 1, MINE = 2, LIMIT = 3, SHOTS = 4, FUEL = 5, DATA = 6;

    public static final int SWITCH_BUTTON = 0;

    private final Container machine;
    private final ContainerData data;

    /** The client's menu, filled by the server's slots and data. */
    public FarmMenu(int id, Inventory inventory)
    {
        this(id, inventory, new SimpleContainer(1), new SimpleContainerData(DATA));
    }

    public FarmMenu(int id, Inventory inventory, MiningLaserBlockEntity laser)
    {
        this(id, inventory, laser, reading(laser, inventory.player));
    }

    private FarmMenu(int id, Inventory inventory, Container machine, ContainerData data)
    {
        super(FarmBlocks.MENU, id);
        this.machine = machine;
        this.data = data;
        addSlot(new Slot(machine, 0, 26, 52)
        {
            @Override
            public boolean mayPlace(ItemStack stack)
            {
                return stack.is(Items.TNT);
            }
        });
        addStandardInventorySlots(inventory, 8, 84);
        addDataSlots(data);
    }

    /** What the server sends, read fresh each time the menu checks for changes. */
    private static ContainerData reading(MiningLaserBlockEntity laser, Player player)
    {
        return new ContainerData()
        {
            @Override
            public int get(int index)
            {
                if (!(laser.getLevel() instanceof ServerLevel level))
                    return 0;
                var server = level.getServer();
                var record = FarmMachines.record(level, laser.getBlockPos());
                return switch (index)
                {
                    case STATUS ->
                    {
                        if (FarmMachines.running(level, laser.getBlockPos()).isPresent())
                            yield laser.status().ordinal();
                        var problem = laser.problem(level);
                        yield (problem == null ? laser.status() == FarmStop.WORKING ? FarmStop.READY : laser.status() : problem).ordinal();
                    }
                    case SWITCH -> FarmMachines.switchState(server, record);
                    case MINE -> FarmMachines.loadedCount(server, player.getUUID());
                    case LIMIT -> FarmMachines.limit(server);
                    case SHOTS -> laser.shots();
                    case FUEL ->
                    {
                        var generator = FarmMachines.generator(level, laser.getBlockPos(), MiningLaserBlockEntity.SHOT_FUEL);
                        yield generator == null ? -1 : Math.min(9999, generator.available() / MiningLaserBlockEntity.SHOT_FUEL);
                    }
                    default -> 0;
                };
            }

            @Override
            public void set(int index, int value)
            {
            }

            @Override
            public int getCount()
            {
                return DATA;
            }
        };
    }

    public int data(int index)
    {
        return data.get(index);
    }

    @Override
    public boolean clickMenuButton(Player player, int button)
    {
        if (button != SWITCH_BUTTON || !(player instanceof ServerPlayer serverPlayer) || !(machine instanceof MiningLaserBlockEntity laser) || !(laser.getLevel() instanceof ServerLevel level))
            return false;
        serverPlayer.sendSystemMessage(Component.literal(FarmMachines.toggle(level, laser.getBlockPos(), serverPlayer.getUUID(), serverPlayer.getPlainTextName())));
        return true;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return machine instanceof MiningLaserBlockEntity laser ? Container.stillValidBlockEntity(laser, player) : true;
    }

    /** The machine's place, on the server; the client's menu has none. */
    public BlockPos at()
    {
        return machine instanceof MiningLaserBlockEntity laser ? laser.getBlockPos() : BlockPos.ZERO;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        var slot = slots.get(index);
        if (!slot.hasItem())
            return ItemStack.EMPTY;
        var stack = slot.getItem();
        var original = stack.copy();
        if (index == 0)
        {
            if (!moveItemStackTo(stack, 1, slots.size(), true))
                return ItemStack.EMPTY;
        }
        else if (!moveItemStackTo(stack, 0, 1, false))
            return ItemStack.EMPTY;
        if (stack.isEmpty())
            slot.setByPlayer(ItemStack.EMPTY);
        else
            slot.setChanged();
        slot.onTake(player, stack);
        return original;
    }
}
