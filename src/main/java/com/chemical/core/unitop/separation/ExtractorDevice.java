package com.chemical.core.unitop.separation;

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
import com.chemical.core.unitop.impl.UnitOpDiagnostics;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Isothermal liquid-liquid extractor with one or several ideal cross-current
 * stages.
 *
 * <h2>What this model is, and what it is not</h2>
 * <p>This is the <strong>simplified distribution-coefficient extractor</strong>
 * of the P3.5 contract, not a rigorous activity-based LLE column:</p>
 * <ul>
 *   <li>the feed carrier and the solvent are treated as mutually insoluble; no
 *       mutual-solubility, density or volume data are used;</li>
 *   <li>only the declared solute distributes between the two liquid phases;
 *       every other feed component stays in the raffinate and every other
 *       solvent-stream component stays in the extract;</li>
 *   <li>{@code K = c_extract / c_raffinate} comes from the injected
 *       {@link ThermoApi.LleModel} (e.g. {@link DistributionCoefficientLleModel})
 *       and is evaluated at the stage temperature; the device never invents a
 *       distribution coefficient and refuses to extrapolate outside the model's
 *       declared range;</li>
 *   <li>cross-current operation: each stage is contacted with an equal share of
 *       the total fresh solvent flow {@code S/stages} and the stage extracts are
 *       combined in one {@code extract} outlet. The stages are ideal equilibrium
 *       stages (stage efficiency 1);</li>
 *   <li>isothermal: no energy balance is solved (both phases are at the stage
 *       temperature). A non-isothermal extractor needs a heat balance that is
 *       out of scope at tier 1.</li>
 * </ul>
 *
 * <h2>Stage balance</h2>
 * <p>For the solute-free carrier amount {@code C} and solvent amount
 * {@code S/N} of one stage, with total solute {@code n} entering that stage:</p>
 * <pre>
 *   K = Y/X  with  Y = n_extract/S,  X = n_raffinate/C
 *   n_raffinate = n*C/(C + K*S/N),  n_extract = n - n_raffinate
 * </pre>
 * <p>so the overall extracted fraction for {@code N} equal cross-current stages
 * is {@code 1 - (C/(C + K*S/N))^N}: it rises with the stage count, with the
 * solvent-to-feed ratio and with K. The component material balance closes by
 * construction and is verified again before the outlets are written.</p>
 *
 * <h2>Ports</h2>
 * <p>{@code feed} (in), {@code solvent} (in), {@code extract} (out),
 * {@code raffinate} (out). Both outlets are written as LIQUID streams at the
 * stage temperature and the outlet pressure.</p>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code temperature_k}: stage temperature (default: feed temperature),
 *       finite and &gt; 0 K;</li>
 *   <li>{@code stages}: number of ideal cross-current stages, integer 1..50
 *       (default 1);</li>
 *   <li>{@code pressure_pa}: outlet pressure (default: feed pressure),
 *       finite and &gt; 0 Pa.</li>
 * </ul>
 *
 * <h2>Diagnostics</h2>
 * <p>Explicit, never silent: {@link SeparationDiagnostics#SEP_EXTRACTOR_NO_FEED},
 * {@link SeparationDiagnostics#SEP_EXTRACTOR_NO_SOLVENT},
 * {@link SeparationDiagnostics#SEP_EXTRACTOR_NO_CARRIER},
 * {@link SeparationDiagnostics#SEP_EXTRACTOR_LLE_UNAVAILABLE},
 * {@link SeparationDiagnostics#SEP_EXTRACTOR_INVALID_STAGE_COUNT},
 * {@link SeparationDiagnostics#SEP_EXTRACTOR_MATERIAL_BALANCE_FAILED} and the
 * shared {@link UnitOpDiagnostics#MISSING_INPUT}/{@link UnitOpDiagnostics#INVALID_PARAMETER}
 * codes.</p>
 */
public final class ExtractorDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_STAGES = "stages";
    public static final String PARAMETER_PRESSURE = "pressure_pa";

    /** Upper bound on the cross-current stage count (an explicit model limit, not a data range). */
    public static final int MAX_STAGES = 50;

    private static final double MATERIAL_BALANCE_TOLERANCE = 1.0e-9;

    private final ThermoApi.LleModel lleModel;
    private final SpeciesId solute;
    private ExtractorResult lastResult;

    /**
     * @param lleModel distribution-coefficient model, e.g.
     *                 {@link DistributionCoefficientLleModel#constantK} for an
     *                 explicit K(T)
     * @param solute   the only component that distributes between the phases
     */
    public ExtractorDevice(String id, ThermoApi.LleModel lleModel, SpeciesId solute)
    {
        super(id, List.<PortSpec>of(
                inlet("feed"),
                inlet("solvent"),
                outlet("extract", PortType.LIQUID),
                outlet("raffinate", PortType.LIQUID)));
        this.lleModel = Objects.requireNonNull(lleModel, "LLE model");
        this.solute = Objects.requireNonNull(solute, "solute");
    }

    /** Explicit temperature-independent {@code K} route of the separation contract. */
    public ExtractorDevice(String id, SpeciesId solute, double constantDistributionCoefficient)
    {
        this(id, DistributionCoefficientLleModel.constantK(solute, constantDistributionCoefficient), solute);
    }

    public ThermoApi.LleModel lleModel()
    {
        return lleModel;
    }

    public SpeciesId solute()
    {
        return solute;
    }

    /** Immutable summary of the last solve step. */
    public record ExtractorResult(int stages,
                                  double temperatureK,
                                  double distributionCoefficient,
                                  double soluteInExtract,
                                  double soluteInRaffinate,
                                  double extractionFraction)
    {
        public ExtractorResult
        {
            if (stages < 1) throw new IllegalArgumentException("stage count must be >= 1");
            if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
                throw new IllegalArgumentException("temperature must be finite and > 0 K");
            if (!Double.isFinite(distributionCoefficient) || distributionCoefficient <= 0.0)
                throw new IllegalArgumentException("distribution coefficient must be finite and > 0");
            if (!Double.isFinite(soluteInExtract) || soluteInExtract < 0.0
                    || !Double.isFinite(soluteInRaffinate) || soluteInRaffinate < 0.0)
                throw new IllegalArgumentException("solute amounts must be finite and >= 0");
            if (!(extractionFraction >= 0.0 && extractionFraction <= 1.0))
                throw new IllegalArgumentException("extraction fraction must be within 0..1");
        }
    }

    /** Result of the last solve step, or {@code null} before the first evaluation. */
    public ExtractorResult lastResult()
    {
        return lastResult;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream feed = requireInput(context, "feed");
        MaterialStream solvent = requireInput(context, "solvent");
        verifyStream(feed, "extractor feed");
        verifyStream(solvent, "extractor solvent");

        if (!(feed.totalMolarFlow() > 0.0))
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_NO_FEED,
                    "extractor '" + id() + "' feed has zero total molar flow");
        if (!(solvent.totalMolarFlow() > 0.0))
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_NO_SOLVENT,
                    "extractor '" + id() + "' solvent has zero total molar flow; a single-phase contact "
                            + "cannot be split");

        double temperatureK = parameter(context, PARAMETER_TEMPERATURE, feed.temperatureK());
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "extractor temperature must be finite and > 0 K, got " + temperatureK);
        double pressurePa = parameter(context, PARAMETER_PRESSURE, feed.pressurePa());
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "extractor pressure must be finite and > 0 Pa, got " + pressurePa);
        int stages = stageCount(context);

        double coefficient = distributionCoefficient(temperatureK);
        LinkedHashMap<SpeciesId, Double> feedAmounts = new LinkedHashMap<>(flowsOf(feed));
        LinkedHashMap<SpeciesId, Double> solventAmounts = new LinkedHashMap<>(flowsOf(solvent));

        double carrierTotal = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : feedAmounts.entrySet())
        {
            if (!entry.getKey().equals(solute)) carrierTotal += entry.getValue();
        }
        if (!(carrierTotal > 0.0))
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_NO_CARRIER,
                    "extractor '" + id() + "' feed contains only solute '" + solute
                            + "'; no carrier phase exists to form a raffinate");

        double solventTotal = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : solventAmounts.entrySet())
        {
            if (!entry.getKey().equals(solute)) solventTotal += entry.getValue();
        }
        if (!(solventTotal > 0.0))
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_NO_SOLVENT,
                    "extractor '" + id() + "' solvent stream contains only solute '" + solute
                            + "'; no solvent phase exists to form an extract");

        double totalSolute = feedAmounts.getOrDefault(solute, 0.0)
                + solventAmounts.getOrDefault(solute, 0.0);

        LinkedHashMap<SpeciesId, Double> stageSolvent = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : solventAmounts.entrySet())
        {
            if (entry.getKey().equals(solute) || entry.getValue() <= 0.0) continue;
            stageSolvent.put(entry.getKey(), entry.getValue() / stages);
        }
        LinkedHashMap<SpeciesId, Double> extractAmounts = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : solventAmounts.entrySet())
        {
            if (entry.getKey().equals(solute) || entry.getValue() <= 0.0) continue;
            extractAmounts.put(entry.getKey(), entry.getValue());
        }

        LinkedHashMap<SpeciesId, Double> raffinateAmounts = new LinkedHashMap<>(feedAmounts);
        double soluteFromSolvent = solventAmounts.getOrDefault(solute, 0.0);
        if (soluteFromSolvent > 0.0)
            raffinateAmounts.merge(solute, soluteFromSolvent, Double::sum);
        double extracted = 0.0;
        try
        {
            for (int stage = 0; stage < stages; stage++)
            {
                ImmiscibleStageEquilibrium.StageSplit split = ImmiscibleStageEquilibrium.split(
                        solute, raffinateAmounts, stageSolvent, coefficient);
                extracted += split.soluteInExtract();
                raffinateAmounts = new LinkedHashMap<>(split.raffinate());
            }
        }
        catch (IllegalArgumentException exception)
        {
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "extractor stage balance could not be evaluated: " + exception.getMessage());
        }
        double soluteInRaffinate = raffinateAmounts.getOrDefault(solute, 0.0);
        if (extracted > 0.0) extractAmounts.put(solute, extracted);

        verifyMaterialBalance(feedAmounts, solventAmounts, extractAmounts, raffinateAmounts);

        double extractionFraction = totalSolute > 0.0 ? extracted / totalSolute : 0.0;
        MutableMaterialStream extract = output(context, "extract");
        MutableMaterialStream raffinate = output(context, "raffinate");
        if (extract != null) writeStream(extract, extractAmounts, temperatureK, pressurePa, Phase.LIQUID);
        if (raffinate != null) writeStream(raffinate, raffinateAmounts, temperatureK, pressurePa, Phase.LIQUID);
        lastResult = new ExtractorResult(stages, temperatureK, coefficient, extracted, soluteInRaffinate,
                extractionFraction);
    }

    private double distributionCoefficient(double temperatureK) throws DeviceException
    {
        OptionalDouble value;
        try
        {
            value = lleModel.distributionCoefficient(solute, temperatureK);
        }
        catch (RuntimeException exception)
        {
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_LLE_UNAVAILABLE,
                    "the LLE model failed to evaluate K for solute '" + solute + "' at "
                            + temperatureK + " K: " + exception.getMessage());
        }
        if (value.isEmpty())
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_LLE_UNAVAILABLE, String.format(Locale.ROOT,
                    "the injected LLE model has no distribution coefficient for solute '%s' at %.4f K; "
                            + "missing data or out-of-range temperature, refusing to extrapolate",
                    solute, temperatureK));
        double coefficient = value.getAsDouble();
        if (!Double.isFinite(coefficient) || !(coefficient > 0.0))
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_LLE_UNAVAILABLE,
                    "the LLE model returned an invalid distribution coefficient " + coefficient
                            + " for solute '" + solute + "'");
        return coefficient;
    }

    private int stageCount(DeviceContext context) throws DeviceException
    {
        Double value = context.parameters().get(PARAMETER_STAGES);
        if (value == null) return 1;
        if (!Double.isFinite(value) || value != Math.rint(value) || value < 1.0 || value > MAX_STAGES)
            throw failure(SeparationDiagnostics.SEP_EXTRACTOR_INVALID_STAGE_COUNT,
                    "parameter '" + PARAMETER_STAGES + "' must be an integer within 1.." + MAX_STAGES
                            + ", got " + value);
        return (int) (double) value;
    }

    private void verifyMaterialBalance(Map<SpeciesId, Double> feed,
                                       Map<SpeciesId, Double> solvent,
                                       Map<SpeciesId, Double> extract,
                                       Map<SpeciesId, Double> raffinate) throws DeviceException
    {
        double scale = 0.0;
        for (double amount : feed.values()) scale += amount;
        for (double amount : solvent.values()) scale += amount;
        double tolerance = MATERIAL_BALANCE_TOLERANCE * Math.max(1.0, scale);
        Set<SpeciesId> species = new LinkedHashSet<>(feed.keySet());
        species.addAll(solvent.keySet());
        species.addAll(extract.keySet());
        species.addAll(raffinate.keySet());
        for (SpeciesId component : species)
        {
            double input = feed.getOrDefault(component, 0.0) + solvent.getOrDefault(component, 0.0);
            double output = extract.getOrDefault(component, 0.0) + raffinate.getOrDefault(component, 0.0);
            if (Math.abs(input - output) > tolerance)
            {
                throw failure(SeparationDiagnostics.SEP_EXTRACTOR_MATERIAL_BALANCE_FAILED,
                        String.format(Locale.ROOT, "extractor material balance is not closed for %s: in %.12f, "
                                + "out %.12f (tolerance %.1e)", component, input, output, tolerance));
            }
        }
    }
}
