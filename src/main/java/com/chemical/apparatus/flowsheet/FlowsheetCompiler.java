package com.chemical.apparatus.flowsheet;

import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.apparatus.network.NetworkEdge;
import com.chemical.apparatus.network.NetworkNode;
import com.chemical.apparatus.network.NodeKind;
import com.chemical.block.PumpBlock;
import com.chemical.blockentity.CoolingJacketBlockEntity;
import com.chemical.blockentity.PipeBlockEntity;
import com.chemical.blockentity.PumpBlockEntity;
import com.chemical.blockentity.VesselBlockEntity;
import com.chemical.container.IChemicalContainer;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.PortDirection;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.PortGraphBuilder;
import com.chemical.core.stream.impl.ArrayInventory;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Compiles a live {@link ApparatusNetwork} (vessels, pipes, pumps and jackets
 * connected through mating ports) into a P3 {@link CompiledFlowsheet}.
 *
 * <p>The world graph is undirected; a sequential flowsheet needs an acyclic
 * direction. The compiler therefore builds a deterministic total order over the
 * nodes and orients every edge from the lower to the higher node:</p>
 * <ol>
 *   <li>every pump owns one subtree: its intake face (the face it faces, else
 *       its first vessel neighbour) and everything behind it are the
 *       <em>suction</em> side, every other neighbour is the <em>delivery</em>
 *       side;</li>
 *   <li>suction nodes are ordered far-to-near, pumps in the middle and delivery
 *       nodes near-to-far, so flow runs suction -&gt; pump -&gt; delivery;</li>
 *   <li>a total ordering (pump index, side, distance, position) can never
 *       produce a directed cycle.</li>
 * </ol>
 *
 * <p>Edges that touch a pump are oriented by the pump's physical face instead
 * of the total order: the chosen intake neighbour flows <em>into</em> the pump
 * and every other neighbour is a discharge. A recycle return line therefore
 * closes a directed loop through the feed tank; that single back edge is
 * converged by the solver's Wegstein recycle loop. A pump never claims the
 * inlet subtree of another pump, so a two-pump plant keeps one deterministic
 * direction.</p>
 *
 * <p>All topology problems are returned as {@link Diagnostic}s; the compiler
 * never throws for a bad world graph.</p>
 */
public final class FlowsheetCompiler
{
    /** Port capacity is not used by the simplified hydraulics (mL/s). */
    private static final double PORT_CAPACITY = 10_000.0;

    private FlowsheetCompiler()
    {
    }

    /** Compiled graph plus the world devices that own the holdups. */
    public record CompileResult(CompiledFlowsheet flowsheet,
                                List<WorldFlowDevice> devices,
                                List<Diagnostic> diagnostics,
                                CompileStats stats)
    {
        public CompileResult
        {
            devices = List.copyOf(devices);
            diagnostics = List.copyOf(diagnostics);
        }

        public boolean valid()
        {
            return flowsheet != null;
        }
    }

    /** Small counters shown by the command and asserted by the self-test. */
    public record CompileStats(int nodes, int pipes, int pumps, int vessels, int jackets, int edges)
    {
    }

