package com.chemical.entity;

import com.chemical.container.ChemicalContainerCapability;
import com.chemical.container.IChemicalContainer;
import com.chemical.item.VesselItem;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;

/**
 * P3.4: the reagent bottle is a placeable vessel whose full form can be thrown.
 *
 * <p>Plain right-click (in air or on a block) with a non-empty bottle throws
 * {@link ThrowableVessel}; sneak still uses the normal {@link VesselItem}
 * behaviour, so an empty bottle is placed as before and a full one can be
 * placed by sneaking.</p>
 */
public class ThrowableVesselItem extends VesselItem
{
    public ThrowableVesselItem(Block block, String apparatusId)
    {
        super(block, apparatusId);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand)
    {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown() && hasContents(stack))
        {
            throwVessel(level, player, hand);
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        return super.use(level, player, hand);
    }

    @Override
    public InteractionResult useOn(UseOnContext context)
    {
        Player player = context.getPlayer();
        if (player != null && !player.isShiftKeyDown() && hasContents(context.getItemInHand()))
        {
            throwVessel(context.getLevel(), player, context.getHand());
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }
        return super.useOn(context);
    }

    /** True when the stack carries a non-empty chemical container. */
    public static boolean hasContents(ItemStack stack)
    {
        if (stack == null || stack.isEmpty()) return false;
        IChemicalContainer container = stack.getCapability(ChemicalContainerCapability.CAPABILITY)
                .orElse(null);
        return container != null && !container.isEmpty();
    }

    private static void throwVessel(Level level, Player player, InteractionHand hand)
    {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide)
        {
            ThrowableVessel projectile = new ThrowableVessel(level, player);
            ItemStack payload = stack.copy();
            payload.setCount(1);
            projectile.setItem(payload);
            projectile.shootFromRotation(player, player.getXRot(), player.getYRot(), 0.0f, 1.5f, 0.5f);
            level.addFreshEntity(projectile);
            if (!player.getAbilities().instabuild) stack.shrink(1);
        }
    }
}
