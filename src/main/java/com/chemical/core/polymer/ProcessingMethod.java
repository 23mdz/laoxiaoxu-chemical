package com.chemical.core.polymer;

import java.util.Locale;

/**
 * Processing routes that can be modelled for a polymer. The list is deliberately
 * a data vocabulary, not a machine list: it is used by the data audit, the
 * tooltip and the product recipes.
 */
public enum ProcessingMethod
{
    EXTRUSION,
    INJECTION_MOLDING,
    BLOW_MOLDING,
    COMPRESSION_MOLDING,
    CALENDERING,
    SOLUTION_CASTING,
    FIBER_SPINNING,
    THERMOFORMING;

    public static ProcessingMethod parse(String raw)
    {
        if (raw == null || raw.isBlank())
            throw new IllegalArgumentException("empty processing method");
        try
        {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            throw new IllegalArgumentException("unknown processing method '" + raw + "'");
        }
    }

    public String id()
    {
        return name().toLowerCase(Locale.ROOT);
    }
}