    /**
     * Compiles {@code network}.
     *
     * @param holdups reusable per-device inventories (the caller keeps them
     *                across recompiles so a paused network does not lose its
     *                last known holdup)
     */
    public static CompileResult compile(Level level, ApparatusNetwork network, Map<String, ArrayInventory> holdups)
    {
        List<Diagnostic> diagnostics = new ArrayList<>();
        if (level == null || network == null || network.nodeCount() == 0)
        {
            diagnostics.add(new Diagnostic("INVALID_TOPOLOGY", "no apparatus network to compile", null));
            return new CompileResult(null, List.of(), diagnostics, new CompileStats(0, 0, 0, 0, 0, 0));
        }

        Map<BlockPos, NetworkNode> nodes = new LinkedHashMap<>();
        for (NetworkNode node : network.nodes())
        {
            if (node == null || node.getNodePos() == null) continue;
            if (!level.isLoaded(node.getNodePos()))
            {
                diagnostics.add(new Diagnostic("UNLOADED_DEVICE",
                        "device at " + node.getNodePos().toShortString() + " is in an unloaded chunk",
                        node.getNodePos().toShortString()));
                continue;
            }
            nodes.put(node.getNodePos(), node);
        }
        if (!diagnostics.isEmpty())
        {
            return new CompileResult(null, List.of(), diagnostics, stats(nodes, 0));
        }

        Map<BlockPos, List<NetworkEdge>> incident = new LinkedHashMap<>();
        for (BlockPos pos : nodes.keySet()) incident.put(pos, new ArrayList<>(4));
        Set<String> physicalEdges = new java.util.HashSet<>();
        for (NetworkEdge edge : network.edges())
        {
            if (!nodes.containsKey(edge.a()) || !nodes.containsKey(edge.b()))
            {
                diagnostics.add(new Diagnostic("UNKNOWN_DEVICE",
                        "edge " + edge.a().toShortString() + " - " + edge.b().toShortString()
                                + " references a block that is not part of the network", null));
                continue;
            }
            // the apparatus scanner may record one physical adjacency twice (the
            // pipe flag is direction dependent); the flowsheet wants one edge
            if (!physicalEdges.add(edge.a().asLong() + ":" + edge.b().asLong())) continue;
            incident.get(edge.a()).add(edge);
            incident.get(edge.b()).add(edge);
        }
        if (!diagnostics.isEmpty())
        {
            return new CompileResult(null, List.of(), diagnostics, stats(nodes, 0));
        }

        Map<BlockPos, BlockPos> intakes = pumpIntakes(level, nodes, incident);
        Map<BlockPos, OrientationKey> keys = orient(level, nodes, incident, intakes);

        // one device per node, with the ports its oriented edges use
        Map<BlockPos, DeviceBuild> builds = new LinkedHashMap<>();
        for (BlockPos pos : nodes.keySet()) builds.put(pos, new DeviceBuild(pos, nodes.get(pos).kind()));
        List<PortEdge> edges = new ArrayList<>();
        for (NetworkEdge edge : network.edges())
        {
            if (!physicalEdges.contains(edge.a().asLong() + ":" + edge.b().asLong())) continue;
            physicalEdges.remove(edge.a().asLong() + ":" + edge.b().asLong());
            BlockPos a = edge.a();
            BlockPos b = edge.b();
            OrientationKey keyA = keys.get(a);
            OrientationKey keyB = keys.get(b);
            if (keyA == null || keyB == null)
            {
                diagnostics.add(new Diagnostic("TOPO_ORIENTATION",
                        "edge " + a.toShortString() + " - " + b.toShortString()
                                + " could not be oriented", null));
                continue;
            }
            BlockPos from;
            BlockPos to;
            BlockPos intakeA = intakes.get(a);
            BlockPos intakeB = intakes.get(b);
            if (intakeA != null)
            {
                // the physical pump direction always wins: suction into the
                // pump, discharge away from it. This is what lets a recycle
                // return line close a loop against the sequential order.
                if (intakeA.equals(b))
                {
                    from = b;
                    to = a;
                }
                else
                {
                    from = a;
                    to = b;
                }
            }
            else if (intakeB != null)
            {
                if (intakeB.equals(a))
                {
                    from = a;
                    to = b;
                }
                else
                {
                    from = b;
                    to = a;
                }
            }
            else
            {
                int comparison = keyA.compareTo(keyB);
                if (comparison == 0)
                {
                    diagnostics.add(new Diagnostic("TOPO_CONFLICT",
                            "edge " + a.toShortString() + " - " + b.toShortString()
                                    + " has no deterministic direction", null));
                    continue;
                }
                from = comparison < 0 ? a : b;
                to = comparison < 0 ? b : a;
            }
            Direction fromFace = faceOf(edge, from);
            Direction toFace = faceOf(edge, to);
            NetworkNode fromNode = nodes.get(from);
            NetworkNode toNode = nodes.get(to);
            // V9-a: a semantic port may declare its flow direction. The physical
            // edge direction (pump face first, sorted order otherwise) must
            // agree: the from endpoint is OUT, the to endpoint is IN.
            String direction = FlowsheetPortRules.directionViolation(fromNode, fromFace, PortDirection.OUT);
            if (direction == null)
                direction = FlowsheetPortRules.directionViolation(toNode, toFace, PortDirection.IN);
            if (direction != null)
            {
                diagnostics.add(new Diagnostic("PORT_DIRECTION_MISMATCH", direction, null));
                continue;
            }
            // V9-a: semantic port name for devices that implement
            // FlowsheetPortNaming; every other device keeps the face name.
            String fromPort = FlowsheetPortRules.portName(fromNode, fromFace);
            String toPort = FlowsheetPortRules.portName(toNode, toFace);
            String fromId = deviceId(fromNode.kind(), from);
            String toId = deviceId(toNode.kind(), to);
            PortEdge oriented = new PortEdge(fromId + "->" + toId, fromId, fromPort, toId, toPort);
            edges.add(oriented);
            builds.get(from).out.put(fromPort, oriented);
            builds.get(to).in.put(toPort, oriented);
        }
        if (!diagnostics.isEmpty())
        {
            return new CompileResult(null, List.of(), diagnostics, stats(nodes, edges.size()));
        }

        // one shared target context per compiled plant: the reactors report the
        // reaction they run and the separation units read the product from it
        MetricSpec.Context targets = new MetricSpec.Context();
        PortGraphBuilder builder = new PortGraphBuilder();
        List<WorldFlowDevice> devices = new ArrayList<>(builds.size());
        for (DeviceBuild build : builds.values())
        {
            List<PortSpec> ports = new ArrayList<>(build.in.size() + build.out.size());
            for (String port : build.in.keySet())
                ports.add(new PortSpec(port, PortType.LIQUID, PortDirection.IN, PORT_CAPACITY, false));
            for (String port : build.out.keySet())
                ports.add(new PortSpec(port, PortType.LIQUID, PortDirection.OUT, PORT_CAPACITY, false));
            WorldFlowDevice device = createDevice(level, build, ports, holdups, diagnostics, targets);
            if (device == null) continue;
            devices.add(device);
            builder.addDevice(device);
        }
        if (!diagnostics.isEmpty())
        {
            return new CompileResult(null, devices, diagnostics, stats(nodes, edges.size()));
        }
        for (PortEdge edge : edges) builder.connect(edge);

        PortGraphBuilder.BuildResult build = builder.build();
        if (!build.valid())
        {
            return new CompileResult(null, devices, build.diagnostics(), stats(nodes, edges.size()));
        }
        return new CompileResult(build.requireFlowsheet(), devices, List.of(), stats(nodes, edges.size()));
    }

