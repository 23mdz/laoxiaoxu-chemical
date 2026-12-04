package com.chemical.apparatus.network;

import com.chemical.apparatus.PortType;
import com.chemical.apparatus.SealState;
import com.chemical.block.CoolingJacketBlock;
import com.chemical.block.PipeBlock;
import com.chemical.block.PumpBlock;
import com.chemical.block.VesselBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * Shared six-face TUBE port table for vessels, pumps and cooling jackets. The
 * four block entities used to carry byte-identical copies of this scan.
 */
public final class NetworkPorts
{
    private NetworkPorts()
    {
    }

    /** Ports of a node that connects to every adjacent pipe/pump/vessel/jacket. */
    public static List<NetworkPort> tubeFaces(Level level, BlockPos pos)
    {
        return tubeFaces(level, pos, SealState.OPEN);
    }

    /** As {@link #tubeFaces(Level, BlockPos)}, with an explicit seal state. */
    public static List<NetworkPort> tubeFaces(Level level, BlockPos pos, SealState seal)
    {
        List<NetworkPort> ports = new ArrayList<>(6);
        if (level == null) return ports;
        for (Direction dir : Direction.values())
        {
            var next = level.getBlockState(pos.relative(dir));
            boolean connects = next.getBlock() instanceof PipeBlock
                    || next.getBlock() instanceof PumpBlock
                    || next.getBlock() instanceof VesselBlock
                    || next.getBlock() instanceof CoolingJacketBlock
                    // P3.4 continuous process blocks participate in the same
                    // six-face tube topology as the vessels
                    || next.getBlock() instanceof com.chemical.block.ContinuousProcessBlock;
            ports.add(NetworkPort.of(dir, PortType.TUBE, seal, connects));
        }
        return ports;
    }
}
