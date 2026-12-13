package com.chemical.blockentity;

import com.chemical.ChemicalRegistries;
import com.chemical.block.compactor.CompactorRules;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * V7.5 compactor state: the last accepted/failed press and lifetime counters.
 * The press itself is stateless (one right-click = one press); this block entity
 * only keeps the diagnostic/status line and the comparator signal, and has no
 * ticker.
 */
public class CompactorBlockEntity extends BlockEntity
{
    private String lastSubstance = "";
    private double lastMassG;
    private double lastDensity;
    private double totalMassG;
    private long blocks;
    private boolean lastOk;

    public CompactorBlockEntity(BlockPos pos, BlockState state)
    {
        super(ChemicalRegistries.COMPACTOR_BLOCK_ENTITY.get(), pos, state);
    }

    public String lastSubstance()
    {
        return lastSubstance;
    }

    public double lastMassG()
    {
        return lastMassG;
    }

    public double lastDensity()
    {
        return lastDensity;
    }

    public double totalMassG()
    {
        return totalMassG;
    }

    public long blocks()
    {
        return blocks;
    }

    public boolean lastOk()
    {
        return lastOk;
    }

    /** Records an accepted press (also counts the batch for the comparator). */
    public void record(CompactorRules.Batch batch)
    {
        if (batch == null) return;
        lastSubstance = batch.substanceId();
        lastMassG = batch.massG();
        lastDensity = batch.density();
        totalMassG += batch.massG();
        blocks++;
        lastOk = true;
        sync();
    }

    /** Records a rejected press; the counters stay unchanged. */
    public void recordFailure()
    {
        lastOk = false;
        sync();
    }

    private void sync()
    {
        setChanged();
        if (level != null && !level.isClientSide)
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
    }

    @Override
    protected void saveAdditional(CompoundTag tag)
    {
        super.saveAdditional(tag);
        tag.putString("lastSubstance", lastSubstance);
        tag.putDouble("lastMassG", lastMassG);
        tag.putDouble("lastDensity", lastDensity);
        tag.putDouble("totalMassG", totalMassG);
        tag.putLong("blocks", blocks);
        tag.putBoolean("lastOk", lastOk);
    }

    @Override
    public void load(CompoundTag tag)
    {
        super.load(tag);
        lastSubstance = tag.getString("lastSubstance");
        if (lastSubstance == null) lastSubstance = "";
        lastMassG = finiteOrZero(tag.getDouble("lastMassG"));
        lastDensity = finiteOrZero(tag.getDouble("lastDensity"));
        totalMassG = finiteOrZero(tag.getDouble("totalMassG"));
        blocks = Math.max(0L, tag.getLong("blocks"));
        lastOk = tag.getBoolean("lastOk");
    }

    private static double finiteOrZero(double value)
    {
        return Double.isFinite(value) && value >= 0.0 ? value : 0.0;
    }

    @Override
    public CompoundTag getUpdateTag()
    {
        CompoundTag tag = super.getUpdateTag();
        tag.putString("lastSubstance", lastSubstance);
        tag.putDouble("lastMassG", lastMassG);
        tag.putDouble("lastDensity", lastDensity);
        tag.putDouble("totalMassG", totalMassG);
        tag.putLong("blocks", blocks);
        tag.putBoolean("lastOk", lastOk);
        return tag;
    }

    @Override
    @Nullable
    public ClientboundBlockEntityDataPacket getUpdatePacket()
    {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
