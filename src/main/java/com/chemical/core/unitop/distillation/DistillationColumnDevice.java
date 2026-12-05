package com.chemical.core.unitop.distillation;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.unitop.impl.AbstractFlowDevice;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * P3.5 distillation column device: a simplified CMO equilibrium-stage column with
 * a total condenser, an independent partial-vapourisation reboiler (the
 * {@code N + 1}-th VLE boundary), a feed port and two liquid product ports.
 *
 * <p><b>Model statement.</b> This is the P3.5-3a first version: equilibrium
 * stages with constant molar overflow inside each section, not a rigorous MESH
 * solve. Stage temperatures are bubble points; Qc/Qr are post-solve energy
 * boundaries. There is no hydraulic limit, no pressure drop, no stage efficiency,
 * no dynamic holdup and no utility stream. The model must not be presented as a
 * rigorous column or as evidence of flooding.</p>
 *
 * <p><b>Ports.</b> {@code feed} (in, liquid/two-phase feed is expressed as one
 * total-composition stream), {@code distillate} and {@code bottoms} (out,
 * liquid). A partial condenser and advective reflux port are not modelled; the
 * reflux is an internal stream.</p>
 *
 * <p><b>Parameters.</b> All values are doubles (the frozen {@code DeviceContext}
 * carries numeric parameters only):</p>
 * <ul>
 *   <li>{@code n_stages} (required): N, the number of column stages, excluding
 *       the total condenser and the reboiler;</li>
 *   <li>{@code feed_stage} (required): 1-based feed stage from the top;</li>
 *   <li>{@code reflux_ratio} (required): R = L_r / D, {@code >= 0};</li>
 *   <li>{@code distillate_flow} (required): D, mol/s; deliberately no default;</li>
 *   <li>{@code pressure_pa} (optional): column pressure, default feed pressure;</li>
 *   <li>{@code cmo} (optional, default 1): the first version only supports 1;
 *       0 fails with {@code DIST_UNSUPPORTED_MODE};</li>
 *   <li>{@code condenser_total} (optional, default 1): only a total condenser;
 *       0 fails with {@code DIST_UNSUPPORTED_MODE};</li>
 *   <li>{@code reboiler_partial_equilibrium} (optional, default 1): only the
 *       independent equilibrium reboiler; 0 fails with {@code DIST_UNSUPPORTED_MODE};</li>
 *   <li>{@code max_outer_iterations} (optional, default 300, hard cap 300);</li>
 *   <li>{@code temperature_tolerance_k} (default 1e-6, cap 1e-4);</li>
 *   <li>{@code composition_tolerance} (default 1e-8, cap 1e-6);</li>
 *   <li>{@code material_tolerance} (default 1e-8, relative to F);</li>
 *   <li>{@code energy_tolerance} (default 0.05);</li>
 *   <li>{@code require_energy} (default 0): 1 makes Qc/Qr mandatory;</li>
 *   <li>{@code activity_fit_min} / {@code activity_fit_max} (optional): declared
 *       activity-model fit range used only for the composition-extrapolation
 *       warning, never to clamp a composition;</li>
 *   <li>{@code allow_ideal_fallback} (default 0): the generic device has no
 *       silent ideal fallback; 1 is rejected with {@code DIST_UNSUPPORTED_MODE}
 *       (inject an explicit {@code RaoultVleModel} instead).</li>
 * </ul>
 *
 * <p><b>Failure contract.</b> A failed solve throws a {@link DeviceException}
 * with the stable {@code DIST_*} code and writes <b>no</b> product stream. The
 * last successful result is kept for diagnostics; a failed step leaves it
 * unchanged.</p>
 */
public final class DistillationColumnDevice extends AbstractFlowDevice
{
    public static final String PORT_FEED = "feed";
    public static final String PORT_DISTILLATE = "distillate";
    public static final String PORT_BOTTOMS = "bottoms";

    public static final String PARAMETER_STAGE_COUNT = "n_stages";
    public static final String PARAMETER_FEED_STAGE = "feed_stage";
    public static final String PARAMETER_REFLUX_RATIO = "reflux_ratio";
    public static final String PARAMETER_DISTILLATE_FLOW = "distillate_flow";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_CMO = "cmo";
    public static final String PARAMETER_CONDENSER_TOTAL = "condenser_total";
    public static final String PARAMETER_REBOILER_PARTIAL = "reboiler_partial_equilibrium";
    public static final String PARAMETER_MAX_ITERATIONS = "max_outer_iterations";
    public static final String PARAMETER_TEMPERATURE_TOLERANCE = "temperature_tolerance_k";
    public static final String PARAMETER_COMPOSITION_TOLERANCE = "composition_tolerance";
    public static final String PARAMETER_MATERIAL_TOLERANCE = "material_tolerance";
    public static final String PARAMETER_ENERGY_TOLERANCE = "energy_tolerance";
    public static final String PARAMETER_REQUIRE_ENERGY = "require_energy";
    public static final String PARAMETER_ACTIVITY_FIT_MIN = "activity_fit_min";
    public static final String PARAMETER_ACTIVITY_FIT_MAX = "activity_fit_max";
    public static final String PARAMETER_ALLOW_IDEAL_FALLBACK = "allow_ideal_fallback";

