package com.chemical.apparatus.network;

import com.chemical.chemistry.FluidTransport;
import com.chemical.container.IChemicalContainer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One connected apparatus network: its nodes, its edges and its activity.
 * Topology is rebuilt by {@link TopologyScanner}; ticking only calls each
 * node's {@link NetworkNode#onNetworkTick} once per tick while the network is
 * active.
 *
 * <p>The per-jacket adjacency needed by the cooling loop is computed once when
 * the network is built (the node/edge sets are immutable for its lifetime, a
 * topology change replaces the whole network).</p>
 */
public final class ApparatusNetwork
{
    /** Liquid transfer budget per edge per tick, in mL. */
    private static final double FLOW_LIQUID_ML = 50.0;
    /** Gas transfer budget per edge per tick, in grams. */
    private static final double FLOW_GAS_GRAMS = 2.0;
    /** Cooling water is the only fluid a jacket may exchange with the loop. */
    private static final String WATER = "water";
    /** Below this charge a jacket keeps its water instead of spilling it. */
    private static final double JACKET_MIN_CHARGE_ML = 100.0;

    private final BlockPos seed;
    private final Map<BlockPos, NetworkNode> nodes;
    private final Set<NetworkEdge> edges;
    /** Jacket nodes and the pipes/pumps they may exchange coolant with. */
    private final List<NetworkNode> jackets = new ArrayList<>(4);
    private final Map<BlockPos, List<NetworkNode>> coolantNeighbours = new LinkedHashMap<>();
    /** Reused id list for the per-tick flow pass (no allocation per edge). */
    private final List<String> scratch = new ArrayList<>(8);
    private boolean active;
    /**
     * True while the P3.3 flowsheet scheduler owns the hydraulic transport of
     * this network. The legacy equalisation pass is then skipped so material is
     * not moved twice; direct pump transfer is suppressed on the pump itself.
     */
    private boolean flowsheetManaged;
    private long lastTickCostNs;
    private int tickCount;

    public ApparatusNetwork(BlockPos seed, Map<BlockPos, NetworkNode> nodes, Set<NetworkEdge> edges)
    {
        this.seed = seed;
        this.nodes = new LinkedHashMap<>(nodes);
        this.edges = new LinkedHashSet<>(edges);
        buildCoolantAdjacency();
    }

