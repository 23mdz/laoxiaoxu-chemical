package com.chemical.apparatus.flowsheet;

import com.chemical.ChemicalMod;
import com.chemical.apparatus.network.ApparatusNetwork;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.flowsheet.impl.CompiledFlowsheet;
import com.chemical.core.flowsheet.impl.SequentialSolver;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.SimpleStreamTable;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One compiled world network under the flowsheet scheduler.
 *
 * <p>The run owns the compiled {@link CompiledFlowsheet}, the world device
 * adapters, the per-device mol holdups (kept across recompiles), and the fixed
 * step accumulator. A step is exactly {@link FlowsheetScheduler#FIXED_STEP_SECONDS}
 * long no matter how late the server ticks arrived: simulation time is advanced
 * only by completed game ticks, never by wall-clock time, so a lagging server
 * cannot change a result.</p>
 */
public final class FlowsheetRun
{
    /** Upper bound of numerical sub-intervals inside one fixed 0.5 s step. */
    private static final int MAX_INNER_SUBSTEPS = 16;
    /** Target fill of the tightest device per numeric substep (safety margin). */
    private static final double INNER_CAPACITY_MARGIN = 0.8;
    /**
     * Player-visible diagnostic when the planned flow cannot be absorbed by a
     * downstream container: the step is skipped instead of failing the plant or
     * dropping the excess material (P3.9-9).
     */
    public static final String CODE_OUTLET_CAPACITY_FULL = "OUTLET_CAPACITY_FULL";

    private final Map<String, ArrayInventory> holdups = new LinkedHashMap<>();
    private String anchor = "";
    private Set<BlockPos> positions = Set.of();

    private ApparatusNetwork network;
    private CompiledFlowsheet flowsheet;
    private List<WorldFlowDevice> devices = List.of();
    private List<Diagnostic> compileDiagnostics = List.of();
    private FlowsheetCompiler.CompileStats stats = new FlowsheetCompiler.CompileStats(0, 0, 0, 0, 0, 0);
    private String compiledNetworkSignature = "";

    private SolveStatus status = SolveStatus.PAUSED_UNLOADED;
    private SolveReport report = unsolvedReport();
    private List<Diagnostic> stepDiagnostics = List.of();
    private boolean commitMode;
    private boolean paused;
    private boolean topologyRestored;
    private String pausedReason = "";
    private List<BlockPos> missingDevices = List.of();
    private int accumulator;
    private int stepCount;
    private double simulatedSeconds;
    private long lastSolveNanos;
    private String parameterSignature = "";
    private Map<String, Double> designFlows = Map.of();
    private boolean capacityBlocked;
    private boolean dormantSolved;
    private int invalidCompileTicks;
    private boolean recompileRequested;

    FlowsheetRun()
    {
    }

    // ------------------------------------------------------------- binding ----

    boolean overlaps(Collection<BlockPos> candidate)
    {
        for (BlockPos pos : candidate)
        {
            if (positions.contains(pos)) return true;
        }
        return false;
    }

    boolean overlaps(ApparatusNetwork candidate)
    {
        for (BlockPos pos : candidate.nodePositions())
        {
            if (positions.contains(pos)) return true;
        }
        return false;
    }

    /** Attaches the newest network object; true when a recompile is needed. */
    boolean bind(ApparatusNetwork candidate)
    {
        ApparatusNetwork previous = this.network;
        this.network = candidate;
        Set<BlockPos> next = new LinkedHashSet<>(candidate.nodePositions());
        // the network scheduler replaces the object on every rebuild, and the
        // rebuild may carry fresh block entities (chunk reload) even when the
        // node set did not change - always recompile in that case
        boolean changed = previous != candidate || !next.equals(positions);
        this.positions = Set.copyOf(next);
        if (anchor.isEmpty()) anchor = anchorOf(candidate);
        String signature = networkSignature(candidate);
        if (!signature.equals(compiledNetworkSignature)) changed = true;
        if (flowsheet == null) changed = true;
        recompileRequested |= changed;
        return changed;
    }

    private static String anchorOf(ApparatusNetwork network)
    {
        BlockPos seed = network.seed();
        return seed == null ? "network" : "network@" + seed.getX() + "," + seed.getY() + "," + seed.getZ();
    }

    void compile(Level level)
    {
        FlowsheetCompiler.CompileResult result = FlowsheetCompiler.compile(level, network, holdups);
        this.flowsheet = result.flowsheet();
        this.devices = result.devices();
        this.compileDiagnostics = result.diagnostics();
        this.stats = result.stats();
        this.compiledNetworkSignature = networkSignature(network);
        this.dormantSolved = false;
        this.topologyRestored = false;
        this.recompileRequested = false;
        if (result.valid())
        {
            this.status = SolveStatus.PAUSED_UNLOADED;
            this.report = unsolvedReport();
            this.parameterSignature = parameterSignature();
            // always (re)apply: a recompile may have moved a pump between runs,
            // and a pump that left a committed network must get its legacy
            // transport back
            applyCommitFlags();
        }
        else
        {
            this.status = SolveStatus.INVALID_TOPOLOGY;
            this.report = new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0, 0L, List.of(),
                    result.diagnostics());
            releaseCommitFlags();
        }
        this.accumulator = 0;
    }

    /** Called when the run is dropped: hands the network back to the legacy pass. */
    void release()
    {
        releaseCommitFlags();
    }

    private void releaseCommitFlags()
    {
        if (network != null && network.isFlowsheetManaged()) network.setFlowsheetManaged(false);
        for (WorldFlowDevice device : devices) device.setFlowsheetCommit(false);
    }

    private void applyCommitFlags()
    {
        if (network != null) network.setFlowsheetManaged(commitMode);
        for (WorldFlowDevice device : devices) device.setFlowsheetCommit(commitMode);
    }

    // ---------------------------------------------------------------- tick ----

    void tick(Level level, SequentialSolver solver)
    {
        if (commitMode && network != null && !network.isFlowsheetManaged())
            applyCommitFlags();
        if (flowsheet == null)
        {
            invalidCompileTicks++;
            return;
        }

        List<BlockPos> missing = missingDevices(level);
        if (!missing.isEmpty())
        {
            pause(missing);
            return;
        }
        if (paused)
        {
            resumeFromPause(level);
            if (flowsheet == null) return;
        }

        if (!network.active())
        {
            // idle sleep: an empty cold network costs nothing per tick
            accumulator = 0;
            return;
        }

        String signature = parameterSignature();
        if (!signature.equals(parameterSignature))
        {
            parameterSignature = signature;
            accumulator = FlowsheetScheduler.STEP_TICKS;
            stepDiagnostics = List.of(new Diagnostic("PARAMETERS_CHANGED",
                    "device parameters changed: re-solving at the next fixed step", null));
        }

        if (!hasPump() && !commitMode)
        {
            // no driver: compile once, report an empty converged state, sleep
            if (!dormantSolved)
            {
                dormantSolved = true;
                substep(solver);
            }
            accumulator = 0;
            return;
        }

        accumulator++;
        if (accumulator < FlowsheetScheduler.STEP_TICKS) return;
        int steps = 0;
        while (accumulator >= FlowsheetScheduler.STEP_TICKS
                && steps < FlowsheetScheduler.MAX_SUBSTEPS_PER_TICK)
        {
            substep(solver);
            accumulator -= FlowsheetScheduler.STEP_TICKS;
            steps++;
        }
        if (accumulator >= FlowsheetScheduler.STEP_TICKS)
        {
            accumulator = 0;
            stepDiagnostics = List.of(new Diagnostic("SIM_LAG_CLAMPED",
                    "simulation could not catch up; extra steps were dropped to keep the server stable", null));
        }
    }

    private List<BlockPos> missingDevices(Level level)
    {
        List<BlockPos> missing = null;
        for (BlockPos pos : positions)
        {
            if (level.isLoaded(pos)) continue;
            if (missing == null) missing = new ArrayList<>();
            missing.add(pos);
        }
        return missing == null ? List.of() : missing;
    }

    private void pause(List<BlockPos> missing)
    {
        if (paused && missing.equals(missingDevices)) return;
        paused = true;
        pausedReason = "chunk not loaded: " + missing.stream()
                .map(BlockPos::toShortString)
                .reduce((a, b) -> a + ", " + b).orElse("?");
        missingDevices = List.copyOf(missing);
        status = SolveStatus.PAUSED_UNLOADED;
        // the per-device holdups in this run are the persisted Holdup: nothing
        // touches an unloaded chunk and the values survive until the resume
        report = new SolveReport(SolveStatus.PAUSED_UNLOADED, 0, 0.0, 0L,
                missing.stream().map(BlockPos::toShortString).toList(),
                List.of(new Diagnostic("PAUSED_UNLOADED",
                        "network paused: " + pausedReason + " (holdup kept, chunk not force-loaded)",
                        null)));
        stepDiagnostics = report.diagnostics();
        accumulator = 0;
    }

    /**
     * Forces the unloaded-pause state without actually unloading chunks. Used by
     * the headless self-test when the server-start thread cannot run the chunk
     * unload queue, and by diagnostics that want to inspect the resume path.
     */
    void forceUnloadPause()
    {
        pause(List.copyOf(positions));
    }

    private void resumeFromPause(Level level)
    {
        paused = false;
        missingDevices = List.of();
        boolean sameTopology = network != null
                && networkSignature(network).equals(compiledNetworkSignature);
        // always recompile: the chunk reload creates fresh block entities
        compile(level);
        topologyRestored = sameTopology && flowsheet != null;
        accumulator = FlowsheetScheduler.STEP_TICKS;
        if (topologyRestored)
        {
            stepDiagnostics = List.of(new Diagnostic("TOPOLOGY_RESTORED",
                    "chunks reloaded: topology verified and the network resumed", null));
        }
        else
        {
            stepDiagnostics = List.of(new Diagnostic("TOPOLOGY_CHANGED",
                    "chunks reloaded: the topology differs from the paused snapshot and was rebuilt", null));
        }
    }

    private void substep(SequentialSolver solver)
    {
        List<Diagnostic> diagnostics = new ArrayList<>();
        FlowPlanner.Plan plan = FlowPlanner.plan(devices);
        designFlows = plan.edgeFlowMlPerS();
        diagnostics.addAll(plan.diagnostics());

        // "necessary numerical substeps": a high pump speed moves several times
        // the holdup of a small pipe buffer per 0.5 s step. Split the fixed step
        // into deterministic equal sub-intervals so each one fits the tightest
        // device capacity instead of failing with CAPACITY_EXCEEDED.
        int innerSteps = plannedInnerSteps();
        if (innerSteps > 1)
        {
            diagnostics.add(new Diagnostic("SUBSTEPPED",
                    "0.5 s step split into " + innerSteps
                            + " numerical substeps for device holdup capacity", null));
        }
        double innerDt = FlowsheetScheduler.FIXED_STEP_SECONDS / innerSteps;
        capacityBlocked = false;
        boolean converged = true;
        for (int inner = 0; inner < innerSteps && converged; inner++)
        {
            try
            {
                for (WorldFlowDevice device : devices) device.beginStep();
                for (WorldFlowDevice device : devices)
                {
                    for (Map.Entry<String, PortEdge> entry : device.outputEdges().entrySet())
                    {
                        String edgeId = entry.getValue().edgeId();
                        solver.setParameter(device.id(),
                                WorldFlowDevice.DESIGN_FLOW_PARAMETER + entry.getKey(),
                                designFlows.getOrDefault(edgeId, 0.0));
                    }
                }
                SolveReport solved = solver.solve(flowsheet, innerDt);
                lastSolveNanos = (long) solved.elapsedNanos();
                report = solved;
                if (!solved.converged())
                {
                    boolean capacityFull = solved.diagnostics().stream()
                            .anyMatch(diagnostic -> "CAPACITY_EXCEEDED".equals(diagnostic.code()));
                    if (capacityFull)
                    {
                        // P3.9-9: the solver converts DeviceException into a
                        // DEVICE_FAILED report. A full downstream container is a
                        // controlled pause, not a plant failure: the failed
                        // sub-interval was never committed, so no material is
                        // dropped and the same run resumes when it is drained.
                        converged = false;
                        capacityBlocked = true;
                        status = SolveStatus.CONVERGED;
                        String deviceId = solved.failedDevices().isEmpty()
                                ? null : solved.failedDevices().get(0);
                        diagnostics.add(new Diagnostic(CODE_OUTLET_CAPACITY_FULL,
                                "outlet capacity full" + (deviceId == null ? "" : " at '" + deviceId + "'")
                                        + "; the network pauses and keeps its holdup (no material is dropped)",
                                deviceId));
                        report = new SolveReport(SolveStatus.CONVERGED, solved.iterations(), 0.0,
                                lastSolveNanos, solved.failedDevices(), List.copyOf(diagnostics));
                        break;
                    }
                    converged = false;
                    status = solved.status();
                    diagnostics.addAll(solved.diagnostics());
                    break;
                }
                if (commitMode)
                {
                    for (WorldFlowDevice device : devices) device.commit();
                }
            }
            catch (DeviceException exception)
            {
                if ("CAPACITY_EXCEEDED".equals(exception.diagnosticCode()))
                {
                    // P3.9-9: a downstream container is full. This is a controlled
                    // pause, not a plant failure: the failed sub-interval was never
                    // committed, so no material is dropped, and the same run
                    // resumes when the container is drained.
                    converged = false;
                    capacityBlocked = true;
                    status = SolveStatus.CONVERGED;
                    String deviceId = exception.deviceId();
                    diagnostics.add(new Diagnostic(CODE_OUTLET_CAPACITY_FULL,
                            "outlet capacity full" + (deviceId == null ? "" : " at '" + deviceId + "'")
                                    + "; the network pauses and keeps its holdup (no material is dropped)",
                            deviceId));
                    report = new SolveReport(SolveStatus.CONVERGED, stepCount, 0.0, lastSolveNanos,
                            deviceId == null ? List.of() : List.of(deviceId),
                            List.copyOf(diagnostics));
                    break;
                }
                converged = false;
                status = SolveStatus.DEVICE_FAILED;
                diagnostics.add(new Diagnostic(exception.diagnosticCode() == null
                        ? "DEVICE_ERROR" : exception.diagnosticCode(),
                        exception.getMessage(), exception.deviceId()));
                report = new SolveReport(SolveStatus.DEVICE_FAILED, 0, 0.0, lastSolveNanos,
                        exception.deviceId() == null ? List.of() : List.of(exception.deviceId()),
                        List.copyOf(diagnostics));
                break;
            }
            catch (RuntimeException exception)
            {
                converged = false;
                status = SolveStatus.DEVICE_FAILED;
                ChemicalMod.LOGGER.error("flowsheet device runtime error", exception);
                String message = exception.getClass().getSimpleName()
                        + (exception.getMessage() == null ? "" : ": " + exception.getMessage());
                diagnostics.add(new Diagnostic("DEVICE_RUNTIME_ERROR", message, null));
                report = new SolveReport(SolveStatus.DEVICE_FAILED, 0, 0.0, lastSolveNanos,
                        List.of(), List.copyOf(diagnostics));
                break;
            }
        }
        if (converged)
        {
            status = SolveStatus.CONVERGED;
            stepCount++;
            simulatedSeconds += FlowsheetScheduler.FIXED_STEP_SECONDS;
            FlowsheetScheduler.countStep();
        }
        stepDiagnostics = List.copyOf(diagnostics);
        if (status == SolveStatus.DEVICE_FAILED) accumulator = 0;
    }

    /**
     * How many numerical substeps the current design flows need so that no
     * device has to absorb more than its free holdup in one sub-interval. The
     * result depends only on the deterministic planner output and the world
     * holdup, so a fixed step stays reproducible.
     */
    private int plannedInnerSteps()
    {
        double worstRatio = 1.0;
        for (WorldFlowDevice device : devices)
        {
            if (device.container() == null || device.inputEdges().isEmpty()) continue;
            double incoming = 0.0;
            for (PortEdge edge : device.inputEdges().values())
            {
                incoming += designFlows.getOrDefault(edge.edgeId(), 0.0);
            }
            if (!(incoming > 0.0)) continue;
            double free = Math.max(1.0, device.container().getFreeVolume());
            double perStep = incoming * FlowsheetScheduler.FIXED_STEP_SECONDS;
            double ratio = perStep / free;
            if (ratio > worstRatio) worstRatio = ratio;
        }
        int steps = (int) Math.ceil(worstRatio / INNER_CAPACITY_MARGIN);
        return Math.max(1, Math.min(MAX_INNER_SUBSTEPS, steps));
    }

    // ------------------------------------------------------------ controls ----

    boolean needsCompile()
    {
        if (recompileRequested) return true;
        if (network == null) return true;
        if (flowsheet == null) return invalidCompileTicks % 20 == 0;
        return !networkSignature(network).equals(compiledNetworkSignature);
    }

    boolean setCommitMode(Level level, boolean enabled)
    {
        commitMode = enabled;
        accumulator = FlowsheetScheduler.STEP_TICKS;
        if (!enabled)
        {
            releaseCommitFlags();
        }
        else if (flowsheet != null)
        {
            applyCommitFlags();
        }
        if (enabled && flowsheet == null && network != null)
        {
            compile(level);
        }
        return true;
    }

    public boolean commitMode()
    {
        return commitMode;
    }

    public boolean paused()
    {
        return paused;
    }

    public boolean topologyRestored()
    {
        return topologyRestored;
    }

    public String pausedReason()
    {
        return pausedReason;
    }

    public List<BlockPos> missingDevices()
    {
        return missingDevices;
    }

    // -------------------------------------------------------------- access ----

    public String anchor()
    {
        return anchor;
    }

    public Set<BlockPos> positions()
    {
        return positions;
    }

    public ApparatusNetwork network()
    {
        return network;
    }

    public CompiledFlowsheet flowsheet()
    {
        return flowsheet;
    }

    public List<WorldFlowDevice> devices()
    {
        return devices;
    }

    public FlowsheetCompiler.CompileStats stats()
    {
        return stats;
    }

    public SolveStatus status()
    {
        return status;
    }

    public SolveReport report()
    {
        return report;
    }

    public List<Diagnostic> compileDiagnostics()
    {
        return compileDiagnostics;
    }

    public List<Diagnostic> diagnostics()
    {
        return stepDiagnostics;
    }

    /** True while the last fixed step was skipped because a container was full. */
    public boolean capacityBlocked()
    {
        return capacityBlocked;
    }

    public int stepCount()
    {
        return stepCount;
    }

    public double simulatedSeconds()
    {
        return simulatedSeconds;
    }

    public int accumulatorTicks()
    {
        return accumulator;
    }

    public long lastSolveNanos()
    {
        return lastSolveNanos;
    }

    public Map<String, Double> designFlows()
    {
        return designFlows;
    }

    public boolean hasPump()
    {
        for (WorldFlowDevice device : devices)
        {
            if (device.isPump()) return true;
        }
        return false;
    }

    public double pumpBudgetMlPerS()
    {
        double total = 0.0;
        for (WorldFlowDevice device : devices)
        {
            if (device.isPump()) total += device.pumpBudgetMlPerS();
        }
        return total;
    }

    public Optional<WorldFlowDevice> device(String id)
    {
        for (WorldFlowDevice device : devices)
        {
            if (device.id().equals(id)) return Optional.of(device);
        }
        return Optional.empty();
    }

    public Optional<ArrayInventory> holdup(String deviceId)
    {
        return Optional.ofNullable(holdups.get(deviceId));
    }

    public Map<String, ArrayInventory> holdups()
    {
        return Map.copyOf(holdups);
    }

    public SimpleStreamTable streamTable(SequentialSolver solver)
    {
        if (flowsheet == null) return new SimpleStreamTable();
        return solver.streamTable(flowsheet);
    }

    public Flowsheet asFlowsheet()
    {
        return flowsheet;
    }

    // -------------------------------------------------------------- report ----

    /** Player-visible topology/device summary used by the command. */
    public List<String> describeTopology()
    {
        List<String> lines = new ArrayList<>();
        lines.add("flowsheet " + anchor + " status=" + status
                + (paused ? " PAUSED" : "") + " mode=" + (commitMode ? "COMMIT" : "OBSERVE")
                + " steps=" + stepCount
                + " sim=" + String.format("%.1f", simulatedSeconds) + "s");
        if (flowsheet == null)
        {
            lines.add("  no compiled graph (" + compileDiagnostics.size() + " compile diagnostic(s))");
            return lines;
        }
        lines.add("  devices=" + stats.nodes() + " (" + stats.vessels() + " vessel, "
                + stats.pumps() + " pump, " + stats.pipes() + " pipe, " + stats.jackets() + " jacket)"
                + " edges=" + flowsheet.edges().size()
                + " pump budget=" + String.format("%.1f", pumpBudgetMlPerS()) + " mL/s");
        for (Diagnostic diagnostic : compileDiagnostics)
            lines.add("  compile " + diagnostic.code() + ": " + diagnostic.message());
        return lines;
    }

    public List<String> describeDevices()
    {
        List<String> lines = new ArrayList<>();
        for (WorldFlowDevice device : devices) lines.add("  " + device.describe());
        if (lines.isEmpty()) lines.add("  (no devices)");
        return lines;
    }

    public List<String> describeEdges(SimpleStreamTable table)
    {
        List<String> lines = new ArrayList<>();
        if (flowsheet == null)
        {
            lines.add("  (no compiled graph)");
            return lines;
        }
        for (PortEdge edge : flowsheet.edges())
        {
            double design = designFlows.getOrDefault(edge.edgeId(), 0.0);
            lines.add(String.format("  %s %s.%s -> %s.%s design=%.1f mL/s",
                    edge.edgeId(), edge.fromDevice(), edge.fromPort(),
                    edge.toDevice(), edge.toPort(), design));
            table.stream(edge.edgeId()).ifPresent(stream ->
            {
                double gramsPerSecond = 0.0;
                for (var species : stream.components())
                {
                    gramsPerSecond += HoldupSync.molToGrams(species.value(), stream.molarFlow(species));
                }
                lines.add(String.format("      %d components, %.4f mol/s, %.3f g/s, %.1f K, %.0f Pa",
                        stream.componentCount(), stream.totalMolarFlow(),
                        gramsPerSecond, stream.temperatureK(), stream.pressurePa()));
            });
        }
        return lines;
    }

    public List<String> describeReport()
    {
        List<String> lines = new ArrayList<>();
        lines.add("  last solve: " + report.status() + " iterations=" + report.iterations()
                + " residual=" + String.format("%.3g", report.residual())
                + " time=" + String.format("%.3f", report.elapsedNanos() / 1.0e6) + " ms");
        if (!report.failedDevices().isEmpty())
            lines.add("  failed devices: " + String.join(", ", report.failedDevices()));
        for (Diagnostic diagnostic : report.diagnostics())
            lines.add("  report " + diagnostic.code() + ": " + diagnostic.message());
        return lines;
    }

    public List<String> describeDiagnostics()
    {
        List<String> lines = new ArrayList<>();
        List<Diagnostic> all = new ArrayList<>(stepDiagnostics);
        all.addAll(report.diagnostics());
        for (Diagnostic diagnostic : all)
        {
            lines.add("  " + diagnostic.code() + ": " + diagnostic.message()
                    + (diagnostic.deviceId() == null ? "" : " [" + diagnostic.deviceId() + "]"));
        }
        if (lines.isEmpty()) lines.add("  (no diagnostics)");
        return lines;
    }

    /** Sorted signature of a network's nodes and undirected edges. */
    static String networkSignature(ApparatusNetwork network)
    {
        if (network == null) return "";
        List<String> nodes = new ArrayList<>();
        for (BlockPos pos : network.nodePositions())
        {
            nodes.add(pos.getX() + "," + pos.getY() + "," + pos.getZ());
        }
        List<String> edges = new ArrayList<>();
        for (var edge : network.edges())
        {
            BlockPos a = edge.a();
            BlockPos b = edge.b();
            edges.add(a.getX() + "," + a.getY() + "," + a.getZ() + "-"
                    + b.getX() + "," + b.getY() + "," + b.getZ());
        }
        nodes.sort(String::compareTo);
        edges.sort(String::compareTo);
        return String.join("|", nodes) + "#" + String.join("|", edges);
    }

    private String parameterSignature()
    {
        StringBuilder builder = new StringBuilder();
        builder.append(commitMode ? 'C' : 'O');
        for (WorldFlowDevice device : devices)
        {
            if (!device.isPump()) continue;
            builder.append(device.id()).append(':').append(device.pumpRpm()).append(':');
        }
        return builder.toString();
    }

    private static SolveReport unsolvedReport()
    {
        return new SolveReport(SolveStatus.PAUSED_UNLOADED, 0, 0.0, 0L, List.of(),
                List.of(new Diagnostic("not_solved", "flowsheet has not been solved yet", null)));
    }
}
