package com.chemical.core.flowsheet.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.Diagnostic;
import com.chemical.core.flowsheet.FlowsheetApi.Flowsheet;
import com.chemical.core.flowsheet.FlowsheetApi.FlowDevice;
import com.chemical.core.flowsheet.FlowsheetApi.FlowSolver;
import com.chemical.core.flowsheet.FlowsheetApi.PortEdge;
import com.chemical.core.flowsheet.FlowsheetApi.SolveReport;
import com.chemical.core.flowsheet.FlowsheetApi.SolveStatus;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.stream.impl.SimpleStreamTable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Sequential-modular flowsheet solver.
 *
 * <ul>
 *   <li>Acyclic graphs are evaluated once in topological order.</li>
 *   <li>A single recycle loop is converged with Wegstein extrapolation
 *       ({@link RecycleSolver}, configurable iterations/tolerance/damping).</li>
 *   <li>Several loops (several tear edges, possibly overlapping) use a damped
 *       Newton method with a finite-difference Jacobian and Gaussian
 *       elimination; small systems only.</li>
 * </ul>
 *
 * <p>Every failure is returned as a {@link SolveReport}; the public API never
 * throws for device/topology/numerical problems. Device streams are reused
 * across solves (warm start), so parameter-only changes converge quickly. The
 * one stream object of an edge is shared by the producer's output map and the
 * consumer's input map.</p>
 */
public final class SequentialSolver implements FlowSolver
{
    public static final int DEFAULT_MAX_ITERATIONS = 100;
    public static final double DEFAULT_TOLERANCE = 1.0e-8;
    public static final double DEFAULT_DAMPING = 0.5;
    public static final double DEFAULT_FINITE_DIFFERENCE_STEP = 1.0e-6;

    private int maxIterations = DEFAULT_MAX_ITERATIONS;
    private double tolerance = DEFAULT_TOLERANCE;
    private double damping = DEFAULT_DAMPING;
    private double finiteDifferenceStep = DEFAULT_FINITE_DIFFERENCE_STEP;
    private PortGraphBuilder.MultiplicityPolicy multiplicityPolicy =
            PortGraphBuilder.MultiplicityPolicy.ALLOW_MULTI_MANIFOLD;

    private final Map<String, Double> globalParameters = new LinkedHashMap<>();
    private final Map<String, Map<String, Double>> deviceParameters = new LinkedHashMap<>();
    private final Map<Flowsheet, SolveState> states =
            Collections.synchronizedMap(new WeakHashMap<Flowsheet, SolveState>());
    private SimpleStreamTable lastStreamTable = new SimpleStreamTable();

    public SequentialSolver()
    {
    }

    public SequentialSolver maxIterations(int maxIterations)
    {
        if (maxIterations <= 0) throw new IllegalArgumentException("maxIterations must be > 0");
        this.maxIterations = maxIterations;
        return this;
    }

    public SequentialSolver tolerance(double tolerance)
    {
        if (!(tolerance > 0.0) || !Double.isFinite(tolerance))
            throw new IllegalArgumentException("tolerance must be finite and > 0");
        this.tolerance = tolerance;
        return this;
    }

    public SequentialSolver damping(double damping)
    {
        if (!(damping > 0.0 && damping <= 1.0))
            throw new IllegalArgumentException("damping must be within (0, 1]");
        this.damping = damping;
        return this;
    }

    public SequentialSolver finiteDifferenceStep(double step)
    {
        if (!(step > 0.0) || !Double.isFinite(step))
            throw new IllegalArgumentException("finite difference step must be finite and > 0");
        this.finiteDifferenceStep = step;
        return this;
    }

    public SequentialSolver multiplicityPolicy(PortGraphBuilder.MultiplicityPolicy policy)
    {
        this.multiplicityPolicy = Objects.requireNonNull(policy, "multiplicity policy");
        return this;
    }

    public int maxIterations()
    {
        return maxIterations;
    }

    public double tolerance()
    {
        return tolerance;
    }

    public double damping()
    {
        return damping;
    }

    /** Global parameter visible to every device. */
    public SequentialSolver setGlobalParameter(String name, double value)
    {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("parameter name");
        if (!Double.isFinite(value)) throw new IllegalArgumentException("parameter value must be finite");
        globalParameters.put(name, value);
        return this;
    }

