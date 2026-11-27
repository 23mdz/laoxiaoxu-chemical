package com.chemical.block;

import net.minecraft.world.level.block.Block;

/**
 * Heating mantle: heats the vessel above it (target 250 C) and marks it
 * heated for reactions that require heat.
 */
public class HeatingMantleBlock extends Block
{
    public HeatingMantleBlock(Properties properties)
    {
        super(properties);
    }
}
