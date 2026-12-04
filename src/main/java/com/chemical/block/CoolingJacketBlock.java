package com.chemical.block;

import com.chemical.blockentity.CoolingJacketBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.storage.loot.LootParams;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Cooling jacket: place it next to a vessel and pump water through its six
 * TUBE ports. P0 keeps the once-through model: coolant enters from the pipe
 * network and is consumed as it evaporates, removing heat from the vessel.
 */
public class CoolingJacketBlock extends BaseEntityBlock
{
    public CoolingJacketBlock()
    {
        super(Properties.of().strength(1.2f).sound(SoundType.COPPER).noOcclusion());
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        // the jacket keeps its coolant when broken
        CoolingJacketBlockEntity jacket = BlockDrops.blockEntity(params, CoolingJacketBlockEntity.class);
        return jacket == null
                ? BlockDrops.self(state)
                : BlockDrops.selfWithData(state, "coolant", jacket.saveCoolant());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable net.minecraft.world.entity.LivingEntity placer,
                            net.minecraft.world.item.ItemStack stack)
    {
        if (level.getBlockEntity(pos) instanceof CoolingJacketBlockEntity jacket)
            jacket.loadFromItem(stack.getTagElement("coolant"));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new CoolingJacketBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (lvl, pos, st, be) ->
        {
            if (be instanceof CoolingJacketBlockEntity jacket)
                CoolingJacketBlockEntity.tick(lvl, pos, st, jacket);
        };
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved)
    {
        if (!state.is(newState.getBlock()))
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        super.onRemove(state, level, pos, newState, moved);
    }

    /**
     * Pour coolant in / scoop it out with any chemical container (a water bucket
     * is not a container and is intentionally ignored: it would waste most of
     * its 1 L into the 500 mL jacket).
     */
    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!(level.getBlockEntity(pos) instanceof CoolingJacketBlockEntity jacket))
            return InteractionResult.PASS;
        var held = player.getItemInHand(hand);
        var heldContainer = held.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (heldContainer == null || heldContainer.getCapacity() <= 0) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        boolean waterOnly = heldContainer.getContents().keySet().stream().allMatch("water"::equals);
        if (!heldContainer.isEmpty() && !waterOnly)
        {
            player.displayClientMessage(Component.translatable("chemical.msg.jacket_water_only"), true);
            return InteractionResult.SUCCESS;
        }
        if (!heldContainer.isEmpty())
        {
            double moved = ContainerTransfer.move(heldContainer, jacket.getCoolant(), true);
            if (moved > 1e-6)
            {
                jacket.setChanged();
                level.sendBlockUpdated(pos, state, state, 3);
                player.displayClientMessage(Component.translatable("chemical.msg.jacket_filled",
                        String.format("%.0f", moved)), true);
            }
            else
                player.displayClientMessage(Component.translatable("chemical.msg.jacket_full"), true);
            return InteractionResult.SUCCESS;
        }
        if (!jacket.getCoolant().isEmpty())
        {
            double moved = ContainerTransfer.move(jacket.getCoolant(), heldContainer, true);
            if (moved > 1e-6)
            {
                jacket.setChanged();
                level.sendBlockUpdated(pos, state, state, 3);
                player.displayClientMessage(Component.translatable("chemical.msg.jacket_drained",
                        String.format("%.0f", moved)), true);
                return InteractionResult.SUCCESS;
            }
        }
        return InteractionResult.PASS;
    }
}
