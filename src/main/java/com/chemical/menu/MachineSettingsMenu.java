package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Settings menu of a bench machine (heating mantle / stirring hotplate).
 * No slots: the screen only shows two sliders and sends their values to the
 * block entity over the network.
 */
public class MachineSettingsMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;

    public MachineSettingsMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.MACHINE_SETTINGS_MENU.get(), containerId);
        this.blockPos = pos;
    }

    public static MachineSettingsMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new MachineSettingsMenu(containerId, inventory, buf.readBlockPos());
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
                instanceof com.chemical.blockentity.MachineSettingsBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5) <= 64;
    }
}
