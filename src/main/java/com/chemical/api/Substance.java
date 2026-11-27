package com.chemical.api;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A chemical substance. Immutable; registered through {@code SubstanceManager}
 * or provided as JSON data so other mods / data packs can extend or replace it.
 *
 * @param id        unique id, e.g. "water"
 * @param formula   chemical formula, e.g. "H2O"
 * @param nameEn    English display name
 * @param nameZh    Chinese display name
 * @param state     aggregation state at room temperature
 * @param color     ARGB color used for rendering content
 * @param density   grams per millilitre (solid/liquid); gases use molar volume
 * @param molarMass grams per mole
 * @param meltingC  melting point, celsius
 * @param boilingC  boiling point, celsius
 * @param flags     behaviour tags: "toxic", "flammable", "corrosive", "solvent", ...
 */
public record Substance(
        String id,
        String formula,
        String nameEn,
        String nameZh,
        SubstanceState state,
        int color,
        double density,
        double molarMass,
        double meltingC,
        double boilingC,
        Set<String> flags
)
{
    /** Molar volume of an ideal gas at 25 C / 1 atm, in mL/mol. */
    public static final double GAS_MOLAR_VOLUME_ML = 24465.0;

    public Substance
    {
        flags = Collections.unmodifiableSet(new LinkedHashSet<>(flags));
    }

    /** Volume in mL that {@code grams} of this substance occupies at 25 C / 1 atm. */
    public double volumeOf(double grams)
    {
        if (state == SubstanceState.GAS)
            return grams / molarMass * GAS_MOLAR_VOLUME_ML;
        return grams / density;
    }

    public boolean hasFlag(String flag)
    {
        return flags.contains(flag);
    }

    /** Display name in the given language code ("en"/"zh"). */
    public String displayName(String lang)
    {
        return "zh".equals(lang) ? nameZh : nameEn;
    }
}
