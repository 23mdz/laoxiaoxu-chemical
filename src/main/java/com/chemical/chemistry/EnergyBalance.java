package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;

/**
 * Energy balance of a vessel: the total heat capacity of its contents. The ODE
 * kernel owns the reaction enthalpy term, so no per-execution temperature step
 * exists any more (the legacy {@code exotherm} fallback was removed in P2).
 */
public final class EnergyBalance
{
    private EnergyBalance()
    {
    }

    /** Total heat capacity of the container contents, in J/K. */
    public static double heatCapacity(IChemicalContainer container)
    {
        double total = 0.0;
        for (var entry : container.getContents().entrySet())
        {
            double mass = entry.getValue();
            SubstanceState state = SubstanceManager.get(entry.getKey())
                    .map(s -> s.state()).orElse(SubstanceState.LIQUID);
            total += mass * ThermoRegistry.specificHeat(entry.getKey(), state);
        }
        return total;
    }
}
