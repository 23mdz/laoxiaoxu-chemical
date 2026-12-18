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

import java.util.Locale;

/**
 * V20 P2b storage tank: stores water in mol and lets the pump extract it.
 * NBT field: {@code waterMoles}. No ticker is required.
 */
public class NeoStorageTankBlockEntity extends BlockEntity implements MenuProvider
{
    public static final double CAPACITY_MOLES = NeoDeviceLogic.TANK_CAPACITY_MOLES;

    private double waterMoles;
    private final ContainerData dataAccess = new ContainerData()
    {
        @Override
        public int get(int index)
        {
            return switch (index)
            {
                case 0 -> scaled(waterMoles);
                case 1 -> scaled(CAPACITY_MOLES);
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
        return waterMoles;
    }

    /** Adds water and returns the amount actually accepted (capacity-limited). */
    public double addWater(double moles)
    {
        double before = waterMoles;
        waterMoles = NeoDeviceLogic.addTankWater(before, moles, CAPACITY_MOLES);
        if (waterMoles != before) setChanged();
        return waterMoles - before;
    }

    /** Extracts at most {@code requestMoles}; returns the amount actually removed. */
    public double extractWater(double requestMoles)
    {
        double moved = NeoDeviceLogic.pumpTransfer(waterMoles, requestMoles);
        if (moved > 0.0)
        {
            waterMoles = Math.max(0.0, waterMoles - moved);
            setChanged();
        }
        return moved;
    }

    public String status()
    {
        return "tank[" + worldPosition.toShortString() + "] water="
                + String.format(Locale.ROOT, "%.3f", waterMoles)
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

    private static int scaled(double moles)
    {
        if (!Double.isFinite(moles) || moles <= 0.0) return 0;
        double scaled = moles * 1000.0;
        if (scaled >= Integer.MAX_VALUE) return Integer.MAX_VALUE;
        return (int) Math.round(scaled);
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putDouble("waterMoles", waterMoles);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        waterMoles = NeoDeviceLogic.clampWater(tag.getDouble("waterMoles"), CAPACITY_MOLES);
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
