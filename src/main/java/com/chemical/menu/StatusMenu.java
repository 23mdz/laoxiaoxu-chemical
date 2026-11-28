package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Read-only status menu for instruments without their own configuration UI
 * (cooling jacket, pump). The screen reads the client-side block entity that
 * the server keeps in sync through its update tag.
 */
public class StatusMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;

    public StatusMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.STATUS_MENU.get(), containerId);
        this.blockPos = pos;
    }

    public static StatusMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new StatusMenu(containerId, inventory, buf.readBlockPos());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos)
                instanceof com.chemical.blockentity.CoolingJacketBlockEntity
                || player.level().getBlockEntity(blockPos)
                instanceof com.chemical.blockentity.PumpBlockEntity;
    }
}
