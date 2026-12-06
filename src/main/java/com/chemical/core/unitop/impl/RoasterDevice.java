package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortSpec;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Segmented-CSTR roaster/calciner for one solid decomposition reaction.
 *
 * <h2>Reaction</h2>
 * <p>The default demonstration is the calcination of limestone</p>
 * <pre>
 *   CaCO3(s) -&gt; CaO(s) + CO2(g)
 * </pre>
 * <p>only the declared carbonate decomposes; every other solid passes through
 * unchanged and the produced gas joins the gas feed in the offgas. The
 * stoichiometry is fixed at one mole of carbonate in, one mole of oxide and one
 * mole of gas out, so Ca/C/O are conserved by construction; the device verifies
 * the three coupled species balances before writing its outlets.</p>
 *
 * <h2>Kinetics</h2>
 * <p>The solids side is modelled as {@code segment_count} equal CSTRs in
 * series. Each segment solves the steady CSTR conversion balance</p>
 * <pre>
 *   X_out = X_in + k(T) * tau_seg * (1 - X_out)^n
 *   k(T)  = A * exp(-Ea / (R * T))
 * </pre>
 * <p>with a bounded bisection ({@code X} can never leave {@code [X_in, 1]}).
 * The mean residence time is {@code solids_holdup_mol / total solid feed flow};
 * an explicit positive {@code residence_s} parameter overrides it. The reaction
 * order {@code n} defaults to 1 and may be 0 (zeroth order).</p>
 *
 * <h2>Ports</h2>
 * <p>{@code solid_in} (SOLID in), {@code gas_in} (GAS in), {@code solid_out}
 * (SOLID out), {@code offgas} (GAS out). Both outlets leave at the process
 * temperature; pressures are the respective inlet pressures.</p>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code temperature_k} (default solid inlet temperature, &gt; 0 K);</li>
 *   <li>{@code residence_s} (optional explicit mean residence time, &gt;= 0; 0 means
 *       derive it from holdup/feed);</li>
 *   <li>{@code segment_count} (integer 1..100, default 4);</li>
 *   <li>{@code o2_partial_pa} (gas atmosphere O2 partial pressure, &gt;= 0 Pa,
 *       recorded in the result; calcination itself is O2-independent);</li>
 *   <li>{@code rate_constant_per_s} (pre-exponential A, &gt; 0, default 1e6);</li>
 *   <li>{@code activation_energy_j_per_mol} (Ea, &gt;= 0, default 120000);</li>
 *   <li>{@code solids_holdup_mol} (solids inventory used for the residence time,
 *       &gt; 0, default 1.0);</li>
 *   <li>{@code reaction_order} (n, &gt;= 0, default 1.0).</li>
 * </ul>
 * <p>Missing, non-finite or out-of-domain parameters fail with
 * {@link UnitOpDiagnostics#INVALID_PARAMETER}.</p>
 */
public final class RoasterDevice extends AbstractFlowDevice
{
    public static final String PORT_SOLID_IN = "solid_in";
    public static final String PORT_GAS_IN = "gas_in";
    public static final String PORT_SOLID_OUT = "solid_out";
    public static final String PORT_OFFGAS = "offgas";

    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_RESIDENCE = "residence_s";
    public static final String PARAMETER_SEGMENT_COUNT = "segment_count";
    public static final String PARAMETER_O2_PARTIAL = "o2_partial_pa";
    public static final String PARAMETER_RATE_CONSTANT = "rate_constant_per_s";
    public static final String PARAMETER_ACTIVATION_ENERGY = "activation_energy_j_per_mol";
    public static final String PARAMETER_SOLIDS_HOLDUP = "solids_holdup_mol";
    public static final String PARAMETER_REACTION_ORDER = "reaction_order";

    public static final double DEFAULT_RATE_CONSTANT_PER_S = 1.0e6;
    public static final double DEFAULT_ACTIVATION_ENERGY_J_PER_MOL = 120_000.0;
    public static final double DEFAULT_SOLIDS_HOLDUP_MOL = 1.0;
    public static final double DEFAULT_REACTION_ORDER = 1.0;
    public static final int DEFAULT_SEGMENT_COUNT = 4;

    /** Stable diagnostic for an internal stoichiometry/material-balance failure. */
    public static final String DIAGNOSTIC_MATERIAL_BALANCE = "ROASTER_MATERIAL_BALANCE_FAILED";

    private static final double GAS_CONSTANT_J_PER_MOL_K = 8.314462618;
    private static final int MAX_SEGMENT_COUNT = 100;
    private static final int BISECTION_ITERATIONS = 100;
    private static final double BISECTION_TOLERANCE = 1.0e-12;

    /** Default demonstration species: limestone calcination. */
    public static final SpeciesId CALCIUM_CARBONATE = new SpeciesId("calcium_carbonate");
    public static final SpeciesId CALCIUM_OXIDE = new SpeciesId("calcium_oxide");
    public static final SpeciesId CARBON_DIOXIDE = new SpeciesId("carbon_dioxide");

    private final SpeciesId carbonate;
    private final SpeciesId oxide;
    private final SpeciesId gasProduct;
    private Result lastResult;

    /** Limestone-calcination roaster ({@code calcium_carbonate -> calcium_oxide + carbon_dioxide}). */
    public RoasterDevice(String id)
    {
        this(id, CALCIUM_CARBONATE, CALCIUM_OXIDE, CARBON_DIOXIDE);
    }

    /**
     * Roaster for an explicit one-to-one decomposition
     * {@code carbonate(s) -> oxide(s) + gasProduct(g)}.
     */
    public RoasterDevice(String id, SpeciesId carbonate, SpeciesId oxide, SpeciesId gasProduct)
    {
        super(id, List.of(
                inlet(PORT_SOLID_IN, PortType.SOLID),
                inlet(PORT_GAS_IN, PortType.GAS),
                outlet(PORT_SOLID_OUT, PortType.SOLID),
                outlet(PORT_OFFGAS, PortType.GAS)));
        this.carbonate = Objects.requireNonNull(carbonate, "carbonate species");
        this.oxide = Objects.requireNonNull(oxide, "oxide species");
        this.gasProduct = Objects.requireNonNull(gasProduct, "gas product species");
        if (carbonate.equals(oxide) || carbonate.equals(gasProduct) || oxide.equals(gasProduct))
            throw new IllegalArgumentException("carbonate, oxide and gas product must be distinct species");
    }

    public SpeciesId carbonate()
    {
        return carbonate;
    }

    public SpeciesId oxide()
    {
        return oxide;
    }

    public SpeciesId gasProduct()
    {
        return gasProduct;
    }

    /** Immutable summary of the last solve step, or {@code null} before the first evaluation. */
    public Result lastResult()
    {
        return lastResult;
    }

    /**
     * Result of one roaster step.
     *
     * @param conversion              final carbonate conversion, 0..1
     * @param rateConstantPerSecond   k(T) = A*exp(-Ea/RT), 1/s
     * @param residenceTimeS          mean solids residence time used, s
     * @param segmentCount            number of CSTR segments
     * @param decomposedMolPerSecond  carbonate decomposed, mol/s
     * @param temperatureK            process temperature, K
     * @param oxygenPartialPressurePa declared O2 atmosphere partial pressure, Pa
     * @param solidsHoldupMol         solids inventory used for the residence time, mol
     */
    public record Result(double conversion, double rateConstantPerSecond, double residenceTimeS,
                         int segmentCount, double decomposedMolPerSecond, double temperatureK,
                         double oxygenPartialPressurePa, double solidsHoldupMol)
    {
        public Result
        {
            if (!(conversion >= 0.0 && conversion <= 1.0))
                throw new IllegalArgumentException("conversion must be within 0..1");
            if (!Double.isFinite(rateConstantPerSecond) || rateConstantPerSecond < 0.0)
                throw new IllegalArgumentException("rate constant must be finite and >= 0");
            if (!Double.isFinite(residenceTimeS) || residenceTimeS < 0.0)
                throw new IllegalArgumentException("residence time must be finite and >= 0");
            if (segmentCount < 1) throw new IllegalArgumentException("segment count must be >= 1");
            if (!Double.isFinite(decomposedMolPerSecond) || decomposedMolPerSecond < 0.0)
                throw new IllegalArgumentException("decomposed amount must be finite and >= 0");
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("temperature must be finite and > 0 K");
            if (!Double.isFinite(oxygenPartialPressurePa) || oxygenPartialPressurePa < 0.0)
                throw new IllegalArgumentException("O2 partial pressure must be finite and >= 0");
            if (!Double.isFinite(solidsHoldupMol) || solidsHoldupMol <= 0.0)
                throw new IllegalArgumentException("solids holdup must be finite and > 0");
        }
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream solid = requireInput(context, PORT_SOLID_IN);
        MaterialStream gas = requireInput(context, PORT_GAS_IN);
        verifyStream(solid, "roaster solid feed");
        verifyStream(gas, "roaster gas feed");

        double temperatureK = positiveParameter(context, PARAMETER_TEMPERATURE, solid.temperatureK());
        double rateConstantPerSecond = positiveParameter(context, PARAMETER_RATE_CONSTANT,
                DEFAULT_RATE_CONSTANT_PER_S);
        double activationEnergy = nonNegativeParameter(context, PARAMETER_ACTIVATION_ENERGY,
                DEFAULT_ACTIVATION_ENERGY_J_PER_MOL);
        double solidsHoldupMol = positiveParameter(context, PARAMETER_SOLIDS_HOLDUP,
                DEFAULT_SOLIDS_HOLDUP_MOL);
        double oxygenPartialPa = nonNegativeParameter(context, PARAMETER_O2_PARTIAL, 0.0);
        double reactionOrder = nonNegativeParameter(context, PARAMETER_REACTION_ORDER,
                DEFAULT_REACTION_ORDER);
        int segments = segmentCount(context);

        double residenceOverride = parameter(context, PARAMETER_RESIDENCE, 0.0);
        if (!Double.isFinite(residenceOverride) || residenceOverride < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + PARAMETER_RESIDENCE + "' must be finite and >= 0, got "
                            + residenceOverride);

        double rateConstant = rateConstantPerSecond
                * Math.exp(-activationEnergy / (GAS_CONSTANT_J_PER_MOL_K * temperatureK));
        if (!Double.isFinite(rateConstant) || rateConstant < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "roaster rate constant is invalid: " + rateConstant);

        double totalSolidsFlow = solid.totalMolarFlow();
        double carbonateInFlow = solid.molarFlow(carbonate);
        double residenceTimeS;
        if (residenceOverride > 0.0)
            residenceTimeS = residenceOverride;
        else if (totalSolidsFlow > 0.0)
            residenceTimeS = solidsHoldupMol / totalSolidsFlow;
        else
            residenceTimeS = 0.0;
        if (!Double.isFinite(residenceTimeS) || residenceTimeS < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "roaster residence time is invalid: " + residenceTimeS);

        double conversion = 0.0;
        if (carbonateInFlow > 0.0 && residenceTimeS > 0.0)
        {
            double tauPerSegment = residenceTimeS / segments;
            double kTau = rateConstant * tauPerSegment;
            for (int segment = 0; segment < segments; segment++)
                conversion = segmentConversion(conversion, kTau, reactionOrder);
        }
        double decomposedMolPerSecond = carbonateInFlow * conversion;
        if (!Double.isFinite(decomposedMolPerSecond) || decomposedMolPerSecond < 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "roaster computed an invalid decomposed amount " + decomposedMolPerSecond);

        Map<SpeciesId, Double> solidIn = flowsOf(solid);
        Map<SpeciesId, Double> gasIn = flowsOf(gas);
        Map<SpeciesId, Double> solidOut = new LinkedHashMap<>(solidIn);
        Map<SpeciesId, Double> offgas = new LinkedHashMap<>(gasIn);
        if (decomposedMolPerSecond > 0.0)
        {
            double carbonateLeft = solidOut.getOrDefault(carbonate, 0.0) - decomposedMolPerSecond;
            if (carbonateLeft > 0.0) solidOut.put(carbonate, carbonateLeft);
            else solidOut.remove(carbonate);
            solidOut.merge(oxide, decomposedMolPerSecond, Double::sum);
            offgas.merge(gasProduct, decomposedMolPerSecond, Double::sum);
        }
        verifyStoichiometry(solidIn, gasIn, solidOut, offgas, decomposedMolPerSecond);

        MutableMaterialStream solidOutStream = output(context, PORT_SOLID_OUT);
        MutableMaterialStream offgasStream = output(context, PORT_OFFGAS);
        if (solidOutStream != null)
            writeStream(solidOutStream, solidOut, temperatureK, solid.pressurePa(), Phase.SOLID);
        if (offgasStream != null)
            writeStream(offgasStream, offgas, temperatureK, gas.pressurePa(), Phase.GAS);

        lastResult = new Result(conversion, rateConstant, residenceTimeS, segments,
                decomposedMolPerSecond, temperatureK, oxygenPartialPa, solidsHoldupMol);
    }

    private int segmentCount(DeviceContext context) throws DeviceException
    {
        double raw = parameter(context, PARAMETER_SEGMENT_COUNT, DEFAULT_SEGMENT_COUNT);
        if (!Double.isFinite(raw) || raw != Math.rint(raw)
                || raw < 1.0 || raw > MAX_SEGMENT_COUNT)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + PARAMETER_SEGMENT_COUNT + "' must be an integer 1.."
                            + MAX_SEGMENT_COUNT + ", got " + raw);
        return (int) raw;
    }

    /** One steady CSTR segment: solves {@code X = X_in + kTau*(1-X)^n} in [X_in, 1]. */
    private static double segmentConversion(double conversionIn, double kTau, double order)
    {
        if (!(kTau > 0.0)) return conversionIn;
        if (order == 0.0) return Math.min(1.0, conversionIn + kTau);
        double low = conversionIn;
        double high = 1.0;
        for (int iteration = 0; iteration < BISECTION_ITERATIONS; iteration++)
        {
            double mid = 0.5 * (low + high);
            double residual = mid - conversionIn - kTau * Math.pow(1.0 - mid, order);
            if (Math.abs(residual) <= BISECTION_TOLERANCE || high - low <= BISECTION_TOLERANCE)
                return 0.5 * (low + high);
            if (residual > 0.0)
                high = mid;
            else
                low = mid;
        }
        return 0.5 * (low + high);
    }

    private void verifyStoichiometry(Map<SpeciesId, Double> solidIn, Map<SpeciesId, Double> gasIn,
                                     Map<SpeciesId, Double> solidOut, Map<SpeciesId, Double> offgas,
                                     double decomposedMolPerSecond) throws DeviceException
    {
        double carbonateChange = solidIn.getOrDefault(carbonate, 0.0)
                - solidOut.getOrDefault(carbonate, 0.0);
        double oxideChange = solidOut.getOrDefault(oxide, 0.0) - solidIn.getOrDefault(oxide, 0.0);
        double gasChange = offgas.getOrDefault(gasProduct, 0.0) - gasIn.getOrDefault(gasProduct, 0.0);
        double scale = Math.max(1.0, Math.max(Math.abs(carbonateChange), decomposedMolPerSecond));
        double tolerance = 1.0e-12 + 1.0e-9 * scale;
        if (Math.abs(carbonateChange - decomposedMolPerSecond) > tolerance
                || Math.abs(oxideChange - decomposedMolPerSecond) > tolerance
                || Math.abs(gasChange - decomposedMolPerSecond) > tolerance)
            throw failure(DIAGNOSTIC_MATERIAL_BALANCE,
                    "roaster stoichiometry is not closed: carbonate " + carbonateChange
                            + ", oxide " + oxideChange + ", gas " + gasChange
                            + ", decomposed " + decomposedMolPerSecond);

        // Every species not taking part in the decomposition passes through unchanged.
        Set<SpeciesId> passive = new LinkedHashSet<>();
        passive.addAll(solidIn.keySet());
        passive.addAll(gasIn.keySet());
        passive.addAll(solidOut.keySet());
        passive.addAll(offgas.keySet());
        passive.remove(carbonate);
        passive.remove(oxide);
        passive.remove(gasProduct);
        for (SpeciesId species : passive)
        {
            double input = solidIn.getOrDefault(species, 0.0) + gasIn.getOrDefault(species, 0.0);
            double output = solidOut.getOrDefault(species, 0.0) + offgas.getOrDefault(species, 0.0);
            if (Math.abs(input - output) > tolerance)
                throw failure(DIAGNOSTIC_MATERIAL_BALANCE,
                        "roaster lost or created " + species + ": in " + input + ", out " + output);
        }
    }
}
