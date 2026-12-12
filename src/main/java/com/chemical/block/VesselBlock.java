package com.chemical.block;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.interaction.VesselInteractions;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * Placeable laboratory vessel. The SIZE property (1..5) follows the capacity
 * variant that was placed, so a 10 L vessel is visibly bigger than a 100 mL
 * one. All right-click behaviour lives in {@link VesselInteractions}.
 */
public class VesselBlock extends BaseEntityBlock
{
    public static final IntegerProperty SIZE = IntegerProperty.create("size", 1, 5);

    public VesselBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SIZE, 3));
    }

    // ------------------------------------------------------------ blockstate ----

    @Override
    public boolean hasAnalogOutputSignal(BlockState state)
    {
        // without this the game never asks a vessel for its thermometer signal
        return true;
    }

    @Override
    public int getAnalogOutputSignal(BlockState state, net.minecraft.world.level.Level level,
                                     BlockPos pos)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)) return 0;
        // P2.6: a network alarm takes priority over the temperature signal
        if (vessel.isAlarmActive()) return 15;
        // the block entity owns the thermometer configuration (LINEAR / SWITCH
        // with setpoint, hysteresis and latch), so the comparator must ask it
        return vessel.thermometerOutput();
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(SIZE);
    }

    @Override
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    // -------------------------------------------------------- block entity ----

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new VesselBlockEntity(pos, state);
    }

    /**
     * Mounted equipment belongs to its vessel (Create-style dependency): when
     * the vessel is dismantled the equipment comes loose and is dropped as an
     * item; it is no longer carried inside the vessel item.
     */
    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving)
    {
        if (!level.isClientSide && !moving && !state.is(newState.getBlock())
                && level.getBlockEntity(pos) instanceof VesselBlockEntity vessel)
        {
            for (String attachment : vessel.getAttachments())
            {
                net.minecraft.world.item.Item item =
                        com.chemical.ChemicalRegistries.apparatusItem(attachment);
                if (item == null) continue;
                var drop = new net.minecraft.world.entity.item.ItemEntity(level,
                        pos.getX() + 0.5, pos.getY() + 0.7, pos.getZ() + 0.5, new ItemStack(item));
                drop.setDeltaMovement((level.random.nextDouble() - 0.5) * 0.1, 0.15,
                        (level.random.nextDouble() - 0.5) * 0.1);
                level.addFreshEntity(drop);
            }
            vessel.getAttachments().clear();
            com.chemical.apparatus.network.NetworkScheduler.invalidate(level, pos);
        }
        super.onRemove(state, level, pos, newState, moving);
    }

    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type)
    {
        if (level.isClientSide) return null;
        return (l, p, s, be) ->
        {
            if (be instanceof VesselBlockEntity vessel) VesselBlockEntity.tick(l, p, s, vessel);
        };
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state,
                            @Nullable net.minecraft.world.entity.LivingEntity placer, ItemStack stack)
    {
        if (level.getBlockEntity(pos) instanceof VesselBlockEntity be)
            be.loadFromItem(stack);
    }

    @Override
    public ItemStack getCloneItemStack(BlockGetter level, BlockPos pos, BlockState state)
    {
        ItemStack stack = new ItemStack(this);
        if (level.getBlockEntity(pos) instanceof VesselBlockEntity be)
            be.saveToItem(stack);
        return stack;
    }

    /**
     * Drops the vessel item together with its contents. There are no loot
     * tables (runtime apparatus have no static id), so the block entity data is
     * copied into the dropped stack directly; mounted equipment is dropped
     * separately by {@link #onRemove}.
     */
    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        VesselBlockEntity vessel = BlockDrops.blockEntity(params, VesselBlockEntity.class);
        if (vessel == null) return BlockDrops.self(state);
        ItemStack drop = new ItemStack(asItem());
        if (drop.getItem() instanceof com.chemical.item.GenericApparatusItem
                && !vessel.getApparatusId().isEmpty())
            drop = com.chemical.item.GenericApparatusItem.createStack(
                    vessel.getApparatusId(), vessel.getVariant(),
                    vessel.getContainer().getCapacity());
        vessel.saveToItem(drop);
        return List.of(drop);
    }

    // --------------------------------------------------------- interaction ----

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        return VesselInteractions.handle(level, pos, player, hand);
    }
}
