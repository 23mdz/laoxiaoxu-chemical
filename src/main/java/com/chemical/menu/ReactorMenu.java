package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Read-only reactor status menu. No slots: the screen reads the client-side
 * vessel block entity (kept in sync by the block entity update tag).
 */
public class ReactorMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;

    public ReactorMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.REACTOR_MENU.get(), containerId);
        this.blockPos = pos;
    }

    public static ReactorMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new ReactorMenu(containerId, inventory, buf.readBlockPos());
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
                instanceof com.chemical.blockentity.VesselBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5, blockPos.getZ() + 0.5) <= 64;
    }
}
