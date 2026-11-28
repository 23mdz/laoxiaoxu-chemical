package com.chemical.chemistry;

import java.util.OptionalDouble;

/**
 * Titration endpoint detection. A drop that carries the numeric pH across the
 * target marks the endpoint. The default target is 7.0 (strong acid + strong
 * base); indicator-specific targets can be passed explicitly.
 */
public final class Titration
{
    public static final double STRONG_ACID_BASE_TARGET = 7.0;

    private Titration()
    {
    }

    /**
     * Returns the new pH when the addition crossed the target, empty otherwise.
     * Requires both sides to be aqueous (a numeric pH exists).
     */
    public static OptionalDouble endpointCrossing(OptionalDouble before, OptionalDouble after, double target)
    {
        if (before.isEmpty() || after.isEmpty()) return OptionalDouble.empty();
        double b = before.getAsDouble();
        double a = after.getAsDouble();
        boolean crossed = (b < target && a >= target) || (b > target && a <= target);
        return crossed ? OptionalDouble.of(a) : OptionalDouble.empty();
    }
}
