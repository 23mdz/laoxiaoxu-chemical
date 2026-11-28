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
 * BFS discovery of a connected apparatus network. Every participant is a node
 * (vessel, pump, pipe since stage 2); nodes expose ports and an edge exists only
 * when both facing ports connect and their standards mate.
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
        Queue<BlockPos> queue = new ArrayDeque<>();
        nodes.put(seed, root);
        queue.add(seed);

        int guard = 0;
        while (!queue.isEmpty() && guard++ < 4096)
        {
            BlockPos pos = queue.poll();
            NetworkNode node = nodes.get(pos);
            if (node == null) continue;
            for (NetworkPort port : node.getPorts())
            {
                if (!port.connects()) continue;
                BlockPos next = pos.relative(port.face());
                NetworkNode other = NetworkScheduler.nodeAt(level, next);
                if (other == null) continue;
                if (!portConnects(other, port.face().getOpposite())) continue;
                BlockState nextState = level.getBlockState(next);
                boolean pipeEdge = nextState.getBlock() instanceof PipeBlock;
                edges.add(NetworkEdge.of(pos, next, port.face(), pipeEdge));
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
