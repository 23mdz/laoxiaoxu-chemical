package com.chemical.neoforge;

/**
 * V20 P1: minimal first-order reaction math (pure Java, testable without
 * Minecraft). The full chemical engine is ported in P2; this proves the data
 * path and reactor ticking end to end.
 */
public final class NeoReaction
{
    private NeoReaction()
    {
    }

    /** First-order conversion: returns moles converted in {@code dt} seconds. */
    public static double advance(double amount, double kPerSecond, double dtSeconds)
    {
        if (!Double.isFinite(amount) || amount <= 0.0
                || !Double.isFinite(kPerSecond) || kPerSecond <= 0.0
                || !Double.isFinite(dtSeconds) || dtSeconds <= 0.0)
            return 0.0;
        double converted = amount * (1.0 - Math.exp(-kPerSecond * dtSeconds));
        if (!Double.isFinite(converted) || converted < 0.0) return 0.0;
        return Math.min(amount, converted);
    }
}