    // ------------------------------------------------------------ devices ----

    private static WorldFlowDevice createDevice(Level level,
                                                DeviceBuild build,
                                                List<PortSpec> ports,
                                                Map<String, ArrayInventory> holdups,
                                                List<Diagnostic> diagnostics,
                                                MetricSpec.Context targets)
    {
        BlockEntity blockEntity = level.getBlockEntity(build.pos);
        String id = deviceId(build.kind, build.pos);
        IChemicalContainer container;
        PumpBlockEntity pump = null;
        ProcessUnit processUnit = null;
        try
        {
            switch (build.kind)
            {
                case VESSEL ->
                {
                    if (blockEntity instanceof com.chemical.blockentity.ContinuousProcessBlockEntity process)
                    {
                        // P3.4: a continuous process block is a vessel-like node
                        // whose core unit operation replaces the generic storage
                        // behaviour
                        container = process.getContainer();
                        processUnit = ProcessUnits.create(process, targets);
                    }
                    else if (blockEntity instanceof VesselBlockEntity vessel)
                    {
                        container = vessel.getContainer();
                    }
                    else
                    {
                        diagnostics.add(new Diagnostic("WRONG_BLOCK_ENTITY",
                                "vessel at " + build.pos.toShortString() + " has no vessel block entity",
                                id));
                        return null;
                    }
                }
                case PUMP ->
                {
                    if (!(blockEntity instanceof PumpBlockEntity pumpBlock))
                    {
                        diagnostics.add(new Diagnostic("WRONG_BLOCK_ENTITY",
                                "pump at " + build.pos.toShortString() + " has no pump block entity", id));
                        return null;
                    }
                    container = pumpBlock.getTank();
                    pump = pumpBlock;
                }
                case PIPE ->
                {
                    if (!(blockEntity instanceof PipeBlockEntity pipe))
                    {
                        diagnostics.add(new Diagnostic("WRONG_BLOCK_ENTITY",
                                "pipe at " + build.pos.toShortString() + " has no pipe block entity", id));
                        return null;
                    }
                    container = pipe.getBuffer();
                }
                case JACKET ->
                {
                    if (!(blockEntity instanceof CoolingJacketBlockEntity jacket))
                    {
                        diagnostics.add(new Diagnostic("WRONG_BLOCK_ENTITY",
                                "jacket at " + build.pos.toShortString() + " has no jacket block entity", id));
                        return null;
                    }
                    container = jacket.getCoolant();
                }
                default ->
                {
                    diagnostics.add(new Diagnostic("UNSUPPORTED_DEVICE",
                            "device kind " + build.kind + " at " + build.pos.toShortString()
                                    + " has no flowsheet adapter", id));
                    return null;
                }
            }
        }
        catch (RuntimeException exception)
        {
            diagnostics.add(new Diagnostic("DEVICE_ACCESS_FAILED",
                    "could not access device '" + id + "': " + exception.getMessage(), id));
            return null;
        }
        ArrayInventory holder = holdups.computeIfAbsent(id, key -> new ArrayInventory());
        BlockEntity changedEntity = blockEntity;
        Runnable changed = changedEntity == null ? () -> { } : () ->
        {
            changedEntity.setChanged();
            if (changedEntity instanceof VesselBlockEntity vessel) vessel.requestSync();
        };
        return new WorldFlowDevice(id, build.pos, build.kind, ports, build.in, build.out,
                holder, container, blockEntity, pump, changed, processUnit);
    }

