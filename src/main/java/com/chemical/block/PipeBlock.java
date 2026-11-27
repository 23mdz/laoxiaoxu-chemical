package com.chemical.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Glass connecting tube. Pipes form networks: any pipes touching each other
 * (any direction) are one connected component, and pumps in the same
 * component can move liquids/gases between each other.
 */
public class PipeBlock extends Block
{
    // core + 6 short stubs
    protected static final VoxelShape SHAPE = Shapes.or(
            Block.box(5, 5, 5, 11, 11, 11),
            Block.box(6, 0, 6, 10, 5, 10),
            Block.box(6, 11, 6, 10, 16, 10),
            Block.box(6, 6, 0, 10, 10, 5),
            Block.box(6, 6, 11, 10, 10, 16),
            Block.box(0, 6, 6, 5, 10, 10),
            Block.box(11, 6, 6, 16, 10, 10)
    );

    public PipeBlock()
    {
        super(Properties.of().strength(0.4f).sound(SoundType.GLASS).noOcclusion());
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context)
    {
        return SHAPE;
    }

    public static boolean isPipe(Level level, BlockPos pos)
    {
        return level.getBlockState(pos).getBlock() instanceof PipeBlock;
    }
}
