package com.chemical.testindustry.world;

import com.chemical.testindustry.TestIndustryRegistries;
import com.chemical.world.api.WorldDeviceMenus;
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
 * Addon-owned menu of the example world device.
 *
 * <p>The addon registers its own {@code MenuType}
 * ({@code chemical_test_industry:example_device}) and its own client screen; the
 * platform only pre-checks the open request and invokes
 * {@link WorldDeviceMenus#openMenu}. The menu exposes two read-only synced data
 * slots (level, server ticks) and has no item slots. The server menu is backed
 * by {@link WorldDeviceExampleBlockEntity#createContainerData()}; the client
 * menu receives the position through the menu buffer and reads the synced
 * {@code SimpleContainerData} slots. Small integer state uses vanilla
 * {@code ContainerData}; changing the level uses the platform action channel
 * ({@link WorldDeviceExampleScreen}), never a client-written server field.</p>
 */
public class WorldDeviceExampleMenu extends AbstractContainerMenu
{
    /** Data slot: device level. */
    public static final int DATA_LEVEL = 0;
    /** Data slot: server ticks. */
    public static final int DATA_TICKS = 1;
    /** Number of data slots. */
    public static final int DATA_COUNT = 2;

    private final BlockPos blockPos;
    private final ContainerData data;

    /** Client/network constructor: the block position is read from the menu buffer. */
    public WorldDeviceExampleMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        this(TestIndustryRegistries.EXAMPLE_DEVICE_MENU.get(), containerId, inventory, pos,
                new SimpleContainerData(DATA_COUNT));
    }

    /**
     * Testable constructor: the menu type and container data are injected so the
     * menu can be built headless without Forge registries.
     */
    public WorldDeviceExampleMenu(MenuType<?> type, int containerId, Inventory inventory,
                                  BlockPos pos, ContainerData data)
    {
        super(type, containerId);
        if (pos == null)
        {
            throw new IllegalArgumentException("block position");
        }
        if (data == null)
        {
            throw new IllegalArgumentException("container data");
        }
        this.blockPos = pos;
        this.data = data;
        addDataSlots(data);
    }

    /** Client factory registered with {@code IForgeMenuType}. */
    public static WorldDeviceExampleMenu fromNetwork(int containerId, Inventory inventory,
                                                     FriendlyByteBuf buffer)
    {
        return new WorldDeviceExampleMenu(containerId, inventory, buffer.readBlockPos());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        // Re-checks distance, mayInteract, device availability and the expected device id.
        return WorldDeviceMenus.stillValid(player, blockPos, WorldDeviceExample.deviceId());
    }

    /** Position of the example device this menu belongs to. */
    public BlockPos blockPos()
    {
        return blockPos;
    }

    /** Current level from the synced data slots. */
    public int level()
    {
        return data.get(DATA_LEVEL);
    }

    /** Server ticks from the synced data slots. */
    public int ticks()
    {
        return data.get(DATA_TICKS);
    }

    /** Number of data slots exposed by this menu. */
    public int dataCount()
    {
        return data.getCount();
    }
}
