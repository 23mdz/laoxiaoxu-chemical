package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * Gas compressor: when toggled on, it pressurises the sealed vessel directly
 * above it (a fixed pressure boost of {@link #TARGET_PRESSURE_KPA} kPa). The
 * vessel reads this block on demand in its tick, so the compressor itself
 * needs no ticker.
 */
public class CompressorBlockEntity extends BlockEntity
{
    public static final double TARGET_PRESSURE_KPA = 200.0;

    private boolean active;

    public CompressorBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.COMPRESSOR_BLOCK_ENTITY.get(), pos, state);
    }

    public boolean isActive()
    {
        return active;
    }

    public void toggle()
    {
        active = !active;
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putBoolean("active", active);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        active = tag.getBoolean("active");
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.putBoolean("active", active);
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
