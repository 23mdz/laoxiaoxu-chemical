package com.chemical.item;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.block.Block;

/**
 * Block item for the formula dispenser: creative players only.
 */
public class FormulaBlockItem extends BlockItem
{
    public FormulaBlockItem(Block block)
    {
        super(block, new Item.Properties());
    }

    @Override
    public InteractionResult place(BlockPlaceContext context)
    {
        Player player = context.getPlayer();
        if (player != null && !player.getAbilities().instabuild)
        {
            if (!context.getLevel().isClientSide)
                player.displayClientMessage(Component.translatable("chemical.msg.creative_only"), true);
            return InteractionResult.FAIL;
        }
        return super.place(context);
    }
}
