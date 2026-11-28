package com.chemical.block;

import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * Fill/extract pump. EXTRACT mode pulls liquids/gases out of the vessel it
 * faces; INSERT mode pushes them into it. Pumps in the same pipe network
 * move content between each other (extract -> insert).
 */
public class PumpBlock extends BaseEntityBlock
{
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty EXTRACT = BooleanProperty.create("extract");

    public PumpBlock()
    {
        super(Properties.of().strength(1.5f).sound(net.minecraft.world.level.block.SoundType.METAL).noOcclusion());
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(EXTRACT, true));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(FACING, EXTRACT);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context)
    {
        // FACING is HORIZONTAL_FACING: placing against the top/bottom face must
        // still resolve to a horizontal direction instead of UP/DOWN.
        Direction facing = context.getHorizontalDirection().getOpposite();
        return defaultBlockState().setValue(FACING, facing);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new PumpBlockEntity(pos, state);
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (l, p, s, be) ->
        {
            if (be instanceof PumpBlockEntity pump) PumpBlockEntity.tick(l, p, s, pump);
        };
    }

    /**
     * True when a right click should toggle the mode. A held block item must
     * pass through, otherwise the player could never place a pipe against the
     * pump (vanilla placement only happens when the block use is not consumed).
     */
    public static boolean shouldToggle(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        var held = player.getItemInHand(hand);
        if (!level.isClientSide && !player.isShiftKeyDown()
                && level.getBlockEntity(pos) instanceof com.chemical.blockentity.PumpBlockEntity pump)
        {
            // ease of use: a water bucket fills the pump, an empty bucket drains it
            if (held.is(net.minecraft.world.item.Items.WATER_BUCKET))
            {
                if (pump.getTank().getFreeVolume() >= 999.0)
                {
                    pump.getTank().insert("water", 1000.0);
                    pump.setChanged();
                    if (!player.getAbilities().instabuild)
                    {
                        held.shrink(1);
                        if (held.isEmpty())
                            player.setItemInHand(hand, new net.minecraft.world.item.ItemStack(
                                    net.minecraft.world.item.Items.BUCKET));
                        else player.getInventory().add(new net.minecraft.world.item.ItemStack(
                                net.minecraft.world.item.Items.BUCKET));
                    }
                    player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                            "chemical.msg.pump_filled", "1000.0"), true);
                    return InteractionResult.SUCCESS;
                }
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chemical.msg.pump_full"), true);
                return InteractionResult.SUCCESS;
            }
            if (held.is(net.minecraft.world.item.Items.BUCKET) && pump.getTank().getMass("water") >= 999.0)
            {
                pump.getTank().extract("water", 1000.0);
                pump.setChanged();
                if (!player.getAbilities().instabuild)
                {
                    held.shrink(1);
                    if (held.isEmpty())
                        player.setItemInHand(hand, new net.minecraft.world.item.ItemStack(
                                net.minecraft.world.item.Items.WATER_BUCKET));
                    else player.getInventory().add(new net.minecraft.world.item.ItemStack(
                            net.minecraft.world.item.Items.WATER_BUCKET));
                }
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chemical.msg.pump_drained", "1000.0"), true);
                return InteractionResult.SUCCESS;
            }
            var capability = held.getCapability(com.chemical.container.ChemicalContainerCapability.CAPABILITY).resolve();
            if (capability.isPresent())
            {
                var heldContainer = capability.get();
                boolean onlyWater = heldContainer.getContents().keySet().stream().allMatch("water"::equals);
                if (!heldContainer.isEmpty() && !onlyWater)
                {
                    player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                            "chemical.msg.pump_water_only"), true);
                    return InteractionResult.SUCCESS;
                }
                if (!heldContainer.isEmpty() && pump.getTank().getFreeVolume() > 1e-6)
                {
                    double moved = com.chemical.container.ContainerTransfer.move(
                            heldContainer, pump.getTank(), false);
                    if (moved > 1e-6)
                    {
                        pump.setChanged();
                        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                                "chemical.msg.pump_filled", String.format("%.1f", moved)), true);
                        return InteractionResult.SUCCESS;
                    }
                }
                if (heldContainer.isEmpty() && !pump.getTank().isEmpty())
                {
                    double moved = com.chemical.container.ContainerTransfer.move(
                            pump.getTank(), heldContainer, false);
                    if (moved > 1e-6)
                    {
                        pump.setChanged();
                        player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                                "chemical.msg.pump_drained", String.format("%.1f", moved)), true);
                        return InteractionResult.SUCCESS;
                    }
                }
            }
        }
        if (!shouldToggle(held))
            return InteractionResult.PASS;
        if (!level.isClientSide)
        {
            boolean nowExtract = !state.getValue(EXTRACT);
            level.setBlock(pos, state.setValue(EXTRACT, nowExtract), 3);
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    nowExtract ? "chemical.msg.pump_extract" : "chemical.msg.pump_insert"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