    private static String deviceId(NodeKind kind, BlockPos pos)
    {
        return kind.label() + "@" + pos.getX() + "," + pos.getY() + "," + pos.getZ();
    }

    /** The face of {@code pos} on which {@code edge} attaches. */
    private static Direction faceOf(NetworkEdge edge, BlockPos pos)
    {
        return edge.a().equals(pos) ? edge.dir() : edge.dir().getOpposite();
    }

    private static CompileStats stats(Map<BlockPos, NetworkNode> nodes, int edges)
    {
        int pipes = 0;
        int pumps = 0;
        int vessels = 0;
        int jackets = 0;
        for (NetworkNode node : nodes.values())
        {
            switch (node.kind())
            {
                case PIPE -> pipes++;
                case PUMP -> pumps++;
                case VESSEL -> vessels++;
                case JACKET -> jackets++;
            }
        }
        return new CompileStats(nodes.size(), pipes, pumps, vessels, jackets, edges);
    }

    // -------------------------------------------------------- orientation ----

    /** Total order of the nodes; an edge always runs from the smaller key. */
    private record OrientationKey(int pumpIndex, int sideRank, int distanceOrder, int x, int y, int z)
            implements Comparable<OrientationKey>
    {
        @Override
        public int compareTo(OrientationKey other)
        {
            int result = Integer.compare(pumpIndex, other.pumpIndex);
            if (result != 0) return result;
            result = Integer.compare(sideRank, other.sideRank);
            if (result != 0) return result;
            result = Integer.compare(distanceOrder, other.distanceOrder);
            if (result != 0) return result;
            result = Integer.compare(x, other.x);
            if (result != 0) return result;
            result = Integer.compare(y, other.y);
            if (result != 0) return result;
            return Integer.compare(z, other.z);
        }
    }

    private static final int SIDE_SUCTION = 0;
    private static final int SIDE_PUMP = 1;
    private static final int SIDE_DELIVERY = 2;

    /**
     * Intake neighbour of every pump, computed once and shared by the key
     * order and the final edge orientation.
     */
    private static Map<BlockPos, BlockPos> pumpIntakes(Level level,
                                                       Map<BlockPos, NetworkNode> nodes,
                                                       Map<BlockPos, List<NetworkEdge>> incident)
    {
        Map<BlockPos, BlockPos> intakes = new LinkedHashMap<>();
        for (Map.Entry<BlockPos, NetworkNode> entry : nodes.entrySet())
        {
            if (entry.getValue().kind() != NodeKind.PUMP) continue;
            LinkedHashSet<BlockPos> unique = new LinkedHashSet<>();
            for (NetworkEdge edge : incident.getOrDefault(entry.getKey(), List.of()))
                unique.add(edge.a().equals(entry.getKey()) ? edge.b() : edge.a());
            List<BlockPos> neighbours = new ArrayList<>(unique);
            neighbours.sort(Comparator.naturalOrder());
            if (!neighbours.isEmpty())
                intakes.put(entry.getKey(), chooseIntake(level, entry.getKey(), neighbours, nodes));
        }
        return intakes;
    }

    private static boolean isOtherPump(Map<BlockPos, NetworkNode> nodes, BlockPos pos, BlockPos current)
    {
        if (pos.equals(current)) return false;
        NetworkNode node = nodes.get(pos);
        return node != null && node.kind() == NodeKind.PUMP;
    }

