package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.inventory.SimpleContainerData;
import net.minecraft.world.item.ItemStack;

/**
 * V20 P3 minimal reactor menu. It has no slots; the payload is eight read-only
 * data slots rendered by {@link NeoReactorScreen}: input/output totals,
 * temperature, ticks and the four species inventories of the real ODE state.
 * The server-side instance is backed by the block entity's live
 * {@link ContainerData}, while the client-side instance is filled by the
 * vanilla data-slot packets.
 */
public class NeoReactorMenu extends AbstractContainerMenu
{
    public static final int DATA_COUNT = 8;

    private final BlockPos pos;
    private final ContainerData data;

    public NeoReactorMenu(int containerId, Inventory playerInventory, RegistryFriendlyByteBuf extraData)
    {
        this(containerId, playerInventory, extraData.readBlockPos(), new SimpleContainerData(DATA_COUNT));
    }

    public NeoReactorMenu(int containerId, Inventory playerInventory, BlockPos pos, ContainerData data)
    {
        super(NeoContent.REACTOR_MENU.get(), containerId);
        this.pos = pos;
        this.data = data;
        this.addDataSlots(data);
    }

    public BlockPos getPos()
    {
        return pos;
    }

    public double getInputMoles()
    {
        return data.get(0) / 1000.0;
    }

    public double getOutputMoles()
    {
        return data.get(1) / 1000.0;
    }

    public double getTemperatureK()
    {
        return data.get(2) / 100.0;
    }

    public int getTicks()
    {
        return data.get(3);
    }

    public double getEthanolMoles()
    {
        return data.get(4) / 1000.0;
    }

    public double getAceticAcidMoles()
    {
        return data.get(5) / 1000.0;
    }

    public double getEthylAcetateMoles()
    {
        return data.get(6) / 1000.0;
    }

    public double getWaterMoles()
    {
        return data.get(7) / 1000.0;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index)
    {
        return ItemStack.EMPTY;
    }

    @Override
    public boolean stillValid(Player player)
    {
        return player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) <= 64.0;
    }
}
