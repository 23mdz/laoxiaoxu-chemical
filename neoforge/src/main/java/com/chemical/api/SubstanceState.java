package com.chemical.api;

/**
 * Aggregation state of a chemical substance.
 */
public enum SubstanceState
{
    SOLID, LIQUID, GAS;

    public static SubstanceState from(String s)
    {
        return switch (s.toLowerCase())
        {
            case "solid" -> SOLID;
            case "liquid" -> LIQUID;
            case "gas" -> GAS;
            default -> throw new IllegalArgumentException("unknown state: " + s);
        };
    }

    public boolean isGas()
    {
        return this == GAS;
    }

    public boolean isLiquid()
    {
        return this == LIQUID;
    }

    public boolean isSolid()
    {
        return this == SOLID;
    }
}
