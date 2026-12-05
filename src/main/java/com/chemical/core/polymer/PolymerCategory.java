package com.chemical.core.polymer;

import java.util.Locale;

/**
 * Coarse polymer class. The classification drives the crosslink validation:
 * thermoplastics may be linear or lightly branched, thermosets are crosslinked
 * by definition and elastomers sit between the two.
 */
public enum PolymerCategory
{
    /** Linear / branched chains, melt-processable (PE, PS, ...). */
    THERMOPLASTIC,
    /** Covalently crosslinked network, not melt-processable. */
    THERMOSET,
    /** Lightly crosslinked, elastic network. */
    ELASTOMER;

    /** Parses the JSON spelling; throws on unknown values. */
    public static PolymerCategory parse(String raw)
    {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("polymer category is missing");
        try
        {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException("unknown polymer category '" + raw
                    + "' (expected THERMOPLASTIC, THERMOSET or ELASTOMER)");
        }
    }

    /** True when a crosslinked network is expected for this category. */
    public boolean requiresCrosslink()
    {
        return this == THERMOSET;
    }
}