    /** Device-scoped parameter overriding a global one of the same name. */
    public SequentialSolver setParameter(String deviceId, String name, double value)
    {
        if (deviceId == null || deviceId.isBlank()) throw new IllegalArgumentException("device id");
        if (name == null || name.isBlank()) throw new IllegalArgumentException("parameter name");
        if (!Double.isFinite(value)) throw new IllegalArgumentException("parameter value must be finite");
        deviceParameters.computeIfAbsent(deviceId, id -> new LinkedHashMap<>()).put(name, value);
        return this;
    }

    public SequentialSolver clearParameters()
    {
        globalParameters.clear();
        deviceParameters.clear();
        return this;
    }

    /** Effective parameter map handed to one device. */
    public Map<String, Double> parametersFor(String deviceId)
    {
        LinkedHashMap<String, Double> merged = new LinkedHashMap<>(globalParameters);
        Map<String, Double> device = deviceParameters.get(deviceId);
        if (device != null) merged.putAll(device);
        return merged;
    }

    /** Drop cached streams/inventories; the next solve starts from zero. */
    public void reset()
    {
        synchronized (states)
        {
            states.clear();
        }
        lastStreamTable = new SimpleStreamTable();
    }

    /** Named edge streams of the most recent solve. */
    public SimpleStreamTable lastStreamTable()
    {
        return lastStreamTable;
    }

    /** Named edge streams for one flowsheet (empty before the first solve). */
    public SimpleStreamTable streamTable(Flowsheet flowsheet)
    {
        SolveState state = flowsheet == null ? null : states.get(flowsheet);
        if (state == null) return new SimpleStreamTable();
        return state.snapshot();
    }

    public Optional<Inventory> inventory(Flowsheet flowsheet, String deviceId)
    {
        if (flowsheet == null || deviceId == null) return Optional.empty();
        SolveState state = states.get(flowsheet);
        if (state == null) return Optional.empty();
        return Optional.ofNullable(state.inventories.get(deviceId));
    }

    @Override
    public SolveReport solve(Flowsheet flowsheet, double dtSeconds)
    {
        Objects.requireNonNull(flowsheet, "flowsheet");
        if (!(dtSeconds > 0.0) || !Double.isFinite(dtSeconds))
            throw new IllegalArgumentException("dtSeconds must be finite and > 0");
        long started = System.nanoTime();
        SolveState state = null;
        try
        {
            List<Diagnostic> topologyDiagnostics =
                    PortGraphBuilder.validate(flowsheet, multiplicityPolicy);
            if (!topologyDiagnostics.isEmpty())
            {
                return finish(flowsheet, null, new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0,
                        elapsed(started), List.of(), topologyDiagnostics));
            }

            state = stateFor(flowsheet);
            state.prepare(flowsheet);
            if (!state.prepared)
            {
                return finish(flowsheet, state, new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0,
                        elapsed(started), List.of(), state.topologyDiagnostics));
            }

            if (state.tearEdges.isEmpty())
            {
                PassResult pass = evaluateAll(state, dtSeconds);
                if (pass.failed)
                {
                    return finish(flowsheet, state, failureReport(pass, 0, elapsed(started)));
                }
                return finish(flowsheet, state, new SolveReport(SolveStatus.CONVERGED, 1, 0.0,
                        elapsed(started), List.of(), List.of()));
            }

