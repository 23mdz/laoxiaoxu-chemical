package com.chemical.world.api;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Platform base block of a world device (ADR-001 D7, P4b).
 *
 * <p>The add-on owns and registers the concrete block, item, block entity type
 * and menu type with its own {@code DeferredRegister} under its own mod id.
 * This class only wires the block into the platform runtime:</p>
 *
 * <ul>
 *   <li>installs the server ticker that forwards to
 *       {@link WorldDeviceBlockEntity#serverTick};</li>
 *   <li>forwards placement to the block entity's {@code onPlaced}
 *       ({@link #setPlacedBy}); add-on subclasses that override it must call
 *       {@code super.setPlacedBy};</li>
 *   <li>forwards block removal to the block entity's {@code onRemoved}
 *       ({@link #onRemove}); add-on subclasses that override it must call
 *       {@code super.onRemove}.</li>
 * </ul>
 *
 * <p>The block renders as {@link RenderShape#MODEL} by default; an add-on can
 * override {@link #getRenderShape} if it needs another shape. The add-on still
 * owns and registers its menu type and client screen; P4b-2a adds the platform
 * menu helper ({@link WorldDeviceMenus#openMenu}) and the optional action
 * channel in {@code com.chemical.world.network}.</p>
 */
public abstract class WorldDeviceBlock extends BaseEntityBlock
{
    protected WorldDeviceBlock(Properties properties)
    {
        super(properties);
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type)
    {
        if (level.isClientSide)
        {
            return null;
        }
        return (tickLevel, tickPos, tickState, blockEntity) ->
        {
            if (blockEntity instanceof WorldDeviceBlockEntity device)
            {
                WorldDeviceBlockEntity.serverTick(tickLevel, tickPos, tickState, device);
            }
        };
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, LivingEntity placer,
                            ItemStack stack)
    {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.getBlockEntity(pos) instanceof WorldDeviceBlockEntity device)
        {
            device.notifyPlaced();
        }
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState,
                         boolean moved)
    {
        if (!state.is(newState.getBlock())
                && level.getBlockEntity(pos) instanceof WorldDeviceBlockEntity device)
        {
            device.notifyBlockRemoved();
        }
        super.onRemove(state, level, pos, newState, moved);
    }
}
