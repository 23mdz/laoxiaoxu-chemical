package com.chemical.block;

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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

import javax.annotation.Nullable;
import java.util.Optional;

/**
 * Laboratory balance. Right-click it with any chemical container to read the
 * total mass, volume and substance count of what the container holds.
 *
 * <p>It is a plain block (no block entity): the reading needs no stored state,
 * and existing worlds keep the same block id.</p>
 */
public class BalanceBlock extends Block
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

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player,
                                 InteractionHand hand, BlockHitResult hit)
    {
        ItemStack held = player.getItemInHand(hand);
        IChemicalContainer container = held.getCapability(ChemicalContainerCapability.CAPABILITY)
                .resolve().orElse(null);
        if (container == null) return InteractionResult.PASS;
        if (level.isClientSide) return InteractionResult.SUCCESS;
        player.displayClientMessage(Component.translatable("chemical.msg.balance",
                String.format("%.1f", container.getTotalMass()),
                String.format("%.1f", container.getTotalVolume()),
                container.getContents().size()), true);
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
