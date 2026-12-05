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
import com.chemical.core.thermo.impl.ThermoException;
import com.chemical.core.unitop.impl.AbstractFlowDevice;
import com.chemical.core.unitop.impl.UnitOpDiagnostics;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Continuous crystalliser with a solid and a mother-liquor outlet, in cooling or
 * simplified-evaporation mode.
 *
 * <h2>Crystallisation is balance-driven, never a fixed ratio</h2>
 * <p>The injected {@link ThermoApi.CrystallizationModel} (normally
 * {@link SolubilityCrystallizationModel} fed by {@link TableSolubilityModel})
 * computes the solid amount from the feed composition, the operating temperature
 * and the solubility data. For the solubility route the amount is</p>
 * <pre>
 *   C = F * (z - x_sat(T)) / (1 - x_sat(T))   when z &gt; x_sat(T), else 0
 * </pre>
 * <p>so the yield changes with the temperature, the feed concentration and the
 * solubility table; the device never splits the feed by a constant fraction and
 * never invents saturation data. The model result is verified against the feed
 * before the outlets are written.</p>
 *
 * <h2>Modes</h2>
 * <ul>
 *   <li><strong>cooling</strong> (default): the feed is flashed to
 *       {@code temperature_k}; the mother liquor and the pure-solute crystals
 *       leave at that temperature;</li>
 *   <li><strong>simplified evaporation</strong> ({@code evaporative=1}): first
 *       {@code evaporated_solvent_mol_per_s} moles/s of the configured solvent
 *       leave as vapour (the concentrating step; no re-boiler/condenser model),
 *       then the remaining liquid is flashed to {@code temperature_k} as
 *       above.</li>
 * </ul>
 *
 * <h2>Ports</h2>
 * <p>{@code feed} (in, liquid), {@code solid} (out, SOLID, pure solute),
 * {@code mother_liquor} (out, LIQUID) and {@code vapour} (out, GAS; used only
 * in evaporative mode, empty otherwise).</p>
 *
 * <h2>Energy accounting is opt-in</h2>
 * <p>If an {@link ThermoApi.EnthalpyService} is injected, the device reports the
 * net duty {@link #lastDutyW()} = H(outlets) - H(feed), with the solid at
 * {@link Phase#SOLID}. The tier-1 ideal enthalpy service has no solid-phase or
 * fusion data, so a crystalliser that must report duty fails with
 * {@link SeparationDiagnostics#SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE} instead of
 * inventing a heat of crystallisation. Without an enthalpy service the device
 * solves the material balance only and {@link #lastDutyW()} stays NaN.</p>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code temperature_k}: operating temperature (default: feed
 *       temperature), finite and &gt; 0 K;</li>
 *   <li>{@code pressure_pa}: operating pressure (default: feed pressure),
 *       finite and &gt; 0 Pa;</li>
 *   <li>{@code evaporative}: 0/1 flag (default 0) enabling the simplified
 *       evaporation step;</li>
 *   <li>{@code evaporated_solvent_mol_per_s}: solvent removal rate, required
 *       &gt; 0 in evaporative mode and exactly 0 otherwise.</li>
 * </ul>
 *
 * <h2>Diagnostics</h2>
 * <p>{@link SeparationDiagnostics#SEP_CRYSTALLIZER_NO_FEED},
 * {@link SeparationDiagnostics#SEP_CRYSTALLIZER_NOT_AVAILABLE},
 * {@link SeparationDiagnostics#SEP_CRYSTALLIZER_INFEASIBLE},
 * {@link SeparationDiagnostics#SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED},
 * {@link SeparationDiagnostics#SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE} and the
 * shared {@link UnitOpDiagnostics#MISSING_INPUT}/{@link UnitOpDiagnostics#INVALID_PARAMETER}
 * codes.</p>
 */
public final class CrystallizerDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_TEMPERATURE = "temperature_k";
    public static final String PARAMETER_PRESSURE = "pressure_pa";
    public static final String PARAMETER_EVAPORATIVE = "evaporative";
    public static final String PARAMETER_EVAPORATED_SOLVENT = "evaporated_solvent_mol_per_s";

    private static final double MATERIAL_BALANCE_TOLERANCE = 1.0e-9;

    private final ThermoApi.CrystallizationModel crystallizationModel;
    private final SpeciesId evaporationSolvent;
    private final ThermoApi.EnthalpyService enthalpyService;

    private double lastDutyW = Double.NaN;
    private double lastSolidFlow;
    private double lastMotherLiquorFlow;
    private double lastEvaporatedSolventFlow;
    private double lastTemperatureK = Double.NaN;

    /**
     * Material-balance-only crystalliser (no energy accounting).
     *
     * @param crystallizationModel model that turns a liquid feed into solids and
     *                             mother liquor, e.g. {@link SolubilityCrystallizationModel}
     */
    public CrystallizerDevice(String id, ThermoApi.CrystallizationModel crystallizationModel)
    {
        this(id, crystallizationModel, null, null);
    }

    /**
     * @param crystallizationModel model that turns a liquid feed into solids and mother liquor
     * @param evaporationSolvent   solvent species removed in evaporative mode, or {@code null}
     *                             when only cooling is supported
     * @param enthalpyService      enthalpy service for the optional energy account, or
     *                             {@code null} for material-balance-only operation
     */
    public CrystallizerDevice(String id,
                              ThermoApi.CrystallizationModel crystallizationModel,
                              SpeciesId evaporationSolvent,
                              ThermoApi.EnthalpyService enthalpyService)
    {
        super(id, List.<PortSpec>of(
                inlet("feed"),
                outlet("solid", PortType.SOLID),
                outlet("mother_liquor", PortType.LIQUID),
                outlet("vapour", PortType.GAS)));
        this.crystallizationModel = Objects.requireNonNull(crystallizationModel, "crystallisation model");
        this.evaporationSolvent = evaporationSolvent;
        this.enthalpyService = enthalpyService;
    }

    /** Cooling crystalliser driven by the bundled-style solubility tables. */
    public static CrystallizerDevice fromSolubility(String id,
                                                    ThermoApi.SolubilityModel solubilityModel,
                                                    SpeciesId solute)
    {
        return new CrystallizerDevice(id, new SolubilityCrystallizationModel(solubilityModel, solute));
    }

    /** Solubility-driven crystalliser with optional evaporation mode and energy account. */
    public static CrystallizerDevice fromSolubility(String id,
                                                    ThermoApi.SolubilityModel solubilityModel,
                                                    SpeciesId solute,
                                                    SpeciesId evaporationSolvent,
                                                    ThermoApi.EnthalpyService enthalpyService)
    {
        return new CrystallizerDevice(id, new SolubilityCrystallizationModel(solubilityModel, solute),
                evaporationSolvent, enthalpyService);
    }

    public ThermoApi.CrystallizationModel crystallizationModel()
    {
        return crystallizationModel;
    }

    public SpeciesId evaporationSolvent()
    {
        return evaporationSolvent;
    }

    /** Net duty of the last solve step in W (positive = heat added), NaN when not computed. */
    public double lastDutyW()
    {
        return lastDutyW;
    }

    public double lastSolidFlow()
    {
        return lastSolidFlow;
    }

    public double lastMotherLiquorFlow()
    {
        return lastMotherLiquorFlow;
    }

    public double lastEvaporatedSolventFlow()
    {
        return lastEvaporatedSolventFlow;
    }

    public double lastTemperatureK()
    {
        return lastTemperatureK;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream feed = requireInput(context, "feed");
        verifyStream(feed, "crystalliser feed");
        if (!(feed.totalMolarFlow() > 0.0))
            throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_NO_FEED,
                    "crystalliser '" + id() + "' feed has zero total molar flow");

        double temperatureK = parameter(context, PARAMETER_TEMPERATURE, feed.temperatureK());
        if (!Double.isFinite(temperatureK) || !(temperatureK > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "crystallisation temperature must be finite and > 0 K, got " + temperatureK);
        double pressurePa = parameter(context, PARAMETER_PRESSURE, feed.pressurePa());
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "crystallisation pressure must be finite and > 0 Pa, got " + pressurePa);

        boolean evaporative = flag(context, PARAMETER_EVAPORATIVE, false);
        double evaporatedFlow = nonNegativeParameter(context, PARAMETER_EVAPORATED_SOLVENT, 0.0);
        if (!evaporative && evaporatedFlow > 0.0)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "parameter '" + PARAMETER_EVAPORATED_SOLVENT + "' is only valid with '"
                            + PARAMETER_EVAPORATIVE + "=1'");
        if (evaporative && evaporationSolvent == null)
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "crystalliser '" + id() + "' has no configured evaporation solvent; evaporative mode "
                            + "is not available");
        if (evaporative && !(evaporatedFlow > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "evaporative mode requires a positive '" + PARAMETER_EVAPORATED_SOLVENT + "'");

        LinkedHashMap<SpeciesId, Double> feedAmounts = new LinkedHashMap<>(flowsOf(feed));
        LinkedHashMap<SpeciesId, Double> remaining = new LinkedHashMap<>(feedAmounts);
        double evaporatedMolesPerSecond = 0.0;
        if (evaporative)
        {
            double solventAvailable = remaining.getOrDefault(evaporationSolvent, 0.0);
            if (evaporatedFlow > solventAvailable * (1.0 - MATERIAL_BALANCE_TOLERANCE) + 1.0e-12)
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_INFEASIBLE,
                        String.format(Locale.ROOT, "evaporating %.12f mol/s of '%s' exceeds the %.12f mol/s "
                                        + "present in the feed", evaporatedFlow, evaporationSolvent,
                                solventAvailable));
            double left = solventAvailable - evaporatedFlow;
            if (left > 0.0) remaining.put(evaporationSolvent, left);
            else remaining.remove(evaporationSolvent);
            if (remaining.isEmpty() || !(totalOf(remaining) > 0.0))
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_INFEASIBLE,
                        "evaporation removes every component of the feed; no liquid remains to crystallise");
            evaporatedMolesPerSecond = evaporatedFlow;
        }

        double remainingFlow = totalOf(remaining);
        double feedMoles = remainingFlow * context.dtSeconds();
        LinkedHashMap<SpeciesId, Double> composition = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : remaining.entrySet())
        {
            if (entry.getValue() > 0.0) composition.put(entry.getKey(), entry.getValue() / remainingFlow);
        }

        ThermoApi.CrystallizationModel.CrystallizationResult result;
        try
        {
            result = crystallizationModel.crystallize(composition, temperatureK, pressurePa, feedMoles);
        }
        catch (ThermoException exception)
        {
            throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_NOT_AVAILABLE,
                    "crystallisation model cannot evaluate the requested state: " + exception.getMessage());
        }
        catch (IllegalArgumentException exception)
        {
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "crystallisation model rejected its input: " + exception.getMessage());
        }
        catch (RuntimeException exception)
        {
            throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_NOT_AVAILABLE,
                    "crystallisation model failed: " + exception.getMessage());
        }

        Map<SpeciesId, Double> solidMoles = checkedAmounts(result.solidMoles(), "solid");
        Map<SpeciesId, Double> motherMoles = checkedAmounts(result.motherLiquorMoles(), "mother liquor");
        double solidTotal = totalOf(solidMoles);
        double motherTotal = totalOf(motherMoles);
        if (solidTotal > 0.0 && !(motherTotal > 0.0))
            throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_INFEASIBLE,
                    "the crystallisation model converted the entire feed to solid; no mother liquor "
                            + "remains to carry the crystalliser outlet");

        verifyMaterialBalance(feedAmounts, solidMoles, motherMoles,
                evaporatedMolesPerSecond * context.dtSeconds(), context.dtSeconds());

        LinkedHashMap<SpeciesId, Double> solidFlows = toFlows(solidMoles, context.dtSeconds());
        LinkedHashMap<SpeciesId, Double> motherFlows = toFlows(motherMoles, context.dtSeconds());
        LinkedHashMap<SpeciesId, Double> vapourFlows = new LinkedHashMap<>();
        if (evaporatedMolesPerSecond > 0.0) vapourFlows.put(evaporationSolvent, evaporatedMolesPerSecond);

        double dutyW = Double.NaN;
        if (enthalpyService != null)
        {
            try
            {
                dutyW = duty(feed, solidFlows, motherFlows, vapourFlows, temperatureK, pressurePa);
            }
            catch (ThermoException exception)
            {
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_ENERGY_UNAVAILABLE,
                        "energy account requested but the enthalpy service has no data for the "
                                + "crystalliser outlets (solid/fusion data are not part of tier 1): "
                                + exception.getMessage());
            }
        }

        MutableMaterialStream solid = output(context, "solid");
        MutableMaterialStream motherLiquor = output(context, "mother_liquor");
        MutableMaterialStream vapour = output(context, "vapour");
        if (solid != null) writeStream(solid, solidFlows, temperatureK, pressurePa, Phase.SOLID);
        if (motherLiquor != null)
            writeStream(motherLiquor, motherFlows, temperatureK, pressurePa, Phase.LIQUID);
        if (vapour != null) writeStream(vapour, vapourFlows, temperatureK, pressurePa, Phase.GAS);

        lastDutyW = dutyW;
        lastSolidFlow = totalOf(solidFlows);
        lastMotherLiquorFlow = totalOf(motherFlows);
        lastEvaporatedSolventFlow = evaporatedMolesPerSecond;
        lastTemperatureK = temperatureK;
    }

    /** H(outlets) - H(feed) in W; the solid is evaluated at {@link Phase#SOLID}. */
    private double duty(MaterialStream feed,
                        Map<SpeciesId, Double> solidFlows,
                        Map<SpeciesId, Double> motherFlows,
                        Map<SpeciesId, Double> vapourFlows,
                        double temperatureK,
                        double pressurePa)
    {
        double inlet = 0.0;
        for (SpeciesId species : feed.components())
        {
            double flow = feed.molarFlow(species);
            if (flow == 0.0) continue;
            inlet += flow * enthalpyService.molarEnthalpyJPerMol(species, feed.phase(),
                    feed.temperatureK(), feed.pressurePa());
        }
        double outlet = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : solidFlows.entrySet())
        {
            outlet += entry.getValue() * enthalpyService.molarEnthalpyJPerMol(entry.getKey(), Phase.SOLID,
                    temperatureK, pressurePa);
        }
        for (Map.Entry<SpeciesId, Double> entry : motherFlows.entrySet())
        {
            outlet += entry.getValue() * enthalpyService.molarEnthalpyJPerMol(entry.getKey(), Phase.LIQUID,
                    temperatureK, pressurePa);
        }
        for (Map.Entry<SpeciesId, Double> entry : vapourFlows.entrySet())
        {
            outlet += entry.getValue() * enthalpyService.molarEnthalpyJPerMol(entry.getKey(), Phase.GAS,
                    temperatureK, pressurePa);
        }
        double dutyW = outlet - inlet;
        if (!Double.isFinite(dutyW))
            throw new ThermoException("crystalliser duty became non-finite (inlet " + inlet
                    + " W, outlet " + outlet + " W)");
        return dutyW;
    }

    /**
     * Verifies the component material balance of one solve step.
     *
     * <p>The feed is a stream (mol/s) while the crystallisation model returns
     * amounts (mol) for the step, so the feed is converted with
     * {@code n_i = flow_i * dt} before the comparison: the balance must close for
     * every step size, not only for {@code dt = 1 s}.</p>
     */
    private void verifyMaterialBalance(Map<SpeciesId, Double> feedFlows,
                                       Map<SpeciesId, Double> solidMoles,
                                       Map<SpeciesId, Double> motherMoles,
                                       double evaporatedMoles,
                                       double dtSeconds) throws DeviceException
    {
        double scale = 0.0;
        for (double flow : feedFlows.values()) scale += flow;
        scale *= dtSeconds;
        double tolerance = MATERIAL_BALANCE_TOLERANCE * Math.max(1.0, scale);
        Set<SpeciesId> species = new LinkedHashSet<>(feedFlows.keySet());
        species.addAll(solidMoles.keySet());
        species.addAll(motherMoles.keySet());
        if (evaporationSolvent != null) species.add(evaporationSolvent);
        for (SpeciesId component : species)
        {
            double input = feedFlows.getOrDefault(component, 0.0) * dtSeconds;
            double output = solidMoles.getOrDefault(component, 0.0)
                    + motherMoles.getOrDefault(component, 0.0);
            if (evaporationSolvent != null && evaporationSolvent.equals(component))
                output += evaporatedMoles;
            if (Math.abs(input - output) > tolerance)
            {
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED,
                        String.format(Locale.ROOT, "crystalliser material balance is not closed for %s over "
                                        + "dt = %.6f s: in %.12f mol, solid+mother+vapour %.12f mol "
                                        + "(tolerance %.1e)",
                                component, dtSeconds, input, output, tolerance));
            }
        }
    }

    private Map<SpeciesId, Double> checkedAmounts(Map<SpeciesId, Double> amounts, String what)
            throws DeviceException
    {
        if (amounts == null)
            throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED,
                    "crystallisation model returned no " + what + " amounts");
        LinkedHashMap<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double value = entry.getValue();
            if (species == null)
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED,
                        "crystallisation model returned a null species in its " + what + " amounts");
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw failure(SeparationDiagnostics.SEP_CRYSTALLIZER_MATERIAL_BALANCE_FAILED,
                        "crystallisation model returned an invalid " + what + " amount for " + species
                                + ": " + value);
            if (value > 0.0) copy.put(species, value);
        }
        return copy;
    }

    private static LinkedHashMap<SpeciesId, Double> toFlows(Map<SpeciesId, Double> amounts, double dtSeconds)
    {
        LinkedHashMap<SpeciesId, Double> flows = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            double flow = entry.getValue() / dtSeconds;
            if (flow > 0.0) flows.put(entry.getKey(), flow);
        }
        return flows;
    }

    private static double totalOf(Map<SpeciesId, Double> amounts)
    {
        double total = 0.0;
        for (double amount : amounts.values()) total += amount;
        return total;
    }
}
