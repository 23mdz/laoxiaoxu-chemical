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
 * Amount chooser for moving a precise volume between a held chemical container
 * and a placed vessel.
 *
 * <p>{@link #MODE_POUR_IN} is opened by sneak + right-click with a non-empty
 * container (held container into the vessel); {@link #MODE_SCOOP_OUT} is opened
 * by right-clicking a filled vessel with an empty container (vessel into the
 * held container, V2.4). The screen only needs the vessel position, the hand
 * and the mode, so the menu carries no slots; the actual transfer is validated
 * and executed server-side in {@code VesselInteractions.pourMillilitres} /
 * {@code VesselInteractions.scoopMillilitres}.</p>
 */
public class PourMenu extends AbstractContainerMenu
{
    /** Held container -> vessel. */
    public static final byte MODE_POUR_IN = 0;
    /** Vessel -> held container. */
    public static final byte MODE_SCOOP_OUT = 1;

    public final BlockPos blockPos;
    public final InteractionHand hand;
    public final byte mode;

    public PourMenu(int containerId, Inventory inventory, BlockPos pos, InteractionHand hand)
    {
        this(containerId, inventory, pos, hand, MODE_POUR_IN);
    }

    public PourMenu(int containerId, Inventory inventory, BlockPos pos, InteractionHand hand,
                    byte mode)
    {
        super(ChemicalRegistries.POUR_MENU.get(), containerId);
        this.blockPos = pos;
        this.hand = hand;
        this.mode = mode == MODE_SCOOP_OUT ? MODE_SCOOP_OUT : MODE_POUR_IN;
    }

    public static PourMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        BlockPos pos = buf.readBlockPos();
        int ordinal = buf.readVarInt();
        InteractionHand[] hands = InteractionHand.values();
        InteractionHand hand = ordinal >= 0 && ordinal < hands.length
                ? hands[ordinal] : InteractionHand.MAIN_HAND;
        byte mode = buf.readByte();
        return new PourMenu(containerId, inventory, pos, hand, mode);
    }

    /** True when the chooser moves material out of the vessel. */
    public boolean scooping()
    {
        return mode == MODE_SCOOP_OUT;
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