    private void buildCoolantAdjacency()
    {
        Map<BlockPos, NetworkNode> jacketsByPos = new LinkedHashMap<>();
        for (NetworkNode node : nodes.values())
            if (node.kind() == NodeKind.JACKET)
                jacketsByPos.put(node.getNodePos(), node);
        if (jacketsByPos.isEmpty()) return;
        jackets.addAll(jacketsByPos.values());
        for (NetworkEdge edge : edges)
        {
            NetworkNode a = nodes.get(edge.a());
            NetworkNode b = nodes.get(edge.b());
            if (a == null || b == null) continue;
            if (a.kind() == NodeKind.JACKET && isCoolantNeighbour(b))
                coolantNeighbours.computeIfAbsent(a.getNodePos(), k -> new ArrayList<>(4)).add(b);
            if (b.kind() == NodeKind.JACKET && isCoolantNeighbour(a))
                coolantNeighbours.computeIfAbsent(b.getNodePos(), k -> new ArrayList<>(4)).add(a);
        }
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

    /** Refreshes the cached activity flag; the scheduler calls it once per tick. */
    public void recomputeActive()
    {
        for (NetworkNode node : nodes.values())
        {
            if (node.isNetworkActive())
            {
                active = true;
                return;
            }
        }
        active = false;
    }

    /**
     * Stage 2 network tick: first move fluid along every edge (so the player's
     * pipe layout drives the flow), then tick the nodes.
     */
    public void tick(Level level)
    {
        long start = System.nanoTime();
        try
        {
            flow();
        }
        catch (RuntimeException e)
        {
            com.chemical.ChemicalMod.LOGGER.error("Network flow at {} threw", seed, e);
        }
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

    /** Equalises fluid between adjacent node buffers (mass-conserving). */
    private void flow()
    {
        // P3.3-MC: a committed flowsheet network is transported by the device
        // models instead of the legacy buffer equalisation
        if (flowsheetManaged) return;
        for (NetworkEdge edge : edges)
        {
            NetworkNode a = nodes.get(edge.a());
            NetworkNode b = nodes.get(edge.b());
            if (a == null || b == null) continue;
            IChemicalContainer ca = a.flowContainer();
            IChemicalContainer cb = b.flowContainer();
            if (ca == null || cb == null) continue;
            // a jacket is a cooling-loop boundary, not a buffer that equalises with
            // its neighbours: its water-only exchange is handled by flowJackets()
            if (a.kind() == NodeKind.JACKET || b.kind() == NodeKind.JACKET) continue;

            boolean pipeA = a.kind() == NodeKind.PIPE;
            boolean pipeB = b.kind() == NodeKind.PIPE;
            boolean pumpA = a.kind() == NodeKind.PUMP;
            boolean pumpB = b.kind() == NodeKind.PUMP;
            if (pipeA && pipeB)
                FluidTransport.equalizeLiquid(ca, cb, FLOW_LIQUID_ML, scratch);
            else if (pipeA && pumpB)
                pumpEdge(b, ca, pumpBudget(b));
            else if (pipeB && pumpA)
                pumpEdge(a, cb, pumpBudget(a));
            else if (pumpA && pumpB)
                FluidTransport.equalizeLiquid(ca, cb, FLOW_LIQUID_ML, scratch);
            else if (pumpA && b.kind() == NodeKind.VESSEL)
                pumpEdge(a, cb, pumpBudget(a));
            else if (pumpB && a.kind() == NodeKind.VESSEL)
                pumpEdge(b, ca, pumpBudget(b));
            else if (pipeA)
                // a pipe pushes into an adjacent vessel (no vessel -> pipe branch:
                // emptying a vessel is the pump's job)
                FluidTransport.transferLiquid(ca, cb, FLOW_LIQUID_ML, scratch);
            else if (pipeB)
                FluidTransport.transferLiquid(cb, ca, FLOW_LIQUID_ML, scratch);
            FluidTransport.equalizeGas(ca, cb, FLOW_GAS_GRAMS, scratch);
        }
        if (!jackets.isEmpty()) flowJackets();
    }

    /**
     * Pump <-> pipe/vessel: below 40 % of its working volume the pump takes
     * liquid in, above it the pump pushes out. The hysteresis is what makes a
     * single pump circulate fluid around a closed cooling loop; the player's
     * EXTRACT/INSERT mode governs the direct transfer to an adjacent vessel
     * (see {@code PumpBlockEntity#tick}).
     */
    private static void pumpEdge(NetworkNode pumpNode, IChemicalContainer other, double budget)
    {
        IChemicalContainer pump = pumpNode.flowContainer();
        if (pump == null || other == null) return;
        double reference = pumpNode instanceof com.chemical.blockentity.PumpBlockEntity pumpBe
                ? pumpBe.workingVolumeMl()
                : Math.max(1.0, pump.getCapacity());
        double fill = pump.getTotalVolume() / reference;
        if (fill < 0.4)
            FluidTransport.transferLiquid(other, pump, budget);
        else
            FluidTransport.transferLiquid(pump, other, budget);
    }

    /** Jackets exchange coolant with pipes and pumps only - never with vessels or jackets. */
    private static boolean isCoolantNeighbour(NetworkNode node)
    {
        if (node == null) return false;
        NodeKind kind = node.kind();
        return kind == NodeKind.PIPE || kind == NodeKind.PUMP;
    }

    /**
     * Moves up to {@code maxMl} of water and nothing else (mass-conserving:
     * whatever does not fit in the target is returned to the source). Returns
     * the millilitres actually moved.
     */
    private static double transferWater(IChemicalContainer from, IChemicalContainer to, double maxMl)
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
     * Through-flow heat exchanger. A jacket first takes its working charge from
     * a connected pipe/pump (so it can actually hold coolant and cool), and only
     * once it is full does the same volume leave through another connected
     * pipe/pump. The vessel the jacket sits on is never part of the coolant
     * loop, so its process liquid can never be pumped through the jacket.
     */
    private void flowJackets()
    {
        for (NetworkNode jacket : jackets)
        {
            IChemicalContainer jacketContainer = jacket.flowContainer();
            if (jacketContainer == null) continue;
            List<NetworkNode> neighbours = coolantNeighbours.get(jacket.getNodePos());
            if (neighbours == null || neighbours.isEmpty()) continue;
            NetworkNode inlet = null;
            for (NetworkNode neighbour : neighbours)
            {
                IChemicalContainer container = neighbour.flowContainer();
                if (container != null && container.getMass(WATER) > 1e-6)
                {
                    inlet = neighbour;
                    break;
                }
            }
            if (inlet == null) continue;
            IChemicalContainer inletContainer = inlet == null ? null : inlet.flowContainer();
            double before = jacketContainer.getMass(WATER);
            double inletTemp = jacketContainer.getTemperature();
            double moved = 0;
            if (inletContainer != null)
            {
                inletTemp = inletContainer.getTemperature();
                moved = transferWater(inletContainer, jacketContainer, FLOW_LIQUID_ML);
            }
            double total = before + moved;
            if (moved > 1e-9)
            {
                // one mass-weighted blend of the coolant (not a fixed 70/30 guess)
                if (total > 1e-9 && before > 1e-9)
                    jacketContainer.setTemperature(
                            (jacketContainer.getTemperature() * before + inletTemp * moved) / total);
                else if (total > 1e-9)
                    jacketContainer.setTemperature(inletTemp);
                if (jacket instanceof com.chemical.blockentity.CoolingJacketBlockEntity be)
                    be.noteInflow(moved);
            }
            // a jacket only spills water once it holds a working charge, and it
            // may also prime an empty loop through its outlet
            if (jacketContainer.getTotalVolume() < JACKET_MIN_CHARGE_ML) continue;
            NetworkNode outlet = null;
            for (NetworkNode neighbour : neighbours)
            {
                if (neighbour == inlet) continue;
                IChemicalContainer container = neighbour.flowContainer();
                if (container != null && container.getFreeVolume() > 1e-6)
                {
                    outlet = neighbour;
                    break;
                }
            }
            if (outlet == null) continue;
            IChemicalContainer outletContainer = outlet.flowContainer();
            if (outletContainer == null) continue;
            double outletBefore = Math.max(0.0, outletContainer.getMass(WATER));
            double jacketTemp = jacketContainer.getTemperature();
            // through-flow moves what just came in; when the loop is still empty
            // the jacket also pushes its charge out to prime it
            double budget = Math.max(moved, FLOW_LIQUID_ML);
            double out = transferWater(jacketContainer, outletContainer, budget);
            if (out > 1e-9)
            {
                double outletTotal = outletBefore + out;
                if (outletTotal > 1e-9 && outletBefore > 1e-9)
                    outletContainer.setTemperature(
                            (outletContainer.getTemperature() * outletBefore
                                    + jacketTemp * out) / outletTotal);
                else if (outletTotal > 1e-9)
                    outletContainer.setTemperature(jacketTemp);
            }
        }
    }

    public void notifyTopologyChanged()
    {
        for (NetworkNode node : nodes.values())
            node.onTopologyChanged();
    }

    /** Switches hydraulic ownership to the P3.3 flowsheet scheduler. */
    public void setFlowsheetManaged(boolean managed)
    {
        flowsheetManaged = managed;
    }

    public boolean isFlowsheetManaged()
    {
        return flowsheetManaged;
    }

    public boolean contains(BlockPos pos)
    {
        if (nodes.containsKey(pos)) return true;
        for (NetworkEdge edge : edges)
            if (edge.touches(pos)) return true;
        return false;
    }

    /** Node positions, for re-validation / debug output. */
    public Collection<BlockPos> nodePositions()
    {
        return Collections.unmodifiableSet(nodes.keySet());
    }

    /** True when both networks share at least one node (stale overlapping copy). */
    public boolean overlaps(ApparatusNetwork other)
    {
        if (other == null) return false;
        for (BlockPos pos : nodes.keySet())
            if (other.nodes.containsKey(pos)) return true;
        return false;
    }

    public boolean sameNodes(ApparatusNetwork other)
    {
        return nodes.keySet().equals(other.nodes.keySet());
    }

    /**
     * True when at least one recorded node lives in an unloaded chunk. Such a
     * network is skipped by the legacy flow pass instead of being ticked against
     * stale block entities, and no chunk is force-loaded to tick it.
     */
    public boolean hasUnloadedNodes(Level level)
    {
        for (BlockPos pos : nodes.keySet())
            if (!level.isLoaded(pos)) return true;
        return false;
    }

    /** True while every recorded node still exists and is still a network node.
     * A node whose chunk is not loaded is skipped instead of looked up: a
     * {@code getBlockEntity} call would force-load the chunk, which breaks the
     * P3.3 rule that an unloaded device merely pauses a network.
     */
    public boolean stillValid(Level level)
    {
        for (BlockPos pos : nodes.keySet())
        {
            if (!level.isLoaded(pos)) continue;
            if (!(level.getBlockEntity(pos) instanceof NetworkNode node) || !node.getNodePos().equals(pos))
                return false;
        }
        return true;
    }

    @Override
    public String toString()
    {
        return "network@" + seed.toShortString() + "[" + nodes.size() + " nodes, " + edges.size() + " edges]";
    }
}
