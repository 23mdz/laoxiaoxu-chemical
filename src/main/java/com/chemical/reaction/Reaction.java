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
 *
 * <p>Stage 6 adds the generic reaction state machine: a thermal window, time
 * behaviour (induction / optimal / over), an over-reaction, data-driven side
 * reactions, a conversion curve and excess-reactant behaviour. Every new field
 * defaults to "not configured", so all legacy content keeps the old behaviour.</p>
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
        List<Step> steps,
        int priority,
        ThermalWindow thermalWindow,
        TimeBehavior timeBehavior,
        OverReaction overReaction,
        List<SideReaction> sideReactions,
        ConversionCurve conversionCurve,
        ExcessBehavior excessBehavior
)
{
    /**
     * Optional simplified kinetics. When absent the reaction keeps the fixed
     * {@code durationTicks}; when present the duration is derived from the
     * rate at the current temperature, catalyst presence and stirring, and a
     * reversible reaction stops at a partial conversion instead of running to
     * completion.
     */
    /** Integration family: the legacy one-shot engine or the continuous ODE kernel. */
    public enum Solver
    {
        LEGACY,
        ODE
    }

    public record Kinetics(int order, double k0, double eaKj, boolean reversible,
                           double keq, double catalystFactor, double stirFactor,
                           Map<String, Integer> orders, double catalystLoss, Solver solver)
    {
        /** Convenience for legacy content: no per-substance orders, no catalyst loss. */
        public static Kinetics simple(int order, double k0, double eaKj, boolean reversible,
                                      double keq, double catalystFactor, double stirFactor)
        {
            return new Kinetics(order, k0, eaKj, reversible, keq, catalystFactor, stirFactor,
                    Map.of(), 0.0, Solver.LEGACY);
        }

    }

    /**
     * Optional pH / pressure window in which the reaction can run. Absent means
     * "any pH / any pressure".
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

    /**
     * Thermal window of a synthesis.
     *
     * @param optimalMin  lower bound of the high-yield band (C)
     * @param optimalMax  upper bound of the high-yield band (C)
     * @param safeMin     below this the reaction is too slow / does not start (C)
     * @param safeMax     above this the over-reaction takes over (C)
     * @param edgeFactor  rate factor between optimal and safe edges (0..1, default 0.4)
     */
    public record ThermalWindow(double optimalMin, double optimalMax, double safeMin, double safeMax,
                                double edgeFactor)
    {
        public boolean inOptimal(double celsius)
        {
            return celsius >= optimalMin && celsius <= optimalMax;
        }

        public boolean inSafe(double celsius)
        {
            return celsius >= safeMin && celsius <= safeMax;
        }
    }

    /**
     * Time behaviour of a synthesis.
     *
     * @param underTicks  induction time; no main product before this (0 = none)
     * @param optimalTicks time at which over-reaction starts (0 = never)
     * @param overTicks   length of the over-reaction window in ticks
     */
    public record TimeBehavior(int underTicks, int optimalTicks, int overTicks)
    {
    }

    /** Products / selectivity loss once the reaction is over-run or overheated. */
    public record OverReaction(List<Amount> outputs, double selectivityLoss, List<Amount> sideProducts)
    {
    }

    /**
     * One data-driven side reaction. It has no inputs of its own: while it is
     * triggered it consumes the parent reaction's inputs instead of the main
     * reaction (products come from {@code outputs}).
     *
     * @param trigger   temperature_above / temperature_below / time_over / excess / ph_above / ph_below
     * @param substance substance the {@code excess} trigger looks at (optional)
     * @param threshold trigger threshold (C, ticks, molar ratio or pH depending on trigger)
     * @param outputs   side products
     * @param priority  higher wins when several side reactions trigger
     */
    public record SideReaction(String trigger, String substance, double threshold, List<Amount> outputs,
                               int priority)
    {
    }

    /** Conversion vs elapsed time: no conversion before {@code incompleteBelowTicks}, full at {@code fullAtTicks}. */
    public record ConversionCurve(int incompleteBelowTicks, int fullAtTicks)
    {
    }

    /**
     * Excess-reactant penalty.
     *
     * @param substance        the reactant that may be in excess (empty = limiting reagent)
     * @param maxMolarRatio    allowed molar ratio relative to the limiting reagent (default unbounded)
     * @param overExcessSideProducts side products produced while over the ratio
     * @param mainRateFactor   main-product rate factor while over the ratio (default 0.5)
     */
    public record ExcessBehavior(String substance, double maxMolarRatio,
                                 List<Amount> overExcessSideProducts, double mainRateFactor)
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
