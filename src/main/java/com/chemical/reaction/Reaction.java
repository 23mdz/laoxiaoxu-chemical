package com.chemical.reaction;

import java.util.List;

/**
 * A data-driven chemical reaction. JSON schema (data/chemical/reactions):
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
 *   "outputs": [{"id": "ethyl_acetate", "grams": 88.0}]
 * }
 * </pre>
 * Catalysts must be present but are not consumed. Gas outputs only stay inside
 * the vessel when it is sealed; otherwise they leak into the world.
 */
public record Reaction(
        String id,
        String nameEn,
        String nameZh,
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
    public record Amount(String id, double grams)
    {
    }

    public boolean requiresFlag(String flag)
    {
        return vesselFlags.contains(flag);
    }
}
