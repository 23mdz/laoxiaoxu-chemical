package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;

/**
 * Amount chooser for pouring a held chemical container into a vessel.
 *
 * <p>Opened by sneak + right-click with a non-empty container. The screen only
 * needs the vessel position and the hand, so the menu carries no slots; the
 * actual transfer is validated and executed server-side in
 * {@code VesselInteractions.pourMillilitres}.</p>
 */
public class PourMenu extends AbstractContainerMenu
{
    public final BlockPos blockPos;
    public final InteractionHand hand;

    public PourMenu(int containerId, Inventory inventory, BlockPos pos, InteractionHand hand)
    {
        super(ChemicalRegistries.POUR_MENU.get(), containerId);
        this.blockPos = pos;
        this.hand = hand;
    }

    public static PourMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        BlockPos pos = buf.readBlockPos();
        int ordinal = buf.readVarInt();
        InteractionHand[] hands = InteractionHand.values();
        InteractionHand hand = ordinal >= 0 && ordinal < hands.length
                ? hands[ordinal] : InteractionHand.MAIN_HAND;
        return new PourMenu(containerId, inventory, pos, hand);
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos)
                instanceof com.chemical.blockentity.VesselBlockEntity
                && player.distanceToSqr(blockPos.getX() + 0.5, blockPos.getY() + 0.5,
                        blockPos.getZ() + 0.5) <= 64;
    }
}
