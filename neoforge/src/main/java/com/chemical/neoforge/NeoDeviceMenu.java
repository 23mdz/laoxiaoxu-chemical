package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * V20 P4h2 unified read-only device menu shared by the pump, the heating
 * mantle and the minimal process heater. It has no slots; the client screen
 * renders the nine data slots decoded by {@link NeoClientGui#decodeDevice}.
 * The three menu types differ only in {@link NeoClientGui.DeviceKind}, so the
 * same screen class can be registered for all of them.
 */
public class NeoDeviceMenu extends AbstractContainerMenu
{
    public static final int DATA_COUNT = NeoClientGui.DEVICE_DATA_COUNT;

    private final BlockPos pos;
    private final ContainerData data;
    private final NeoClientGui.DeviceKind kind;

    public NeoDeviceMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf extraData,
                         NeoClientGui.DeviceKind kind)
    {
        this(containerId, playerInventory, extraData.readBlockPos(),
                new SimpleContainerData(DATA_COUNT), kind);
    }

    public NeoDeviceMenu(int containerId, Inventory playerInventory, BlockPos pos,
                         ContainerData data, NeoClientGui.DeviceKind kind)
    {
        super(menuType(kind), containerId);
        this.pos = pos;
        this.data = data;
        this.kind = kind;
        this.addDataSlots(data);
    }

    private static MenuType<NeoDeviceMenu> menuType(NeoClientGui.DeviceKind kind)
    {
        return switch (kind)
        {
            case PUMP -> NeoContent.PUMP_MENU.get();
            case HEATING_MANTLE -> NeoContent.HEATING_MANTLE_MENU.get();
            case PROCESS_HEATER -> NeoContent.PROCESS_HEATER_MENU.get();
        };
    }

    public NeoClientGui.DeviceKind getKind()
    {
        return kind;
    }

    public BlockPos getPos()
    {
        return pos;
    }

    /** Snapshot of all nine data slots decoded for the screen label model. */
    public NeoClientGui.DeviceValues values()
    {
        int[] slots = new int[DATA_COUNT];
        for (int i = 0; i < DATA_COUNT; i++) slots[i] = data.get(i);
        return NeoClientGui.decodeDevice(kind, slots);
    }

    /** Language-keyed label rows of the current device snapshot. */
    public java.util.List<NeoClientGui.Label> labels()
    {
        return NeoClientGui.deviceLabels(kind, values());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }
}
