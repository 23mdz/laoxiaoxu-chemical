package com.chemical.core.sandbox;

/**
 * Inclusive integer range used by pattern constraints (charge, implicit
 * hydrogen count, degree). {@link #ANY} means "no constraint".
 */
public record IntRange(int min, int max)
{
    public static final IntRange ANY = new IntRange(Integer.MIN_VALUE, Integer.MAX_VALUE);

    public IntRange
    {
        if (min > max)
            throw new SandboxException("invalid integer range [" + min + ", " + max + "]");
    }

    public static IntRange any()
    {
        return ANY;
    }

    public static IntRange of(int value)
    {
        return new IntRange(value, value);
    }

    public static IntRange between(int min, int max)
    {
        return new IntRange(min, max);
    }

    public boolean contains(int value)
    {
        return value >= min && value <= max;
    }

    public boolean isAny()
    {
        return min == Integer.MIN_VALUE && max == Integer.MAX_VALUE;
    }

    @Override
    public String toString()
    {
        if (isAny()) return "any";
        if (min == max) return Integer.toString(min);
        return "[" + min + ", " + max + "]";
    }
}
