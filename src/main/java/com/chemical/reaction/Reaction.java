package com.chemical.reaction;

import java.util.List;
import java.util.Map;

/**
 * A data-driven chemical reaction or operation.
 *
 * <pre>
 * {
 *   "id": "esterification",
 *   "inputs":  [{"id": "ethanol", "grams": 46.0, "min_purity": 0.8}],
 *   "catalysts": [{"id": "sulfuric_acid", "grams": 1.0, "min_purity": 0.9}],
 *   "vessel_flags": ["REACTOR"], "min_temperature": 60, "requires_heat": true,
 *   "duration_ticks": 1200,
 *   "outputs": [{"id": "ethyl_acetate", "grams": 88.0, "purity": 0.9}]
 * }
 * </pre>
 *
 * <p>{@code min_purity} gates an input on its assay (0..1), which is how
 * "concentrated vs dilute acid" and reagent grade are modelled.
 * {@code purity} sets the assay of an output (products are not automatically
 * pure).</p>
 *
 * <p>Output route: {@code container} (default), {@code neighbor} (vessel next
 * door), {@code leak} (into the world).</p>
 *
 * <p>{@code op}: {@code none} (stoichiometric), {@code filter}, {@code extract},
 * {@code distill} (boiling-point separation honouring azeotropes).</p>
 *
 * <p>{@code exotherm}: degrees celsius the vessel gains when the reaction runs
 * (slaking quicklime, neutralisation, combustion). {@code enthalpyKj} is the
 * preferred, energy-conserving form (kJ per reaction as written; negative is
 * exothermic) and supersedes {@code exotherm} when set.</p>
 */
public record Reaction(
        String id,
        String nameEn,
        String nameZh,
        String op,
        List<Amount> inputs,
        List<Amount> catalysts,
        List<String> vesselFlags,
        double minTemperature,
        double maxTemperature,
        boolean requiresHeat,
        boolean requiresStir,
        boolean requiresSealed,
        int durationTicks,
        double exotherm,
        double enthalpyKj,
        Kinetics kinetics,
        Condition conditions,
        double selectivity,
        List<Amount> sideProducts,
        List<Amount> outputs,
        List<Step> steps
)
{
    /**
     * Optional simplified kinetics. When absent the reaction keeps the fixed
     * {@code durationTicks}; when present the duration is derived from the
     * rate at the current temperature, catalyst presence and stirring, and a
     * reversible reaction stops at a partial conversion instead of running to
     * completion.
     *
     * @param order         overall reaction order (schema completeness)
     * @param k0            rate constant at 298 K, in per second
     * @param eaKj          activation energy, kJ/mol
     * @param reversible    whether the reaction reaches an equilibrium
     * @param keq           equilibrium constant (products/reactants)
     * @param catalystFactor   rate multiplier when every catalyst is present
     * @param stirFactor       rate multiplier when the vessel is stirred
     */
    public record Kinetics(int order, double k0, double eaKj, boolean reversible,
                           double keq, double catalystFactor, double stirFactor,
                           Map<String, Integer> orders, double catalystLoss)
    {
        /** Convenience for legacy content: no per-substance orders, no catalyst loss. */
        public static Kinetics simple(int order, double k0, double eaKj, boolean reversible,
                                      double keq, double catalystFactor, double stirFactor)
        {
            return new Kinetics(order, k0, eaKj, reversible, keq, catalystFactor, stirFactor,
                    Map.of(), 0.0);
        }

    }

    /**
     * Optional pH / pressure window in which the reaction can run. Absent means
     * "any pH / any pressure".
     *
     * @param minPh          inclusive lower pH bound (default 0)
     * @param maxPh          inclusive upper pH bound (default 14)
     * @param minPressureKpa inclusive lower pressure bound (default 0)
     * @param maxPressureKpa inclusive upper pressure bound (default unbounded)
     */
    public record Condition(double minPh, double maxPh, double minPressureKpa, double maxPressureKpa)
    {
    }

    /**
     * One step of a serial reaction: consumed inputs, produced outputs and the
     * duration of this step. Steps run in order inside the same vessel; the
     * products of step N are simply available for step N+1.
     */
    public record Step(List<Amount> inputs, List<Amount> outputs, int durationTicks)
    {
    }

    /** True when this reaction advances through {@link #steps()} instead of one shot. */
    public boolean isMultiStep()
    {
        return steps != null && !steps.isEmpty();
    }

    /** {@code purity} = required minimum assay for inputs/catalysts, result assay for outputs; {@code maxPurity} bounds inputs. */
    public record Amount(String id, double grams, double purity, double maxPurity, String route)
    {
    }

    public boolean requiresFlag(String flag)
    {
        return vesselFlags.contains(flag);
    }
}
