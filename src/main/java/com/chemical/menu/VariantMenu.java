package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.item.ApparatusVariants;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.network.NetworkHooks;

/**
 * Variant chooser of a family apparatus item (P1.5).
 *
 * <p>Opened by sneak + right-click with a family stack in the main hand. The
 * menu carries no slots: the client only needs the hand, reads the held stack
 * (and with it the family + current variant) from its own inventory and sends
 * one {@code VariantSelectC2S} on a click. The server validates the variant and
 * writes the {@code apparatus_variant} NBT.</p>
 */
public class VariantMenu extends AbstractContainerMenu
{
    public final InteractionHand hand;

    public VariantMenu(int containerId, Inventory inventory, InteractionHand hand)
    {
        super(ChemicalRegistries.VARIANT_MENU.get(), containerId);
        this.hand = hand;
    }

    public static VariantMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        int ordinal = buf.readVarInt();
        InteractionHand[] hands = InteractionHand.values();
        InteractionHand hand = ordinal >= 0 && ordinal < hands.length
                ? hands[ordinal] : InteractionHand.MAIN_HAND;
        return new VariantMenu(containerId, inventory, hand);
    }

    /** Opens the chooser for the family stack in {@code hand}; server side only. */
    public static void open(ServerPlayer player, InteractionHand hand)
    {
        NetworkHooks.openScreen(player,
                new SimpleMenuProvider(
                        (id, inv, p) -> new VariantMenu(id, inv, hand),
                        Component.translatable("chemical.variant.title")),
                buf -> buf.writeVarInt(hand.ordinal()));
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.isAlive() && ApparatusVariants.familyOf(player.getItemInHand(hand)).isPresent();
    }
}
