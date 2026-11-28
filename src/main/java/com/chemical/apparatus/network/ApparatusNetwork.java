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
            // a jacket is a cooling-loop boundary, not a buffer that equalises with
            // its neighbours: its water-only exchange is handled by flowJackets()
            boolean jacketEdge = "jacket".equals(a.getNodeKind()) || "jacket".equals(b.getNodeKind());
            if (!jacketEdge)
            {
                boolean pipeA = "pipe".equals(a.getNodeKind());
                boolean pipeB = "pipe".equals(b.getNodeKind());
                if (pipeA && pipeB)
                    com.chemical.chemistry.FluidTransport.equalizeLiquid(ca, cb, FLOW_LIQUID_ML);
                else if (pipeA && "pump".equals(b.getNodeKind()))
                    pumpEdge(cb, ca, pumpBudget(b));
                else if (pipeB && "pump".equals(a.getNodeKind()))
                    pumpEdge(ca, cb, pumpBudget(a));
                else if ("pump".equals(a.getNodeKind()) && "vessel".equals(b.getNodeKind()))
                    pumpEdge(ca, cb, pumpBudget(a));
                else if ("pump".equals(b.getNodeKind()) && "vessel".equals(a.getNodeKind()))
                    pumpEdge(cb, ca, pumpBudget(b));
                else if (pipeA && lessLiquid(cb, ca))
                    com.chemical.chemistry.FluidTransport.transferLiquid(ca, cb, FLOW_LIQUID_ML);
                else if (pipeB && lessLiquid(ca, cb))
                    com.chemical.chemistry.FluidTransport.transferLiquid(cb, ca, FLOW_LIQUID_ML);
                com.chemical.chemistry.FluidTransport.equalizeGas(ca, cb, FLOW_GAS_GRAMS);
            }
        }
        flowJackets();
    }

    /** Pump <-> pipe/vessel: into the pump below 40 % fill, out of it otherwise. */
    private static void pumpEdge(com.chemical.container.IChemicalContainer pump,
                                 com.chemical.container.IChemicalContainer other, double budget)
    {
        double fill = pump.getTotalVolume() / Math.max(1.0, pump.getCapacity());
        if (fill < 0.4)
            com.chemical.chemistry.FluidTransport.transferLiquid(other, pump, budget);
        else
            com.chemical.chemistry.FluidTransport.transferLiquid(pump, other, budget);
    }

    /** Cooling water is the only fluid a jacket may exchange with the loop. */
    private static final String WATER = "water";

    /** Jackets exchange coolant with pipes and pumps only - never with vessels or jackets. */
    private static boolean isCoolantNeighbour(NetworkNode node)
    {
        if (node == null) return false;
        String kind = node.getNodeKind();
        return "pipe".equals(kind) || "pump".equals(kind);
    }

    /**
     * Moves up to {@code maxMl} of water and nothing else (mass-conserving:
     * whatever does not fit in the target is returned to the source). Returns
     * the millilitres actually moved.
     */
    private static double transferWater(com.chemical.container.IChemicalContainer from,
                                        com.chemical.container.IChemicalContainer to, double maxMl)
    {
        if (from == null || to == null || maxMl <= 0) return 0;
        var water = com.chemical.chemistry.SubstanceManager.getOrFallback(WATER);
        double availableMl = water.volumeOf(from.getMass(WATER));
        double wantedMl = Math.min(maxMl, availableMl);
        if (wantedMl <= 1e-9) return 0;
        double taken = from.extract(WATER, wantedMl * water.density());
        if (taken <= 1e-9) return 0;
        double leftover = to.insert(WATER, taken);
        if (leftover > 1e-9) from.insert(WATER, leftover);
        return water.volumeOf(taken - leftover);
    }

    /**
     * Through-flow heat exchanger: water enters from a connected pipe/pump and
     * the same volume leaves through another connected pipe/pump. The vessel the
     * jacket sits on is never part of the coolant loop, so its process liquid
     * can never be pumped through the jacket or the pipes.
     */
    private void flowJackets()
    {
        java.util.Set<NetworkNode> jackets = new java.util.LinkedHashSet<>();
        for (NetworkEdge edge : edges)
        {
            NetworkNode a = nodes.get(edge.a());
            NetworkNode b = nodes.get(edge.b());
            if (a != null && "jacket".equals(a.getNodeKind())) jackets.add(a);
            if (b != null && "jacket".equals(b.getNodeKind())) jackets.add(b);
        }
        for (NetworkNode jacket : jackets)
        {
            var jacketContainer = jacket.flowContainer();
            if (jacketContainer == null) continue;
            java.util.List<NetworkNode> neighbours = new java.util.ArrayList<>();
            for (NetworkEdge edge : edges)
            {
                NetworkNode other = null;
                if (edge.a().equals(jacket.getNodePos())) other = nodes.get(edge.b());
                else if (edge.b().equals(jacket.getNodePos())) other = nodes.get(edge.a());
                if (isCoolantNeighbour(other)) neighbours.add(other);
            }
            NetworkNode inlet = null;
            for (NetworkNode neighbour : neighbours)
            {
                var container = neighbour.flowContainer();
                if (container != null && container.getMass(WATER) > 1e-6)
                {
                    inlet = neighbour;
                    break;
                }
            }
            if (inlet == null) continue;
            NetworkNode outlet = null;
            for (NetworkNode neighbour : neighbours)
            {
                if (neighbour == inlet) continue;
                var container = neighbour.flowContainer();
                if (container != null && container.getFreeVolume() > 1e-6)
                {
                    outlet = neighbour;
                    break;
                }
            }
            if (outlet == null) continue;
            var inletContainer = inlet.flowContainer();
            var outletContainer = outlet.flowContainer();
            double moved = transferWater(inletContainer, jacketContainer, FLOW_LIQUID_ML);
            if (moved <= 1e-9) continue;
            jacketContainer.setTemperature((jacketContainer.getTemperature() * 0.7
                    + inletContainer.getTemperature() * 0.3));
            if (jacket instanceof com.chemical.blockentity.CoolingJacketBlockEntity be)
                be.noteInflow(moved, inletContainer.getTemperature());
            double out = transferWater(jacketContainer, outletContainer, moved);
            if (out > 1e-9)
                outletContainer.setTemperature((outletContainer.getTemperature() * 0.7
                        + jacketContainer.getTemperature() * 0.3));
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
