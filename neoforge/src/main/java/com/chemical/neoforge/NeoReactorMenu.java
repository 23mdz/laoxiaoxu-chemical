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
    public static final int DATA_COUNT = NeoClientGui.REACTOR_DATA_COUNT;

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
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_INPUT));
    }

    public double getOutputMoles()
    {
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_OUTPUT));
    }

    public double getTemperatureK()
    {
        return NeoClientGui.kelvin(data.get(NeoClientGui.REACTOR_TEMPERATURE));
    }

    public int getTicks()
    {
        return data.get(NeoClientGui.REACTOR_TICKS);
    }

    public double getEthanolMoles()
    {
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_ETHANOL));
    }

    public double getAceticAcidMoles()
    {
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_ACETIC_ACID));
    }

    public double getEthylAcetateMoles()
    {
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_ETHYL_ACETATE));
    }

    public double getWaterMoles()
    {
        return NeoClientGui.moles(data.get(NeoClientGui.REACTOR_WATER));
    }

    /** Snapshot of all eight data slots decoded for the screen label model. */
    public NeoClientGui.ReactorValues values()
    {
        int[] slots = new int[DATA_COUNT];
        for (int i = 0; i < DATA_COUNT; i++) slots[i] = data.get(i);
        return NeoClientGui.decodeReactor(slots);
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
