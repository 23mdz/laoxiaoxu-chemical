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
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;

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
    public int getAnalogOutputSignal(BlockState state, net.minecraft.world.level.Level level,
                                     BlockPos pos)
    {
        if (!(level.getBlockEntity(pos) instanceof com.chemical.blockentity.VesselBlockEntity vessel))
            return 0;
        if (!vessel.getAttachments().contains("thermometer")) return 0;
        double temperature = vessel.getContainer().getTemperature();
        double fraction = Math.max(0.0, Math.min(1.0, (temperature - 20.0) / 380.0));
        return (int) Math.round(fraction * 15.0);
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
        if (!level.isClientSide && !state.is(newState.getBlock())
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

    // --------------------------------------------------------- interaction ----

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        return VesselInteractions.handle(level, pos, player, hand);
    }
}