    private static Map<BlockPos, OrientationKey> orient(Level level,
                                                        Map<BlockPos, NetworkNode> nodes,
                                                        Map<BlockPos, List<NetworkEdge>> incident,
                                                        Map<BlockPos, BlockPos> intakes)
    {
        Map<BlockPos, List<BlockPos>> adjacency = new LinkedHashMap<>();
        for (BlockPos pos : nodes.keySet()) adjacency.put(pos, new ArrayList<>(4));
        for (List<NetworkEdge> edges : incident.values())
        {
            for (NetworkEdge edge : edges)
            {
                adjacency.get(edge.a()).add(edge.b());
                adjacency.get(edge.b()).add(edge.a());
            }
        }
        for (List<BlockPos> neighbours : adjacency.values())
            neighbours.sort(Comparator.naturalOrder());

        List<BlockPos> pumps = new ArrayList<>();
        for (Map.Entry<BlockPos, NetworkNode> entry : nodes.entrySet())
        {
            if (entry.getValue().kind() == NodeKind.PUMP) pumps.add(entry.getKey());
        }
        pumps.sort(Comparator.naturalOrder());

        Map<BlockPos, OrientationKey> keys = new LinkedHashMap<>();
        for (int pumpIndex = 0; pumpIndex < pumps.size(); pumpIndex++)
        {
            BlockPos pumpPos = pumps.get(pumpIndex);
            keys.put(pumpPos, key(pumpIndex, SIDE_PUMP, 0, pumpPos));
            List<BlockPos> neighbours = adjacency.getOrDefault(pumpPos, List.of());
            if (neighbours.isEmpty()) continue;

            BlockPos intake = intakes.get(pumpPos);
            ArrayDeque<BfsEntry> queue = new ArrayDeque<>();
            for (BlockPos neighbour : neighbours)
            {
                if (keys.containsKey(neighbour)) continue;
                // another pump owns its own inlet subtree: never claim or expand
                // through it from a different pump's side
                if (isOtherPump(nodes, neighbour, pumpPos)) continue;
                int side = neighbour.equals(intake) ? SIDE_SUCTION : SIDE_DELIVERY;
                queue.addLast(new BfsEntry(neighbour, side, 1));
            }
            while (!queue.isEmpty())
            {
                BfsEntry current = queue.pollFirst();
                if (keys.containsKey(current.pos)) continue;
                if (isOtherPump(nodes, current.pos, pumpPos)) continue;
                int order = current.side == SIDE_SUCTION ? -current.depth : current.depth;
                keys.put(current.pos, key(pumpIndex, current.side, order, current.pos));
                for (BlockPos neighbour : adjacency.getOrDefault(current.pos, List.of()))
                {
                    if (keys.containsKey(neighbour)) continue;
                    queue.addLast(new BfsEntry(neighbour, current.side, current.depth + 1));
                }
            }
        }

        // components without a pump still get a stable order (and therefore a
        // DAG); with no driver their design flows stay zero
        int idleGroup = pumps.size();
        List<BlockPos> remaining = new ArrayList<>();
        for (BlockPos pos : nodes.keySet())
        {
            if (!keys.containsKey(pos)) remaining.add(pos);
        }
        remaining.sort(Comparator.naturalOrder());
        for (BlockPos seed : remaining)
        {
            if (keys.containsKey(seed)) continue;
            ArrayDeque<BfsEntry> queue = new ArrayDeque<>();
            queue.addLast(new BfsEntry(seed, SIDE_SUCTION, 0));
            while (!queue.isEmpty())
            {
                BfsEntry current = queue.pollFirst();
                if (keys.containsKey(current.pos)) continue;
                keys.put(current.pos, key(idleGroup, SIDE_SUCTION, current.depth, current.pos));
                for (BlockPos neighbour : adjacency.getOrDefault(current.pos, List.of()))
                {
                    if (keys.containsKey(neighbour)) continue;
                    queue.addLast(new BfsEntry(neighbour, SIDE_SUCTION, current.depth + 1));
                }
            }
        }
        return keys;
    }

    private static OrientationKey key(int pumpIndex, int side, int order, BlockPos pos)
    {
        return new OrientationKey(pumpIndex, side, order, pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * The pump's intake neighbour: the block it faces, else its first vessel
     * neighbour, else its first neighbour. Every other neighbour is discharge.
     */
    private static BlockPos chooseIntake(Level level,
                                         BlockPos pumpPos,
                                         List<BlockPos> neighbours,
                                         Map<BlockPos, NetworkNode> nodes)
    {
        BlockState state = level.getBlockState(pumpPos);
        if (state.getBlock() instanceof PumpBlock)
        {
            Direction facing = state.getValue(PumpBlock.FACING);
            BlockPos faced = pumpPos.relative(facing);
            if (neighbours.contains(faced)) return faced;
        }
        for (BlockPos neighbour : neighbours)
        {
            NetworkNode node = nodes.get(neighbour);
            if (node != null && node.kind() == NodeKind.VESSEL) return neighbour;
        }
        return neighbours.get(0);
    }

    private record BfsEntry(BlockPos pos, int side, int depth)
    {
    }

    private record DeviceBuild(BlockPos pos, NodeKind kind,
                               Map<String, PortEdge> in,
                               Map<String, PortEdge> out)
    {
        private DeviceBuild(BlockPos pos, NodeKind kind)
        {
            this(pos, kind, new LinkedHashMap<>(), new LinkedHashMap<>());
        }
    }
}
