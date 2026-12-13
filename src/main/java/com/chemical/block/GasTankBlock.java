package com.chemical.block;

import com.chemical.apparatus.ApparatusRegistry;
import com.chemical.blockentity.GasTankBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.item.GenericApparatusItem;
import com.chemical.item.GlasswareItem;
import com.chemical.item.VesselItem;
import net.minecraft.ChatFormatting;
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
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.List;

/**
 * V7.6b: placeable gas storage tank block.
 *
 * <p>Right-click with a gas container item ({@code gas_bottle} and every other
 * apparatus flagged {@code GAS_CONTAINER}, including the gasholder-shaped
 * generators) to move gas in either direction: a filled container feeds the
 * tank, an empty sealed container is filled from it. A bare hand prints the
 * tank state (stored mL, capacity, pressure and temperature). Non-gas items
 * fall through to vanilla placement, so a block item in hand still places.</p>
 *
 * <p>Dropping the block keeps the whole tank state in the item's
 * {@code BlockEntityTag}; vanilla block-item placement loads it back, so a
 * filled tank can be moved without losing its gas (the NBT round trip is
 * asserted by the headless self-test).</p>
 */
public class GasTankBlock extends BaseEntityBlock
{
    /** Registry id of the block, its item and its block entity type. */
    public static final String ID = "gas_tank";

    public GasTankBlock(Properties properties)
    {
        super(properties);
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
        return new GasTankBlockEntity(pos, state);
    }

    @Override
    public boolean hasAnalogOutputSignal(BlockState state)
    {
        return true;
    }

    @Override
    public int getAnalogOutputSignal(BlockState state, Level level, BlockPos pos)
    {
        return level.getBlockEntity(pos) instanceof GasTankBlockEntity tank ? tank.fillSignal() : 0;
    }

    /** Drops the block item carrying the full tank payload. */
    @Override
    public List<ItemStack> getDrops(BlockState state, LootParams.Builder params)
    {
        GasTankBlockEntity tank = BlockDrops.blockEntity(params, GasTankBlockEntity.class);
        if (tank == null) return BlockDrops.self(state);
        ItemStack drop = new ItemStack(asItem());
        tank.saveToItem(drop);
        return List.of(drop);
    }

