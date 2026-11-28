package com.chemical.block;

import com.chemical.blockentity.MachineSettingsBlockEntity;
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
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

/**
 * Magnetic stirring hotplate: stirs the vessel above it at the RPM chosen in
 * its settings screen and heats it to the chosen temperature.
 */
public class MagneticStirrerBlock extends BaseEntityBlock
{
    public MagneticStirrerBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any());
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new MachineSettingsBlockEntity(pos, state);
    }

    /** Block items (pipes, vessels, ...) must be placeable against the machine. */
    public static boolean shouldOpen(net.minecraft.world.item.ItemStack held)
    {
        return !(held.getItem() instanceof net.minecraft.world.item.BlockItem);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!shouldOpen(player.getItemInHand(hand)))
            return InteractionResult.PASS;
        if (!level.isClientSide)
            {
            com.chemical.blockentity.MachineSettingsBlockEntity.ensure(level, pos);
        }
        if (!level.isClientSide && player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
        {
            var machine = com.chemical.blockentity.MachineSettingsBlockEntity.ensure(level, pos);
            if (machine.isEmpty()) return InteractionResult.PASS;
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer,
                    new net.minecraft.world.SimpleMenuProvider(
                            (id, inv, p) -> new com.chemical.menu.MachineSettingsMenu(id, inv, pos),
                            net.minecraft.network.chat.Component.translatable("chemical.machine.title")),
                    buf -> buf.writeBlockPos(pos));
        }
        return InteractionResult.sidedSuccess(level.isClientSide);
    }
}
