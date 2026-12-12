package com.chemical.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.minecraft.world.level.storage.loot.LootParams;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Copper connecting tube with Create-style brass collars. Each of the six
 * faces is connected (or not) to whatever is next to it - another pipe, a
 * pump, or a vessel - and the model only grows a stub towards connected
 * neighbours, so lines read as actual plumbing.
 */
public class PipeBlock extends BaseEntityBlock
{
    public static final BooleanProperty NORTH = BlockStateProperties.NORTH;
    public static final BooleanProperty SOUTH = BlockStateProperties.SOUTH;
    public static final BooleanProperty EAST = BlockStateProperties.EAST;
    public static final BooleanProperty WEST = BlockStateProperties.WEST;
    public static final BooleanProperty UP = BlockStateProperties.UP;
    public static final BooleanProperty DOWN = BlockStateProperties.DOWN;

    private static final VoxelShape CORE = Block.box(6, 6, 6, 10, 10, 10);
    private static final VoxelShape[] ARMS = {
            Block.box(6, 0, 6, 10, 6, 10),    // down
            Block.box(6, 10, 6, 10, 16, 10),  // up
            Block.box(6, 6, 0, 10, 10, 6),    // north
            Block.box(6, 6, 10, 10, 10, 16),  // south
            Block.box(0, 6, 6, 6, 10, 10),    // west
            Block.box(10, 6, 6, 16, 10, 10)   // east
    };

    public PipeBlock()
    {
        super(Properties.of().strength(0.6f).sound(SoundType.COPPER).noOcclusion());
        registerDefaultState(stateDefinition.any()
                .setValue(NORTH, false).setValue(SOUTH, false)
                .setValue(EAST, false).setValue(WEST, false)
                .setValue(UP, false).setValue(DOWN, false));
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        // the pipe buffer travels with the item instead of being deleted
        com.chemical.blockentity.PipeBlockEntity pipe =
                BlockDrops.blockEntity(params, com.chemical.blockentity.PipeBlockEntity.class);
        return pipe == null
                ? BlockDrops.self(state)
                : BlockDrops.selfWithData(state, "buffer", pipe.saveBuffer());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable net.minecraft.world.entity.LivingEntity placer,
                            net.minecraft.world.item.ItemStack stack)
    {
        if (level.getBlockEntity(pos) instanceof com.chemical.blockentity.PipeBlockEntity pipe)
            pipe.loadFromItem(stack.getTagElement("buffer"));
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new com.chemical.blockentity.PipeBlockEntity(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type)
    {
        // P2.10: flow particles are a server-side effect; the client path stays
        // a no-op so no visual state is ever written client side
        if (level.isClientSide) return null;
        return (l, p, s, be) ->
        {
            if (be instanceof com.chemical.blockentity.PipeBlockEntity pipe)
                com.chemical.blockentity.PipeBlockEntity.serverTick(l, p, s, pipe);
        };
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(NORTH, SOUTH, EAST, WEST, UP, DOWN);
    }

    public static BooleanProperty propertyFor(Direction dir)
    {
        return switch (dir)
        {
            case NORTH -> NORTH;
            case SOUTH -> SOUTH;
            case EAST -> EAST;
            case WEST -> WEST;
            case UP -> UP;
            case DOWN -> DOWN;
        };
    }

    /** A pipe connects to pipes, pumps and placed vessels. */
    public static boolean canConnectTo(BlockGetter level, BlockPos pos, Direction dir)
    {
        return canConnectTo(level.getBlockState(pos.relative(dir)));
    }

    /** Pure connection predicate: useful for tests and for other blocks. */
    public static boolean canConnectTo(BlockState neighbour)
    {
        return neighbour.getBlock() instanceof PipeBlock
                || neighbour.getBlock() instanceof PumpBlock
                || neighbour.getBlock() instanceof VesselBlock
                || neighbour.getBlock() instanceof com.chemical.block.CoolingJacketBlock
                // P3.4 continuous process blocks use the same tube standard
                || neighbour.getBlock() instanceof ContinuousProcessBlock;
    }

    public static boolean isPipe(Level level, BlockPos pos)
    {
        return level.getBlockState(pos).getBlock() instanceof PipeBlock;
    }

    private static BlockState connectedState(BlockGetter level, BlockPos pos, BlockState state)
    {
        for (Direction dir : Direction.values())
            state = state.setValue(propertyFor(dir), canConnectTo(level, pos, dir));
        return state;
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context)
    {
        return connectedState(context.getLevel(), context.getClickedPos(), defaultBlockState());
    }

    @Override
    public BlockState updateShape(BlockState state, Direction dir, BlockState neighbourState,
                                  LevelAccessor level, BlockPos pos, BlockPos neighbourPos)
    {
        return state.setValue(propertyFor(dir), canConnectTo(level, pos, dir));
    }

    @Override
    public void neighborChanged(BlockState state, Level level, BlockPos pos, Block block, BlockPos fromPos, boolean moving)
    {
        if (level.isClientSide) return;
        refreshConnections(level, pos);
        com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
    }

    @Override
    public void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean moving)
    {
        super.onPlace(state, level, pos, oldState, moving);
        if (!level.isClientSide)
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving)
    {
        if (!level.isClientSide && !state.is(newState.getBlock()))
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        super.onRemove(state, level, pos, newState, moving);
    }

    /** Recomputes all six arms of the pipe at {@code pos}. */
    public static void refreshConnections(Level level, BlockPos pos)
    {
        BlockState state = level.getBlockState(pos);
        if (!(state.getBlock() instanceof PipeBlock)) return;
        BlockState updated = connectedState(level, pos, state);
        if (updated != state) level.setBlock(pos, updated, 3);
    }

    @Override
    public VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context)
    {
        VoxelShape shape = CORE;
        Direction[] dirs = Direction.values();
        for (int i = 0; i < dirs.length; i++)
            if (state.getValue(propertyFor(dirs[i])))
                shape = Shapes.or(shape, ARMS[i]);
        return shape;
    }
}