    /** Parameters that would over-specify the problem if they appeared at all. */
    private static final List<String> OVERSPECIFYING_PARAMETERS = List.of(
            "bottoms_flow", "reflux_liquid_flow", "distillate_composition", "bottoms_composition",
            "distillate_composition_light", "bottoms_composition_light");

    private final DistillationSolver solver;
    private DistillationResult lastResult;

    public DistillationColumnDevice(String id, ThermoApi.VleModel vle, ThermoApi.EnthalpyService enthalpy)
    {
        super(id, List.<PortSpec>of(inlet(PORT_FEED, PortType.LIQUID),
                outlet(PORT_DISTILLATE, PortType.LIQUID),
                outlet(PORT_BOTTOMS, PortType.LIQUID)));
        this.solver = new DistillationSolver(vle, enthalpy);
    }

    /** Distillation solver used by this device (exposed for unit tests and the offline scan). */
    public DistillationSolver solver()
    {
        return solver;
    }

    /** Result of the last successful solve step, or null before the first success. */
    public DistillationResult lastResult()
    {
        return lastResult;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        for (String parameter : OVERSPECIFYING_PARAMETERS)
        {
            if (context.parameters().containsKey(parameter))
                throw failure(DistillationDiagnostics.DIST_OVERSPECIFIED,
                        "device '" + id() + "' was given parameter '" + parameter
                                + "'; D plus x_D/x_B/B/L_r may not be specified together with R");
        }
        MaterialStream feed = input(context, PORT_FEED);
        if (feed == null)
            throw failure(DistillationDiagnostics.DIST_NO_FEED,
                    "distillation column '" + id() + "' has no stream connected to the feed port");
        verifyStream(feed, "distillation feed");
        Phase feedPhase = feed.phase();
        if (feedPhase == Phase.GAS || feedPhase == Phase.SOLID)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "distillation feed must be liquid or a two-phase mixture expressed as total composition, got "
                            + feedPhase);
        LinkedHashMap<SpeciesId, Double> feedFlows = new LinkedHashMap<>();
        double total = 0.0;
        for (SpeciesId species : feed.components())
        {
            double flow = feed.molarFlow(species);
            if (flow == 0.0) continue;
            feedFlows.put(species, flow);
            total += flow;
        }
        if (!(total > 1.0e-12))
            throw failure(DistillationDiagnostics.DIST_NO_FEED,
                    "distillation feed total molar flow must be > 1e-12 mol/s, got " + total);
        Map<SpeciesId, Double> moleFractions = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : feedFlows.entrySet())
            moleFractions.put(entry.getKey(), entry.getValue() / total);

        if (!booleanFlag(context, PARAMETER_CMO, true))
            throw failure(DistillationDiagnostics.DIST_UNSUPPORTED_MODE,
                    "cmo = 0 is not implemented; the first version supports constant molar overflow only");
        if (!booleanFlag(context, PARAMETER_CONDENSER_TOTAL, true))
            throw failure(DistillationDiagnostics.DIST_UNSUPPORTED_MODE,
                    "a partial condenser is not implemented; only a total condenser is supported");
        if (!booleanFlag(context, PARAMETER_REBOILER_PARTIAL, true))
            throw failure(DistillationDiagnostics.DIST_UNSUPPORTED_MODE,
                    "only the independent partial-vapourisation equilibrium reboiler is implemented");
        if (booleanFlag(context, PARAMETER_ALLOW_IDEAL_FALLBACK, false))
            throw failure(DistillationDiagnostics.DIST_UNSUPPORTED_MODE,
                    "allow_ideal_fallback is not implemented by this device; inject an explicit ideal VLE model "
                            + "when an approximation is intended (never a silent fallback)");

        int stageCount = integerParameter(context, PARAMETER_STAGE_COUNT, 1, 200);
        int feedStage = integerParameter(context, PARAMETER_FEED_STAGE, 1, stageCount);
        double refluxRatio = positiveOrZeroParameter(context, PARAMETER_REFLUX_RATIO);
        double distillateFlow = positiveParameter(context, PARAMETER_DISTILLATE_FLOW);
        double pressure = context.parameters().containsKey(PARAMETER_PRESSURE)
                ? positiveParameter(context, PARAMETER_PRESSURE)
                : feed.pressurePa();
        if (!Double.isFinite(pressure) || pressure <= 0.0)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "column pressure must be finite and > 0 Pa, got " + pressure);
        double temperatureTolerance = boundedParameter(context, PARAMETER_TEMPERATURE_TOLERANCE, 1.0e-6,
                DistillationSolver.MAX_TEMPERATURE_TOLERANCE_K);
        double compositionTolerance = boundedParameter(context, PARAMETER_COMPOSITION_TOLERANCE, 1.0e-8,
                DistillationSolver.MAX_COMPOSITION_TOLERANCE);
        double materialTolerance = boundedParameter(context, PARAMETER_MATERIAL_TOLERANCE, 1.0e-8, 1.0)
                * total;
        double energyTolerance = boundedParameter(context, PARAMETER_ENERGY_TOLERANCE, 0.05, 10.0);
        int maxIterations = integerParameterOrFallback(context, PARAMETER_MAX_ITERATIONS,
                DistillationSolver.MAX_OUTER_ITERATIONS, 1, DistillationSolver.MAX_OUTER_ITERATIONS);
        boolean requireEnergy = booleanFlag(context, PARAMETER_REQUIRE_ENERGY, false);
        Double fitMin = optionalParameter(context, PARAMETER_ACTIVITY_FIT_MIN);
        Double fitMax = optionalParameter(context, PARAMETER_ACTIVITY_FIT_MAX);
        if ((fitMin == null) != (fitMax == null))
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "activity_fit_min and activity_fit_max must be supplied together");

        DistillationInput.Builder builder = DistillationInput.builder()
                .feed(total, moleFractions)
                .feedTemperatureK(feed.temperatureK())
                .feedPressurePa(feed.pressurePa())
                .pressurePa(pressure)
                .stageCount(stageCount)
                .feedStage(feedStage)
                .refluxRatio(refluxRatio)
                .distillateFlow(distillateFlow)
                .temperatureToleranceK(temperatureTolerance)
                .compositionTolerance(compositionTolerance)
                .materialTolerance(materialTolerance)
                .energyTolerance(energyTolerance)
                .maxOuterIterations(maxIterations)
                .requireEnergy(requireEnergy);
        if (fitMin != null) builder.activityFitMoleFractionRange(fitMin, fitMax);
        DistillationResult result = solver.solve(builder.build());
        if (!result.converged())
        {
            throw failure(result.code(), "distillation column '" + id() + "' failed: " + result.message());
        }
        writeProduct(output(context, PORT_DISTILLATE), result.distillateComposition(),
                result.distillateFlow(), result.distillateTemperatureK(), pressure);
        writeProduct(output(context, PORT_BOTTOMS), result.bottomsComposition(),
                result.bottomsFlow(), result.bottomsTemperatureK(), pressure);
        lastResult = result;
    }

    private static void writeProduct(MutableMaterialStream stream, Map<SpeciesId, Double> composition,
                                     double totalFlow, double temperatureK, double pressurePa)
    {
        if (stream == null) return;
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : composition.entrySet())
        {
            double flow = entry.getValue() * totalFlow;
            if (flow > 0.0) flows.put(entry.getKey(), flow);
        }
        writeStream(stream, flows, temperatureK, pressurePa, Phase.LIQUID);
    }

    // ------------------------------------------------------------------
    // parameter helpers (DIST_* diagnostics, not the P3.4 INVALID_PARAMETER)
    // ------------------------------------------------------------------

    private boolean booleanFlag(DeviceContext context, String name, boolean fallback) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null) return fallback;
        if (value == 1.0) return true;
        if (value == 0.0) return false;
        throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                "parameter '" + name + "' must be 0 or 1, got " + value);
    }

    private double positiveParameter(DeviceContext context, String name) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "required parameter '" + name + "' is missing (D and the design variables have no defaults)");
        if (!Double.isFinite(value) || !(value > 0.0))
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be finite and > 0, got " + value);
        return value;
    }

    private double positiveOrZeroParameter(DeviceContext context, String name) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "required parameter '" + name + "' is missing (the reflux ratio has no default)");
        if (!Double.isFinite(value) || value < 0.0)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be finite and >= 0, got " + value);
        return value;
    }

    private double boundedParameter(DeviceContext context, String name, double fallback, double maximum)
            throws DeviceException
    {
        Double value = context.parameters().get(name);
        double resolved = value == null ? fallback : value;
        if (!Double.isFinite(resolved) || resolved <= 0.0 || resolved > maximum)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be in (0, " + maximum + "], got " + resolved);
        return resolved;
    }

    private Double optionalParameter(DeviceContext context, String name) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null) return null;
        if (!Double.isFinite(value))
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be finite, got " + value);
        return value;
    }

    private int integerParameterOrFallback(DeviceContext context, String name, int fallback,
                                           int minimum, int maximum) throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null) return fallback;
        double rounded = Math.rint(value);
        if (!Double.isFinite(value) || Math.abs(value - rounded) > 1.0e-9 * Math.max(1.0, Math.abs(value)))
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be an integer, got " + value);
        if (rounded < minimum || rounded > maximum)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be within " + minimum + ".." + maximum + ", got " + value);
        return (int) rounded;
    }

    private int integerParameter(DeviceContext context, String name, int minimum, int maximum)
            throws DeviceException
    {
        Double value = context.parameters().get(name);
        if (value == null)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "required parameter '" + name + "' is missing (the column design has no hidden default)");
        double rounded = Math.rint(value);
        if (!Double.isFinite(value) || Math.abs(value - rounded) > 1.0e-9 * Math.max(1.0, Math.abs(value)))
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be an integer, got " + value);
        if (rounded < minimum || rounded > maximum)
            throw failure(DistillationDiagnostics.DIST_INVALID_INPUT,
                    "parameter '" + name + "' must be within " + minimum + ".." + maximum + ", got " + value);
        return (int) rounded;
    }
}
