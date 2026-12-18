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
 * V20 P2b pump: every server tick scans its six neighbours for a storage tank
 * and a reactor. While active it moves 5 mol/s (0.25 mol/tick) from the tank
 * into the reactor's water-input pool. NBT fields: {@code active}, {@code ticks},
 * {@code movedMoles}.
 */
public class NeoPumpBlockEntity extends BlockEntity
{
    private boolean active;
    private long ticks;
    private double movedMoles;
    private int adjacentTanks;
    private int adjacentReactors;

    public NeoPumpBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.PUMP_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoPumpBlockEntity be)
    {
        if (level.isClientSide) return;
        be.ticks++;

        NeoStorageTankBlockEntity tank = null;
        NeoReactorBlockEntity reactor = null;
        int tanks = 0;
        int reactors = 0;
        for (Direction direction : Direction.values())
        {
            BlockEntity neighbor = level.getBlockEntity(pos.relative(direction));
            if (neighbor instanceof NeoStorageTankBlockEntity foundTank)
            {
                tanks++;
                if (tank == null) tank = foundTank;
            }
            else if (neighbor instanceof NeoReactorBlockEntity foundReactor)
            {
                reactors++;
                if (reactor == null) reactor = foundReactor;
            }
        }
        be.adjacentTanks = tanks;
        be.adjacentReactors = reactors;

        if (be.active && tank != null && reactor != null)
        {
            double moved = tank.extractWater(NeoDeviceLogic.PUMP_MOL_PER_TICK);
            if (moved > 0.0)
            {
                reactor.addWaterInput(moved);
                be.movedMoles += moved;
                be.setChanged();
            }
        }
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

    public double getMovedMoles()
    {
        return movedMoles;
    }

    public String status()
    {
        return "pump[" + worldPosition.toShortString() + "] active=" + active
                + " moved=" + String.format(Locale.ROOT, "%.3f", movedMoles)
                + "mol tanks=" + adjacentTanks + " reactors=" + adjacentReactors
                + " ticks=" + ticks;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putBoolean("active", active);
        tag.putLong("ticks", ticks);
        tag.putDouble("movedMoles", movedMoles);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        active = tag.getBoolean("active");
        ticks = tag.getLong("ticks");
        double loadedMoved = tag.getDouble("movedMoles");
        movedMoles = Double.isFinite(loadedMoved) && loadedMoved > 0.0 ? loadedMoved : 0.0;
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
