package com.chemical.apparatus.network;

import com.chemical.block.CoolingJacketBlock;
import com.chemical.block.ContinuousProcessBlock;
import com.chemical.block.MultiblockControllerBlock;
import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import com.chemical.block.VesselBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Single source of truth for "may a tube connect to this block?".
 *
 * <p>Before V9 the same block list was copied into {@link PipeBlock#canConnectTo}
 * and {@link NetworkPorts#tubeFaces}; the multiblock controller would have been
 * a fourth copy. It is a formed-only participant: an unformed / broken /
 * unloaded controller has no open ports, so pipes keep their shape closed.</p>
 */
public final class NetworkCompat
{
    private NetworkCompat()
    {
    }

    /** True when a pipe/tube may connect to the block at this state. */
    public static boolean isTubeParticipant(BlockState state)
    {
        if (state == null) return false;
        var block = state.getBlock();
        if (block instanceof MultiblockControllerBlock)
            return MultiblockControllerBlock.isFormed(state);
        return block instanceof PipeBlock
                || block instanceof PumpBlock
                || block instanceof VesselBlock
                || block instanceof CoolingJacketBlock
                || block instanceof ContinuousProcessBlock;
    }
}
