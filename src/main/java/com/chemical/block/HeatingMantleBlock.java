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
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Heating mantle: heats the vessel above it to the temperature chosen in its
 * settings screen (20 - 400 C) and marks it heated for reactions.
 */
public class HeatingMantleBlock extends BaseEntityBlock
{
    public HeatingMantleBlock(Properties properties)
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
        return new MachineSettingsBlockEntity(pos, state);
    }

    /**
     * Samples the neighbouring redstone signal once per tick; the vessel above
     * reads the effective power from this block entity on its own tick.
     */
    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (l, p, s, be) ->
        {
            if (be instanceof MachineSettingsBlockEntity machine)
                MachineSettingsBlockEntity.tick(l, p, s, machine);
        };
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
