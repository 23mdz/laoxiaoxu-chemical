package com.chemical.item;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BoneMealItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BonemealableBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.event.ForgeEventFactory;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * P5.1 ammonium nitrate fertilizer: bone-meal semantics over a 3x3 area.
 *
 * <p>Right-clicking a crop, a sapling or the soil it grows on rolls
 * {@link BonemealableBlock} growth for the clicked column and its eight
 * horizontal neighbours. The clicked block itself and the block above it are
 * both offered, so clicking bare farmland grows the crop planted on top while
 * clicking a crop grows that crop. One item is consumed per use that finds at
 * least one valid target, which is the same consumption rule vanilla bone meal
 * uses.</p>
 *
 * <p>The product is crafted from ammonium nitrate made by the P5.1 ammonia
 * chain ({@code data/chemical/recipes/ammonium_nitrate_fertilizer.json}) and is
 * exposed to packs through the {@code forge:fertilizer} item tag.</p>
 */
public class FertilizerItem extends Item
{
    /** Chebyshev radius of the growth area: 1 means a 3x3 column. */
    public static final int GROWTH_RADIUS = 1;
    /** Second pass offset: crops planted on the clicked soil block sit one block up. */
    public static final int PLANTED_CROP_OFFSET = 1;

    public FertilizerItem(Properties properties)
    {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        Level level = context.getLevel();
        if (level.isClientSide) return InteractionResult.SUCCESS;
        if (!(level instanceof ServerLevel serverLevel)) return InteractionResult.PASS;
        int grown = grow(serverLevel, context.getClickedPos(), context.getItemInHand(),
                context.getPlayer());
        if (grown <= 0) return InteractionResult.PASS;
        // Bone meal consumes one item per successful use, even if the random
        // growth roll inside a valid target did not fire.
        context.getItemInHand().shrink(1);
        return InteractionResult.CONSUME;
    }

    /**
     * Rolls growth in the {@link #GROWTH_RADIUS} area around {@code origin}.
     *
     * @return how many positions accepted the fertiliser (0 = no valid target)
     */
    public static int grow(ServerLevel level, BlockPos origin, ItemStack stack,
                           @Nullable Player player)
    {
        int grown = 0;
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
        for (int dx = -GROWTH_RADIUS; dx <= GROWTH_RADIUS; dx++)
        {
            for (int dz = -GROWTH_RADIUS; dz <= GROWTH_RADIUS; dz++)
            {
                for (int dy = 0; dy <= PLANTED_CROP_OFFSET; dy++)
                {
                    cursor.set(origin.getX() + dx, origin.getY() + dy, origin.getZ() + dz);
                    if (growAt(level, cursor.immutable(), stack, player)) grown++;
                }
            }
        }
        return grown;
    }

    /**
     * One bone-meal attempt: the Forge event first (so modded fertiliser
     * targets keep working), then the vanilla {@link BonemealableBlock} path.
     */
    private static boolean growAt(ServerLevel level, BlockPos pos, ItemStack stack,
                                  @Nullable Player player)
    {
        BlockState state = level.getBlockState(pos);
        int hook = ForgeEventFactory.onApplyBonemeal(player, level, pos, state, stack);
        if (hook < 0) return false;
        if (hook > 0) return true;
        if (!(state.getBlock() instanceof BonemealableBlock growable)) return false;
        if (!growable.isValidBonemealTarget(level, pos, state, false)) return false;
        if (growable.isBonemealSuccess(level, level.random, pos, state))
        {
            growable.performBonemeal(level, level.random, pos, state);
        }
        BoneMealItem.addGrowthParticles(level, pos, 8);
        return true;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> tooltip,
                                TooltipFlag flag)
    {
        super.appendHoverText(stack, level, tooltip, flag);
        tooltip.add(Component.translatable("chemical.fertilizer.hint")
                .withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }
}
