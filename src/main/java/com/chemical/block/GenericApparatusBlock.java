package com.chemical.block;

/**
 * One block type for every placeable apparatus whose definition is loaded at
 * runtime (data pack / config). The apparatus id lives in the block entity NBT
 * and is adopted from the item on placement, so the block registry never needs
 * a per-apparatus entry.
 */
public class GenericApparatusBlock extends VesselBlock
{
    public GenericApparatusBlock(Properties properties)
    {
        super(properties);
    }
}
