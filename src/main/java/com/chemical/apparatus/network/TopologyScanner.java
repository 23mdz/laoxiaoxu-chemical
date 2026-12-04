package com.chemical.apparatus.network;

import com.chemical.apparatus.PortType;
import com.chemical.block.PipeBlock;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * BFS discovery of a connected apparatus network. Every participant is a node
 * (vessel, pump, pipe); nodes expose ports and an edge exists only when both
 * facing ports connect and their standards mate.
 */
public final class TopologyScanner
{
    /** Safety cap: a single connected component bigger than this is truncated. */
    private static final int MAX_NODES = 4096;

    private TopologyScanner()
    {
    }

    public static ApparatusNetwork scan(Level level, BlockPos seed)
    {
        NetworkNode root = NetworkScheduler.nodeAt(level, seed);
        if (root == null) return null;

        Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
        Set<NetworkEdge> edges = new LinkedHashSet<>();
        // every node's port table is resolved exactly once per scan: it used to be
        // rebuilt once per connecting face, which dominated the rebuild cost
        Map<BlockPos, List<NetworkPort>> portCache = new HashMap<>();
        Queue<BlockPos> queue = new ArrayDeque<>();
        nodes.put(seed, root);
        portCache.put(seed, root.getPorts());
        queue.add(seed);

        int guard = 0;
        while (!queue.isEmpty() && guard++ < MAX_NODES)
        {
            BlockPos pos = queue.poll();
            List<NetworkPort> ports = portCache.get(pos);
            if (ports == null) continue;
            for (NetworkPort port : ports)
            {
                if (!port.connects()) continue;
                BlockPos next = pos.relative(port.face());
                NetworkNode other = NetworkScheduler.nodeAt(level, next);
                if (other == null) continue;
                List<NetworkPort> otherPorts = portCache.get(next);
                if (otherPorts == null)
                {
                    otherPorts = other.getPorts();
                    portCache.put(next, otherPorts);
                }
                if (!mates(otherPorts, port.face().getOpposite(), port.type())) continue;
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

    /** True when the node has a connecting port on {@code face} that mates with {@code type}. */
    private static boolean mates(List<NetworkPort> ports, Direction face, PortType type)
    {
        for (NetworkPort other : ports)
            if (other.face() == face && other.connects() && PortType.canMate(type, other.type()))
                return true;
        return false;
    }
}
