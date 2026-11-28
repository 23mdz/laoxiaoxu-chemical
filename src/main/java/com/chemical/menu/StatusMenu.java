package com.chemical.menu;

import com.chemical.ChemicalRegistries;
import com.chemical.blockentity.PumpBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Read-only status menu for instruments without their own configuration UI
 * (cooling jacket, pump). The screen reads the client-side block entity that
 * the server keeps in sync through its update tag.
 *
 * <p>A pump dashboard additionally gets one bucket slot: dropping a water
 * bucket in it fills the 1 L tank and returns an empty bucket. The slot exists
 * only when the block behind the menu is a pump, and both sides build it from
 * the same block entity lookup so the slot count always agrees.
 */
public class StatusMenu extends AbstractContainerMenu
{
    /** GUI-relative position of the pump bucket slot. */
    public static final int BUCKET_SLOT_X = 170;
    public static final int BUCKET_SLOT_Y = 20;

    public final BlockPos blockPos;
    private final Level level;
    /** Non-null only for a pump: the cooling jacket dashboard stays slotless. */
    private final SimpleContainer bucketSlot;
    /** Re-entrancy guard: a successful fill replaces the very stack that triggered it. */
    private boolean handlingBucket;

    public StatusMenu(int containerId, Inventory inventory, BlockPos pos)
    {
        super(ChemicalRegistries.STATUS_MENU.get(), containerId);
        this.blockPos = pos;
        this.level = inventory.player == null ? null : inventory.player.level();
        if (this.level != null && this.level.getBlockEntity(pos) instanceof PumpBlockEntity)
        {
            // notify the menu on every change so the fill also runs for clicks
            // that only touch this container (SimpleContainer does not do it)
            this.bucketSlot = new SimpleContainer(1)
            {
                @Override
                public void setChanged()
                {
                    super.setChanged();
                    StatusMenu.this.slotsChanged(this);
                }

                @Override
                public int getMaxStackSize()
                {
                    return 1;
                }
            };
            addSlot(new Slot(bucketSlot, 0, BUCKET_SLOT_X, BUCKET_SLOT_Y)
            {
                @Override
                public boolean mayPlace(ItemStack stack)
                {
                    return stack.is(Items.WATER_BUCKET);
                }

                @Override
                public boolean mayPickup(Player player)
                {
                    return true;
                }

                @Override
                public boolean isActive()
                {
                    return true;
                }

                @Override
                public int getMaxStackSize()
                {
                    return 1;
                }
            });
        }
        else
        {
            this.bucketSlot = null;
        }
    }

    public static StatusMenu fromBuffer(int containerId, Inventory inventory, FriendlyByteBuf buf)
    {
        return new StatusMenu(containerId, inventory, buf.readBlockPos());
    }

    /** True when this dashboard has the pump bucket fill slot. */
    public boolean hasBucketSlot()
    {
        return bucketSlot != null;
    }

    @Override
    public void slotsChanged(Container container)
    {
        super.slotsChanged(container);
        if (container == bucketSlot) fillFromBucketSlot();
    }

    /**
     * Server side: a water bucket in the slot fills the pump tank and becomes
     * an empty bucket. With a full tank the bucket is left in the slot.
     */
    private void fillFromBucketSlot()
    {
        if (bucketSlot == null || handlingBucket) return;
        if (level == null || level.isClientSide) return;
        if (!bucketSlot.getItem(0).is(Items.WATER_BUCKET)) return;
        if (!(level.getBlockEntity(blockPos) instanceof PumpBlockEntity pump)) return;
        handlingBucket = true;
        try
        {
            if (pump.fillFromWaterBucket())
            {
                bucketSlot.setItem(0, new ItemStack(Items.BUCKET));
                // let the open dashboard show the new tank level right away
                BlockState state = level.getBlockState(blockPos);
                level.sendBlockUpdated(blockPos, state, state, 3);
            }
        }
        finally
        {
            handlingBucket = false;
        }
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        // This dashboard has no player-inventory slots, so a shift-click has
        // nowhere to move a stack; never index outside the slot list either.
        return ItemStack.EMPTY;
    }

    @Override
    public void removed(Player player)
    {
        super.removed(player);
        if (bucketSlot == null || level == null || level.isClientSide) return;
        ItemStack left = bucketSlot.getItem(0);
        if (left.isEmpty()) return;
        // do not consume the item when the GUI is closed with a bucket still
        // waiting in a full tank: hand it back to the player instead
        handlingBucket = true;
        try
        {
            bucketSlot.setItem(0, ItemStack.EMPTY);
            if (!player.getInventory().add(left)) player.drop(left, false);
        }
        finally
        {
            handlingBucket = false;
        }
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.level().getBlockEntity(blockPos)
                instanceof com.chemical.blockentity.CoolingJacketBlockEntity
                || player.level().getBlockEntity(blockPos)
                instanceof com.chemical.blockentity.PumpBlockEntity;
    }
}
