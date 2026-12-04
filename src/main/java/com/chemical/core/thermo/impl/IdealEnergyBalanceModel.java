package com.chemical.core.thermo.impl;

import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.stream.StreamApi.Inventory;
import com.chemical.core.stream.StreamApi.MaterialStream;
import com.chemical.core.thermo.ThermoApi;

import java.util.Collection;
import java.util.Locale;

/**
 * Tier-1 device energy balance.
 *
 * <p>{@code dU/dt = sum_in n_dot*h - sum_out n_dot*h + Qdot - Wdot} exactly as
 * frozen in {@link ThermoApi.EnergyBalanceModel}. U and H are kept distinct:
 * for an ideal gas holdup {@code U = H - n R T}; for liquid/AQUEOUS holdup the
 * incompressible limit {@code U = H} is used (P V is not modelled at tier 1).
 * Consequently the gas holdup heat capacity is Cv, while the liquid value is
 * Cp.</p>
 */
public final class IdealEnergyBalanceModel implements ThermoApi.EnergyBalanceModel
{
    /** IUPAC gas constant, J/(mol K). */
    public static final double GAS_CONSTANT_J_PER_MOL_K = 8.314462618;

    private final ThermoProperties properties;
    private final IdealEnthalpyService enthalpyService;

    public IdealEnergyBalanceModel(ThermoProperties properties)
    {
        if (properties == null) throw new IllegalArgumentException("thermo properties are required");
        this.properties = properties;
        this.enthalpyService = new IdealEnthalpyService(properties);
    }

    /** The enthalpy service owned by this balance, for diagnostics and tests. */
    public IdealEnthalpyService enthalpyService()
    {
        return enthalpyService;
    }

    @Override
    public double internalEnergyJ(Inventory inventory)
    {
        if (inventory == null) throw new IllegalArgumentException("inventory is required");
        double enthalpy = enthalpyService.enthalpyJ(inventory);
        if (inventory.phase() == null) throw new IllegalArgumentException("inventory phase is required");
        if (ThermoPhaseUtil.normalize(inventory.phase()) != Phase.GAS) return enthalpy;
        double totalAmount = inventory.totalAmount();
        if (!Double.isFinite(totalAmount) || totalAmount < 0.0)
            throw new IllegalArgumentException("inventory total amount must be finite and >= 0, got " + totalAmount);
        return enthalpy - totalAmount * GAS_CONSTANT_J_PER_MOL_K * inventory.temperatureK();
    }

    @Override
    public double heatCapacityJPerK(Inventory inventory)
    {
        if (inventory == null) throw new IllegalArgumentException("inventory is required");
        if (inventory.phase() == null) throw new IllegalArgumentException("inventory phase is required");
        Phase phase = ThermoPhaseUtil.normalize(inventory.phase());
        if (phase == Phase.SOLID)
            throw MissingThermoDataException.of(null, "holdup heat capacity",
                    "the tier-1 dataset has no solid Cp data");
        double temperatureK = inventory.temperatureK();
        if (!Double.isFinite(temperatureK) || temperatureK <= 0.0)
            throw new IllegalArgumentException("temperature must be finite and > 0 K, got " + temperatureK);
        double total = 0.0;
        for (SpeciesId species : inventory.components())
        {
            double amount = inventory.amount(species);
            if (!Double.isFinite(amount) || amount < 0.0)
                throw new IllegalArgumentException("inventory amount must be finite and >= 0 for " + species
                        + ", got " + amount);
            if (amount == 0.0) continue;
            ThermoPropertyData data = properties.require(species);
            ThermoPropertyData.HeatCapacity cp = data.liquidHeatCapacity();
            if (!cp.covers(temperatureK))
                throw MissingThermoDataException.of(species, "heat capacity",
                        String.format(Locale.ROOT, "T = %.4f K is outside the declared validity range %s",
                                temperatureK, cp.validityRange()));
            double molar = cp.cpJPerMolK(temperatureK);
            if (phase == Phase.GAS)
            {
                ThermoPropertyData.Vaporization vaporization = data.vaporization();
                if (!vaporization.covers(temperatureK))
                    throw MissingThermoDataException.of(species, "vaporisation enthalpy",
                            String.format(Locale.ROOT, "T = %.4f K is outside the declared validity range %s",
                                    temperatureK, vaporization.validityRange()));
                // U = H - nRT with H_gas = H_liq + dH_vap, so Cv = Cp_liq + d(dH_vap)/dT - R.
                molar += vaporization.slopeJPerMolK(temperatureK) - GAS_CONSTANT_J_PER_MOL_K;
            }
            total += amount * molar;
        }
        return total;
    }

    @Override
    public double dInternalEnergyDt(Collection<MaterialStream> inletStreams,
                                    Collection<MaterialStream> outletStreams,
                                    double externalHeatW,
                                    double shaftWorkW)
    {
        if (inletStreams == null) throw new IllegalArgumentException("inlet streams are required");
        if (outletStreams == null) throw new IllegalArgumentException("outlet streams are required");
        if (!Double.isFinite(externalHeatW))
            throw new IllegalArgumentException("external heat must be finite, got " + externalHeatW);
        if (!Double.isFinite(shaftWorkW))
            throw new IllegalArgumentException("shaft work must be finite, got " + shaftWorkW);
        double net = 0.0;
        for (MaterialStream stream : inletStreams) net += enthalpyService.enthalpyFlowW(stream);
        for (MaterialStream stream : outletStreams) net -= enthalpyService.enthalpyFlowW(stream);
        return net + externalHeatW - shaftWorkW;
    }
}
