package com.chemical.chemistry;

import com.chemical.api.SubstanceState;
import com.chemical.container.IChemicalContainer;
import com.chemical.reaction.Reaction;

/**
 * Reaction energy balance: turns a reaction enthalpy (kJ per reaction as
 * written) into a temperature change, using the container's total heat
 * capacity. The legacy {@code exotherm} field stays as a fallback for
 * reactions that only specify a direct temperature step.
 *
 * <p>Sign convention: negative enthalpy = exothermic = positive delta-T.</p>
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

    /**
     * Temperature change (C) for one execution of the reaction, computed from
     * the reactants still present and the reaction enthalpy, clamped by the
     * caller. Falls back to {@link Reaction#exotherm()} when no enthalpy is
     * set.
     */
    public static double temperatureDelta(IChemicalContainer container, Reaction reaction)
    {
        if (reaction.enthalpyKj() == 0.0)
            return reaction.exotherm();

        double molesOfReaction = Double.MAX_VALUE;
        for (Reaction.Amount input : reaction.inputs())
        {
            if (input.grams() <= 0) continue;
            molesOfReaction = Math.min(molesOfReaction, container.getMass(input.id()) / input.grams());
        }
        if (!Double.isFinite(molesOfReaction) || molesOfReaction <= 0) return 0.0;

        double capacity = heatCapacity(container);
        if (capacity <= 0) return 0.0;
        // -deltaH (exothermic, negative) -> positive temperature rise
        return -reaction.enthalpyKj() * 1000.0 * molesOfReaction / capacity;
    }
}
