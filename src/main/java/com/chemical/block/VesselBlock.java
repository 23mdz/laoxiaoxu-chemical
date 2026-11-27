package com.chemical.block;

import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.item.GlasswareItem;
import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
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
            return (heldContainer != null || isIndicatorItem(held.getItem())
                    || held.getItem() instanceof GlasswareItem)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;

        IChemicalContainer vessel = be.getContainer();
        var vesselType = be.getVesselType();

        // sneak + bare hand: detach the last attachment, else toggle the seal
        if (player.isShiftKeyDown() && held.isEmpty())
        {
            String detached = be.detachLast();
            if (detached != null)
            {
                Item item = ChemicalRegistries.apparatusItem(detached);
                if (item != null && !player.getInventory().add(new ItemStack(item)))
                    player.drop(new ItemStack(item), false);
                level.playSound(null, pos, SoundEvents.ITEM_PICKUP, SoundSource.BLOCKS, 1f, 1f);
                player.displayClientMessage(Component.translatable("chemical.msg.detached",
                        Component.translatable("item.chemical." + detached)), true);
            }
            else
            {
                boolean nowSealed = !vessel.isSealed();
                vessel.setSealed(nowSealed);
                be.setChanged();
                player.displayClientMessage(Component.translatable(nowSealed
                        ? "chemical.msg.sealed" : "chemical.msg.unsealed"), true);
            }
            return InteractionResult.SUCCESS;
        }

        // alcohol lamp toggles flame heating
        if (held.getItem() instanceof GlasswareItem glass && glass.getApparatusId().equals("alcohol_lamp"))
        {
            boolean now = !be.isLampHeated();
            be.setLampHeated(now);
            level.playSound(null, pos, SoundEvents.FIRECHARGE_USE, SoundSource.BLOCKS, 1f, 1f);
            player.displayClientMessage(Component.translatable(now
                    ? "chemical.msg.lamp_on" : "chemical.msg.lamp_off"), true);
            return InteractionResult.SUCCESS;
        }

        // attach an attachment to a free neck
        if (held.getItem() instanceof GlasswareItem glass && glass.getType().hasFlag("ATTACH"))
        {
            if (be.getAttachments().size() >= be.ports())
            {
                player.displayClientMessage(Component.translatable("chemical.msg.no_port"), true);
                return InteractionResult.SUCCESS;
            }
            be.addAttachment(glass.getApparatusId());
            if (!player.getAbilities().instabuild) held.shrink(1);
            level.playSound(null, pos, SoundEvents.ITEM_FRAME_PLACE, SoundSource.BLOCKS, 1f, 1f);
            player.displayClientMessage(Component.translatable("chemical.msg.attached",
                    Component.translatable("item.chemical." + glass.getApparatusId())), true);
            return InteractionResult.SUCCESS;
        }

        // indicator papers / reagent droppers estimate the pH
        if (isIndicatorItem(held.getItem()))
        {
            pHResult ph = estimatePh(vessel);
            String indicator = held.getItem() instanceof GlasswareItem g ? g.getApparatusId() : "litmus_paper";
            player.displayClientMessage(Component.translatable("chemical.msg.indicator",
                            Component.translatable("item.chemical." + indicator),
                            Component.translatable(ph.key())),
                    false);
            return InteractionResult.SUCCESS;
        }

        if (heldContainer != null && heldContainer.getCapacity() > 0)
        {
            // burette: precise 1 mL additions with pH feedback (titration)
            if (held.getItem() instanceof GlasswareItem g && isBurette(g.getApparatusId())
                    && !heldContainer.isEmpty())
            {
                String first = heldContainer.getContents().keySet().iterator().next();
                double perGram = SubstanceManager.getOrThrow(first).volumeOf(1.0);
                double take = Math.min(heldContainer.getMass(first), 1.0 / perGram);
                double got = heldContainer.extract(first, take);
                vessel.insert(first, got);
                be.setChanged();
                pHResult ph = estimatePh(vessel);
                player.displayClientMessage(Component.translatable("chemical.msg.titrate",
                                String.format("%.3f", got * perGram),
                                Component.translatable(ph.key())),
                        true);
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.6f, 1.6f);
                return InteractionResult.SUCCESS;
            }

            if (!heldContainer.isEmpty())
            {
                double moved = transferInto(heldContainer, vessel, true);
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
                // separating funnel: draw off the densest liquid layer
                if (vesselType != null && vesselType.hasFlag("SEPARATES"))
                {
                    String densest = densestLiquid(vessel);
                    if (densest != null)
                    {
                        double perGram = SubstanceManager.getOrThrow(densest).volumeOf(1.0);
                        double take = Math.min(vessel.getMass(densest), heldContainer.getFreeVolume() / perGram);
                        double got = vessel.extract(densest, take);
                        heldContainer.insert(densest, got);
                        if (got > 0)
                        {
                            level.playSound(null, pos, SoundEvents.BOTTLE_FILL, SoundSource.BLOCKS, 1f, 1f);
                            be.setChanged();
                            player.displayClientMessage(Component.translatable("chemical.msg.scooped",
                                    String.format("%.1f", got)), true);
                        }
                        return InteractionResult.SUCCESS;
                    }
                }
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

        // hydrometer / saccharimeter measurements
        if (held.getItem() instanceof GlasswareItem g
                && (g.getApparatusId().equals("hydrometer") || g.getApparatusId().equals("saccharimeter")))
        {
            String densest = densestLiquid(vessel);
            if (densest != null)
            {
                var s = SubstanceManager.getOrThrow(densest);
                if (g.getApparatusId().equals("saccharimeter") && vessel.getMass("sucrose") > 0)
                {
                    double conc = vessel.getMass("sucrose") / Math.max(1, vessel.getTotalVolume()) * 1000;
                    player.displayClientMessage(Component.translatable("chemical.msg.sugar",
                            String.format("%.1f", conc)), false);
                }
                else
                {
                    player.displayClientMessage(Component.translatable("chemical.msg.density",
                            Component.translatable("chemical.substance." + densest),
                            String.format("%.3f", s.density())), false);
                }
            }
            else
            {
                player.displayClientMessage(Component.translatable("chemical.msg.no_liquid"), true);
            }
            return InteractionResult.SUCCESS;
        }

        if (held.isEmpty())
        {
            // measure
            Component msg = Component.translatable("chemical.msg.measure",
                    String.format("%.1f", vessel.getTotalVolume()), vessel.getCapacity(),
                    String.format("%.1f", vessel.getTemperature()),
                    vessel.isSealed() ? "Sealed" : "Open");
            player.displayClientMessage(msg, false);
            for (Map.Entry<String, Double> e : vessel.getContents().entrySet())
            {
                player.displayClientMessage(Component.literal(" - ").append(
                                Component.translatable("chemical.substance." + e.getKey()))
                        .append(": " + String.format("%.2f g / %.1f mL", e.getValue(), vessel.getVolume(e.getKey()))),
                        false);
            }
            if (!be.getAttachments().isEmpty())
            {
                player.displayClientMessage(Component.translatable("chemical.msg.ports",
                        be.getAttachments().size(), be.ports()), false);
            }
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    private static boolean isIndicatorItem(net.minecraft.world.item.Item item)
    {
        if (!(item instanceof GlasswareItem g)) return false;
        return switch (g.getApparatusId())
        {
            case "litmus_paper", "phenolphthalein", "methyl_orange" -> true;
            default -> false;
        };
    }

    private static boolean isBurette(String apparatusId)
    {
        return apparatusId.equals("burette") || apparatusId.endsWith("_burette");
    }

    private record pHResult(String key)
    {
    }

    private static pHResult estimatePh(IChemicalContainer vessel)
    {
        boolean acid = false;
        boolean base = false;
        for (String id : vessel.getContents().keySet())
        {
            var s = SubstanceManager.getOrThrow(id);
            if (s.hasFlag("acid")) acid = true;
            if (s.hasFlag("base")) base = true;
        }
        if (acid && base) return new pHResult("chemical.ph.buffer");
        if (acid) return new pHResult("chemical.ph.acid");
        if (base) return new pHResult("chemical.ph.base");
        return new pHResult("chemical.ph.neutral");
    }

    /** The densest liquid in the container, or null. */
    private static String densestLiquid(IChemicalContainer vessel)
    {
        String best = null;
        double bestDensity = -1;
        for (String id : vessel.getContents().keySet())
        {
            var s = SubstanceManager.getOrThrow(id);
            if (s.state() != com.chemical.api.SubstanceState.LIQUID) continue;
            if (s.density() > bestDensity)
            {
                bestDensity = s.density();
                best = id;
            }
        }
        return best;
    }

    /** Moves as much as fits from source into target; returns grams moved. */
    public static double transferInto(IChemicalContainer source, IChemicalContainer target, boolean sourceIsGlass)
    {
        return com.chemical.container.ContainerTransfer.move(source, target, false);
    }

    /** Scoops up to target's free volume out of source; returns grams moved. */
    public static double transferOut(IChemicalContainer source, IChemicalContainer target)
    {
        return com.chemical.container.ContainerTransfer.move(source, target, false);
    }
}
