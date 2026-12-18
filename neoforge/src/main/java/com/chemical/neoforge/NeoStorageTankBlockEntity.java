package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Locale;

/**
 * V20 P2b storage tank: stores water in mol and lets the pump extract it.
 * NBT field: {@code waterMoles}. No ticker is required.
 */
public class NeoStorageTankBlockEntity extends BlockEntity
{
    public static final double CAPACITY_MOLES = NeoDeviceLogic.TANK_CAPACITY_MOLES;

    private double waterMoles;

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
