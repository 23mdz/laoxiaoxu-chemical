package com.chemical.testindustry.menu;

import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.testindustry.block.RetortBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * Custom container menu of the retort: no slots, four synced data values
 * (mode, charge, completed batches, temperature) and a cycle-mode button.
 */
public class RetortMenu extends AbstractContainerMenu
{
    /** Data slot: mode index. */
    public static final int DATA_MODE = 0;
    /** Data slot: charge in permille. */
    public static final int DATA_CHARGE_PERMILLE = 1;
    /** Data slot: completed batches. */
    public static final int DATA_BATCHES = 2;
    /** Data slot: temperature in hundredths of a degree Celsius. */
    public static final int DATA_TEMPERATURE_CENTI = 3;
    /** Data slot: number of completed independent research records. */
    public static final int DATA_RESEARCH = 4;
    /** Number of data slots. */
    public static final int DATA_COUNT = 5;
    /** Button id that cycles the mode. */
    public static final int BUTTON_CYCLE_MODE = 0;

    private final BlockPos blockPos;
    private final ContainerData data;

    /** Server/network constructor: the client receives the position in the buffer. */
    public RetortMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        this(TestIndustryRegistries.RETORT_MENU.get(), containerId, inventory, pos,
                new SimpleContainerData(DATA_COUNT));
    }

    /**
     * Testable constructor: the menu type and container data are injected so
     * the menu can be built headless without Forge registries.
     */
    public RetortMenu(MenuType<?> type, int containerId, Inventory inventory, BlockPos pos,
                      ContainerData data)
    {
        super(type, containerId);
        if (pos == null) throw new IllegalArgumentException("block position");
        if (data == null) throw new IllegalArgumentException("container data");
        this.blockPos = pos;
        this.data = data;
        this.addDataSlots(data);
    }

    /** Client factory registered with {@code IForgeMenuType}. */
    public static RetortMenu fromNetwork(int containerId, Inventory inventory, FriendlyByteBuf buffer)
    {
        return new RetortMenu(containerId, inventory, buffer.readBlockPos());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        if (player == null || player.level() == null) return false;
        return player.level().getBlockEntity(blockPos) instanceof RetortBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                blockPos.getZ() + 0.5) <= 64.0;
    }

    @Override
    public boolean clickMenuButton(Player player, int id)
    {
        if (id == BUTTON_CYCLE_MODE && player != null && player.level() != null
                && player.level().getBlockEntity(blockPos) instanceof RetortBlockEntity retort)
        {
            retort.toggleMode();
            return true;
        }
        return false;
    }

    /** Position of the retort block this menu belongs to. */
    public BlockPos blockPos()
    {
        return blockPos;
    }

    /** Current mode from the synced data slots. */
    public int mode()
    {
        return data.get(DATA_MODE);
    }

    /** Charge in permille from the synced data slots. */
    public int chargePermille()
    {
        return data.get(DATA_CHARGE_PERMILLE);
    }

    /** Completed batches from the synced data slots. */
    public int completedBatches()
    {
        return data.get(DATA_BATCHES);
    }

    /** Temperature in degrees Celsius from the synced data slots. */
    public double temperatureC()
    {
        return data.get(DATA_TEMPERATURE_CENTI) / 100.0;
    }

    /** Number of completed independent research records. */
    public int researchCount()
    {
        return data.get(DATA_RESEARCH);
    }

    /** Number of data slots exposed by this menu. */
    public int dataCount()
    {
        return data.getCount();
    }
}
