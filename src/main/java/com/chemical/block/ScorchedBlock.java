package com.chemical.block;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;

import java.util.List;

/**
 * P2.5 blast residue: the dark, cracked stone an accident leaves around the
 * detonation point.
 *
 * <p>It is a plain block on purpose - no block entity, no block state, no loot
 * table dependency. It drops itself through {@link BlockDrops#self(BlockState)},
 * so a player can always dig the accident site away and rebuild even when a data
 * pack overrides the vanilla loot tables. The block is registered as
 * {@code chemical:scorched_stone} with stone-like hardness and a pickaxe
 * requirement.</p>
 */
public class ScorchedBlock extends Block
{
    public ScorchedBlock(Properties properties)
    {
        super(properties);
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        return BlockDrops.self(state);
    }
}
