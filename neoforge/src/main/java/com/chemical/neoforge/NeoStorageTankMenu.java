package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * V20 P2c minimal storage tank menu: no slots, only the water/capacity data
 * slots rendered by {@link NeoStorageTankScreen}.
 */
public class NeoStorageTankMenu extends AbstractContainerMenu
{
    public static final int DATA_COUNT = 2;

    private final BlockPos pos;
    private final ContainerData data;

    public NeoStorageTankMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf extraData)
    {
        this(containerId, playerInventory, extraData.readBlockPos(), new SimpleContainerData(DATA_COUNT));
    }

    public NeoStorageTankMenu(int containerId, Inventory playerInventory, BlockPos pos, ContainerData data)
    {
        super(NeoContent.STORAGE_TANK_MENU.get(), containerId);
        this.pos = pos;
        this.data = data;
        this.addDataSlots(data);
    }

    public BlockPos getPos()
    {
        return pos;
    }

    public double getWaterMoles()
    {
        return data.get(0) / 1000.0;
    }

    public double getCapacityMoles()
    {
        return data.get(1) / 1000.0;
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
