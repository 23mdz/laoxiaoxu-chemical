package com.chemical.reaction;

import java.util.List;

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
        List<Amount> outputs
)
{
    /** {@code purity} = required minimum assay for inputs/catalysts, result assay for outputs; {@code maxPurity} bounds inputs. */
    public record Amount(String id, double grams, double purity, double maxPurity, String route)
    {
    }

    public boolean requiresFlag(String flag)
    {
        return vesselFlags.contains(flag);
    }
}
