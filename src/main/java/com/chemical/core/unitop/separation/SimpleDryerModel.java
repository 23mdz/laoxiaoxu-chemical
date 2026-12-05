package com.chemical.core.unitop.separation;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.ThermoException;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalDouble;

/**
 * Tier-1 convective dryer model: an isothermal evaporation stage followed by
 * sensible heating of the dried residue with the surplus energy.
 *
 * <h2>Energy/moisture model</h2>
 * <p>The energy supplied over one residence is {@code E = heat_duty_W *
 * residence_s}. The moisture (one declared species) evaporates at the inlet
 * temperature and consumes the latent heat obtained from the injected
 * {@link ThermoApi.EnthalpyService}:</p>
 * <pre>
 *   n_evaporated = min(n_moisture, E / dH_vap(T_in))
 *   E_evaporated = n_evaporated * dH_vap(T_in)
 * </pre>
 * <p>If all moisture evaporates and energy remains, the dry residue is heated:
 * {@code T_out = T_in + E_left / sum(n_i * cp_i)}, capped at
 * {@code maxOutletTemperatureK}; the energy used for that sensible heating is
 * added to {@code energyUsedJ}. Heat capacity is requested for the SOLID phase
 * (the dried product); when no dry-solids cp data exist, the surplus energy
 * cannot be absorbed and is reported as unused ({@code energyUsedJ < E}) with
 * {@code T_out = T_in} instead of an invented temperature.</p>
 *
 * <h2>Explicit simplifications</h2>
 * <ul>
 *   <li>evaporation is isothermal at the inlet temperature: the vapour leaves at
 *       {@code T_in} and the wet-bulb/psychrometric limit of a real convective
 *       dryer is not modelled;</li>
 *   <li>no moisture-diffusion or drying-curve kinetics: the only limit on
 *       evaporation is the supplied energy and the available moisture;</li>
 *   <li>one declared moisture species; all other components are inert solids;</li>
 *   <li>missing latent heat or heat-capacity data raise a
 *       {@link ThermoException} (a {@link MissingThermoDataException} for a
 *       missing property), which the dryer device maps to its explicit
 *       diagnostic. Unknown data are never replaced by defaults.</li>
 * </ul>
 */
public final class SimpleDryerModel implements ThermoApi.DryerModel
{
    /** Default cap on the dry-residue outlet temperature, K. */
    public static final double DEFAULT_MAX_OUTLET_TEMPERATURE_K = 500.0;

    private final SpeciesId moisture;
    private final ThermoApi.EnthalpyService enthalpyService;
    private final ThermoApi.HeatCapacityModel heatCapacityModel;
    private final double maxOutletTemperatureK;

    public SimpleDryerModel(SpeciesId moisture,
                            ThermoApi.EnthalpyService enthalpyService,
                            ThermoApi.HeatCapacityModel heatCapacityModel)
    {
        this(moisture, enthalpyService, heatCapacityModel, DEFAULT_MAX_OUTLET_TEMPERATURE_K);
    }

    public SimpleDryerModel(SpeciesId moisture,
                            ThermoApi.EnthalpyService enthalpyService,
                            ThermoApi.HeatCapacityModel heatCapacityModel,
                            double maxOutletTemperatureK)
    {
        this.moisture = Objects.requireNonNull(moisture, "moisture species");
        this.enthalpyService = Objects.requireNonNull(enthalpyService, "enthalpy service");
        this.heatCapacityModel = Objects.requireNonNull(heatCapacityModel, "heat capacity model");
        if (!Double.isFinite(maxOutletTemperatureK) || !(maxOutletTemperatureK > 0.0))
            throw new IllegalArgumentException("maximum outlet temperature must be finite and > 0 K, got "
                    + maxOutletTemperatureK);
        this.maxOutletTemperatureK = maxOutletTemperatureK;
    }

    public SpeciesId moisture()
    {
        return moisture;
    }

    public double maxOutletTemperatureK()
    {
        return maxOutletTemperatureK;
    }

