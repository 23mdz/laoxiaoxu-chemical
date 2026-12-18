package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.Locale;

/**
 * V20 P2b heating mantle: when active, every adjacent reactor is warmed toward
 * 400 K. NBT fields: {@code active}, {@code ticks}.
 */
public class NeoHeatingMantleBlockEntity extends BlockEntity
{
    private boolean active;
    private long ticks;
    private int heatedReactors;

    public NeoHeatingMantleBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.HEATING_MANTLE_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoHeatingMantleBlockEntity be)
    {
        if (level.isClientSide) return;
        be.ticks++;
        int heated = 0;
        if (be.active)
        {
            for (Direction direction : Direction.values())
            {
                if (level.getBlockEntity(pos.relative(direction)) instanceof NeoReactorBlockEntity reactor)
                {
                    reactor.heatToward(NeoDeviceLogic.MANTLE_TARGET_K, NeoDeviceLogic.MANTLE_HEAT_FRACTION);
                    heated++;
                }
            }
        }
        be.heatedReactors = heated;
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    public boolean isActive()
    {
        return active;
    }

    public boolean toggleActive()
    {
        active = !active;
        setChanged();
        return active;
    }

    public String status()
    {
        return "mantle[" + worldPosition.toShortString() + "] active=" + active
                + " target=" + String.format(Locale.ROOT, "%.1f", NeoDeviceLogic.MANTLE_TARGET_K)
                + "K heated=" + heatedReactors + " ticks=" + ticks;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putBoolean("active", active);
        tag.putLong("ticks", ticks);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        active = tag.getBoolean("active");
        ticks = tag.getLong("ticks");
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
