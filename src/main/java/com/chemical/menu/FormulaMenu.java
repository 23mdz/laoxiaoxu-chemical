package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.ItemStack;

/**
 * Menu for the formula dispenser. No slots; the screen sends the formula
 * text over {@code ChemicalNetwork}.
 */
public class FormulaMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;

    public FormulaMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.FORMULA_MENU.get(), containerId);
        this.blockPos = pos;
    }

    public static FormulaMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new FormulaMenu(containerId, inventory, buf.readBlockPos());
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockState(blockPos).getBlock() instanceof com.chemical.block.FormulaBlock;
    }
}
