package com.chemical.core.unitop.pfr;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.stream.impl.ArrayInventory;
import com.chemical.core.stream.impl.ArrayMaterialStream;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoException;
import com.chemical.core.unitop.impl.AbstractFlowDevice;
import com.chemical.core.unitop.impl.CstrReactionModel;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Plug-flow reactor approximated by a cascade of {@code N} ideal CSTRs in
 * series (tanks-in-series model).
 *
 * <h2>What this model is, and what it is not</h2>
 * <p>This is the classical <strong>series-of-CSTR approximation of a PFR</strong>,
 * not a finite-difference/finite-volume solution of the axial dispersion PDE.
 * Each of the {@code N} segments (1..100, default 20) is a well-mixed stage with
 * its own holdup, temperature and reaction rate; the equal-holdup assumption
 * gives the residence-time distribution of {@code N} equal tanks in series,
 * whose variance is {@code tau^2 / N}. The ideal plug-flow limit is recovered
 * as {@code N -> infinity}: for a first-order conversion
 * {@code X_N = 1 - (1 + k*tau/N)^(-N) -> 1 - exp(-k*tau)}. The practical
 * convergence is first order in {@code 1/N} (see {@code PfrDeviceTest} for the
 * measured 5/10/20/50/100-segment data). At {@code N = 1} the device is exactly
 * one analytic CSTR.</p>
 *
 * <p>Deliberately out of scope at tier 1 (documented, never silent):</p>
 * <ul>
 *   <li>axial mixing beyond the numerical back-mixing implied by finite
 *       {@code N}; a dispersion model would need an extra PFR-specific
 *       parameter and is not part of the frozen P3 contracts;</li>
 *   <li>gas/solid duty -- the tier-1 PFR is a liquid/AQUEOUS unit, like the
 *       P3.4 {@code CstrDevice};</li>
 *   <li>axial momentum balance -- the pressure is uniform over a solve step
 *       (an optional pressure drop is a parameter, not a hydrodynamic solve);</li>
 *   <li>transient profile accumulation: the frozen {@code DeviceContext} carries
 *       one inventory, so the device solves the quasi-steady cascade for the
 *       current feed each solve step and writes the lumped segment state back
 *       into that inventory. A dynamic cascade would need per-segment state
 *       that the context cannot persist across save/load.</li>
 * </ul>
 *
 * <h2>Per-segment model</h2>
 * <p>For segment {@code i} with total molar holdup {@code h = H/N}, inlet
 * flows {@code x_j [mol/s]}, outlet flows {@code y_j [mol/s]} and reaction
 * rates {@code R_j} from the injected {@link CstrReactionModel}:</p>
 * <pre>
 *   y_j = x_j + R_j(holdup at y, T_i)          (steady mole balance)
 *   h_j = h * y_j / sum(y)                     (well-mixed segment composition)
 *   sum(x_j) * h_in(T_in) + Q_i = sum(y_j) * h_out(T_i)   (steady energy balance)
 * </pre>
 * <p>Species enthalpies come from the injected {@link ThermoApi.EnthalpyService}
 * and the segment heat capacity from the injected
 * {@link ThermoApi.EnergyBalanceModel}. Reaction heat is therefore the
 * formation-enthalpy change of the reaction and is never added twice (the same
 * single-basis rule as every P3 device). The energy balance is solved per
 * segment: the isothermal mode holds a setpoint and reports the implied utility
 * duty, while the adiabatic/duty mode solves {@code T_i} from the segment
 * balance. The non-linear mole balance is solved per segment with damped
 * Newton iterations over finite-difference Jacobians (falling back to damped
 * successive substitution); a non-converged stage is a structured
 * {@link PfrDiagnostics#PFR_NOT_CONVERGED} failure, never a silently truncated
 * result.</p>
 *
 * <h2>Interfaces</h2>
 * <ul>
 *   <li>ports: one liquid feed {@code in} and one liquid outlet {@code out}
 *       (an unconnected outlet is allowed for diagnostics-only use);</li>
 *   <li>the context inventory is the reactor holdup: its total amount defines
 *       the residence time {@code tau = H / F_in} (pre-charge it before the
 *       first solve) and it is updated to the lumped segment state afterwards;</li>
 *   <li>{@link #residenceTimeSeconds()}, {@link #pressurePa()},
 *       {@link #outletTemperatureK()}, {@link #lastInlet()} and
 *       {@link #lastOutlet()} expose the last solve-step interface values;</li>
 *   <li>{@link #lastResult()} exposes the full immutable segment profile.</li>
 * </ul>
 *
 * <h2>Parameters (all optional)</h2>
 * <ul>
 *   <li>{@code segment_count}: cascade size, integer 1..100 (default 20);</li>
 *   <li>{@code temperature_k}: isothermal setpoint; when absent the reactor is
 *       adiabatic unless a duty is supplied. Mutually exclusive with
 *       {@code heat_duty_w};</li>
 *   <li>{@code heat_duty_w}: total external duty, split equally over the
 *       segments (default 0);</li>
 *   <li>{@code pressure_pa}: uniform reactor pressure (default: feed pressure
 *       minus {@code pressure_drop_pa});</li>
 *   <li>{@code pressure_drop_pa}: pressure drop used only to derive the default
 *       outlet pressure (default 0);</li>
 *   <li>{@code minimum_flow_mol_per_s}: feed total flow below which the device
 *       reports {@link PfrDiagnostics#PFR_NO_FLOW} (default 0, i.e. any
 *       non-zero flow);</li>
 *   <li>{@code max_residence_time_s}: residence-time limit (default 1e8 s);</li>
 *   <li>{@code min_temperature_k} / {@code max_temperature_k}: segment
 *       temperature window (default 1 K / 10000 K);</li>
 *   <li>{@code stage_tolerance}: relative mole-balance tolerance
 *       (default 1e-9);</li>
 *   <li>{@code max_stage_iterations}: iteration budget per segment mole
 *       balance (default 200).</li>
 * </ul>
 *
 * <p>The device is single-threaded and owns scratch buffers; create one
 * instance per flowsheet device and do not share it between threads.</p>
 */
public final class PfrDevice extends AbstractFlowDevice
{
    /** Default cascade size (equal CSTR segments). */
    public static final int DEFAULT_SEGMENT_COUNT = 20;
    /** Smallest allowed cascade size; 1 is exactly one analytic CSTR. */
    public static final int MIN_SEGMENT_COUNT = 1;
    /** Largest allowed cascade size. */
    public static final int MAX_SEGMENT_COUNT = 100;

    public static final String PARAMETER_SEGMENT_COUNT = "segment_count";
    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_HEAT_DUTY = "heat_duty_w";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_PRESSURE_DROP = "pressure_drop_pa";
    public static final String PARAMETER_MINIMUM_FLOW = "minimum_flow_mol_per_s";
    public static final String PARAMETER_MAX_RESIDENCE_TIME = "max_residence_time_s";
    public static final String PARAMETER_MINIMUM_TEMPERATURE = "min_temperature_k";
    public static final String PARAMETER_MAXIMUM_TEMPERATURE = "max_temperature_k";
    public static final String PARAMETER_TOLERANCE = "stage_tolerance";
    public static final String PARAMETER_MAX_ITERATIONS = "max_stage_iterations";

    /** Default relative mole-balance tolerance. */
    private static final double DEFAULT_TOLERANCE = 1.0e-9;
    /** Default per-segment iteration budget. */
    private static final int DEFAULT_MAX_ITERATIONS = 200;
    /** Default relative steady energy-balance tolerance. */
    private static final double DEFAULT_ENERGY_TOLERANCE = 1.0e-9;
    /** Default per-segment energy iteration budget. */
    private static final int DEFAULT_MAX_ENERGY_ITERATIONS = 100;
    /** Default residence-time limit, s. */
    private static final double DEFAULT_MAX_RESIDENCE_TIME = 1.0e8;
    /** Default segment temperature window, K. */
    private static final double DEFAULT_MINIMUM_TEMPERATURE = 1.0;
    private static final double DEFAULT_MAXIMUM_TEMPERATURE = 1.0e4;

    /** Species tracked by one solve step; the reaction model may not exceed it. */
    private static final int MAX_SPECIES = 64;
    /** Species-expansion restarts allowed while discovering products. */
    private static final int MAX_SPECIES_EXPANSIONS = 8;
    /** Damped fixed-point step lengths tried when a Newton step fails. */
    private static final double[] FIXED_POINT_WEIGHTS = {0.5, 0.25, 0.125};
    /** Consecutive iterations without residual improvement before giving up. */
    private static final int MAX_STAGNATIONS = 6;
    /** Line-search halvings per Newton step. */
    private static final int MAX_LINE_SEARCH_HALVINGS = 24;

    private final ThermoApi.EnthalpyService enthalpyService;
    private final ThermoApi.EnergyBalanceModel energyBalance;
    private final CstrReactionModel reactionModel;
    private final int defaultSegmentCount;

    // --------------------------------------------------------------- species -
    private final SpeciesId[] speciesSlots = new SpeciesId[MAX_SPECIES];
    private final Map<SpeciesId, Integer> speciesIndex = new LinkedHashMap<>();
    private int speciesCount;

    // ----------------------------------------------------------- work arrays -
    private final double[] feedAligned = new double[MAX_SPECIES];
    private final double[] yFlow = new double[MAX_SPECIES];
    private final double[] ratesNow = new double[MAX_SPECIES];
    private final double[] gResidual = new double[MAX_SPECIES];
    private final double[] gPlus = new double[MAX_SPECIES];
    private final double[] gMinus = new double[MAX_SPECIES];
    private final double[] gTrial = new double[MAX_SPECIES];
    private final double[] trialFlow = new double[MAX_SPECIES];
    private final double[] delta = new double[MAX_SPECIES];
    private final double[] rhs = new double[MAX_SPECIES];
    private final double[] lumpedAmounts = new double[MAX_SPECIES];
    private final double[][] jacobian = new double[MAX_SPECIES][MAX_SPECIES];
    private final ArrayInventory stageHoldup = new ArrayInventory();
    private final ArrayMaterialStream lastInletStream = new ArrayMaterialStream();
    private final ArrayMaterialStream lastOutletStream = new ArrayMaterialStream();

    // ------------------------------------------------------- segment profile -
    private double[][] stageFlows = new double[0][];
    private double[] stageTemperatures = new double[0];
    private double[] stageTotalFlows = new double[0];

    // ----------------------------------------------------- active evaluation -
    private Evaluation activeEvaluation;
    private Phase activeHoldupPhase = Phase.LIQUID;
    private double activeSegmentHoldupMol;
    private int activeSegmentIndex;

    // -------------------------------------------------------------- results -
    private boolean evaluated;
    private int lastSegmentCount;
    private int lastSpeciesCount;
    private double lastSegmentHoldupMol;
    private double lastResidenceTimeSeconds;
    private double lastPressurePa;
    private double lastInletTotalMolarFlow;
    private double lastOutletTotalMolarFlow;
    private double lastInletEnthalpyW;
    private double lastOutletEnthalpyW;
    private double lastOutletTemperatureK;
    private double lastDutyW;
    private boolean lastIsothermal;
    private PfrResult lastResultCache;

    /** Default cascade size, default 20 segments. */
    public PfrDevice(String id,
                     ThermoApi.EnthalpyService enthalpyService,
                     ThermoApi.EnergyBalanceModel energyBalance,
                     CstrReactionModel reactionModel)
    {
        this(id, DEFAULT_SEGMENT_COUNT, enthalpyService, energyBalance, reactionModel);
    }

    /** Cascade with an explicit default segment count (1..100), overridable per solve step. */
    public PfrDevice(String id,
                     int defaultSegmentCount,
                     ThermoApi.EnthalpyService enthalpyService,
                     ThermoApi.EnergyBalanceModel energyBalance,
                     CstrReactionModel reactionModel)
    {
        super(id, List.<PortSpec>of(inlet("in"), outlet("out", PortType.LIQUID)));
        if (defaultSegmentCount < MIN_SEGMENT_COUNT || defaultSegmentCount > MAX_SEGMENT_COUNT)
            throw new IllegalArgumentException("default segment count must be within " + MIN_SEGMENT_COUNT + ".."
                    + MAX_SEGMENT_COUNT + ", got " + defaultSegmentCount);
        this.defaultSegmentCount = defaultSegmentCount;
        this.enthalpyService = Objects.requireNonNull(enthalpyService, "enthalpy service");
        this.energyBalance = Objects.requireNonNull(energyBalance, "energy balance");
        this.reactionModel = Objects.requireNonNull(reactionModel, "reaction model");
    }

    // ------------------------------------------------------------------
    // solve step
    // ------------------------------------------------------------------

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        Inventory inventory = context.inventory();
        verifyInventory(inventory, "PFR holdup");
        Phase holdupPhase = inventory.phase();
        if (holdupPhase == null)
            throw failure(PfrDiagnostics.PFR_UNSUPPORTED_PHASE,
                    "PFR '" + id() + "' holdup has no phase");
        if (holdupPhase == Phase.GAS || holdupPhase == Phase.SOLID)
            throw failure(PfrDiagnostics.PFR_UNSUPPORTED_PHASE,
                    "PFR '" + id() + "' is a liquid-phase unit at tier 1; holdup phase is " + holdupPhase);

        MaterialStream in = input(context, "in");
        if (in == null)
            throw failure(PfrDiagnostics.PFR_NO_FLOW,
                    "PFR '" + id() + "' has no feed stream connected to input port 'in'");
        verifyStream(in, "PFR feed");
        if (!(in.pressurePa() > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "PFR '" + id() + "' feed pressure must be > 0 Pa for the enthalpy basis, got "
                            + in.pressurePa() + " Pa");
        Phase feedPhase = in.phase();
        if (feedPhase == Phase.GAS || feedPhase == Phase.SOLID)
            throw failure(PfrDiagnostics.PFR_UNSUPPORTED_PHASE,
                    "PFR '" + id() + "' feed must be liquid or aqueous at tier 1, got " + feedPhase);

        Map<SpeciesId, Double> feedFlows = flowsOf(in);
        double feedTotal = 0.0;
        for (double flow : feedFlows.values()) feedTotal += flow;
        double minimumFlow = nonNegativeParameter(context, PARAMETER_MINIMUM_FLOW, 0.0);
        if (!(feedTotal > minimumFlow))
            throw failure(PfrDiagnostics.PFR_NO_FLOW,
                    "PFR '" + id() + "' feed total flow " + feedTotal + " mol/s is not above the configured minimum "
                            + minimumFlow + " mol/s");

        double holdupMol = inventory.totalAmount();
        if (!Double.isFinite(holdupMol) || !(holdupMol > 0.0))
            throw failure(PfrDiagnostics.PFR_NO_HOLDUP,
                    "PFR '" + id() + "' holdup must be finite and > 0 mol; pre-charge the inventory, got " + holdupMol);

        int segments = segmentCount(context);
        ensureStageCapacity(segments);

        double pressureDrop = nonNegativeParameter(context, PARAMETER_PRESSURE_DROP, 0.0);
        double defaultPressure = in.pressurePa() - pressureDrop;
        if (!Double.isFinite(defaultPressure) || !(defaultPressure > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "PFR '" + id() + "' outlet pressure after a " + pressureDrop
                            + " Pa drop is " + defaultPressure + " Pa; it must stay > 0");
        double pressure = positiveParameter(context, PARAMETER_PRESSURE, defaultPressure);

        double duty = parameter(context, PARAMETER_HEAT_DUTY, 0.0);
        Double isothermalParameter = context.parameters().get(PARAMETER_TEMPERATURE);
        boolean isothermal = isothermalParameter != null;
        double isothermalTemperature = isothermal ? isothermalParameter : Double.NaN;
        if (isothermal)
        {
            if (!Double.isFinite(isothermalTemperature) || !(isothermalTemperature > 0.0))
                throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                        "parameter '" + PARAMETER_TEMPERATURE + "' must be finite and > 0 K, got "
                                + isothermalTemperature);
            if (duty != 0.0)
                throw failure(PfrDiagnostics.PFR_INCONSISTENT_PARAMETERS,
                        "PFR '" + id() + "' cannot combine an isothermal setpoint with heat_duty_w; "
                                + "in isothermal mode the utility duty is implied by the setpoint");
        }

        double minimumTemperature = positiveParameter(context, PARAMETER_MINIMUM_TEMPERATURE,
                DEFAULT_MINIMUM_TEMPERATURE);
        double maximumTemperature = positiveParameter(context, PARAMETER_MAXIMUM_TEMPERATURE,
                DEFAULT_MAXIMUM_TEMPERATURE);
        if (!(maximumTemperature > minimumTemperature))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "PFR '" + id() + "' max_temperature_k (" + maximumTemperature
                            + ") must be above min_temperature_k (" + minimumTemperature + ")");
        if (isothermal && (isothermalTemperature < minimumTemperature
                || isothermalTemperature > maximumTemperature))
            throw failure(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE,
                    "PFR '" + id() + "' isothermal setpoint " + isothermalTemperature
                            + " K is outside the configured range [" + minimumTemperature + ", "
                            + maximumTemperature + "] K");

        double tolerance = positiveParameter(context, PARAMETER_TOLERANCE, DEFAULT_TOLERANCE);
        int maxIterations = integralParameter(context, PARAMETER_MAX_ITERATIONS, DEFAULT_MAX_ITERATIONS,
                1, 10_000);
        double maxResidenceTime = positiveParameter(context, PARAMETER_MAX_RESIDENCE_TIME,
                DEFAULT_MAX_RESIDENCE_TIME);
        double residenceTime = holdupMol / feedTotal;
        if (!Double.isFinite(residenceTime) || residenceTime > maxResidenceTime)
            throw failure(PfrDiagnostics.PFR_RESIDENCE_TIME_OUT_OF_RANGE,
                    "PFR '" + id() + "' residence time " + residenceTime + " s exceeds the configured limit "
                            + maxResidenceTime + " s");

        Evaluation evaluation = new Evaluation(feedFlows, feedTotal, feedPhase, in.temperatureK(),
                in.pressurePa(), holdupMol, segments, pressure, duty, isothermal, isothermalTemperature,
                tolerance, maxIterations, DEFAULT_ENERGY_TOLERANCE, DEFAULT_MAX_ENERGY_ITERATIONS,
                minimumTemperature, maximumTemperature, context.dtSeconds());
        activeEvaluation = evaluation;
        activeHoldupPhase = holdupPhase;
        activeSegmentHoldupMol = holdupMol / segments;
        activeSegmentIndex = 0;
        beginEvaluation(feedFlows);

        int expansions = 0;
        while (true)
        {
            try
            {
                runCascade(evaluation);
                break;
            }
            catch (SpeciesExpansion expansion)
            {
                expansions++;
                if (expansions > MAX_SPECIES_EXPANSIONS)
                    throw failure(PfrDiagnostics.PFR_REACTION_FAILURE,
                            "PFR '" + id() + "' reaction model kept adding species (more than "
                                    + MAX_SPECIES_EXPANSIONS + " restarts in one solve step)");
            }
        }

        finishEvaluation(evaluation, inventory, output(context, "out"));
    }

    // ------------------------------------------------------------------
    // cascade
    // ------------------------------------------------------------------

    private void runCascade(Evaluation evaluation) throws DeviceException
    {
        alignFeed(evaluation.feedFlows());
        int segments = evaluation.segments();
        double dutyPerSegment = evaluation.dutyTotalW() / segments;
        for (int segment = 0; segment < segments; segment++)
        {
            activeSegmentIndex = segment;
            double inletTemperature = segment == 0 ? evaluation.feedTemperatureK() : stageTemperatures[segment - 1];
            Phase inletPhase = segment == 0 ? evaluation.feedPhase() : activeHoldupPhase;
            double inletPressure = segment == 0 ? evaluation.feedPressurePa() : evaluation.pressurePa();
            double stageTemperature;
            if (evaluation.isothermal())
            {
                stageTemperature = evaluation.isothermalTemperatureK();
                solveStageComposition(stageTemperature, activeSegmentHoldupMol, evaluation);
            }
            else
            {
                stageTemperature = solveStageTemperature(inletTemperature, inletPhase, inletPressure,
                        dutyPerSegment, evaluation);
            }
            checkTemperature(stageTemperature, evaluation);
            double total = totalFlow(yFlow);
            if (!Double.isFinite(total) || !(total > 0.0))
                throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                        "PFR '" + id() + "' segment " + segment + " total flow became " + total + " mol/s");
            stageTemperatures[segment] = stageTemperature;
            stageTotalFlows[segment] = total;
            System.arraycopy(yFlow, 0, stageFlows[segment], 0, speciesCount);
            // the next segment sees this segment's outlet as its feed
            System.arraycopy(yFlow, 0, feedAligned, 0, speciesCount);
        }
    }

    private void finishEvaluation(Evaluation evaluation, Inventory inventory, MutableMaterialStream outlet)
            throws DeviceException
    {
        int segments = evaluation.segments();
        int last = segments - 1;
        double outletTemperature = stageTemperatures[last];
        int lastSpecies = speciesCount;

        lastSegmentCount = segments;
        lastSpeciesCount = lastSpecies;
        lastSegmentHoldupMol = activeSegmentHoldupMol;
        lastResidenceTimeSeconds = evaluation.holdupMol() / evaluation.feedTotalMolarFlow();
        lastPressurePa = evaluation.pressurePa();
        lastInletTotalMolarFlow = evaluation.feedTotalMolarFlow();
        lastOutletTotalMolarFlow = stageTotalFlows[last];
        lastOutletTemperatureK = outletTemperature;
        lastInletEnthalpyW = inletEnthalpyW(evaluation.feedFlows(), evaluation.feedPhase(),
                evaluation.feedTemperatureK(), evaluation.feedPressurePa());
        lastOutletEnthalpyW = outletEnthalpyW(outletTemperature, evaluation.pressurePa());
        lastDutyW = evaluation.dutyTotalW();
        lastIsothermal = evaluation.isothermal();

        // lumped segment state: each segment contributes its constant total holdup
        // with its own outlet composition, so the inventory total amount is H
        Arrays.fill(lumpedAmounts, 0.0);
        for (int segment = 0; segment < segments; segment++)
        {
            double total = stageTotalFlows[segment];
            double factor = activeSegmentHoldupMol / total;
            for (int index = 0; index < lastSpecies; index++)
            {
                double flow = stageFlows[segment][index];
                if (flow > 0.0) lumpedAmounts[index] += factor * flow;
            }
        }
        inventory.clear();
        for (int index = 0; index < lastSpecies; index++)
        {
            if (lumpedAmounts[index] > 0.0) inventory.setAmount(speciesSlots[index], lumpedAmounts[index]);
        }
        inventory.setTemperatureK(outletTemperature);
        inventory.setPressurePa(evaluation.pressurePa());
        inventory.setPhase(activeHoldupPhase);

        writeStream(lastInletStream, evaluation.feedFlows(), evaluation.feedTemperatureK(),
                evaluation.feedPressurePa(), evaluation.feedPhase());
        LinkedHashMap<SpeciesId, Double> outletFlows = new LinkedHashMap<>();
        for (int index = 0; index < lastSpecies; index++)
        {
            if (yFlow[index] > 0.0) outletFlows.put(speciesSlots[index], yFlow[index]);
        }
        writeStream(lastOutletStream, outletFlows, outletTemperature, evaluation.pressurePa(), activeHoldupPhase);
        if (outlet != null)
            writeStream(outlet, outletFlows, outletTemperature, evaluation.pressurePa(), activeHoldupPhase);

        lastResultCache = buildResult();
        evaluated = true;
    }

    // ------------------------------------------------------------------
    // per-segment mole balance
    // ------------------------------------------------------------------

    /**
     * Solves the steady segment mole balance {@code y = x + R(y)} for the
     * current inlet ({@link #feedAligned}) at the given temperature and leaves
     * the accepted outlet flows in {@link #yFlow}.
     */
    private void solveStageComposition(double temperatureK, double segmentHoldupMol, Evaluation evaluation)
            throws DeviceException
    {
        int count = speciesCount;
        double scale = Math.max(1.0, evaluation.feedTotalMolarFlow());
        for (int index = 0; index < count; index++)
        {
            double inlet = feedAligned[index];
            yFlow[index] = inlet > 0.0 ? inlet : 1.0e-12 * scale;
        }

        int stagnations = 0;
        double norm = Double.NaN;
        for (int iteration = 0; iteration < evaluation.maxIterations(); iteration++)
        {
            norm = residualInto(gResidual, yFlow, temperatureK, segmentHoldupMol, evaluation);
            if (norm <= evaluation.tolerance()) return;

            boolean newton = buildJacobian(temperatureK, segmentHoldupMol, evaluation, count);
            if (newton)
            {
                for (int row = 0; row < count; row++) rhs[row] = -gResidual[row];
                newton = solveLinearSystem(count, jacobian, rhs);
                if (newton) System.arraycopy(rhs, 0, delta, 0, count);
            }
            if (!newton)
            {
                for (int index = 0; index < count; index++) delta[index] = -gResidual[index];
            }

            double lambda = newton ? 1.0 : 0.5;
            boolean accepted = false;
            for (int halving = 0; halving < MAX_LINE_SEARCH_HALVINGS && !accepted; halving++)
            {
                if (!applyStep(lambda, count, scale))
                {
                    lambda *= 0.5;
                    continue;
                }
                double trialNorm = residualInto(gTrial, trialFlow, temperatureK, segmentHoldupMol, evaluation);
                if (trialNorm < norm)
                {
                    System.arraycopy(trialFlow, 0, yFlow, 0, count);
                    norm = trialNorm;
                    accepted = true;
                }
                else
                {
                    lambda *= 0.5;
                }
            }
            if (!accepted)
            {
                for (double weight : FIXED_POINT_WEIGHTS)
                {
                    for (int index = 0; index < count; index++)
                        trialFlow[index] = Math.max(0.0, yFlow[index] - weight * gResidual[index]);
                    double trialNorm = residualInto(gTrial, trialFlow, temperatureK, segmentHoldupMol, evaluation);
                    if (trialNorm < norm)
                    {
                        System.arraycopy(trialFlow, 0, yFlow, 0, count);
                        norm = trialNorm;
                        accepted = true;
                        break;
                    }
                }
            }
            if (!accepted)
            {
                stagnations++;
                if (stagnations > MAX_STAGNATIONS)
                    throw failure(PfrDiagnostics.PFR_NOT_CONVERGED,
                            "PFR '" + id() + "' segment " + activeSegmentIndex + " mole balance stalled at T = "
                                    + temperatureK + " K (relative residual " + norm + ")");
            }
            else
            {
                stagnations = 0;
                if (norm <= evaluation.tolerance()) return;
            }
            if (!Double.isFinite(norm))
                throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                        "PFR '" + id() + "' segment " + activeSegmentIndex + " residual became non-finite");
        }
        throw failure(PfrDiagnostics.PFR_NOT_CONVERGED,
                "PFR '" + id() + "' segment " + activeSegmentIndex + " mole balance did not converge in "
                        + evaluation.maxIterations() + " iterations at T = " + temperatureK
                        + " K (relative residual " + norm + ")");
    }

    /**
     * Builds the segment holdup from {@code flows} and evaluates the reaction
     * callback, then stores the residual {@code y - x - R} in {@code target}.
     * Returns the maximum residual relative to the feed total flow.
     */
    private double residualInto(double[] target, double[] flows, double temperatureK, double segmentHoldupMol,
                                Evaluation evaluation) throws DeviceException
    {
        double total = totalFlow(flows);
        if (!Double.isFinite(total) || !(total > 0.0))
            throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex + " trial flow became " + total + " mol/s");
        buildStageHoldup(flows, total, temperatureK, segmentHoldupMol, evaluation);
        Map<SpeciesId, Double> rates = reactionRates(temperatureK, stageHoldup, evaluation.dtSeconds());
        alignRates(rates);
        double scale = Math.max(1.0, evaluation.feedTotalMolarFlow());
        double norm = 0.0;
        for (int index = 0; index < speciesCount; index++)
        {
            double residual = flows[index] - feedAligned[index] - ratesNow[index];
            if (!Double.isFinite(residual))
                throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                        "PFR '" + id() + "' segment " + activeSegmentIndex + " residual for "
                                + speciesSlots[index] + " became non-finite");
            target[index] = residual;
            double magnitude = Math.abs(residual);
            if (magnitude > norm) norm = magnitude;
        }
        return norm / scale;
    }

    /** Finite-difference (central where possible) Jacobian of the segment residual. */
    private boolean buildJacobian(double temperatureK, double segmentHoldupMol, Evaluation evaluation, int count)
            throws DeviceException
    {
        for (int column = 0; column < count; column++)
        {
            double h = 1.0e-6 * Math.max(1.0, Math.abs(yFlow[column]));
            double plusStep = h;
            double minusStep = h;
            if (yFlow[column] - h < 0.0) minusStep = Math.max(0.0, yFlow[column] * 0.5);
            if (!(plusStep > 0.0) || !(minusStep > 0.0)) return false;

            System.arraycopy(yFlow, 0, trialFlow, 0, count);
            trialFlow[column] += plusStep;
            residualInto(gPlus, trialFlow, temperatureK, segmentHoldupMol, evaluation);

            System.arraycopy(yFlow, 0, trialFlow, 0, count);
            trialFlow[column] = Math.max(0.0, trialFlow[column] - minusStep);
            residualInto(gMinus, trialFlow, temperatureK, segmentHoldupMol, evaluation);

            double denominator = plusStep + (yFlow[column] - trialFlow[column]);
            if (!(denominator > 0.0)) return false;
            for (int row = 0; row < count; row++)
                jacobian[row][column] = (gPlus[row] - gMinus[row]) / denominator;
        }
        return true;
    }

    /** Builds the non-negative trial vector {@code y + lambda*delta}; false when unusable. */
    private boolean applyStep(double lambda, int count, double scale)
    {
        for (int index = 0; index < count; index++)
        {
            double value = yFlow[index] + lambda * delta[index];
            if (!Double.isFinite(value)) return false;
            if (value < 0.0)
            {
                if (value < -1.0e-12 * scale) return false;
                value = 0.0;
            }
            trialFlow[index] = value;
        }
        return true;
    }

    /** Gaussian elimination with partial pivoting; solves {@code matrix * x = vector} in place. */
    private static boolean solveLinearSystem(int size, double[][] matrix, double[] vector)
    {
        double scale = 0.0;
        for (int row = 0; row < size; row++)
        {
            for (int column = 0; column < size; column++)
                scale = Math.max(scale, Math.abs(matrix[row][column]));
        }
        if (!Double.isFinite(scale) || !(scale > 0.0)) return false;

        for (int column = 0; column < size; column++)
        {
            int pivot = column;
            double best = Math.abs(matrix[column][column]);
            for (int row = column + 1; row < size; row++)
            {
                double candidate = Math.abs(matrix[row][column]);
                if (candidate > best)
                {
                    best = candidate;
                    pivot = row;
                }
            }
            if (best <= 1.0e-14 * scale) return false;
            if (pivot != column)
            {
                double[] swap = matrix[pivot];
                matrix[pivot] = matrix[column];
                matrix[column] = swap;
                double value = vector[pivot];
                vector[pivot] = vector[column];
                vector[column] = value;
            }
            double diagonal = matrix[column][column];
            for (int row = column + 1; row < size; row++)
            {
                double factor = matrix[row][column] / diagonal;
                if (factor == 0.0) continue;
                matrix[row][column] = 0.0;
                for (int inner = column + 1; inner < size; inner++)
                    matrix[row][inner] -= factor * matrix[column][inner];
                vector[row] -= factor * vector[column];
            }
        }
        for (int row = size - 1; row >= 0; row--)
        {
            double sum = vector[row];
            for (int column = row + 1; column < size; column++) sum -= matrix[row][column] * vector[column];
            double value = sum / matrix[row][row];
            if (!Double.isFinite(value)) return false;
            vector[row] = value;
        }
        return true;
    }

    // ------------------------------------------------------------------
    // per-segment energy balance
    // ------------------------------------------------------------------

    /**
     * Solves the segment temperature of the steady energy balance
     * {@code E_in + Q = E_out(T)} with a Newton/bisection hybrid on the
     * configured temperature window.
     */
    private double solveStageTemperature(double inletTemperatureK, Phase inletPhase, double inletPressurePa,
                                         double dutyW, Evaluation evaluation) throws DeviceException
    {
        double lower = Math.max(evaluation.minimumTemperatureK(), 1.0e-6);
        double upper = evaluation.maximumTemperatureK();
        double inletEnthalpy = inletEnthalpyW(feedAligned, inletPhase, inletTemperatureK, inletPressurePa);
        double energyScale = Math.max(1.0, Math.abs(inletEnthalpy) + Math.abs(dutyW));
        double lo = lower;
        double hi = upper;
        double temperature = Math.min(Math.max(inletTemperatureK, lo), hi);
        double previousResidual = Double.NaN;
        for (int iteration = 0; iteration < evaluation.maxEnergyIterations(); iteration++)
        {
            solveStageComposition(temperature, activeSegmentHoldupMol, evaluation);
            double residual = inletEnthalpy + dutyW - outletEnthalpyW(temperature, evaluation.pressurePa());
            if (!Double.isFinite(residual))
                throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                        "PFR '" + id() + "' segment " + activeSegmentIndex + " energy residual became non-finite");
            if (Math.abs(residual) <= evaluation.energyTolerance() * energyScale) return temperature;

            if (residual > 0.0) lo = Math.max(lo, temperature);
            else hi = Math.min(hi, temperature);
            if (hi - lo <= 1.0e-9 * Math.max(1.0, Math.abs(temperature)))
            {
                if (residual > 0.0 && hi >= upper)
                    throw failure(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE,
                            "PFR '" + id() + "' segment " + activeSegmentIndex
                                    + " steady energy balance needs a temperature above max_temperature_k ("
                                    + upper + " K)");
                if (residual < 0.0 && lo <= lower)
                    throw failure(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE,
                            "PFR '" + id() + "' segment " + activeSegmentIndex
                                    + " steady energy balance needs a temperature below min_temperature_k ("
                                    + lower + " K)");
                throw failure(PfrDiagnostics.PFR_NOT_CONVERGED,
                        "PFR '" + id() + "' segment " + activeSegmentIndex
                                + " energy balance bracket collapsed without convergence");
            }

            double heatCapacityWPerK = outletHeatCapacityWPerK(temperature, activeSegmentHoldupMol);
            double next = heatCapacityWPerK > 0.0 && Double.isFinite(heatCapacityWPerK)
                    ? temperature + residual / heatCapacityWPerK
                    : 0.5 * (lo + hi);
            if (!Double.isFinite(next) || next <= lo || next >= hi) next = 0.5 * (lo + hi);
            double maximumStep = Math.max(20.0, 0.25 * temperature);
            next = Math.min(Math.max(next, temperature - maximumStep), temperature + maximumStep);
            next = Math.min(Math.max(next, lo + 1.0e-12), hi - 1.0e-12);
            if (!Double.isNaN(previousResidual) && Math.signum(previousResidual) != Math.signum(residual)
                    && Math.abs(residual) > Math.abs(previousResidual))
                next = temperature + 0.5 * (next - temperature);
            previousResidual = residual;
            temperature = next;
        }
        throw failure(PfrDiagnostics.PFR_NOT_CONVERGED,
                "PFR '" + id() + "' segment " + activeSegmentIndex + " energy balance did not converge in "
                        + evaluation.maxEnergyIterations() + " iterations");
    }

    // ------------------------------------------------------------------
    // state helpers
    // ------------------------------------------------------------------

    private void beginEvaluation(Map<SpeciesId, Double> feedFlows) throws DeviceException
    {
        speciesIndex.clear();
        speciesCount = 0;
        Arrays.fill(feedAligned, 0.0);
        Arrays.fill(yFlow, 0.0);
        for (SpeciesId species : feedFlows.keySet()) registerSpecies(species);
    }

    private void alignFeed(Map<SpeciesId, Double> feedFlows)
    {
        Arrays.fill(feedAligned, 0.0);
        for (Map.Entry<SpeciesId, Double> entry : feedFlows.entrySet())
        {
            Integer index = speciesIndex.get(entry.getKey());
            if (index != null) feedAligned[index] = entry.getValue();
        }
    }

    private int registerSpecies(SpeciesId species) throws DeviceException
    {
        if (species == null)
            throw failure(PfrDiagnostics.PFR_REACTION_FAILURE, "PFR '" + id() + "' received a null species id");
        Integer existing = speciesIndex.get(species);
        if (existing != null) return existing;
        if (speciesCount >= MAX_SPECIES)
            throw failure(PfrDiagnostics.PFR_SPECIES_LIMIT,
                    "PFR '" + id() + "' already tracks " + MAX_SPECIES
                            + " species; the reaction network is too large for one solve step");
        int index = speciesCount++;
        speciesSlots[index] = species;
        speciesIndex.put(species, index);
        feedAligned[index] = 0.0;
        yFlow[index] = 0.0;
        return index;
    }

    private void buildStageHoldup(double[] flows, double total, double temperatureK, double segmentHoldupMol,
                                  Evaluation evaluation)
    {
        stageHoldup.clear();
        stageHoldup.setTemperatureK(temperatureK);
        stageHoldup.setPressurePa(evaluation.pressurePa());
        stageHoldup.setPhase(activeHoldupPhase);
        for (int index = 0; index < speciesCount; index++)
        {
            double flow = flows[index];
            if (flow > 0.0) stageHoldup.setAmount(speciesSlots[index], segmentHoldupMol * flow / total);
        }
    }

    private Map<SpeciesId, Double> reactionRates(double temperatureK, Inventory holdup, double dtSeconds)
            throws DeviceException
    {
        Map<SpeciesId, Double> rates;
        try
        {
            rates = reactionModel.react(temperatureK, holdup, dtSeconds);
        }
        catch (RuntimeException exception)
        {
            throw failure(PfrDiagnostics.PFR_REACTION_FAILURE,
                    "PFR '" + id() + "' reaction model failed at " + temperatureK + " K: " + exception);
        }
        if (rates == null)
            throw failure(PfrDiagnostics.PFR_REACTION_FAILURE,
                    "PFR '" + id() + "' reaction model returned a null rate map");
        return rates;
    }

    /** Copies validated rates into {@link #ratesNow}; a new species requests a cascade restart. */
    private void alignRates(Map<SpeciesId, Double> rates) throws DeviceException
    {
        Arrays.fill(ratesNow, 0.0);
        for (Map.Entry<SpeciesId, Double> entry : rates.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double rate = entry.getValue();
            if (species == null || rate == null || !Double.isFinite(rate))
                throw failure(PfrDiagnostics.PFR_REACTION_FAILURE,
                        "PFR '" + id() + "' reaction model returned an invalid rate for " + species + ": " + rate);
            Integer index = speciesIndex.get(species);
            if (index == null)
            {
                registerSpecies(species);
                throw new SpeciesExpansion(species);
            }
            ratesNow[index] = rate;
        }
    }

    private double totalFlow(double[] flows)
    {
        double total = 0.0;
        for (int index = 0; index < speciesCount; index++) total += flows[index];
        return total;
    }

    // ------------------------------------------------------------------
    // thermo helpers
    // ------------------------------------------------------------------

    private double inletEnthalpyW(Map<SpeciesId, Double> flows, Phase phase, double temperatureK,
                                  double pressurePa) throws DeviceException
    {
        double total = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : flows.entrySet())
            total += entry.getValue() * molarEnthalpy(entry.getKey(), phase, temperatureK, pressurePa);
        return total;
    }

    private double inletEnthalpyW(double[] flows, Phase phase, double temperatureK, double pressurePa)
            throws DeviceException
    {
        double total = 0.0;
        for (int index = 0; index < speciesCount; index++)
        {
            if (flows[index] != 0.0) total += flows[index] * molarEnthalpy(speciesSlots[index], phase,
                    temperatureK, pressurePa);
        }
        return total;
    }

    private double outletEnthalpyW(double temperatureK, double pressurePa) throws DeviceException
    {
        double total = 0.0;
        for (int index = 0; index < speciesCount; index++)
        {
            if (yFlow[index] != 0.0) total += yFlow[index] * molarEnthalpy(speciesSlots[index],
                    activeHoldupPhase, temperatureK, pressurePa);
        }
        return total;
    }

    private double molarEnthalpy(SpeciesId species, Phase phase, double temperatureK, double pressurePa)
            throws DeviceException
    {
        try
        {
            return enthalpyService.molarEnthalpyJPerMol(species, phase, temperatureK, pressurePa);
        }
        catch (ThermoException exception)
        {
            throw failure(PfrDiagnostics.PFR_THERMO_UNAVAILABLE,
                    "PFR '" + id() + "' enthalpy of " + species + " at " + temperatureK + " K is unavailable: "
                            + exception.getMessage());
        }
    }

    /**
     * Outlet flow heat capacity {@code sum(y_j * Cp_j)} in W/K, obtained from
     * the injected energy-balance model for the segment holdup.
     */
    private double outletHeatCapacityWPerK(double temperatureK, double segmentHoldupMol) throws DeviceException
    {
        double total = totalFlow(yFlow);
        if (!(total > 0.0))
            throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex + " has no outlet flow");
        buildStageHoldup(yFlow, total, temperatureK, segmentHoldupMol, activeEvaluation);
        double heatCapacity;
        try
        {
            heatCapacity = energyBalance.heatCapacityJPerK(stageHoldup);
        }
        catch (ThermoException exception)
        {
            throw failure(PfrDiagnostics.PFR_THERMO_UNAVAILABLE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex + " heat capacity is unavailable: "
                            + exception.getMessage());
        }
        if (!Double.isFinite(heatCapacity) || !(heatCapacity > 0.0))
            throw failure(PfrDiagnostics.PFR_THERMO_UNAVAILABLE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex
                            + " heat capacity must be finite and > 0 J/K, got " + heatCapacity);
        return heatCapacity * total / segmentHoldupMol;
    }

    // ------------------------------------------------------------------
    // validation helpers
    // ------------------------------------------------------------------

    private void checkTemperature(double temperatureK, Evaluation evaluation) throws DeviceException
    {
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw failure(PfrDiagnostics.PFR_NON_FINITE_STATE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex + " temperature became " + temperatureK + " K");
        if (temperatureK < evaluation.minimumTemperatureK() || temperatureK > evaluation.maximumTemperatureK())
            throw failure(PfrDiagnostics.PFR_TEMPERATURE_OUT_OF_RANGE,
                    "PFR '" + id() + "' segment " + activeSegmentIndex + " temperature " + temperatureK
                            + " K is outside the configured range [" + evaluation.minimumTemperatureK() + ", "
                            + evaluation.maximumTemperatureK() + "] K");
    }

    private int segmentCount(DeviceContext context) throws DeviceException
    {
        double value = parameter(context, PARAMETER_SEGMENT_COUNT, defaultSegmentCount);
        double rounded = Math.rint(value);
        if (!Double.isFinite(value) || Math.abs(value - rounded) > 1.0e-9 * Math.max(1.0, Math.abs(value)))
            throw failure(PfrDiagnostics.PFR_INVALID_SEGMENT_COUNT,
                    "PFR '" + id() + "' segment_count must be an integer, got " + value);
        if (rounded < MIN_SEGMENT_COUNT || rounded > MAX_SEGMENT_COUNT)
            throw failure(PfrDiagnostics.PFR_INVALID_SEGMENT_COUNT,
                    "PFR '" + id() + "' segment_count must be within " + MIN_SEGMENT_COUNT + ".."
                            + MAX_SEGMENT_COUNT + ", got " + value);
        return (int) rounded;
    }

    private int integralParameter(DeviceContext context, String name, int fallback, int minimum, int maximum)
            throws DeviceException
    {
        double value = parameter(context, name, fallback);
        double rounded = Math.rint(value);
        if (!Double.isFinite(value) || Math.abs(value - rounded) > 1.0e-9 * Math.max(1.0, Math.abs(value)))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + name + "' must be an integer, got " + value);
        if (rounded < minimum || rounded > maximum)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + name + "' must be within " + minimum + ".." + maximum + ", got " + value);
        return (int) rounded;
    }

    private void ensureStageCapacity(int segments)
    {
        if (stageFlows.length >= segments) return;
        int capacity = Math.min(MAX_SEGMENT_COUNT,
                Math.max(segments, Math.max(8, stageFlows.length * 2)));
        stageFlows = new double[capacity][];
        for (int index = 0; index < capacity; index++) stageFlows[index] = new double[MAX_SPECIES];
        stageTemperatures = new double[capacity];
        stageTotalFlows = new double[capacity];
    }

    // ------------------------------------------------------------------
    // public read-only state
    // ------------------------------------------------------------------

    /** Configured default cascade size (the runtime parameter may override it). */
    public int defaultSegmentCount()
    {
        return defaultSegmentCount;
    }

    /** Segment count of the last solve step, or the configured default before the first. */
    public int segmentCount()
    {
        return evaluated ? lastSegmentCount : defaultSegmentCount;
    }

    /** Residence time of the last solve step, s ({@code NaN} before the first solve). */
    public double residenceTimeSeconds()
    {
        return evaluated ? lastResidenceTimeSeconds : Double.NaN;
    }

    /** Outlet pressure of the last solve step, Pa ({@code NaN} before the first solve). */
    public double pressurePa()
    {
        return evaluated ? lastPressurePa : Double.NaN;
    }

    /** Outlet temperature of the last solve step, K ({@code NaN} before the first solve). */
    public double outletTemperatureK()
    {
        return evaluated ? lastOutletTemperatureK : Double.NaN;
    }

    /** Feed total molar flow of the last solve step, mol/s ({@code NaN} before the first solve). */
    public double inletTotalMolarFlowPerSecond()
    {
        return evaluated ? lastInletTotalMolarFlow : Double.NaN;
    }

    /** Outlet total molar flow of the last solve step, mol/s ({@code NaN} before the first solve). */
    public double outletTotalMolarFlowPerSecond()
    {
        return evaluated ? lastOutletTotalMolarFlow : Double.NaN;
    }

    /** True when the last solve step ran with an isothermal setpoint. */
    public boolean isothermal()
    {
        return evaluated && lastIsothermal;
    }

    /** Feed stream snapshot of the last solve step, or empty before the first solve. */
    public Optional<MaterialStream> lastInlet()
    {
        return evaluated ? Optional.of(lastInletStream) : Optional.empty();
    }

    /** Outlet stream snapshot of the last solve step, or empty before the first solve. */
    public Optional<MaterialStream> lastOutlet()
    {
        return evaluated ? Optional.of(lastOutletStream) : Optional.empty();
    }

    /** Full immutable segment profile of the last successful solve step, or empty before the first. */
    public Optional<PfrResult> lastResult()
    {
        return Optional.ofNullable(lastResultCache);
    }

    /** Builds the immutable snapshot of the solve step that just finished. */
    private PfrResult buildResult()
    {
        List<PfrResult.SegmentState> segments = new java.util.ArrayList<>(lastSegmentCount);
        for (int segment = 0; segment < lastSegmentCount; segment++)
        {
            LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
            for (int index = 0; index < lastSpeciesCount; index++)
            {
                double flow = stageFlows[segment][index];
                if (flow > 0.0) flows.put(speciesSlots[index], flow);
            }
            segments.add(new PfrResult.SegmentState(segment, stageTemperatures[segment],
                    lastSegmentHoldupMol, flows));
        }
        return new PfrResult(lastSegmentCount, lastResidenceTimeSeconds, lastInletTotalMolarFlow,
                lastOutletTotalMolarFlow, lastPressurePa, lastInletEnthalpyW, lastOutletEnthalpyW, lastDutyW,
                lastIsothermal, segments);
    }

    // ------------------------------------------------------------------
    // internal types
    // ------------------------------------------------------------------

    /** Immutable per-solve-step inputs, shared by the cascade and its solvers. */
    private record Evaluation(Map<SpeciesId, Double> feedFlows,
                              double feedTotalMolarFlow,
                              Phase feedPhase,
                              double feedTemperatureK,
                              double feedPressurePa,
                              double holdupMol,
                              int segments,
                              double pressurePa,
                              double dutyTotalW,
                              boolean isothermal,
                              double isothermalTemperatureK,
                              double tolerance,
                              int maxIterations,
                              double energyTolerance,
                              int maxEnergyIterations,
                              double minimumTemperatureK,
                              double maximumTemperatureK,
                              double dtSeconds)
    {
    }

    /** Internal control flow: the reaction model introduced a species; re-run the cascade. */
    private static final class SpeciesExpansion extends RuntimeException
    {
        private static final long serialVersionUID = 1L;

        SpeciesExpansion(SpeciesId species)
        {
            super("new species " + species);
        }
    }
}
