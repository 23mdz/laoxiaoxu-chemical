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
 * Continuous convective dryer: one wet feed, one dried product and one vapour
 * outlet, driven by an injected {@link ThermoApi.DryerModel} (normally
 * {@link SimpleDryerModel}).
 *
 * <h2>What the device does</h2>
 * <p>One solve step is a batch of material of
 * {@code n_i = molarFlow_i * dt} mol. That amount, the inlet temperature, the
 * pressure, the heat duty and the step time are handed to the model,
 * which returns the dried composition, the evaporated moisture and the energy
 * used. The device then:</p>
 * <ul>
 *   <li>verifies the component material balance
 *       {@code wet = dried + evaporated} and identifies the one moisture species
 *       the model removed (two lost species or a mismatch are explicit
 *       diagnostics);</li>
 *   <li>verifies that the model did not create energy
 *       ({@code energyUsedJ <= heat_duty_W * dt}) and did not cool the product
 *       below the inlet temperature;</li>
 *   <li>writes the dried product as a SOLID stream at the model outlet
 *       temperature and the moisture as a GAS stream at the inlet temperature
 *       (the tier-1 model evaporates isothermally at the inlet temperature);</li>
 *   <li>reports the evaporated moisture flow, the energy used/supplied and the
 *       wet-basis moisture fractions through {@link #lastEvaporatedFlow()},
 *       {@link #lastEnergyUsedJ()}, {@link #lastSuppliedEnergyJ()},
 *       {@link #lastInletMoistureFraction()}, {@link #lastOutletMoistureFraction()}
 *       and {@link #lastOutletTemperatureK()}.</li>
 * </ul>
 *
 * <h2>Parameters</h2>
 * <ul>
 *   <li>{@code heat_duty_w}: dryer duty in W, finite and &gt;= 0 (default from the
 *       constructor);</li>
 *   <li>{@code pressure_pa}: outlet pressure (default: wet feed pressure),
 *       finite and &gt; 0 Pa.</li>
 * </ul>
 *
 * <h2>Diagnostics</h2>
 * <p>{@link SeparationDiagnostics#SEP_DRYER_NO_FEED},
 * {@link SeparationDiagnostics#SEP_DRYER_DATA_UNAVAILABLE},
 * {@link SeparationDiagnostics#SEP_DRYER_INVALID_RESULT},
 * {@link SeparationDiagnostics#SEP_DRYER_MATERIAL_BALANCE_FAILED} and the shared
 * {@link UnitOpDiagnostics#MISSING_INPUT}/{@link UnitOpDiagnostics#INVALID_PARAMETER}
 * codes. Missing thermo data are reported, never replaced by a default duty or a
 * default outlet state.</p>
 */
public final class DryerDevice extends AbstractFlowDevice
{
    public static final String PARAMETER_HEAT_DUTY = "heat_duty_w";
    public static final String PARAMETER_PRESSURE = "pressure_pa";

    private static final double MATERIAL_BALANCE_TOLERANCE = 1.0e-9;

    private final ThermoApi.DryerModel dryerModel;
    private final double defaultDutyW;

    private double lastEvaporatedFlow;
    private double lastEnergyUsedJ = Double.NaN;
    private double lastSuppliedEnergyJ = Double.NaN;
    private double lastInletMoistureFraction = Double.NaN;
    private double lastOutletMoistureFraction = Double.NaN;
    private double lastOutletTemperatureK = Double.NaN;
    private SpeciesId lastMoistureSpecies;

    public DryerDevice(String id, ThermoApi.DryerModel dryerModel)
    {
        this(id, dryerModel, 0.0);
    }

    public DryerDevice(String id, ThermoApi.DryerModel dryerModel, double defaultDutyW)
    {
        super(id, List.<PortSpec>of(
                inlet("wet"),
                outlet("dried", PortType.SOLID),
                outlet("vapour", PortType.GAS)));
        if (!Double.isFinite(defaultDutyW) || defaultDutyW < 0.0)
            throw new IllegalArgumentException("default dryer duty must be finite and >= 0 W, got "
                    + defaultDutyW);
        this.dryerModel = Objects.requireNonNull(dryerModel, "dryer model");
        this.defaultDutyW = defaultDutyW;
    }

    public ThermoApi.DryerModel dryerModel()
    {
        return dryerModel;
    }

    /** Evaporated moisture flow of the last step, mol/s. */
    public double lastEvaporatedFlow()
    {
        return lastEvaporatedFlow;
    }

    /** Energy actually consumed by the last step, J. */
    public double lastEnergyUsedJ()
    {
        return lastEnergyUsedJ;
    }

    /** Energy supplied to the last step, J ({@code heat_duty_W * dt}). */
    public double lastSuppliedEnergyJ()
    {
        return lastSuppliedEnergyJ;
    }

    /** Wet-basis moisture fraction of the feed of the last step; NaN when no moisture was removed. */
    public double lastInletMoistureFraction()
    {
        return lastInletMoistureFraction;
    }

    /** Wet-basis moisture fraction of the dried product of the last step; NaN when nothing evaporated. */
    public double lastOutletMoistureFraction()
    {
        return lastOutletMoistureFraction;
    }

    public double lastOutletTemperatureK()
    {
        return lastOutletTemperatureK;
    }

    /** Moisture species the model removed in the last step, or {@code null} when nothing evaporated. */
    public SpeciesId lastMoistureSpecies()
    {
        return lastMoistureSpecies;
    }

    @Override
    protected void evaluateDevice(DeviceContext context) throws DeviceException
    {
        MaterialStream wet = requireInput(context, "wet");
        verifyStream(wet, "dryer wet feed");
        double wetFlow = wet.totalMolarFlow();
        if (!(wetFlow > 0.0))
            throw failure(SeparationDiagnostics.SEP_DRYER_NO_FEED,
                    "dryer '" + id() + "' wet feed has zero total molar flow");

        double dutyW = nonNegativeParameter(context, PARAMETER_HEAT_DUTY, defaultDutyW);
        double pressurePa = parameter(context, PARAMETER_PRESSURE, wet.pressurePa());
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "dryer pressure must be finite and > 0 Pa, got " + pressurePa);

        double dtSeconds = context.dtSeconds();
        double suppliedEnergyJ = dutyW * dtSeconds;
        LinkedHashMap<SpeciesId, Double> wetFlows = new LinkedHashMap<>(flowsOf(wet));
        LinkedHashMap<SpeciesId, Double> wetMoles = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : wetFlows.entrySet())
            wetMoles.put(entry.getKey(), entry.getValue() * dtSeconds);

        ThermoApi.DryerModel.DryerResult result;
        try
        {
            result = dryerModel.dry(wetMoles, wet.temperatureK(), pressurePa, dutyW, dtSeconds);
        }
        catch (ThermoException exception)
        {
            throw failure(SeparationDiagnostics.SEP_DRYER_DATA_UNAVAILABLE,
                    "dryer model cannot evaluate the requested state: " + exception.getMessage());
        }
        catch (IllegalArgumentException exception)
        {
            throw failure(UnitOpDiagnostics.INVALID_PARAMETER,
                    "dryer model rejected its input: " + exception.getMessage());
        }
        catch (RuntimeException exception)
        {
            throw failure(SeparationDiagnostics.SEP_DRYER_DATA_UNAVAILABLE,
                    "dryer model failed: " + exception.getMessage());
        }

        Map<SpeciesId, Double> driedMoles = checkedAmounts(result.driedMoles());
        double evaporatedMoles = result.evaporatedWaterMoles();
        double outletTemperatureK = result.outletTemperatureK();
        double energyUsedJ = result.energyUsedJ();
        if (!Double.isFinite(evaporatedMoles) || evaporatedMoles < 0.0)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    "dryer model returned an invalid evaporated amount " + evaporatedMoles + " mol");
        if (!Double.isFinite(outletTemperatureK) || !(outletTemperatureK > 0.0))
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    "dryer model returned an invalid outlet temperature " + outletTemperatureK + " K");
        if (!Double.isFinite(energyUsedJ) || energyUsedJ < 0.0)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    "dryer model returned an invalid energy use " + energyUsedJ + " J");
        double energyTolerance = 1.0e-9 * Math.max(1.0, suppliedEnergyJ);
        if (energyUsedJ > suppliedEnergyJ + energyTolerance)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    String.format(Locale.ROOT, "dryer model used %.6e J but only %.6e J were supplied; "
                            + "the energy balance is not closed", energyUsedJ, suppliedEnergyJ));
        if (outletTemperatureK < wet.temperatureK() - 1.0e-6)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    String.format(Locale.ROOT, "dryer model cooled the product from %.4f K to %.4f K; the "
                            + "tier-1 dryer can only heat/evaporate", wet.temperatureK(), outletTemperatureK));

        Set<SpeciesId> species = new LinkedHashSet<>(wetMoles.keySet());
        species.addAll(driedMoles.keySet());
        double removedTotal = 0.0;
        SpeciesId moistureSpecies = null;
        double tolerance = MATERIAL_BALANCE_TOLERANCE * Math.max(1.0, wetFlow * dtSeconds);
        for (SpeciesId component : species)
        {
            double input = wetMoles.getOrDefault(component, 0.0);
            double output = driedMoles.getOrDefault(component, 0.0);
            double removed = input - output;
            if (removed < -tolerance)
                throw failure(SeparationDiagnostics.SEP_DRYER_MATERIAL_BALANCE_FAILED,
                        String.format(Locale.ROOT, "dryer model created %.12f mol of %s; the material "
                                + "balance is not closed", -removed, component));
            if (removed > tolerance)
            {
                if (moistureSpecies != null)
                    throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                            "dryer model removed more than one component (" + moistureSpecies + " and "
                                    + component + "); tier-1 supports one moisture species");
                moistureSpecies = component;
                removedTotal += removed;
            }
        }
        if (Math.abs(removedTotal - evaporatedMoles) > Math.max(tolerance, 1.0e-9 * Math.max(1.0, evaporatedMoles)))
            throw failure(SeparationDiagnostics.SEP_DRYER_MATERIAL_BALANCE_FAILED,
                    String.format(Locale.ROOT, "dryer model reports %.12f mol evaporated but the dried "
                            + "composition is missing %.12f mol", evaporatedMoles, removedTotal));
        if (evaporatedMoles > 0.0 && moistureSpecies == null)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    "dryer model reports evaporated moisture but the dried composition is unchanged");

        LinkedHashMap<SpeciesId, Double> driedFlows = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : driedMoles.entrySet())
        {
            double flow = entry.getValue() / dtSeconds;
            if (flow > 0.0) driedFlows.put(entry.getKey(), flow);
        }
        LinkedHashMap<SpeciesId, Double> vapourFlows = new LinkedHashMap<>();
        if (evaporatedMoles > 0.0) vapourFlows.put(moistureSpecies, evaporatedMoles / dtSeconds);

        MutableMaterialStream dried = output(context, "dried");
        MutableMaterialStream vapour = output(context, "vapour");
        if (dried != null) writeStream(dried, driedFlows, outletTemperatureK, pressurePa, Phase.SOLID);
        if (vapour != null) writeStream(vapour, vapourFlows, wet.temperatureK(), pressurePa, Phase.GAS);

        lastEvaporatedFlow = evaporatedMoles / dtSeconds;
        lastEnergyUsedJ = energyUsedJ;
        lastSuppliedEnergyJ = suppliedEnergyJ;
        lastInletMoistureFraction = molarFraction(wetMoles, moistureSpecies);
        lastOutletMoistureFraction = molarFraction(driedMoles, moistureSpecies);
        lastOutletTemperatureK = outletTemperatureK;
        lastMoistureSpecies = moistureSpecies;
    }

    private static double molarFraction(Map<SpeciesId, Double> amounts, SpeciesId species)
    {
        if (species == null) return Double.NaN;
        double total = 0.0;
        for (double amount : amounts.values()) total += amount;
        if (!(total > 0.0)) return 0.0;
        return amounts.getOrDefault(species, 0.0) / total;
    }

    private Map<SpeciesId, Double> checkedAmounts(Map<SpeciesId, Double> amounts) throws DeviceException
    {
        if (amounts == null)
            throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                    "dryer model returned no dried composition");
        LinkedHashMap<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = entry.getKey();
            Double value = entry.getValue();
            if (species == null)
                throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                        "dryer model returned a null species in its dried composition");
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw failure(SeparationDiagnostics.SEP_DRYER_INVALID_RESULT,
                        "dryer model returned an invalid dried amount for " + species + ": " + value);
            if (value > 0.0) copy.put(species, value);
        }
        return copy;
    }
}
