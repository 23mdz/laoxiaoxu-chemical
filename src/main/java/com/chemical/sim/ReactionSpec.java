package com.chemical.sim;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * One elementary reaction in the network:
 *
 * <pre>
 *   sum(reactants) -> sum(products)
 *   r = k(T) * prod(C_i ^ order_i) * prod(C_cat ^ catalystOrder_cat)
 *   k(T) = A * exp(-Ea / (R T))
 * </pre>
 *
 * <p>All coefficients are stoichiometric numbers (fractional values are
 * allowed). {@code orders} defaults to the reactant coefficients when empty,
 * which is the standard mass-action law; explicit orders allow non-elementary
 * rate laws. {@code products} may be empty: pseudo reactions (evaporation,
 * drying) only consume their reactants. {@code catalystOrders} are rate-law
 * exponents of species that do
 * <b>not</b> appear in the stoichiometry (catalysts, solvents); they are
 * compiled into the same exponent matrix as {@code orders}. For gas species
 * the rate law uses the dimensionless activity instead of the concentration.
 * {@code deactivations} maps a species id to
 * {@code [k0_at_298.15K_per_s, Ea_J_per_mol]} of a first-order decay
 * ({@code dn/dt = -k_d(T) * C * V}, with {@code k_d} anchored at 298.15 K like
 * the reaction rate constants) that runs alongside the reaction network; it
 * models catalyst deactivation / coking.
 * {@code enthalpyJPerMol} is the reaction enthalpy per mole of extent
 * (negative = exothermic).</p>
 */
public record ReactionSpec(
        String id,
        Map<String, Double> reactants,
        Map<String, Double> products,
        Map<String, Double> orders,
        double preExponential,
        double activationEnergyJPerMol,
        double enthalpyJPerMol,
        Map<String, Double> catalystOrders,
        Map<String, double[]> deactivations
)
{
    public ReactionSpec
    {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("reaction id");
        if (reactants == null || reactants.isEmpty())
            throw new IllegalArgumentException("reaction " + id + " has no reactants");
        // products may be empty: a pseudo reaction such as evaporation or
        // drying only consumes matter (the removed mass is not modelled)
        if (products == null) products = Map.of();
        if (preExponential < 0) throw new IllegalArgumentException("negative pre-exponential factor");
        reactants = Collections.unmodifiableMap(new LinkedHashMap<>(reactants));
        products = Collections.unmodifiableMap(new LinkedHashMap<>(products));
        orders = orders == null || orders.isEmpty()
                ? reactants
                : Collections.unmodifiableMap(new LinkedHashMap<>(orders));
        catalystOrders = catalystOrders == null || catalystOrders.isEmpty()
                ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(catalystOrders));
        deactivations = copyDeactivations(id, deactivations);
    }

    /** Legacy shape: no catalyst orders, no deactivation. */
    public ReactionSpec(String id, Map<String, Double> reactants, Map<String, Double> products,
                        Map<String, Double> orders, double preExponential,
                        double activationEnergyJPerMol, double enthalpyJPerMol)
    {
        this(id, reactants, products, orders, preExponential, activationEnergyJPerMol, enthalpyJPerMol,
                Map.of(), Map.of());
    }

    private static Map<String, double[]> copyDeactivations(String reactionId, Map<String, double[]> source)
    {
        if (source == null || source.isEmpty()) return Map.of();
        Map<String, double[]> copy = new LinkedHashMap<>();
        for (var entry : source.entrySet())
        {
            double[] pair = entry.getValue();
            if (pair == null || pair.length < 2)
                throw new IllegalArgumentException("reaction " + reactionId
                        + " deactivation of " + entry.getKey() + " needs [k0, Ea]");
            double k0 = pair[0];
            double eaJ = pair[1];
            if (!Double.isFinite(k0) || k0 < 0)
                throw new IllegalArgumentException("reaction " + reactionId
                        + " has invalid deactivation rate for " + entry.getKey() + ": " + k0);
            if (!Double.isFinite(eaJ) || eaJ < 0)
                throw new IllegalArgumentException("reaction " + reactionId
                        + " has invalid deactivation energy for " + entry.getKey() + ": " + eaJ);
            copy.put(entry.getKey(), new double[]{k0, eaJ});
        }
        return Collections.unmodifiableMap(copy);
    }

    /** Rate constant k(T) from the Arrhenius law, in the units implied by the orders. */
    public double rateConstant(double temperatureK)
    {
        if (temperatureK <= 0) return 0.0;
        return preExponential * Math.exp(-activationEnergyJPerMol / (RateModel.GAS_CONSTANT * temperatureK));
    }

    /** Overall order (sum of rate-law exponents of the reacting species). */
    public double overallOrder()
    {
        double sum = 0;
        for (double order : orders.values()) sum += order;
        return sum;
    }

    /** Overall order including the catalyst exponents. */
    public double overallOrderWithCatalysts()
    {
        double sum = overallOrder();
        for (double order : catalystOrders.values()) sum += order;
        return sum;
    }
}
