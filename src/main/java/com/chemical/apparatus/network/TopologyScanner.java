package com.chemical.apparatus.network;

import com.chemical.block.PipeBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * BFS discovery of a connected apparatus network. Pipes are traversed through
 * their per-face connection arms; vessels and pumps are nodes. A pipe only
 * joins two nodes when both sides expose a connecting port.
 */
public final class TopologyScanner
{
    private TopologyScanner()
    {
    }

    public static ApparatusNetwork scan(Level level, BlockPos seed)
    {
        NetworkNode root = NetworkScheduler.nodeAt(level, seed);
        if (root == null) return null;

        Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
        Set<NetworkEdge> edges = new LinkedHashSet<>();
        Set<BlockPos> pipes = new HashSet<>();
        Queue<BlockPos> queue = new ArrayDeque<>();

        nodes.put(seed, root);
        queue.add(seed);

        int guard = 0;
        while (!queue.isEmpty() && guard++ < 4096)
        {
            BlockPos pos = queue.poll();
            NetworkNode node = nodes.get(pos);
            if (node != null)
            {
                for (NetworkPort port : node.getPorts())
                {
                    if (!port.connects()) continue;
                    BlockPos next = pos.relative(port.face());
                    if (level.getBlockState(next).getBlock() instanceof PipeBlock)
                    {
                        edges.add(NetworkEdge.of(pos, next, port.face(), true));
                        if (pipes.add(next)) queue.add(next);
                    }
                    else
                    {
                        NetworkNode other = NetworkScheduler.nodeAt(level, next);
                        if (other == null) continue;
                        if (!portConnects(other, port.face().getOpposite())) continue;
                        edges.add(NetworkEdge.of(pos, next, port.face(), false));
                        if (!nodes.containsKey(next))
                        {
                            nodes.put(next, other);
                            queue.add(next);
                        }
                    }
                }
                continue;
            }

            BlockState state = level.getBlockState(pos);
            if (!(state.getBlock() instanceof PipeBlock)) continue;
            for (Direction dir : Direction.values())
            {
                if (!state.getValue(PipeBlock.propertyFor(dir))) continue;
                BlockPos next = pos.relative(dir);
                if (level.getBlockState(next).getBlock() instanceof PipeBlock)
                {
                    edges.add(NetworkEdge.of(pos, next, dir, true));
                    if (pipes.add(next)) queue.add(next);
                    continue;
                }
                NetworkNode other = NetworkScheduler.nodeAt(level, next);
                if (other == null) continue;
                if (!portConnects(other, dir.getOpposite())) continue;
                edges.add(NetworkEdge.of(pos, next, dir, false));
                if (!nodes.containsKey(next))
                {
                    nodes.put(next, other);
                    queue.add(next);
                }
            }
        }

        return new ApparatusNetwork(seed, nodes, edges);
    }

    private static boolean portConnects(NetworkNode node, Direction face)
    {
        for (NetworkPort port : node.getPorts())
            if (port.face() == face && port.connects()
                    && com.chemical.apparatus.PortType.canMate(port.type(), com.chemical.apparatus.PortType.TUBE))
                return true;
        return false;
    }
}
