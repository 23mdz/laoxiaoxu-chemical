package com.chemical.block;

import com.chemical.blockentity.CompressorBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Gas compressor: right-click toggles pressurisation of the sealed vessel
 * above. A simple toggle - no settings screen (the target pressure is fixed).
 */
public class CompressorBlock extends BaseEntityBlock
{
    public CompressorBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any());
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        return BlockDrops.self(state);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new CompressorBlockEntity(pos, state);
    }

    /** Block items (pipes, vessels, ...) must be placeable against the machine. */
    public static boolean shouldOpen(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state)
    {
        return true;
    }

    /** A comparator next to the compressor reads 15 while it is running. */
    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof CompressorBlockEntity compressor
                && compressor.isActive() ? 15 : 0;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldOpen(player.getItemInHand(hand)))
            return InteractionResult.PASS;
        if (!level.isClientSide && level.getBlockEntity(pos) instanceof CompressorBlockEntity be)
        {
            if (!be.isActive() && !hasSealedVesselAbove(level, pos))
            {
                player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                        "chemical.msg.compressor_no_vessel"), true);
                return InteractionResult.SUCCESS;
            }
            be.toggle();
            player.displayClientMessage(net.minecraft.network.chat.Component.translatable(
                    be.isActive() ? "chemical.msg.compressor_on" : "chemical.msg.compressor_off"), true);
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }

    private static boolean hasSealedVesselAbove(Level level, BlockPos pos)
    {
        return level.getBlockEntity(pos.above())
                instanceof com.chemical.blockentity.VesselBlockEntity vessel
                && vessel.getContainer().isSealed();
    }
}
