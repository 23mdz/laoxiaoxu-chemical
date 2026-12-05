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
 * Block item of a world-gen resource block (salt ore, sulfur ore, ...).
 * Shows the block's nominal content so the survival player can see what the
 * mined block is worth without opening a guide.
 */
public class ResourceBlockItem extends BlockItem
{
    public ResourceBlockItem(Block block, Properties properties)
    {
        super(block, properties);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        RawMaterials.appendTooltip(stack, tooltip);
    }
}
