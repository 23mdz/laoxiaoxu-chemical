package com.chemical.sim;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One elementary reaction in the network:
 *
 * <pre>
 *   sum(reactants) -> sum(products)
 *   r = k(T) * prod(C_i ^ order_i)
 *   k(T) = A * exp(-Ea / (R T))
 * </pre>
 *
 * <p>All coefficients are stoichiometric numbers (fractional values are
 * allowed). {@code orders} defaults to the reactant coefficients when empty,
 * which is the standard mass-action law; explicit orders allow non-elementary
 * rate laws. {@code enthalpyJPerMol} is the reaction enthalpy per mole of
 * extent (negative = exothermic).</p>
 */
public record ReactionSpec(
        String id,
        Map<String, Double> reactants,
        Map<String, Double> products,
        Map<String, Double> orders,
        double preExponential,
        double activationEnergyJPerMol,
        double enthalpyJPerMol
)
{
    public ReactionSpec
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("reaction id");
        if (reactants == null || reactants.isEmpty())
            throw new IllegalArgumentException("reaction " + id + " has no reactants");
        if (products == null || products.isEmpty())
            throw new IllegalArgumentException("reaction " + id + " has no products");
        if (preExponential < 0) throw new IllegalArgumentException("negative pre-exponential factor");
        reactants = Collections.unmodifiableMap(new LinkedHashMap<>(reactants));
        products = Collections.unmodifiableMap(new LinkedHashMap<>(products));
        orders = orders == null || orders.isEmpty()
                ? reactants
                : Collections.unmodifiableMap(new LinkedHashMap<>(orders));
    }

    /** Rate constant k(T) from the Arrhenius law, in the units implied by the orders. */
    public double rateConstant(double temperatureK)
    {
        if (temperatureK <= 0) return 0.0;
        return preExponential * Math.exp(-activationEnergyJPerMol / (RateModel.GAS_CONSTANT * temperatureK));
    }

    /** Overall order (sum of rate-law exponents). */
    public double overallOrder()
    {
        double sum = 0;
        for (double order : orders.values()) sum += order;
        return sum;
    }
}
