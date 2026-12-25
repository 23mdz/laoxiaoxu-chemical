package com.chemical.block;

import com.chemical.blockentity.ContinuousProcessBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.ContainerTransfer;
import com.chemical.menu.ProcessMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * One block class for the five P3.4 continuous process devices
 * ({@code cstr_reactor}, {@code flash_drum}, {@code heat_exchanger},
 * {@code process_tank}, {@code process_heater}).
 *
 * <p>Right-click opens the parameter/diagnostics panel; holding a chemical
 * container pours into or scoops from the device holdup. The physics is driven
 * by the flowsheet scheduler, so the block only owns the world state and the
 * menu.</p>
 */
public class ContinuousProcessBlock extends BaseEntityBlock
{
    /** Item NBT key carrying the device holdup + settings for a broken block. */
    public static final String ITEM_DATA = "process";

    private final ContinuousProcessBlockEntity.Kind kind;

    public ContinuousProcessBlock(ContinuousProcessBlockEntity.Kind kind)
    {
        super(Properties.of().strength(2.0f).sound(SoundType.METAL).noOcclusion());
        this.kind = kind;
        registerDefaultState(stateDefinition.any());
    }

    public ContinuousProcessBlockEntity.Kind kind()
    {
        return kind;
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public List<net.minecraft.world.item.ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        ContinuousProcessBlockEntity be = BlockDrops.blockEntity(params, ContinuousProcessBlockEntity.class);
        return be == null
                ? BlockDrops.self(state)
                : BlockDrops.selfWithData(state, ITEM_DATA, be.saveProcessData());
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable BlockGetter level,
                                List<Component> tooltip, TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("chemical.process.tooltip.open"));
        switch (kind)
        {
            case PFR -> tooltip.add(Component.translatable("chemical.process.info.pfr"));
            case EXTRACTOR -> tooltip.add(Component.translatable("chemical.process.info.extractor"));
            case CRYSTALLIZER -> tooltip.add(Component.translatable("chemical.process.info.crystallizer"));
            case DRYER -> tooltip.add(Component.translatable("chemical.process.info.dryer"));
            default ->
            {
            }
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable net.minecraft.world.entity.LivingEntity placer,
                            net.minecraft.world.item.ItemStack stack)
    {
        if (level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be)
            be.loadProcessData(stack.getTagElement(ITEM_DATA));
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new ContinuousProcessBlockEntity(pos, state, kind);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                 BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (lvl, pos, st, be) ->
        {
            if (be instanceof ContinuousProcessBlockEntity process)
                ContinuousProcessBlockEntity.tick(lvl, pos, st, process);
        };
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved)
    {
        if (!state.is(newState.getBlock()))
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!(level.getBlockEntity(pos) instanceof ContinuousProcessBlockEntity be))
            return InteractionResult.PASS;
        var held = player.getItemInHand(hand);
        if (held.getItem() instanceof BlockItem) return InteractionResult.PASS;

        var heldContainer = held.getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (heldContainer != null && heldContainer.getCapacity() > 0)
        {
            if (level.isClientSide) return InteractionResult.SUCCESS;
            if (!heldContainer.isEmpty())
            {
                double moved = ContainerTransfer.move(heldContainer, be.getContainer(), true);
                if (moved > 1e-6)
                {
                    be.setChanged();
                    level.sendBlockUpdated(pos, state, state, 3);
                    player.displayClientMessage(Component.translatable(
                            "chemical.msg.process_filled", String.format("%.0f", moved)), true);
                }
                else
                {
                    player.displayClientMessage(Component.translatable(
                            "chemical.msg.process_full"), true);
                }
                return InteractionResult.SUCCESS;
            }
            if (!be.getContainer().isEmpty())
            {
                double moved = ContainerTransfer.move(be.getContainer(), heldContainer, true);
                if (moved > 1e-6)
                {
                    be.setChanged();
                    level.sendBlockUpdated(pos, state, state, 3);
                    player.displayClientMessage(Component.translatable(
                            "chemical.msg.process_drained", String.format("%.0f", moved)), true);
                    return InteractionResult.SUCCESS;
                }
            }
        }

        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
            net.minecraftforge.network.NetworkHooks.openScreen(serverPlayer, new net.minecraft.world.SimpleMenuProvider(
                    (id, inventory, p) -> new ProcessMenu(id, inventory, pos),
                    Component.translatable("chemical.process.title." + kind.label())),
                    buf -> buf.writeBlockPos(pos));
        return InteractionResult.CONSUME;
    }
}
