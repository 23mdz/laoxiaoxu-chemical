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

    /** Liquid transfer budget per edge per tick, in mL. */
    private static final double FLOW_LIQUID_ML = 50.0;
    /** Gas transfer budget per edge per tick, in grams. */
    private static final double FLOW_GAS_GRAMS = 2.0;

    /**
     * Stage 2 network tick: first move fluid along every edge (so the player's
     * pipe layout drives the flow), then tick the nodes.
     */
    public void tick(Level level)
    {
        long start = System.nanoTime();
        flow();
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

    /** Feeds coolant into a jacket and records the flow (closed cooling network). */
    private static void feedJacket(NetworkNode jacketNode, com.chemical.container.IChemicalContainer source,
                                   com.chemical.container.IChemicalContainer jacket, double budget)
    {
        // closed loop: once the jacket is mostly full, return warm coolant to the pipe
        double fill = jacket.getTotalVolume() / Math.max(1.0, jacket.getCapacity());
        if (fill > 0.6)
        {
            double drained = com.chemical.chemistry.FluidTransport.transferLiquid(jacket, source, budget);
            if (drained > 1e-9 && jacketNode instanceof com.chemical.blockentity.CoolingJacketBlockEntity be)
                source.setTemperature((source.getTemperature() + jacket.getTemperature()) * 0.5);
            return;
        }
        double moved = com.chemical.chemistry.FluidTransport.transferLiquid(source, jacket, budget);
        if (moved > 1e-9 && jacketNode instanceof com.chemical.blockentity.CoolingJacketBlockEntity be)
            be.noteInflow(moved, source.getTemperature());
    }

    /** Pump flow budget, scaled by RPM (stage 2 requirement). */
    private static double pumpBudget(NetworkNode node)
    {
        return node instanceof com.chemical.blockentity.PumpBlockEntity pump
                ? pump.transferBudgetMl() : FLOW_LIQUID_ML;
    }

    /** True when {@code vessel} holds less liquid than {@code pipe} (no backflow). */
    private static boolean lessLiquid(com.chemical.container.IChemicalContainer vessel,
                                      com.chemical.container.IChemicalContainer pipe)
    {
        return com.chemical.chemistry.FluidTransport.liquidVolume(vessel)
                < com.chemical.chemistry.FluidTransport.liquidVolume(pipe);
    }

    /** Equalises fluid between adjacent node buffers (mass-conserving). */
    private void flow()
    {
        for (NetworkEdge edge : edges)
        {
            NetworkNode a = nodes.get(edge.a());
            NetworkNode b = nodes.get(edge.b());
            if (a == null || b == null) continue;
            var ca = a.flowContainer();
            var cb = b.flowContainer();
            if (ca == null || cb == null) continue;
            boolean pipeA = "pipe".equals(a.getNodeKind());
            boolean pipeB = "pipe".equals(b.getNodeKind());
            if (pipeA && pipeB)
                com.chemical.chemistry.FluidTransport.equalizeLiquid(ca, cb, FLOW_LIQUID_ML);
            else if (pipeA && "pump".equals(b.getNodeKind()))
                com.chemical.chemistry.FluidTransport.transferLiquid(cb, ca, pumpBudget(b));
            else if (pipeB && "pump".equals(a.getNodeKind()))
                com.chemical.chemistry.FluidTransport.transferLiquid(ca, cb, pumpBudget(a));
            else if (pipeA && "jacket".equals(b.getNodeKind()))
                feedJacket(b, ca, cb, FLOW_LIQUID_ML);
            else if (pipeB && "jacket".equals(a.getNodeKind()))
                feedJacket(a, cb, ca, FLOW_LIQUID_ML);
            else if ("pump".equals(a.getNodeKind()) && "jacket".equals(b.getNodeKind()))
                com.chemical.chemistry.FluidTransport.transferLiquid(ca, cb, pumpBudget(a));
            else if ("pump".equals(b.getNodeKind()) && "jacket".equals(a.getNodeKind()))
                com.chemical.chemistry.FluidTransport.transferLiquid(cb, ca, pumpBudget(b));
            else if (pipeA && lessLiquid(cb, ca))
                com.chemical.chemistry.FluidTransport.transferLiquid(ca, cb, FLOW_LIQUID_ML);
            else if (pipeB && lessLiquid(ca, cb))
                com.chemical.chemistry.FluidTransport.transferLiquid(cb, ca, FLOW_LIQUID_ML);
            com.chemical.chemistry.FluidTransport.equalizeGas(ca, cb, FLOW_GAS_GRAMS);
        }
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
