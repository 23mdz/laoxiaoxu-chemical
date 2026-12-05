package com.chemical.core.polymer;

import java.util.Locale;

/**
 * End-of-life route modelled for a polymer. The routes map 1:1 to the P3.7
 * product chain: {@link #MECHANICAL} regrinds the waste items, {@link #PYROLYSIS}
 * cracks them into fuel, {@link #SOLVENT} recovers polystyrene from solution and
 * {@link #ENERGY_RECOVERY} is the fallback documented in the tooltip.
 */
public enum RecyclingRoute
{
    MECHANICAL,
    PYROLYSIS,
    SOLVENT,
    ENERGY_RECOVERY;

    public static RecyclingRoute parse(String raw)
    {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("empty recycling route");
        try
        {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException("unknown recycling route '" + raw + "'");
        }
    }

    public String id()
    {
        return name().toLowerCase(Locale.ROOT);
    }
}