    // --------------------------------------------------------- interaction ----

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        return handleUse(level, pos, player, hand);
    }

    private static InteractionResult handleUse(Level level, BlockPos pos, Player player,
                                               InteractionHand hand)
    {
        if (!(level.getBlockEntity(pos) instanceof GasTankBlockEntity tank))
            return InteractionResult.PASS;
        ItemStack held = player.getItemInHand(hand);

        if (level.isClientSide)
        {
            // the tank consumes the click with a bare hand or a gas container;
            // any other item falls through to vanilla block placement
            return held.isEmpty() || isGasContainer(held)
                    ? InteractionResult.SUCCESS : InteractionResult.PASS;
        }

        if (held.isEmpty())
        {
            player.displayClientMessage(statusMessage(tank), false);
            return InteractionResult.SUCCESS;
        }
        if (!isGasContainer(held)) return InteractionResult.PASS;
        IChemicalContainer heldContainer = held
                .getCapability(ChemicalContainerCapability.CAPABILITY).orElse(null);
        if (heldContainer == null) return InteractionResult.PASS;

        // gas in: a filled gas container feeds the tank
        if (GasTankBlockEntity.hasGas(heldContainer))
        {
            double before = tank.getContainer().getTotalVolume();
            double moved = tank.fillFrom(heldContainer);
            if (moved > 0)
            {
                tank.markTankChanged();
                syncInventory(player);
                player.displayClientMessage(filledMessage(tank,
                        tank.getContainer().getTotalVolume() - before), true);
                level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.7f, 1.2f);
            }
            else
                player.displayClientMessage(fillRefusal(tank), true);
            return InteractionResult.SUCCESS;
        }
        if (GasTankBlockEntity.hasNonGas(heldContainer))
        {
            player.displayClientMessage(Component.translatable("chemical.gas_tank.gas_only")
                    .withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.SUCCESS;
        }

        // gas out: an empty sealed gas container draws from the tank
        if (!heldContainer.isSealed())
        {
            player.displayClientMessage(Component.translatable("chemical.gas_tank.open")
                    .withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.SUCCESS;
        }
        if (!tank.hasGas())
        {
            player.displayClientMessage(Component.translatable("chemical.gas_tank.empty")
                    .withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.SUCCESS;
        }
        if (GasTankBlockEntity.isFull(heldContainer))
        {
            player.displayClientMessage(Component.translatable("chemical.gas_tank.target_full")
                    .withStyle(ChatFormatting.GRAY), true);
            return InteractionResult.SUCCESS;
        }
        double before = tank.getContainer().getTotalVolume();
        double moved = tank.dischargeTo(heldContainer);
        if (moved > 0)
        {
            tank.markTankChanged();
            syncInventory(player);
            player.displayClientMessage(dischargedMessage(tank, before
                    - tank.getContainer().getTotalVolume()), true);
            level.playSound(null, pos, SoundEvents.BOTTLE_EMPTY, SoundSource.BLOCKS, 0.7f, 1.0f);
        }
        else
            player.displayClientMessage(Component.translatable("chemical.gas_tank.target_full")
                    .withStyle(ChatFormatting.GRAY), true);
        return InteractionResult.SUCCESS;
    }

    private static Component fillRefusal(GasTankBlockEntity tank)
    {
        if (GasTankBlockEntity.atPressureLimit(tank.getContainer(), tank.getMaxPressureKpa()))
            return Component.translatable("chemical.gas_tank.overpressure",
                    kPa(tank.getMaxPressureKpa())).withStyle(ChatFormatting.RED);
        return Component.translatable("chemical.gas_tank.full",
                ml(tank.getContainer().getTotalVolume()), ml(tank.getCapacityMl()),
                kPa(tank.pressureKpa())).withStyle(ChatFormatting.GRAY);
    }

    private static Component statusMessage(GasTankBlockEntity tank)
    {
        return Component.translatable("chemical.gas_tank.status",
                ml(tank.getContainer().getTotalVolume()), ml(tank.getCapacityMl()),
                kPa(tank.pressureKpa()), kPa(tank.getMaxPressureKpa()),
                String.format("%.0f", tank.getContainer().getTemperature()))
                .withStyle(ChatFormatting.AQUA);
    }

    private static Component filledMessage(GasTankBlockEntity tank, double movedMl)
    {
        return Component.translatable("chemical.gas_tank.filled",
                ml(movedMl), ml(tank.getContainer().getTotalVolume()),
                ml(tank.getCapacityMl()), kPa(tank.pressureKpa()))
                .withStyle(ChatFormatting.AQUA);
    }

    private static Component dischargedMessage(GasTankBlockEntity tank, double movedMl)
    {
        return Component.translatable("chemical.gas_tank.discharged",
                ml(movedMl), ml(tank.getContainer().getTotalVolume()),
                ml(tank.getCapacityMl()), kPa(tank.pressureKpa()))
                .withStyle(ChatFormatting.AQUA);
    }

    private static String ml(double volume)
    {
        return String.format("%.1f", volume);
    }

    private static String kPa(double pressure)
    {
        return String.format("%.0f", pressure);
    }

    // -------------------------------------------------------------- helpers ----

    /**
     * True for a held gas container: any apparatus whose (family-resolved)
     * definition carries the {@code GAS_CONTAINER} flag. That covers
     * {@code gas_bottle} and the gasholder-shaped gas generator, so the tank
     * does not need an item-id whitelist that could drift from the data.
     */
    public static boolean isGasContainer(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return false;
        String id = apparatusIdOf(stack);
        if (id.isEmpty()) return false;
        var type = ApparatusRegistry.getOrAlias(id);
        return type.map(t -> t.hasFlag("GAS_CONTAINER")).orElse(false);
    }

    /** Apparatus id of a held stack, with the variant tag resolved like the vessel. */
    private static String apparatusIdOf(ItemStack stack)
    {
        Item item = stack.getItem();
        String id;
        if (item instanceof GlasswareItem glass) id = glass.getApparatusId();
        else if (item instanceof VesselItem vessel) id = vessel.getApparatusId();
        else if (item instanceof GenericApparatusItem) id = GenericApparatusItem.idOf(stack);
        else return "";
        if (id.isEmpty()) return "";
        String variant = GenericApparatusItem.variantOf(stack);
        if (!variant.isEmpty())
        {
            var family = ApparatusRegistry.familyOf(id);
            if (family.isPresent()
                    && ApparatusRegistry.familyOf(variant).map(family.get()::equals).orElse(false))
                return variant;
        }
        return id;
    }

    /** Pushes the changed held-item NBT to the client (tooltips / slots). */
    private static void syncInventory(Player player)
    {
        player.containerMenu.broadcastChanges();
    }
}
