package com.chemical.neoforge;

import java.util.Map;
import java.util.Set;

/**
 * V20 P4b: minimal read-only vessel view for the ported reaction eligibility
 * screen. This is the pure-Java stand-in for the parts of the 1.20.1
 * {@code IChemicalContainer} that eligibility reads: contents, temperature,
 * vessel flags and the heated/stirred/sealed capability bits.
 *
 * <p>The 1.20.1 adapter also reads a numeric pH, purity per species and the
 * pressure model; those inputs are represented by the remaining methods so the
 * eligibility rules stay data-driven without importing Minecraft. The P4d
 * container abstraction is expected to adapt its real container to this
 * interface.</p>
 */
public interface NeoVesselView
{
    /** Species id to grams currently in the vessel (immutable). */
    Map<String, Double> contentsGrams();

    /** Vessel temperature in degrees Celsius. */
    double temperatureC();

    boolean heated();

    boolean stirred();

    boolean sealed();

    /** Apparatus capabilities such as {@code REACTOR}, {@code MIXES}, {@code EVAPORATES}. */
    Set<String> vesselFlags();

    /** Liquid volume in litres used by the pH model. */
    double volumeLitres();

    /** Head-space pressure in kPa. */
    double pressureKpa();

    /** Assay per species (0..1); a missing entry is treated as pure (1.0). */
    default Map<String, Double> purities()
    {
        return Map.of();
    }

    /** Assay of one species, defaulting to pure when the view does not model purity. */
    default double purity(String speciesId)
    {
        Double value = purities().get(speciesId);
        return value == null || !Double.isFinite(value) ? 1.0 : value;
    }

    /** Grams of one species, 0 when absent. */
    default double grams(String speciesId)
    {
        Double value = contentsGrams().get(speciesId);
        return value == null || !Double.isFinite(value) ? 0.0 : value;
    }
}