            CycleOutcome outcome = state.tearEdges.size() == 1
                    ? solveSingleLoop(state, dtSeconds)
                    : solveMultipleLoops(state, dtSeconds);
            if (outcome.failure != null)
            {
                return finish(flowsheet, state, failureReport(outcome.failure, outcome.iterations,
                        elapsed(started)));
            }
            SolveReport report = new SolveReport(
                    outcome.converged ? SolveStatus.CONVERGED : SolveStatus.MAX_ITERATIONS,
                    outcome.iterations, finite(outcome.residual), elapsed(started),
                    List.of(), outcome.diagnostics);
            return finish(flowsheet, state, report);
        }
        catch (TopologyFailure failure)
        {
            return finish(flowsheet, state, new SolveReport(SolveStatus.INVALID_TOPOLOGY, 0, 0.0,
                    elapsed(started), List.of(), failure.diagnostics));
        }
        catch (RuntimeException unexpected)
        {
            Diagnostic diagnostic = new Diagnostic("SOLVER_INTERNAL_ERROR",
                    "solver failed: " + unexpected.getClass().getSimpleName()
                            + (unexpected.getMessage() == null ? "" : ": " + unexpected.getMessage()),
                    null);
            return finish(flowsheet, state, new SolveReport(SolveStatus.DEVICE_FAILED, 0, 0.0,
                    elapsed(started), List.of(), List.of(diagnostic)));
        }
    }

    private SolveReport finish(Flowsheet flowsheet, SolveState state, SolveReport report)
    {
        if (state != null) lastStreamTable = state.snapshot();
        if (flowsheet instanceof CompiledFlowsheet compiled) compiled.setLastReport(report);
        return report;
    }

    private static long elapsed(long startedNanos)
    {
        long elapsed = System.nanoTime() - startedNanos;
        return Math.max(0L, elapsed);
    }

    private static double finite(double value)
    {
        return Double.isFinite(value) ? value : 0.0;
    }

    // ------------------------------------------------------------------
    // cycle paths
    // ------------------------------------------------------------------

    private CycleOutcome solveSingleLoop(SolveState state, double dtSeconds)
    {
        RecycleSolver recycle = new RecycleSolver(maxIterations, tolerance, damping);
        double[] initialGuess = state.readComposition();
        RecycleSolver.RecycleResult result;
        try
        {
            result = recycle.solve(guess ->
            {
                state.writeComposition(guess);
                PassResult pass = evaluateAll(state, dtSeconds);
                if (pass.failed) throw new PassFailure(pass);
                double[] fresh = state.readFresh();
                state.captureTearTemperature();
                return fresh;
            }, initialGuess);
        }
        catch (PassFailure failure)
        {
            return CycleOutcome.failed(failure.pass);
        }
        catch (DeviceException exception)
        {
            return CycleOutcome.failed(PassResult.deviceFailure(exception));
        }

        if (!result.converged())
        {
            state.writeComposition(result.values());
        }
        return new CycleOutcome(result.converged(), result.iterations(), result.residual(), null, List.of());
    }

    private CycleOutcome solveMultipleLoops(SolveState state, double dtSeconds)
    {
        double[] x = state.readComposition();
        int iterations = 0;
        double residual = Double.POSITIVE_INFINITY;

        while (iterations < maxIterations)
        {
            iterations++;
            state.writeComposition(x);
            PassResult pass = evaluateAll(state, dtSeconds);
            if (pass.failed) return CycleOutcome.failed(pass);

            double[] fresh = state.readFresh();
            if (fresh.length != x.length) x = Arrays.copyOf(x, fresh.length);

            double[] baseTemperature = state.tearTemperature();
            double[] basePressure = state.tearPressure();
            residual = relativeResidual(fresh, x);
            if (residual <= tolerance)
            {
                state.setTearTemperature(baseTemperature, basePressure);
                return new CycleOutcome(true, iterations, residual, null, List.of());
            }

            int n = x.length;
            if (n == 0) continue;

            double[][] jacobian = new double[n][n];
            boolean layoutChanged = false;
            for (int column = 0; column < n; column++)
            {
                double[] perturbed = x.clone();
                double step = finiteDifferenceStep * Math.max(1.0, Math.abs(x[column]));
                perturbed[column] += step;
                state.writeComposition(perturbed);
                pass = evaluateAll(state, dtSeconds);
                if (pass.failed) return CycleOutcome.failed(pass);
                double[] perturbedFresh = state.readFresh();
                if (perturbedFresh.length != n)
                {
                    x = Arrays.copyOf(x, perturbedFresh.length);
                    layoutChanged = true;
                    break;
                }
                double inverseStep = 1.0 / step;
                for (int row = 0; row < n; row++)
                {
                    jacobian[row][column] = (perturbedFresh[row] - fresh[row]) * inverseStep;
                }
            }
            if (layoutChanged) continue;

            // Newton on R(x) = f(x) - x: (J_f - I) * delta = x - f.
            for (int i = 0; i < n; i++) jacobian[i][i] -= 1.0;
            double[] rightHandSide = new double[n];
            for (int i = 0; i < n; i++) rightHandSide[i] = x[i] - fresh[i];
            double[] delta = solveLinear(jacobian, rightHandSide);
            double[] next = new double[n];
            for (int i = 0; i < n; i++)
            {
                double base = delta == null ? fresh[i] - x[i] : delta[i];
                double candidate = x[i] + damping * base;
                if (!Double.isFinite(candidate))
                {
                    candidate = x[i] + damping * (fresh[i] - x[i]);
                }
                next[i] = Double.isFinite(candidate) ? candidate : fresh[i];
            }
            x = next;
            state.setTearTemperature(baseTemperature, basePressure);
        }

        state.writeComposition(x);
        return new CycleOutcome(false, iterations, residual, null, List.of());
    }

    private static double relativeResidual(double[] fresh, double[] guess)
    {
        double largestDifference = 0.0;
        double largestValue = 1.0;
        for (int i = 0; i < fresh.length; i++)
        {
            largestDifference = Math.max(largestDifference, Math.abs(fresh[i] - guess[i]));
            largestValue = Math.max(largestValue, Math.abs(fresh[i]));
        }
        return largestDifference / largestValue;
    }

    /** Gaussian elimination with partial pivoting; null when singular. */
    private static double[] solveLinear(double[][] matrix, double[] rightHandSide)
    {
        int n = rightHandSide.length;
        double[][] a = new double[n][];
        for (int i = 0; i < n; i++) a[i] = matrix[i].clone();
        double[] b = rightHandSide.clone();
        for (int column = 0; column < n; column++)
        {
            int pivot = column;
            double pivotValue = Math.abs(a[column][column]);
            for (int row = column + 1; row < n; row++)
            {
                double candidate = Math.abs(a[row][column]);
                if (candidate > pivotValue)
                {
                    pivotValue = candidate;
                    pivot = row;
                }
            }
            if (!(pivotValue > 1.0e-14) || !Double.isFinite(pivotValue)) return null;
            if (pivot != column)
            {
                double[] swapRow = a[pivot];
                a[pivot] = a[column];
                a[column] = swapRow;
                double swapValue = b[pivot];
                b[pivot] = b[column];
                b[column] = swapValue;
            }
            double diagonal = a[column][column];
            for (int row = column + 1; row < n; row++)
            {
                double factor = a[row][column] / diagonal;
                if (factor == 0.0) continue;
                for (int k = column; k < n; k++) a[row][k] -= factor * a[column][k];
                b[row] -= factor * b[column];
            }
        }
        double[] solution = new double[n];
        for (int row = n - 1; row >= 0; row--)
        {
            double sum = b[row];
            for (int column = row + 1; column < n; column++) sum -= a[row][column] * solution[column];
            double value = sum / a[row][row];
            if (!Double.isFinite(value)) return null;
            solution[row] = value;
        }
        return solution;
    }

    // ------------------------------------------------------------------
    // evaluation
    // ------------------------------------------------------------------

    private PassResult evaluateAll(SolveState state, double dtSeconds)
    {
        for (FlowDevice device : state.order)
        {
            DeviceContext context = state.contextFor(device, dtSeconds, this);
            if (context == null)
            {
                return PassResult.deviceFailure(new Diagnostic("UNKNOWN_DEVICE",
                        "solver lost device '" + device.id() + "'", device.id()), device.id());
            }
            try
            {
                device.evaluate(context);
            }
            catch (DeviceException exception)
            {
                return PassResult.deviceFailure(exception);
            }
            catch (RuntimeException exception)
            {
                String message = exception.getMessage() == null
                        ? exception.getClass().getSimpleName()
                        : exception.getClass().getSimpleName() + ": " + exception.getMessage();
                return PassResult.deviceFailure(new Diagnostic("DEVICE_RUNTIME_ERROR", message,
                        device.id()), device.id());
            }
        }

        for (Map.Entry<String, MutableMaterialStream> entry : state.edgeStreams.entrySet())
        {
            MutableMaterialStream stream = entry.getValue();
            for (int index = 0; index < stream.componentCount(); index++)
            {
                SpeciesId species = stream.speciesAt(index);
                double flow = stream.molarFlow(species);
                if (!Double.isFinite(flow) || flow < 0.0)
                {
                    return PassResult.deviceFailure(new Diagnostic("NON_FINITE_STREAM",
                            "edge '" + entry.getKey() + "' has invalid flow for " + species,
                            null));
                }
            }
            if (!Double.isFinite(stream.temperatureK()) || !(stream.temperatureK() > 0.0)
                    || !Double.isFinite(stream.pressurePa()) || stream.pressurePa() < 0.0)
            {
                return PassResult.deviceFailure(new Diagnostic("NON_FINITE_STREAM",
                        "edge '" + entry.getKey() + "' has invalid T/P", null));
            }
        }
        return PassResult.ok();
    }

    private SolveReport failureReport(PassResult pass, int iterations, long elapsedNanos)
    {
        return new SolveReport(SolveStatus.DEVICE_FAILED, Math.max(0, iterations), 0.0, elapsedNanos,
                pass.failedDevices, pass.diagnostics);
    }

    // ------------------------------------------------------------------
    // per-flowsheet solve state
    // ------------------------------------------------------------------

    private SolveState stateFor(Flowsheet flowsheet)
    {
        synchronized (states)
        {
            SolveState state = states.get(flowsheet);
            if (state == null)
            {
                state = new SolveState();
                states.put(flowsheet, state);
            }
            return state;
        }
    }

    private static final class SolveState
    {
        private final LinkedHashMap<String, MutableMaterialStream> edgeStreams = new LinkedHashMap<>();
        private final LinkedHashMap<String, ArrayInventory> inventories = new LinkedHashMap<>();
        private final LinkedHashMap<String, Map<String, MaterialStream>> inputMaps = new LinkedHashMap<>();
        private final LinkedHashMap<String, Map<String, MutableMaterialStream>> outputMaps = new LinkedHashMap<>();
        private final List<FlowDevice> order = new ArrayList<>();
        private final List<PortEdge> tearEdges = new ArrayList<>();
        private final List<List<SpeciesId>> tearSpecies = new ArrayList<>();
        private final List<Double> tearTemperature = new ArrayList<>();
        private final List<Double> tearPressure = new ArrayList<>();

        private boolean prepared;
        private List<Diagnostic> topologyDiagnostics = List.of();

        void prepare(Flowsheet flowsheet)
        {
            if (prepared) return;

            for (PortEdge edge : flowsheet.edges())
            {
                edgeStreams.computeIfAbsent(edge.edgeId(), id -> new ArrayMaterialStream());
            }
            for (FlowDevice device : flowsheet.devices())
            {
                inventories.computeIfAbsent(device.id(), id -> new ArrayInventory());
            }

            try
            {
                buildPlan(flowsheet);
            }
            catch (TopologyFailure failure)
            {
                topologyDiagnostics = failure.diagnostics;
                prepared = false;
                return;
            }

            tearSpecies.clear();
            tearTemperature.clear();
            tearPressure.clear();
            for (PortEdge tear : tearEdges)
            {
                ArrayList<SpeciesId> species = new ArrayList<>();
                MutableMaterialStream stream = edgeStreams.get(tear.edgeId());
                for (SpeciesId id : stream.components()) species.add(id);
                tearSpecies.add(species);
                tearTemperature.add(stream.temperatureK());
                tearPressure.add(stream.pressurePa());
            }

            inputMaps.clear();
            outputMaps.clear();
            for (FlowDevice device : order)
            {
                inputMaps.put(device.id(), DeviceContextFactory.inputStreams(
                        device, flowsheet.edges(), edgeStreams));
                outputMaps.put(device.id(), DeviceContextFactory.outputStreams(
                        device, flowsheet.edges(), edgeStreams));
            }
            prepared = true;
        }

        private void buildPlan(Flowsheet flowsheet)
        {
            List<FlowDevice> devices = new ArrayList<>(flowsheet.devices());
            List<PortEdge> edges = new ArrayList<>(flowsheet.edges());
            LinkedHashMap<String, Integer> index = new LinkedHashMap<>();
            for (int i = 0; i < devices.size(); i++) index.put(devices.get(i).id(), i);

            List<List<PortEdge>> outgoing = new ArrayList<>(devices.size());
            for (int i = 0; i < devices.size(); i++) outgoing.add(new ArrayList<>());
            for (PortEdge edge : edges)
            {
                Integer from = index.get(edge.fromDevice());
                if (from == null) throw unknownEndpoint(edge.fromDevice());
                outgoing.get(from).add(edge);
            }

            int[] mark = new int[devices.size()];
            ArrayList<PortEdge> tears = new ArrayList<>();
            for (int i = 0; i < devices.size(); i++)
            {
                if (mark[i] == 0) collectBackEdges(i, mark, outgoing, index, tears);
            }

            Set<String> tearIds = new LinkedHashSet<>();
            for (PortEdge tear : tears) tearIds.add(tear.edgeId());

            int[] indegree = new int[devices.size()];
            for (PortEdge edge : edges)
            {
                if (tearIds.contains(edge.edgeId())) continue;
                Integer to = index.get(edge.toDevice());
                if (to == null) throw unknownEndpoint(edge.toDevice());
                indegree[to]++;
            }
            PriorityQueue<Integer> ready = new PriorityQueue<>();
            for (int i = 0; i < devices.size(); i++)
            {
                if (indegree[i] == 0) ready.add(i);
            }
            ArrayList<FlowDevice> sorted = new ArrayList<>(devices.size());
            while (!ready.isEmpty())
            {
                int from = ready.poll();
                sorted.add(devices.get(from));
                for (PortEdge edge : outgoing.get(from))
                {
                    if (tearIds.contains(edge.edgeId())) continue;
                    Integer to = index.get(edge.toDevice());
                    if (to == null) continue;
                    if (--indegree[to] == 0) ready.add(to);
                }
            }
            if (sorted.size() != devices.size())
            {
                throw new TopologyFailure(List.of(new Diagnostic("TOPOLOGY_SORT_FAILED",
                        "could not topologically order the flowsheet; a cycle has no tear edge", null)));
            }

            order.clear();
            order.addAll(sorted);
            tearEdges.clear();
            tearEdges.addAll(tears);
        }

        private static void collectBackEdges(int from,
                                             int[] mark,
                                             List<List<PortEdge>> outgoing,
                                             Map<String, Integer> index,
                                             List<PortEdge> tears)
        {
            mark[from] = 1;
            for (PortEdge edge : outgoing.get(from))
            {
                Integer to = index.get(edge.toDevice());
                if (to == null) continue;
                if (mark[to] == 1)
                {
                    tears.add(edge);
                }
                else if (mark[to] == 0)
                {
                    collectBackEdges(to, mark, outgoing, index, tears);
                }
            }
            mark[from] = 2;
        }

        private static TopologyFailure unknownEndpoint(String deviceId)
        {
            return new TopologyFailure(List.of(new Diagnostic("UNKNOWN_DEVICE",
                    "edge references unknown device '" + deviceId + "'", deviceId)));
        }

        DeviceContext contextFor(FlowDevice device, double dtSeconds, SequentialSolver solver)
        {
            Map<String, MaterialStream> inputs = inputMaps.get(device.id());
            Map<String, MutableMaterialStream> outputs = outputMaps.get(device.id());
            if (inputs == null || outputs == null) return null;
            return new DeviceContext(device.id(), dtSeconds, inputs, outputs,
                    inventories.get(device.id()), solver.parametersFor(device.id()));
        }

        private SimpleStreamTable snapshot()
        {
            SimpleStreamTable table = new SimpleStreamTable();
            for (Map.Entry<String, MutableMaterialStream> entry : edgeStreams.entrySet())
            {
                table.put(entry.getKey(), entry.getValue());
            }
            return table;
        }

        private int variableCount()
        {
            int total = 0;
            for (List<SpeciesId> species : tearSpecies) total += species.size();
            return total;
        }

        /** Reads the current tear-stream composition as the next guess vector. */
        double[] readComposition()
        {
            double[] values = new double[variableCount()];
            int at = 0;
            for (int tear = 0; tear < tearEdges.size(); tear++)
            {
                MutableMaterialStream stream = edgeStreams.get(tearEdges.get(tear).edgeId());
                for (SpeciesId species : tearSpecies.get(tear))
                {
                    values[at++] = stream.molarFlow(species);
                }
            }
            return values;
        }

        /** Writes the composition guess into every tear stream. */
        void writeComposition(double[] guess)
        {
            int at = 0;
            for (int tear = 0; tear < tearEdges.size(); tear++)
            {
                MutableMaterialStream stream = edgeStreams.get(tearEdges.get(tear).edgeId());
                stream.clear();
                List<SpeciesId> species = tearSpecies.get(tear);
                for (SpeciesId id : species)
                {
                    double value = at < guess.length ? guess[at] : 0.0;
                    at++;
                    if (!Double.isFinite(value)) value = 0.0;
                    stream.setMolarFlow(id, Math.max(0.0, value));
                }
                stream.setTemperatureK(tearTemperature.get(tear));
                stream.setPressurePa(tearPressure.get(tear));
            }
        }

        /** Reads the evaluated tear streams, growing the tracked species list. */
        double[] readFresh()
        {
            for (int tear = 0; tear < tearEdges.size(); tear++)
            {
                MutableMaterialStream stream = edgeStreams.get(tearEdges.get(tear).edgeId());
                List<SpeciesId> known = tearSpecies.get(tear);
                for (SpeciesId observed : stream.components())
                {
                    if (!known.contains(observed)) known.add(observed);
                }
            }
            return readComposition();
        }

        /** Direct-substitutes temperature/pressure from the last evaluation. */
        void captureTearTemperature()
        {
            for (int tear = 0; tear < tearEdges.size(); tear++)
            {
                MutableMaterialStream stream = edgeStreams.get(tearEdges.get(tear).edgeId());
                tearTemperature.set(tear, stream.temperatureK());
                tearPressure.set(tear, stream.pressurePa());
            }
        }

        double[] tearTemperature()
        {
            double[] values = new double[tearTemperature.size()];
            for (int i = 0; i < values.length; i++) values[i] = tearTemperature.get(i);
            return values;
        }

        double[] tearPressure()
        {
            double[] values = new double[tearPressure.size()];
            for (int i = 0; i < values.length; i++) values[i] = tearPressure.get(i);
            return values;
        }

        void setTearTemperature(double[] temperatures, double[] pressures)
        {
            for (int i = 0; i < tearTemperature.size() && i < temperatures.length; i++)
            {
                tearTemperature.set(i, temperatures[i]);
                tearPressure.set(i, pressures[i]);
            }
        }
    }

    private static final class TopologyFailure extends RuntimeException
    {
        private final List<Diagnostic> diagnostics;

        private TopologyFailure(List<Diagnostic> diagnostics)
        {
            super("invalid flowsheet topology");
            this.diagnostics = List.copyOf(diagnostics);
        }
    }

    private static final class PassFailure extends RuntimeException
    {
        private final PassResult pass;

        private PassFailure(PassResult pass)
        {
            super("device evaluation failed");
            this.pass = pass;
        }
    }

    private record PassResult(boolean failed,
                              List<String> failedDevices,
                              List<Diagnostic> diagnostics)
    {
        private PassResult
        {
            failedDevices = List.copyOf(failedDevices);
            diagnostics = List.copyOf(diagnostics);
        }

        static PassResult ok()
        {
            return new PassResult(false, List.of(), List.of());
        }

        static PassResult deviceFailure(DeviceException exception)
        {
            String code = exception.diagnosticCode() == null || exception.diagnosticCode().isBlank()
                    ? "DEVICE_ERROR" : exception.diagnosticCode();
            String message = exception.getMessage() == null || exception.getMessage().isBlank()
                    ? code : exception.getMessage();
            String deviceId = exception.deviceId();
            return new PassResult(true,
                    deviceId == null ? List.of() : List.of(deviceId),
                    List.of(new Diagnostic(code, message, deviceId)));
        }

        static PassResult deviceFailure(Diagnostic diagnostic, String deviceId)
        {
            return new PassResult(true,
                    deviceId == null ? List.of() : List.of(deviceId),
                    List.of(diagnostic));
        }

        static PassResult deviceFailure(Diagnostic diagnostic)
        {
            return new PassResult(true, List.of(), List.of(diagnostic));
        }
    }

    private record CycleOutcome(boolean converged,
                                int iterations,
                                double residual,
                                PassResult failure,
                                List<Diagnostic> diagnostics)
    {
        private CycleOutcome
        {
            diagnostics = List.copyOf(diagnostics);
        }

        static CycleOutcome failed(PassResult failure)
        {
            return new CycleOutcome(false, 0, 0.0, failure, List.of());
        }
    }
}
