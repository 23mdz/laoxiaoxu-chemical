package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.ThermoApi;

import java.util.Collection;
import java.util.Locale;

/**
 * Single enthalpy basis for tier-1 devices.
 *
 * <p>Reference temperature is 298.15 K and the reference enthalpy of a species
 * is its liquid-phase standard enthalpy of formation (already included in the
 * dataset). Then</p>
 *
 * <pre>
 *   H_liq(T) = Hf_liq(298.15) + integral(298.15..T) Cp_liq dT
 *   H_gas(T) = H_liq(T) + dH_vap(T)
 *   H_gas(298.15) = Hf_liq(298.15) + dH_vap(298.15)   (implicitly the gas formation enthalpy)
 * </pre>
 *
 * <p>Because the gas enthalpy is derived from the liquid path plus the latent
 * heat, reaction heat is never added a second time: a reaction's enthalpy
 * change is just the difference of species formation enthalpies. AQUEOUS is
 * treated as LIQUID (documented tier-1 approximation). Solid phases carry no
 * tier-1 data and raise {@link MissingThermoDataException}.</p>
 *
 * <p>Pressure does not enter the tier-1 ideal model (incompressible liquid,
 * ideal gas); it is validated but otherwise ignored.</p>
 */
public final class IdealEnthalpyService implements ThermoApi.EnthalpyService
{
    /** Reference temperature used by every integration in this package, K. */
    public static final double REFERENCE_TEMPERATURE_K = ThermoPropertyData.REFERENCE_TEMPERATURE_K;

    private final ThermoProperties properties;
    private final TableHeatCapacityModel heatCapacity;

    public IdealEnthalpyService(ThermoProperties properties)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
        this.heatCapacity = new TableHeatCapacityModel(properties);
    }

    @Override
    public double referenceTemperatureK()
    {
        return REFERENCE_TEMPERATURE_K;
    }

    @Override
    public double molarEnthalpyJPerMol(SpeciesId species, Phase phase, double temperatureK, double pressurePa)
    {
        requireState(temperatureK, pressurePa);
        ThermoPropertyData data = properties.require(species);
        Phase normalized = ThermoPhaseUtil.normalize(phase);
        if (normalized == Phase.SOLID)
            throw MissingThermoDataException.of(species, "solid-phase enthalpy",
                    "the tier-1 dataset has no solid Cp/latent data");
        if (normalized != Phase.LIQUID && normalized != Phase.GAS)
            throw MissingThermoDataException.of(species, "phase enthalpy",
                    "unsupported phase " + phase);

        double enthalpy = data.formation().deltaHJPerMol() + liquidSensibleEnthalpyJPerMol(data, temperatureK);
        if (normalized == Phase.GAS)
        {
            enthalpy += requireLatentHeat(data, temperatureK);
        }
        return enthalpy;
    }

    @Override
    public double latentHeatJPerMol(SpeciesId species, Phase from, Phase to, double temperatureK)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        Phase fromPhase = ThermoPhaseUtil.normalize(from);
        Phase toPhase = ThermoPhaseUtil.normalize(to);
        if (fromPhase == toPhase) return 0.0;
        if (!((fromPhase == Phase.LIQUID && toPhase == Phase.GAS)
                || (fromPhase == Phase.GAS && toPhase == Phase.LIQUID)))
            throw MissingThermoDataException.of(species, "latent heat",
                    "tier-1 supports only LIQUID<->GAS transitions, requested " + from + " -> " + to);
        ThermoPropertyData data = properties.require(species);
        double magnitude = requireLatentHeat(data, temperatureK);
        return fromPhase == Phase.LIQUID ? magnitude : -magnitude;
    }

    @Override
    public double enthalpyJ(Inventory inventory)
    {
        if (inventory == null) throw new IllegalArgumentException("inventory is required");
        Collection<SpeciesId> components = inventory.components();
        if (components == null || components.isEmpty()) return 0.0;
        double temperatureK = inventory.temperatureK();
        double pressurePa = inventory.pressurePa();
        Phase phase = inventory.phase();
        if (phase == null) throw new IllegalArgumentException("inventory phase is required");
        double total = 0.0;
        for (SpeciesId species : components)
        {
            double amount = inventory.amount(species);
            if (!Double.isFinite(amount) || amount < 0.0)
                throw new IllegalArgumentException("inventory amount must be finite and >= 0 for " + species
                        + ", got " + amount);
            if (amount == 0.0) continue;
            total += amount * molarEnthalpyJPerMol(species, phase, temperatureK, pressurePa);
        }
        return total;
    }

    @Override
    public double enthalpyFlowW(MaterialStream stream)
    {
        if (stream == null) throw new IllegalArgumentException("stream is required");
        Collection<SpeciesId> components = stream.components();
        if (components == null || components.isEmpty()) return 0.0;
        double temperatureK = stream.temperatureK();
        double pressurePa = stream.pressurePa();
        Phase phase = stream.phase();
        if (phase == null) throw new IllegalArgumentException("stream phase is required");
        double total = 0.0;
        for (SpeciesId species : components)
        {
            double flow = stream.molarFlow(species);
            if (!Double.isFinite(flow) || flow < 0.0)
                throw new IllegalArgumentException("molar flow must be finite and >= 0 for " + species
                        + ", got " + flow);
            if (flow == 0.0) continue;
            total += flow * molarEnthalpyJPerMol(species, phase, temperatureK, pressurePa);
        }
        return total;
    }

    /** Liquid sensible enthalpy relative to 298.15 K, J/mol. */
    public double liquidSensibleEnthalpyJPerMol(ThermoPropertyData data, double temperatureK)
    {
        ThermoPropertyData.HeatCapacity cp = data.liquidHeatCapacity();
        if (!cp.covers(REFERENCE_TEMPERATURE_K) || !cp.covers(temperatureK))
            throw MissingThermoDataException.of(data.species(), "liquid heat capacity",
                    String.format(Locale.ROOT, "T = %.4f K (reference %.2f K) is outside the declared validity range %s",
                            temperatureK, REFERENCE_TEMPERATURE_K, cp.validityRange()));
        double deltaT = temperatureK - REFERENCE_TEMPERATURE_K;
        if (cp.form() == ThermoPropertyData.CpForm.CONSTANT)
            return cp.a() * deltaT;
        return cp.a() * deltaT + 0.5 * cp.b() * (temperatureK * temperatureK
                - REFERENCE_TEMPERATURE_K * REFERENCE_TEMPERATURE_K);
    }

    /** Latent heat at T with a range check; J/mol. */
    private static double requireLatentHeat(ThermoPropertyData data, double temperatureK)
    {
        ThermoPropertyData.Vaporization vaporization = data.vaporization();
        if (!vaporization.covers(temperatureK))
            throw MissingThermoDataException.of(data.species(), "vaporisation enthalpy",
                    String.format(Locale.ROOT, "T = %.4f K is outside the declared validity range %s; "
                            + "refusing to extrapolate", temperatureK, vaporization.validityRange()));
        return vaporization.latentHeatJPerMol(temperatureK);
    }

    private static void requireState(double temperatureK, double pressurePa)
    {
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        if (!Double.isFinite(pressurePa) || pressurePa <= 0.0)
            throw new IllegalArgumentException("pressure must be finite and > 0 Pa, got " + pressurePa);
    }
}
