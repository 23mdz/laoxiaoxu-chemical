package com.chemical.neoforge;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * V20 P4e: a placeable apparatus block ported from the 1.20.1 vessel family.
 *
 * <p>The block state {@code size=1..5} selects the glassware model, matching
 * the copied 1.20.1 blockstates. Empty-hand right-click cycles the size; the
 * capacity and flags printed by the status message come from the data-driven
 * {@link NeoApparatusData} catalog (assets/chemical/apparatus/*.json), not
 * from hard-coded values. Breaking the block drops the item through its loot
 * table, so the block is really placeable and mineable.</p>
 */
public class NeoApparatusBlock extends Block
{
    public static final IntegerProperty SIZE = IntegerProperty.create("size", 1, 5);
    public static final MapCodec<NeoApparatusBlock> CODEC = simpleCodec(NeoApparatusBlock::new);
    public static final int DEFAULT_SIZE = 3;

    public NeoApparatusBlock(BlockBehaviour.Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SIZE, DEFAULT_SIZE));
    }

    @Override
    protected MapCodec<? extends Block> codec()
    {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(SIZE);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context)
    {
        return defaultBlockState().setValue(SIZE, DEFAULT_SIZE);
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos,
                                              Player player, BlockHitResult hit)
    {
        if (!level.isClientSide)
        {
            int next = state.getValue(SIZE) % 5 + 1;
            level.setBlock(pos, state.setValue(SIZE, next), 3);
            String id = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
            player.displayClientMessage(Component.literal("size=" + next + " " + NeoApparatusData.describe(id)), false);
        }
        return InteractionResult.SUCCESS;
    }
}
