package com.chemical.block;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.material.MapColor;

/**
 * P5.4 polymer insulation block: an ordinary building block with no block
 * entity. Its only special job is thermal: a vessel touching one of its six
 * faces halves its environmental heat loss (see
 * {@code VesselBlockEntity#insulationFactor(boolean)}).
 */
public class PolymerInsulationBlock extends Block
{
    /** P5.4 hardness ("硬 0.8"). */
    public static final float HARDNESS = 0.8f;
    /** Blast resistance kept from the P3.7 building block. */
    public static final float BLAST_RESISTANCE = 3.0f;

    public PolymerInsulationBlock()
    {
        super(properties());
    }

    public PolymerInsulationBlock(Properties properties)
    {
        super(properties);
    }

    /** Block properties shared by the registry entry and tests. */
    public static Properties properties()
    {
        return Block.Properties.of()
                .mapColor(MapColor.COLOR_LIGHT_GRAY)
                .strength(HARDNESS, BLAST_RESISTANCE)
                .sound(SoundType.STONE);
    }
}
