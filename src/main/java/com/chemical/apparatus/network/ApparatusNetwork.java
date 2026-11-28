package com.chemical.apparatus.network;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * One connected apparatus network: its nodes, its edges and its activity.
 * Topology is rebuilt by {@link TopologyScanner}; ticking only calls each
 * node's {@link NetworkNode#onNetworkTick} once per tick while the network is
 * active.
 */
public final class ApparatusNetwork
{
    private final BlockPos seed;
    private final Map<BlockPos, NetworkNode> nodes;
    private final Set<NetworkEdge> edges;
    private boolean active;
    private long lastTickCostNs;
    private int tickCount;

    public ApparatusNetwork(BlockPos seed, Map<BlockPos, NetworkNode> nodes, Set<NetworkEdge> edges)
    {
        this.seed = seed;
        this.nodes = new LinkedHashMap<>(nodes);
        this.edges = new LinkedHashSet<>(edges);
    }

    public BlockPos seed()
    {
        return seed;
    }

    public Collection<NetworkNode> nodes()
    {
        return Collections.unmodifiableCollection(nodes.values());
    }

    public Set<NetworkEdge> edges()
    {
        return Collections.unmodifiableSet(edges);
    }

    public int nodeCount()
    {
        return nodes.size();
    }

    public int edgeCount()
    {
        return edges.size();
    }

    public boolean active()
    {
        return active;
    }

    public int tickCount()
    {
        return tickCount;
    }

    public long lastTickCostNs()
    {
        return lastTickCostNs;
    }

    public void recomputeActive()
    {
        active = nodes.values().stream().anyMatch(NetworkNode::isNetworkActive);
    }

    /** Ticks every node once and records the cost for the debug command. */
    public void tick()
    {
        long start = System.nanoTime();
        for (NetworkNode node : nodes.values())
        {
            try
            {
                node.onNetworkTick(this);
            }
            catch (RuntimeException e)
            {
                com.chemical.ChemicalMod.LOGGER.error("Network node {} threw on tick", node.getNodePos(), e);
            }
        }
        lastTickCostNs = System.nanoTime() - start;
        tickCount++;
    }

    public void notifyTopologyChanged()
    {
        for (NetworkNode node : nodes.values())
            node.onTopologyChanged();
    }

    public boolean contains(BlockPos pos)
    {
        if (nodes.containsKey(pos)) return true;
        for (NetworkEdge edge : edges)
            if (edge.touches(pos)) return true;
        return false;
    }

    public boolean sameNodes(ApparatusNetwork other)
    {
        return nodes.keySet().equals(other.nodes.keySet());
    }

    /** True while every recorded node still exists and is still a network node. */
    public boolean stillValid(Level level)
    {
        for (BlockPos pos : nodes.keySet())
            if (!(level.getBlockEntity(pos) instanceof NetworkNode node) || !node.getNodePos().equals(pos))
                return false;
        return true;
    }

    @Override
    public String toString()
    {
        return "network@" + seed.toShortString() + "[" + nodes.size() + " nodes, " + edges.size() + " edges]";
    }
}