    @Override
    public DryerResult dry(Map<SpeciesId, Double> wetMoles,
                           double inletTemperatureK,
                           double pressurePa,
                           double heatDutyW,
                           double residenceSeconds)
    {
        Objects.requireNonNull(wetMoles, "wet moles");
        if (!Double.isFinite(inletTemperatureK) || !(inletTemperatureK > 0.0))
            throw new IllegalArgumentException("inlet temperature must be finite and > 0 K, got "
                    + inletTemperatureK);
        if (!Double.isFinite(pressurePa) || !(pressurePa > 0.0))
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
        if (!Double.isFinite(heatDutyW) || heatDutyW < 0.0)
            throw new IllegalArgumentException("heat duty must be finite and >= 0 W, got " + heatDutyW);
        if (!Double.isFinite(residenceSeconds) || !(residenceSeconds > 0.0))
            throw new IllegalArgumentException("residence time must be finite and > 0 s, got "
                    + residenceSeconds);

        LinkedHashMap<SpeciesId, Double> wet = checkedCopy(wetMoles);
        double availableEnergyJ = heatDutyW * residenceSeconds;
        if (!Double.isFinite(availableEnergyJ))
            throw new IllegalArgumentException("supplied dryer energy is not finite; check duty * residence");

        double moistureMoles = wet.getOrDefault(moisture, 0.0);
        double evaporatedMoles = 0.0;
        double energyUsedJ = 0.0;
        double outletTemperatureK = inletTemperatureK;
        if (moistureMoles > 0.0)
        {
            double latentHeatJPerMol = enthalpyService.latentHeatJPerMol(moisture, Phase.LIQUID, Phase.GAS,
                    inletTemperatureK);
            if (!Double.isFinite(latentHeatJPerMol) || !(latentHeatJPerMol > 0.0))
                throw new ThermoException("invalid latent heat " + latentHeatJPerMol + " J/mol for moisture '"
                        + moisture + "' at " + inletTemperatureK + " K");
            evaporatedMoles = Math.min(moistureMoles, availableEnergyJ / latentHeatJPerMol);
            if (evaporatedMoles < 0.0) evaporatedMoles = 0.0;
            energyUsedJ = evaporatedMoles * latentHeatJPerMol;
        }

        LinkedHashMap<SpeciesId, Double> dried = new LinkedHashMap<>(wet);
        if (moistureMoles > 0.0) dried.put(moisture, moistureMoles - evaporatedMoles);

        double surplusJ = availableEnergyJ - energyUsedJ;
        if (evaporatedMoles == moistureMoles && surplusJ > 0.0)
        {
            double heatCapacityJPerK = dryResidueHeatCapacityJPerK(dried, inletTemperatureK);
            if (Double.isFinite(heatCapacityJPerK) && heatCapacityJPerK > 0.0)
            {
                double heatedK = surplusJ / heatCapacityJPerK;
                outletTemperatureK = Math.min(inletTemperatureK + heatedK, maxOutletTemperatureK);
                energyUsedJ += heatCapacityJPerK * (outletTemperatureK - inletTemperatureK);
            }
            // No solid heat capacity: the surplus energy cannot be absorbed by this
            // model. It is reported as unused (energyUsedJ < availableEnergyJ), never
            // hidden behind an invented outlet temperature.
        }
        if (!Double.isFinite(outletTemperatureK) || !(outletTemperatureK > 0.0))
            throw new ThermoException("dryer outlet temperature became non-finite/negative: "
                    + outletTemperatureK);
        if (energyUsedJ > availableEnergyJ * (1.0 + 1.0e-12) + 1.0e-9)
            throw new ThermoException(String.format(Locale.ROOT,
                    "dryer used %.6e J but only %.6e J were supplied", energyUsedJ, availableEnergyJ));

        return new DryerResult(dried, evaporatedMoles, outletTemperatureK, energyUsedJ);
    }

    /**
     * Heat capacity of the dried residue, J/K, or +infinity when some component
     * has no cp data at the inlet temperature (the residue cannot be heated with
     * the tier-1 data).
     */
    private double dryResidueHeatCapacityJPerK(Map<SpeciesId, Double> dried, double temperatureK)
    {
        double total = 0.0;
        for (Map.Entry<SpeciesId, Double> entry : dried.entrySet())
        {
            double amount = entry.getValue();
            if (amount <= 0.0) continue;
            OptionalDouble cp = heatCapacityModel.cpJPerMolK(entry.getKey(), Phase.SOLID, temperatureK);
            if (cp.isEmpty()) return Double.POSITIVE_INFINITY;
            double value = cp.getAsDouble();
            if (!Double.isFinite(value) || !(value > 0.0)) return Double.POSITIVE_INFINITY;
            total += amount * value;
        }
        return total;
    }

    private static LinkedHashMap<SpeciesId, Double> checkedCopy(Map<SpeciesId, Double> amounts)
    {
        LinkedHashMap<SpeciesId, Double> copy = new LinkedHashMap<>();
        for (Map.Entry<SpeciesId, Double> entry : amounts.entrySet())
        {
            SpeciesId species = Objects.requireNonNull(entry.getKey(), "wet species");
            Double value = entry.getValue();
            if (value == null || !Double.isFinite(value) || value < 0.0)
                throw new IllegalArgumentException("wet amount of " + species
                        + " must be finite and >= 0 mol, got " + value);
            copy.put(species, value);
        }
        return copy;
    }
}
