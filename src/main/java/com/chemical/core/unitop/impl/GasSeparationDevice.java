package com.chemical.core.unitop.impl;

import com.chemical.core.flowsheet.FlowsheetApi.DeviceContext;
import com.chemical.core.flowsheet.FlowsheetApi.DeviceException;
import com.chemical.core.flowsheet.FlowsheetApi.PortType;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.stream.StreamApi.MutableMaterialStream;
import com.chemical.core.unitop.separation.GasSeparationModel;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Steady-flow competitive-Langmuir gas separation (PSA-style two-product split).
 *
 * <h2>Model</h2>
 * <p>One evaluation is one equilibrium adsorption/regeneration cycle at
 * cyclic steady state. The feed passes over the adsorbent; the competitive
 * Langmuir stage of {@link GasSeparationModel} computes the adsorbed amount of
 * every feed component (strongly bound species are enriched on the bed) and
 * the remaining raffinate gas (weakly bound species are enriched there). The
 * loaded amount is regenerated and leaves as {@code product_a}; the raffinate
 * is {@code product_b}. Both product compositions are therefore model outputs
 * for the declared affinities and operating pressure, never a fixed split of
 * the feed.</p>
 *
 * <p>A small fixed fraction ({@link #VENT_FRACTION}) of the raffinate is
 * discarded through the {@code vent} port as the tier-1 purge that keeps the
 * bed loading bounded. This is a flow split only; both {@code product_b} and
 * {@code vent} keep the model's raffinate composition. Components other than
 * the two declared species pass through the gas phase with zero affinity
 * (inert diluents).</p>
 *
 * <h2>Ports</h2>
 * <p>{@code feed} (GAS in), {@code product_a}, {@code product_b} and
 * {@code vent} (GAS out). All outlets are written at the parameter
 * temperature and pressure, phase GAS. An unconnected output is allowed.</p>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code adsorbent_mass_kg} (&gt; 0, default 1.0);</li>
 *   <li>{@code qmax_mol_per_kg} (&gt; 0, default 1.0);</li>
 *   <li>{@code affinity_a_pa_inv} (&gt;= 0, default 1e-4);</li>
 *   <li>{@code affinity_b_pa_inv} (&gt;= 0, default 1e-5);</li>
 *   <li>{@code pressure_pa} (&gt; 0, default feed pressure);</li>
 *   <li>{@code temperature_k} (&gt; 0, default feed temperature);</li>
 *   <li>{@code regen_energy_j_per_mol} (&gt;= 0, default {@code R * T}, the
 *       same isothermal desorption scale used by the model).</li>
 * </ul>
 *
 * <h2>Material balance</h2>
 * <p>At cyclic steady state the bed returns to its initial loading, so
 * {@code feed = product_a + product_b + vent + net adsorbed}, where the net
 * adsorbed bed term is zero and the gross adsorbed (regenerated) amount is
 * reported for the saturation and regeneration-energy diagnostics. A balance
 * that does not close fails with {@link #DIAGNOSTIC_MATERIAL_BALANCE} instead
 * of dropping material silently.</p>
 */
public final class GasSeparationDevice extends AbstractFlowDevice
{
    public static final String PORT_FEED = "feed";
    public static final String PORT_PRODUCT_A = "product_a";
    public static final String PORT_PRODUCT_B = "product_b";
    public static final String PORT_VENT = "vent";

    public static final String PARAMETER_ADSORBENT_MASS = "adsorbent_mass_kg";
    public static final String PARAMETER_QMAX = "qmax_mol_per_kg";
    public static final String PARAMETER_AFFINITY_A = "affinity_a_pa_inv";
    public static final String PARAMETER_AFFINITY_B = "affinity_b_pa_inv";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_REGENERATION_ENERGY = "regen_energy_j_per_mol";

    public static final double DEFAULT_ADSORBENT_MASS_KG = 1.0;
    public static final double DEFAULT_QMAX_MOL_PER_KG = 1.0;
    public static final double DEFAULT_AFFINITY_A_PA_INV = 1.0e-4;
    public static final double DEFAULT_AFFINITY_B_PA_INV = 1.0e-5;

    /** Tier-1 design constant: fraction of the raffinate discarded as purge. */
    public static final double VENT_FRACTION = 0.05;
    /** Saturation at which the result reports that regeneration is advisable. */
    public static final double SATURATION_WARNING = 0.9;

    /** Stable diagnostic for a material-balance failure. */
    public static final String DIAGNOSTIC_MATERIAL_BALANCE = "GAS_SEPARATION_MATERIAL_BALANCE_FAILED";
    /** Stable diagnostic for an adsorbent that is close to its capacity. */
    public static final String DIAGNOSTIC_ADSORBENT_SATURATED = "GAS_SEPARATION_ADSORBENT_SATURATED";

    private final SpeciesId speciesA;
    private final SpeciesId speciesB;
    private Result lastResult;

    public GasSeparationDevice(String id, SpeciesId speciesA, SpeciesId speciesB)
    {
        super(id, List.of(
                inlet(PORT_FEED, PortType.GAS),
                outlet(PORT_PRODUCT_A, PortType.GAS),
                outlet(PORT_PRODUCT_B, PortType.GAS),
                outlet(PORT_VENT, PortType.GAS)));
        this.speciesA = Objects.requireNonNull(speciesA, "species A");
        this.speciesB = Objects.requireNonNull(speciesB, "species B");
        if (speciesA.equals(speciesB))
            throw new IllegalArgumentException("gas separation species A and B must differ");
    }

    /** The component whose affinity is {@link #PARAMETER_AFFINITY_A}. */
    public SpeciesId speciesA()
    {
        return speciesA;
    }

    /** The component whose affinity is {@link #PARAMETER_AFFINITY_B}. */
    public SpeciesId speciesB()
    {
        return speciesB;
    }

    /** Immutable summary of the last solve step, or {@code null} before the first evaluation. */
    public Result lastResult()
    {
        return lastResult;
    }

    /**
     * Result of one separation cycle.
     *
     * @param productAMolPerSecond   regenerated a-rich product per component, mol/s
     * @param productBMolPerSecond   recovered raffinate per component, mol/s
     * @param ventMolPerSecond       purge vent per component, mol/s
     * @param adsorbedMolPerSecond   gross adsorbed/regenerated amount per component, mol/s
     * @param netAdsorbedMolPerSecond net change of the bed loading per component, mol/s (0 at cyclic steady state)
     * @param selectivity            adsorbed/gas enrichment per component
     * @param saturation             total loading / (qmax * mass), 0..1
     * @param regenerationEnergyJ    estimated desorption energy, J
     * @param diagnostics            saturation/regeneration warnings
     */
    public record Result(
            Map<SpeciesId, Double> productAMolPerSecond,
            Map<SpeciesId, Double> productBMolPerSecond,
            Map<SpeciesId, Double> ventMolPerSecond,
            Map<SpeciesId, Double> adsorbedMolPerSecond,
            Map<SpeciesId, Double> netAdsorbedMolPerSecond,
            Map<SpeciesId, Double> selectivity,
            double saturation,
            double regenerationEnergyJ,
            List<String> diagnostics)
    {
        public Result
        {
            productAMolPerSecond = amounts("productA", productAMolPerSecond);
            productBMolPerSecond = amounts("productB", productBMolPerSecond);
            ventMolPerSecond = amounts("vent", ventMolPerSecond);
            adsorbedMolPerSecond = amounts("adsorbed", adsorbedMolPerSecond);
            netAdsorbedMolPerSecond = amounts("net adsorbed", netAdsorbedMolPerSecond);
            selectivity = amounts("selectivity", selectivity);
            if (!Double.isFinite(saturation) || saturation < 0.0 || saturation > 1.0)
                throw new IllegalArgumentException("saturation must be finite and within 0..1, got " + saturation);
            if (!Double.isFinite(regenerationEnergyJ) || regenerationEnergyJ < 0.0)
                throw new IllegalArgumentException("regenerationEnergyJ must be finite and >= 0, got "
                        + regenerationEnergyJ);
            diagnostics = diagnostics == null ? List.of() : List.copyOf(diagnostics);
        }

        /** Gross adsorbed and regenerated amount across all components, mol/s. */
        public double totalAdsorbedMolPerSecond()
        {
            return total(adsorbedMolPerSecond);
        }

        /** Net bed-loading change across all components, mol/s (zero at cyclic steady state). */
        public double totalNetAdsorbedMolPerSecond()
        {
            return total(netAdsorbedMolPerSecond);
        }

        private static double total(Map<SpeciesId, Double> values)
        {
            double total = 0.0;
            for (double value : values.values()) total += value;
            return total;
        }

        private static Map<SpeciesId, Double> amounts(String label, Map<SpeciesId, Double> values)
        {
            if (values == null) throw new IllegalArgumentException(label + " map is required");
            Map<SpeciesId, Double> copy = new LinkedHashMap<>();
            for (Map.Entry<SpeciesId, Double> entry : values.entrySet())
            {
                if (entry.getKey() == null)
                    throw new IllegalArgumentException(label + " species id is required");
                Double amount = entry.getValue();
                if (amount == null || !Double.isFinite(amount) || amount < 0.0)
                    throw new IllegalArgumentException("invalid " + label + " amount for "
                            + entry.getKey() + ": " + amount);
                copy.put(entry.getKey(), amount);
            }
            return Collections.unmodifiableMap(copy);
        }
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream feed = requireInput(context, PORT_FEED);
        verifyStream(feed, "gas separation feed");
        if (feed.phase() != Phase.GAS)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "gas separation feed must be GAS, got " + feed.phase());

        double adsorbentMassKg = positiveParameter(context, PARAMETER_ADSORBENT_MASS,
                DEFAULT_ADSORBENT_MASS_KG);
        double qmaxMolPerKg = positiveParameter(context, PARAMETER_QMAX, DEFAULT_QMAX_MOL_PER_KG);
        double affinityA = nonNegativeParameter(context, PARAMETER_AFFINITY_A, DEFAULT_AFFINITY_A_PA_INV);
        double affinityB = nonNegativeParameter(context, PARAMETER_AFFINITY_B, DEFAULT_AFFINITY_B_PA_INV);
        double pressurePa = positiveParameter(context, PARAMETER_PRESSURE, feed.pressurePa());
        double temperatureK = positiveParameter(context, PARAMETER_TEMPERATURE, feed.temperatureK());
        double regenerationEnergyPerMol = nonNegativeParameter(context, PARAMETER_REGENERATION_ENERGY,
                GasSeparationModel.GAS_CONSTANT_J_PER_MOL_K * temperatureK);

        MutableMaterialStream productAOut = output(context, PORT_PRODUCT_A);
        MutableMaterialStream productBOut = output(context, PORT_PRODUCT_B);
        MutableMaterialStream ventOut = output(context, PORT_VENT);

        double totalFeedFlow = feed.totalMolarFlow();
        if (!(totalFeedFlow > 0.0))
        {
            Map<SpeciesId, Double> none = Map.of();
            if (productAOut != null) writeStream(productAOut, none, temperatureK, pressurePa, Phase.GAS);
            if (productBOut != null) writeStream(productBOut, none, temperatureK, pressurePa, Phase.GAS);
            if (ventOut != null) writeStream(ventOut, none, temperatureK, pressurePa, Phase.GAS);
            lastResult = new Result(none, none, none, none, none, none, 0.0, 0.0, List.of());
            return;
        }

        Map<SpeciesId, Double> feedFractions = new LinkedHashMap<>();
        for (SpeciesId species : feed.components())
        {
            double flow = feed.molarFlow(species);
            if (flow > 0.0) feedFractions.put(species, flow / totalFeedFlow);
        }
        GasSeparationModel.Feed modelFeed = new GasSeparationModel.Feed(
                feedFractions, totalFeedFlow, temperatureK);
        GasSeparationModel.Adsorbent adsorbent = new GasSeparationModel.Adsorbent(qmaxMolPerKg,
                Map.of(speciesA, affinityA, speciesB, affinityB));
        GasSeparationModel.Result separated = GasSeparationModel.separate(
                modelFeed, pressurePa, adsorbent, adsorbentMassKg);

        Set<SpeciesId> components = new LinkedHashSet<>(feedFractions.keySet());
        components.addAll(separated.adsorbedMol().keySet());
        components.addAll(separated.gasMol().keySet());

        Map<SpeciesId, Double> productA = new LinkedHashMap<>();
        Map<SpeciesId, Double> productB = new LinkedHashMap<>();
        Map<SpeciesId, Double> vent = new LinkedHashMap<>();
        Map<SpeciesId, Double> adsorbed = new LinkedHashMap<>();
        Map<SpeciesId, Double> netAdsorbed = new LinkedHashMap<>();
        for (SpeciesId species : components)
        {
            double adsorbedMol = separated.adsorbedMol().getOrDefault(species, 0.0);
            double gasMol = separated.gasMol().getOrDefault(species, 0.0);
            double ventMol = gasMol * VENT_FRACTION;
            productA.put(species, adsorbedMol);
            productB.put(species, gasMol - ventMol);
            vent.put(species, ventMol);
            adsorbed.put(species, adsorbedMol);
            // The bed returns to its initial loading once per cycle; keep the
            // term explicit so the feed = products + vent + adsorbed check is
            // the full balance rather than a product-only shortcut.
            netAdsorbed.put(species, 0.0);
        }

        verifyMaterialBalance(feed, productA, productB, vent, netAdsorbed);

        if (productAOut != null) writeStream(productAOut, productA, temperatureK, pressurePa, Phase.GAS);
        if (productBOut != null) writeStream(productBOut, productB, temperatureK, pressurePa, Phase.GAS);
        if (ventOut != null) writeStream(ventOut, vent, temperatureK, pressurePa, Phase.GAS);

        double regenerationEnergyJ = separated.adsorbedMol().values().stream()
                .mapToDouble(Double::doubleValue).sum() * regenerationEnergyPerMol;
        List<String> diagnostics = new ArrayList<>();
        if (separated.saturation() >= SATURATION_WARNING)
            diagnostics.add(DIAGNOSTIC_ADSORBENT_SATURATED + ": saturation "
                    + separated.saturation() + " >= " + SATURATION_WARNING
                    + ", regeneration estimate " + regenerationEnergyJ + " J");
        lastResult = new Result(productA, productB, vent, adsorbed, netAdsorbed,
                separated.selectivity(), separated.saturation(), regenerationEnergyJ, diagnostics);
    }

    private void verifyMaterialBalance(MaterialStream feed,
                                       Map<SpeciesId, Double> productA,
                                       Map<SpeciesId, Double> productB,
                                       Map<SpeciesId, Double> vent,
                                       Map<SpeciesId, Double> netAdsorbed) throws DeviceException
    {
        Set<SpeciesId> components = new LinkedHashSet<>(feed.components());
        components.addAll(productA.keySet());
        components.addAll(productB.keySet());
        components.addAll(vent.keySet());
        components.addAll(netAdsorbed.keySet());
        for (SpeciesId component : components)
        {
            double input = feed.molarFlow(component);
            double output = productA.getOrDefault(component, 0.0)
                    + productB.getOrDefault(component, 0.0)
                    + vent.getOrDefault(component, 0.0)
                    + netAdsorbed.getOrDefault(component, 0.0);
            double tolerance = 1.0e-12 + 1.0e-9 * Math.max(1.0, Math.abs(input));
            if (Math.abs(input - output) > tolerance)
                throw failure(DIAGNOSTIC_MATERIAL_BALANCE,
                        "gas separation material balance is not closed for " + component
                                + ": in " + input + ", out " + output + " (tolerance " + tolerance + ")");
        }
    }
}
