package com.chemical.apparatus;

import java.util.Locale;

/**
 * Connection standard of a glass joint / port. A vessel neck only seals
 * against a matching piece; a thermometer fits a ground joint. Mismatched
 * standards are reported as {@link SealState#LEAK}.
 */
public enum PortType
{
    /** Standard tapered ground glass joint (磨口). */
    GROUND_JOINT,
    /** Flat flange (法兰). */
    FLANGE,
    /** Plain tube stub (管口). */
    TUBE,
    /** Thermometer / probe port (温度计口). */
    THERMOMETER,
    /** Not a port. */
    NONE;

    /** Default port type for an apparatus shape when the JSON omits one. */
    public static PortType defaultFor(String shape)
    {
        return "thermometer".equals(shape) ? THERMOMETER : GROUND_JOINT;
    }

    /** True when the two port standards can form a sealed join. */
    public static boolean canMate(PortType a, PortType b)
    {
        if (a == null || b == null) return false;
        if (a == NONE || b == NONE) return false;
        if (a == b) return true;
        return (a == THERMOMETER && b == GROUND_JOINT)
                || (b == THERMOMETER && a == GROUND_JOINT);
    }

    public static PortType parse(String raw)
    {
        if (raw == null || raw.isBlank()) return GROUND_JOINT;
        try
        {
            return valueOf(raw.trim().toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException e)
        {
            return GROUND_JOINT;
        }
    }
}
