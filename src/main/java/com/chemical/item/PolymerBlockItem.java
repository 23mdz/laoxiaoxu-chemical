package com.chemical.item;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Block item of the polymer insulation block: shares the polymer product
 * tooltip (category, feedstock, composition) with the other P3.7 products.
 */
public class PolymerBlockItem extends BlockItem
{
    public PolymerBlockItem(Block block, Properties properties)
    {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        PolymerProducts.appendTooltip(stack, tooltip);
    }
}
