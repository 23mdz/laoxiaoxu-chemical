package com.chemical.block;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import java.util.List;

/**
 * Plain decorative placeable apparatus (capacity-less pieces such as the
 * balance): it only needs to give itself back when broken.
 */
public class DecorativeApparatusBlock extends Block
{
    public DecorativeApparatusBlock(Properties properties)
    {
        super(properties);
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        return BlockDrops.self(state);
    }
}
