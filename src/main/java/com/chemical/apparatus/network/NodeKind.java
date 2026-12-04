package com.chemical.apparatus.network;

import java.util.Locale;

/**
 * Typed role of a network node. The flow pass used to compare raw strings
 * ("pipe", "pump", ...) up to eight times per edge per tick; the enum makes the
 * dispatch readable and removes those comparisons from the hot loop.
 */
public enum NodeKind
{
    PIPE,
    PUMP,
    VESSEL,
    JACKET;

    /** Stable lower-case label (debug output / NBT-independent diagnostics). */
    public String label()
    {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Parses a label; unknown labels default to {@link #VESSEL}. */
    public static NodeKind fromLabel(String label)
    {
        if (label == null) return VESSEL;
        return switch (label.toLowerCase(Locale.ROOT))
        {
            case "pipe" -> PIPE;
            case "pump" -> PUMP;
            case "jacket" -> JACKET;
            default -> VESSEL;
        };
    }
}
