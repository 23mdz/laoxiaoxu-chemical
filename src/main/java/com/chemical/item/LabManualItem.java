package com.chemical.item;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/**
 * Lab manual: a Ponder-style tutorial book.
 *
 * <p>Right-click opens the client guide screen through {@code GuideLauncher}:
 * a data-driven guide when one is installed, otherwise the legacy
 * {@code GuideScreen}. The server only acknowledges the click (there is no
 * menu and no synchronization): the whole tutorial is client-side. The client
 * GUI classes are referenced from a method that is only executed on the
 * physical client, so a dedicated server never resolves or loads them.</p>
 */
public class LabManualItem extends Item
{
    public LabManualItem(Properties properties)
    {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand)
    {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide)
        {
            openGuide();
        }
        // Server: SUCCESS only, no container / no packet.
        return InteractionResultHolder.success(stack);
    }

    /** Kept separate so the dedicated server never touches the client GUI. */
    private static void openGuide()
    {
        com.chemical.client.GuideLauncher.open();
    }
}
