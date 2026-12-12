package com.chemical.block;

import com.chemical.blockentity.BalanceBlockEntity;
import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Laboratory balance. Right-click it with any chemical container to read the
 * total mass, volume and substance count of what the container holds.
 *
 * <p>P4.1: the reading is kept in a {@link BalanceBlockEntity} so it is saved
 * with the world and synced to clients; the mass is rounded to 0.1 g, the
 * precision the balance claims. The block entity has no ticker. If a world
 * still has a balance without a block entity the old stateless readout is used
 * unchanged, so an existing world cannot lose the weigh-in behaviour.</p>
 */
public class BalanceBlock extends Block implements EntityBlock
{
    public BalanceBlock(Properties properties)
    {
        super(properties);
    }

    @Override
    public java.util.List<ItemStack> getDrops(BlockState state,
                                              net.minecraft.world.level.storage.loot.LootParams.Builder params)
    {
        return BlockDrops.self(state);
    }

    /** Total grams held by the stack's chemical container, or -1 when it has none. */
    public static double weigh(ItemStack stack)
    {
        if (stack.isEmpty()) return -1;
        return stack.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve()
                .map(IChemicalContainer::getTotalMass)
                .orElse(-1.0);
    }

    /** Substance ids currently inside the stack's container. */
    public static int substanceCount(ItemStack stack)
    {
        Optional<IChemicalContainer> container = stack
                .getCapability(ChemicalContainerCapability.CAPABILITY).resolve();
        return container.map(c -> c.getContents().size()).orElse(0);
    }

    @Nullable
    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state)
    {
        return new BalanceBlockEntity(pos, state);
    }

    /**
     * No ticker: the beam is static and the reading only changes on right-click,
     * so a balance block entity must not cost a game tick.
     */
    @Nullable
    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(
            Level level, BlockState state, BlockEntityType<T> type)
    {
        return null;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        ItemStack held = player.getItemInHand(hand);
        IChemicalContainer container = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (container == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;

        double mass = container.getTotalMass();
        double volume = container.getTotalVolume();
        int count = container.getContents().size();
        BalanceBlockEntity balance = level.getBlockEntity(pos) instanceof BalanceBlockEntity be
                ? be : null;
        // P4.1: store and sync the 0.1 g reading. Without a block entity (a
        // balance block placed by old saves or removed by another mod) fall back
        // to the pre-P4.1 stateless readout.
        double shownMass = mass;
        if (balance != null)
        {
            balance.record(mass, volume, count, BalanceBlockEntity.heaviestSubstance(container));
            shownMass = balance.getLastMassGrams();
        }
        player.displayClientMessage(Component.translatable("chemical.msg.balance",
                String.format("%.1f", shownMass),
                String.format("%.1f", volume),
                count), true);
        level.playSound(null, pos, net.minecraft.sounds.SoundEvents.ARMOR_EQUIP_CHAIN,
                net.minecraft.sounds.SoundSource.BLOCKS, 0.5f, 1.4f);
        return InteractionResult.SUCCESS;
    }

    @Override
    public boolean isPossibleToRespawnInThis(BlockState state)
    {
        return false;
    }

    @Override
    public int getLightBlock(BlockState state, BlockGetter level, BlockPos pos)
    {
        return 0;
    }
}
