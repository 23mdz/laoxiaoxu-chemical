package com.chemical.block;

import com.chemical.apparatus.multiblock.MultiblockService;
import com.chemical.blockentity.MultiblockControllerBlockEntity;
import com.chemical.core.multiblock.MultiblockDiagnostic;
import com.chemical.core.multiblock.MultiblockState;
import com.chemical.menu.ProcessMenu;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.network.NetworkHooks;

import javax.annotation.Nullable;
import java.util.List;

/**
 * V9-a multiblock controller block (id {@code chemical:multiblock_controller}).
 * This is deliberately not the PID {@link ControllerBlock}: it is the anchor of
 * a structure defined by {@code data/<ns>/multiblocks/*.json}.
 *
 * <p>{@code formed=true} lights the existing {@code controller_active} model.
 * Forming only changes the controller's logical state and this blockstate; the
 * shell blocks are never placed, replaced or dropped.</p>
 *
 * <p>Interaction (9-a, no MultiblockMenu yet): an empty-hand click on an
 * unformed/broken controller attempts assembly and prints the result; an
 * empty-hand click on a formed controller opens the existing
 * {@link ProcessMenu}; sneak + empty hand prints the status/diagnostic code.</p>
 */
public class MultiblockControllerBlock extends BaseEntityBlock
{
    public static final String ID = "multiblock_controller";
    public static final DirectionProperty FACING = BlockStateProperties.HORIZONTAL_FACING;
    public static final BooleanProperty FORMED = BooleanProperty.create("formed");

    public MultiblockControllerBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any()
                .setValue(FACING, Direction.NORTH)
                .setValue(FORMED, false));
    }

    /** Block properties used by the registry. */
    public static Properties properties()
    {
        return Properties.of()
                .mapColor(MapColor.COLOR_GRAY)
                .strength(2.0f, 4.0f)
                .sound(SoundType.METAL)
                .noOcclusion();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(FACING, FORMED);
    }

    @Nullable
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context)
    {
        return defaultBlockState().setValue(FACING,
                context.getHorizontalDirection().getOpposite());
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    /** True when the controller blockstate says the structure is currently formed. */
    public static boolean isFormed(BlockState state)
    {
        return state != null && state.getBlock() instanceof MultiblockControllerBlock
                && state.getValue(FORMED);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new MultiblockControllerBlockEntity(pos, state);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state,
                                                                  BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (lvl, pos, st, be) ->
        {
            if (be instanceof MultiblockControllerBlockEntity controller)
                MultiblockControllerBlockEntity.serverTick(lvl, pos, st, controller);
        };
    }

    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        MultiblockControllerBlockEntity be = BlockDrops.blockEntity(params, MultiblockControllerBlockEntity.class);
        return be == null
                ? BlockDrops.self(state)
                : BlockDrops.selfWithData(state, MultiblockControllerBlockEntity.ITEM_DATA,
                        be.saveMultiblockItem());
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable LivingEntity placer, ItemStack stack)
    {
        if (level.getBlockEntity(pos) instanceof MultiblockControllerBlockEntity be)
            be.loadMultiblockItem(stack.getTagElement(MultiblockControllerBlockEntity.ITEM_DATA));
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moved)
    {
        if (!state.is(newState.getBlock()))
        {
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
            if (!level.isClientSide) MultiblockService.unregister(level, pos);
        }
        super.onRemove(state, level, pos, newState, moved);
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        if (!(level.getBlockEntity(pos) instanceof MultiblockControllerBlockEntity be))
            return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        if (held.getItem() instanceof BlockItem) return InteractionResult.PASS;
        // 9-a interaction is empty-hand only; other items pass through
        if (!held.isEmpty()) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        if (be.multiblockState() == MultiblockState.FORMED)
        {
            if (player instanceof net.minecraft.server.level.ServerPlayer serverPlayer)
                NetworkHooks.openScreen(serverPlayer, new net.minecraft.world.SimpleMenuProvider(
                                (id, inventory, p) -> new ProcessMenu(id, inventory, pos),
                                Component.translatable("chemical.multiblock.title")),
                        buf -> buf.writeBlockPos(pos));
            return InteractionResult.CONSUME;
        }
        if (player.isShiftKeyDown())
        {
            MultiblockDiagnostic first = be.multiblockDiagnostics().stream().findFirst().orElse(null);
            player.displayClientMessage(Component.translatable("chemical.multiblock.msg.status",
                    be.multiblockState().persistedName(),
                    be.selectedPatternId() == null ? "none" : be.selectedPatternId().toString(),
                    first == null ? "OK" : first.code()), false);
            return InteractionResult.CONSUME;
        }
        boolean formed = be.assemble();
        if (formed)
        {
            player.displayClientMessage(Component.translatable("chemical.multiblock.msg.assembled"), true);
        }
        else
        {
            MultiblockDiagnostic first = be.multiblockDiagnostics().stream().findFirst().orElse(null);
            player.displayClientMessage(first == null
                            ? Component.translatable("chemical.multiblock.msg.assemble_failed")
                            : Component.translatable("chemical.multiblock.msg.assemble_failed_reason",
                                    first.code(), first.message()),
                    true);
        }
        return InteractionResult.CONSUME;
    }
}
