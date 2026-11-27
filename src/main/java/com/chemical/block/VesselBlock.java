package com.chemical.block;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.item.GlasswareItem;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraftforge.common.util.LazyOptional;

import javax.annotation.Nullable;
import java.util.Map;

/**
 * Placeable laboratory vessel. Its SIZE property (1..5) follows the capacity
 * variant the player placed, so a 10 L vessel is visibly bigger than a 100 mL
 * one. Contents transfer happens by right-clicking with another chemical
 * container item (pour in / scoop out); bare-hand right-click measures,
 * sneak + bare hand toggles the seal.
 */
public class VesselBlock extends BaseEntityBlock
{
    public static final IntegerProperty SIZE = IntegerProperty.create("size", 1, 5);

    public VesselBlock(Properties properties)
    {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(SIZE, 3));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder)
    {
        builder.add(SIZE);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new VesselBlockEntity(pos, state);
    }

    @Override
    @Nullable
    public <T extends BlockEntity> net.minecraft.world.level.block.entity.BlockEntityTicker<T> getTicker(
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
    public RenderShape getRenderShape(BlockState state)
    {
        return RenderShape.MODEL;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving)
    {
        if (!state.is(newState.getBlock()) && !level.isClientSide && level.getBlockEntity(pos) instanceof VesselBlockEntity be)
            be.spillToWorld();
        super.onRemove(state, level, pos, newState, moving);
    }

    @Override
    public ItemStack getCloneItemStack(net.minecraft.world.level.BlockGetter level, BlockPos pos, BlockState state)
    {
        ItemStack stack = new ItemStack(this);
        if (level.getBlockEntity(pos) instanceof VesselBlockEntity be)
            be.saveToItem(stack);
        return stack;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit)
    {
        if (!(level.getBlockEntity(pos) instanceof VesselBlockEntity be))
            return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);
        LazyOptional<IChemicalContainer> heldCap = held.getCapability(ChemicalContainerCapability.CAPABILITY);
        IChemicalContainer heldContainer = heldCap.orElse(null);

        if (level.isClientSide)
            return heldContainer != null || !(held.getItem() instanceof GlasswareItem)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;

        IChemicalContainer vessel = be.getContainer();

        if (player.isShiftKeyDown() && held.isEmpty())
        {
            boolean nowSealed = !vessel.isSealed();
            vessel.setSealed(nowSealed);
            be.setChanged();
            player.displayClientMessage(Component.translatable(nowSealed
                    ? "chemical.msg.sealed" : "chemical.msg.unsealed"), true);
            return InteractionResult.SUCCESS;
        }

        if (heldContainer != null && heldContainer.getCapacity() > 0)
        {
            if (!heldContainer.isEmpty())
            {
                // pour into the vessel
                double moved = transferInto(heldContainer, vessel, held.getItem() instanceof GlasswareItem);
                if (moved > 0)
                {
                    level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 1f, 1f);
                    be.setChanged();
                    player.displayClientMessage(Component.translatable("chemical.msg.poured_in",
                            String.format("%.1f", moved)), true);
                    return InteractionResult.SUCCESS;
                }
            }
            else if (!vessel.isEmpty())
            {
                // scoop out of the vessel into the held container
                double moved = transferOut(vessel, heldContainer);
                if (moved > 0)
                {
                    level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
                    be.setChanged();
                    player.displayClientMessage(Component.translatable("chemical.msg.scooped",
                            String.format("%.1f", moved)), true);
                    return InteractionResult.SUCCESS;
                }
            }
            player.displayClientMessage(Component.translatable("chemical.msg.no_transfer"), true);
            return InteractionResult.SUCCESS;
        }

        if (held.isEmpty())
        {
            // measure
            Component msg = Component.translatable("chemical.msg.measure",
                    String.format("%.1f", vessel.getTotalVolume()), vessel.getCapacity(),
                    String.format("%.0f", vessel.getTemperature()),
                    vessel.isSealed() ? "Sealed" : "Open");
            player.displayClientMessage(msg, false);
            for (Map.Entry<String, Double> e : vessel.getContents().entrySet())
            {
                player.displayClientMessage(Component.literal(" - ").append(
                                Component.translatable("chemical.substance." + e.getKey()))
                        .append(": " + String.format("%.2f g / %.1f mL", e.getValue(), vessel.getVolume(e.getKey()))),
                        false);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    /** Moves as much as fits from source into target; returns grams moved. */
    public static double transferInto(IChemicalContainer source, IChemicalContainer target, boolean sourceIsGlass)
    {
        double moved = 0;
        for (Map.Entry<String, Double> e : new java.util.LinkedHashMap<>(source.getContents()).entrySet())
        {
            double free = target.getFreeVolume();
            if (free <= 1e-6) break;
            double perGram = com.chemical.chemistry.SubstanceManager.getOrThrow(e.getKey()).volumeOf(1.0);
            double maxByVolume = free / perGram;
            double take = Math.min(e.getValue(), maxByVolume);
            if (take <= 0) continue;
            double got = source.extract(e.getKey(), take);
            double leftover = target.insert(e.getKey(), got);
            if (leftover > 0) source.insert(e.getKey(), leftover);
            moved += got - leftover;
        }
        return moved;
    }

    /** Scoops up to target's free volume out of source; returns grams moved. */
    public static double transferOut(IChemicalContainer source, IChemicalContainer target)
    {
        double moved = 0;
        for (Map.Entry<String, Double> e : new java.util.LinkedHashMap<>(source.getContents()).entrySet())
        {
            double free = target.getFreeVolume();
            if (free <= 1e-6) break;
            double perGram = com.chemical.chemistry.SubstanceManager.getOrThrow(e.getKey()).volumeOf(1.0);
            double maxByVolume = free / perGram;
            double take = Math.min(e.getValue(), maxByVolume);
            if (take <= 0) continue;
            double got = source.extract(e.getKey(), take);
            double leftover = target.insert(e.getKey(), got);
            if (leftover > 0) source.insert(e.getKey(), leftover);
            moved += got - leftover;
        }
        return moved;
    }
}
