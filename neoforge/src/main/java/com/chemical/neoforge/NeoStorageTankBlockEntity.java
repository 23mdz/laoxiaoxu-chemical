package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.MenuProvider;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerData;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * V20 P2b/P4d storage tank: stores its water in a
 * {@link com.chemical.core.stream.StreamApi.Inventory}
 * holdup and lets the pump line extract it through the flowsheet. NBT keeps
 * the legacy {@code waterMoles} field; non-water species, if present, are
 * stored in the optional {@code speciesMoles} compound. No ticker is required.
 */
public class NeoStorageTankBlockEntity extends BlockEntity implements MenuProvider
{
    public static final double CAPACITY_MOLES = NeoDeviceLogic.TANK_CAPACITY_MOLES;

    private com.chemical.core.stream.StreamApi.Inventory inventory =
            NeoDeviceNbt.decodeTank(0.0, Map.of(), CAPACITY_MOLES);
    private final ContainerData dataAccess = new ContainerData()
    {
        @Override
        public int get(int index)
        {
            return switch (index)
            {
                case NeoClientGui.TANK_WATER -> NeoClientGui.milli(getWaterMoles());
                case NeoClientGui.TANK_CAPACITY -> NeoClientGui.milli(CAPACITY_MOLES);
                default -> 0;
            };
        }

        @Override
        public void set(int index, int value)
        {
            // Data-slot writes only happen on the client menu copy.
        }

        @Override
        public int getCount()
        {
            return NeoStorageTankMenu.DATA_COUNT;
        }
    };

    public NeoStorageTankBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.STORAGE_TANK_BE.get(), pos, state);
    }

    public double getWaterMoles()
    {
        return inventory.amount(NeoDeviceNbt.WATER);
    }

    /** The tank holdup used by the pump flowsheet line. */
    public com.chemical.core.stream.StreamApi.Inventory inventory()
    {
        return inventory;
    }

    /** Adds water and returns the amount actually accepted (capacity-limited). */
    public double addWater(double moles)
    {
        double room = Math.max(0.0, CAPACITY_MOLES - inventory.totalAmount());
        double accepted = NeoDeviceLogic.pumpTransfer(room, moles);
        if (accepted > 0.0)
        {
            inventory.add(NeoDeviceNbt.WATER, accepted);
            setChanged();
            syncToClient();
        }
        return accepted;
    }

    /** Extracts at most {@code requestMoles}; returns the amount actually removed. */
    public double extractWater(double requestMoles)
    {
        double moved = NeoDeviceLogic.pumpTransfer(getWaterMoles(), requestMoles);
        if (moved > 0.0)
        {
            inventory.remove(NeoDeviceNbt.WATER, moved);
            setChanged();
            syncToClient();
        }
        return moved;
    }

    /**
     * V20 P4h2: the liquid-level BER reads this block entity on the client, so
     * a water change must broadcast the update tag (the right-click path does
     * not call {@code sendBlockUpdated} itself).
     */
    private void syncToClient()
    {
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    public String status()
    {
        return "tank[" + worldPosition.toShortString() + "] water="
                + String.format(Locale.ROOT, "%.3f", getWaterMoles())
                + "mol capacity=" + String.format(Locale.ROOT, "%.1f", CAPACITY_MOLES) + "mol";
    }

    @Override
    public Component getDisplayName()
    {
        return Component.translatable("block.chemical.storage_tank");
    }

    @Override
    public AbstractContainerMenu createMenu(int containerId, Inventory playerInventory, Player player)
    {
        return new NeoStorageTankMenu(containerId, playerInventory, worldPosition, dataAccess);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putDouble(NeoDeviceNbt.TAG_WATER_MOLES, NeoDeviceNbt.encodeWaterMoles(inventory));
        Map<String, Double> extras = NeoDeviceNbt.encodeTankExtras(inventory);
        if (!extras.isEmpty())
        {
            CompoundTag speciesTag = new CompoundTag();
            for (Map.Entry<String, Double> entry : extras.entrySet())
                speciesTag.putDouble(entry.getKey(), entry.getValue());
            tag.put(NeoDeviceNbt.TAG_SPECIES_MOLES, speciesTag);
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        Map<String, Double> extras = new LinkedHashMap<>();
        if (tag.contains(NeoDeviceNbt.TAG_SPECIES_MOLES))
        {
            CompoundTag speciesTag = tag.getCompound(NeoDeviceNbt.TAG_SPECIES_MOLES);
            for (String key : speciesTag.getAllKeys())
                extras.put(key, speciesTag.getDouble(key));
        }
        inventory = NeoDeviceNbt.decodeTank(tag.getDouble(NeoDeviceNbt.TAG_WATER_MOLES),
                extras, CAPACITY_MOLES);
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries)
    {
        CompoundTag tag = new CompoundTag();
        saveAdditional(tag, registries);
        return tag;
    }

    @Override
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
