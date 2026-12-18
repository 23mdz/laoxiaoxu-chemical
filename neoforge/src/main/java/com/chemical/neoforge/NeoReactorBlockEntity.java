package com.chemical.neoforge;

import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/**
 * V20 P1 reactor block entity: one input pool, first-order conversion from the
 * first loaded reaction, NBT persistence and a small status readout. The full
 * Vessel engine is ported in P2.
 */
public class NeoReactorBlockEntity extends BlockEntity
{
    private double inputMoles;
    private double outputMoles;
    private double temperatureK = 298.15;
    private long ticks;
    private static volatile String lastStatus = "no reactor ticked yet";

    public NeoReactorBlockEntity(BlockPos pos, BlockState state)
    {
        super(NeoContent.REACTOR_BE.get(), pos, state);
    }

    public static void serverTick(Level level, BlockPos pos, BlockState state, NeoReactorBlockEntity be)
    {
        if (level.isClientSide) return;
        be.temperatureK += (323.15 - be.temperatureK) * 0.002;
        be.ticks++;
        NeoData.ReactionDef reaction = NeoData.firstReaction();
        if (reaction != null && be.inputMoles > 0.0)
        {
            double converted = NeoReaction.advance(be.inputMoles, reaction.kPerSecond(), 0.05);
            be.inputMoles -= converted;
            be.outputMoles += converted;
        }
        lastStatus = "reactor[" + pos.toShortString() + "] in=" + String.format("%.3f", be.inputMoles)
                + "mol out=" + String.format("%.3f", be.outputMoles)
                + "mol T=" + String.format("%.1f", be.temperatureK) + "K ticks=" + be.ticks
                + " data=" + NeoData.substances().size() + "sub/" + NeoData.reactions().size() + "rxn";
        if ((be.ticks & 20L) == 0L) be.setChanged();
    }

    public void addInput(double moles)
    {
        inputMoles += Math.max(0.0, moles);
        setChanged();
    }

    public String status()
    {
        return "reactor[" + worldPosition.toShortString() + "] in=" + String.format("%.3f", inputMoles)
                + "mol out=" + String.format("%.3f", outputMoles) + "mol T="
                + String.format("%.1f", temperatureK) + "K ticks=" + ticks;
    }

    public static String lastStatus()
    {
        return lastStatus;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.saveAdditional(tag, registries);
        tag.putDouble("inputMoles", inputMoles);
        tag.putDouble("outputMoles", outputMoles);
        tag.putDouble("temperatureK", temperatureK);
        tag.putLong("ticks", ticks);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries)
    {
        super.loadAdditional(tag, registries);
        inputMoles = tag.getDouble("inputMoles");
        outputMoles = tag.getDouble("outputMoles");
        temperatureK = tag.contains("temperatureK") ? tag.getDouble("temperatureK") : 298.15;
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
