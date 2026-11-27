package com.chemical.reaction;

import java.util.List;

/**
 * A data-driven chemical reaction or operation. JSON schema
 * (data/chemical/reactions):
 * <pre>
 * {
 *   "id": "esterification",
 *   "name_en": "Esterification", "name_zh": "酯化反应",
 *   "inputs":  [{"id": "ethanol", "grams": 46.0}],
 *   "catalysts": [{"id": "sulfuric_acid", "grams": 1.0}],
 *   "vessel_flags": ["REACTOR"],
 *   "min_temperature": 60, "requires_heat": true,
 *   "requires_stir": false, "requires_sealed": false,
 *   "duration_ticks": 1200,
 *   "outputs": [{"id": "ethyl_acetate", "grams": 88.0, "route": "container"}]
 * }
 * </pre>
 * Output route: "container" (default, back into the vessel), "neighbor"
 * (into the vessel next to this one), "leak" (escape into the world).
 * {@code op} turns the entry into a dynamic operation: "filter" moves all
 * liquids to the neighbor and keeps the solids.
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
        boolean requiresHeat,
        boolean requiresStir,
        boolean requiresSealed,
        int durationTicks,
        List<Amount> outputs
)
{
    public record Amount(String id, double grams, String route)
    {
    }

    public boolean requiresFlag(String flag)
    {
        return vesselFlags.contains(flag);
    }
}
