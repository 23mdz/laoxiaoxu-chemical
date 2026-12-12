package com.chemical.core.effect;

/**
 * V1.3a drug metabolism maths: dose rounding, level decay, tolerance,
 * addiction and the withdrawal curve.
 *
 * <p>Pure static functions only — the NBT-backed per-player state lives in
 * {@link DrugState}, so the same formulas can be asserted in a plain JUnit JVM.
 * All scales are game-balance ESTIMATED approximations (design-drug-effects §3):
 * levels 1-2 read as mild, level 5 is meant to be obvious.</p>
 */
public final class DrugMetabolism
{
    /** Tolerance recovery: 0.0015 per second clears a full 1.0 in ~11 minutes. */
    public static final double TOLERANCE_DECAY_PER_S = 0.0015;
    /** Addiction recovery while abstinent: full 1.0 clears in ~33 minutes. */
    public static final double ADDICTION_DECAY_PER_S = 0.0005;
    /** Addiction at or above this value with no active level triggers withdrawal. */
    public static final double WITHDRAWAL_THRESHOLD = 0.5;
    /** Tolerance can shave at most half of the raw level (5 -> 2.5 -> level 2). */
    public static final double TOLERANCE_LEVEL_PENALTY = 0.5;
    /** Highest withdrawal amplifier; level 5 addiction is the visible one. */
    public static final int MAX_WITHDRAWAL_AMPLIFIER = 2;
    /** Level concentration below this is treated as fully metabolised. */
    public static final double MIN_LEVEL_EPSILON = 0.05;
    /** Largest dose the admin command / item accepts, in grams. */
    public static final double MAX_DOSE_G = 100.0;

    private DrugMetabolism()
    {
    }

    /**
     * Rounds a dose to the 0.1 g resolution of the drug system and clamps it
     * into {@code 0..MAX_DOSE_G}. Non-finite input rounds to 0.
     */
    public static double roundDose(double grams)
    {
        if (!Double.isFinite(grams) || grams <= 0.0) return 0.0;
        double rounded = Math.round(grams / EffectRegistry.DOSE_PRECISION_G) * EffectRegistry.DOSE_PRECISION_G;
        // The multiplication can reintroduce floating point noise (0.30000000000000004).
        rounded = Math.round(rounded * 10.0) / 10.0;
        return Math.min(rounded, MAX_DOSE_G);
    }

    /** Clamps a 0..1 scale value. */
    public static double clamp01(double value)
    {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, value));
    }

    /**
     * Level the player actually feels: tolerance removes at most half of the
     * raw level, so a tolerant player needs a bigger dose for the same effect.
     */
    public static int effectiveLevel(double rawLevel, double tolerance)
    {
        if (!Double.isFinite(rawLevel) || rawLevel <= 0.0) return 0;
        double level = rawLevel * (1.0 - TOLERANCE_LEVEL_PENALTY * clamp01(tolerance));
        int effective = (int) Math.floor(level + 0.5);
        return Math.max(0, Math.min(EffectRegistry.MAX_LEVEL, effective));
    }

    /**
     * Level after {@code dtSeconds} of metabolism at {@code metabolismPerSecond}
     * level points per second (the dose's fixed duration has already elapsed).
     */
    public static double decayLevel(double level, double metabolismPerSecond, double dtSeconds)
    {
        if (!Double.isFinite(level) || level <= 0.0) return 0.0;
        if (!Double.isFinite(metabolismPerSecond) || metabolismPerSecond <= 0.0) return level;
        if (!Double.isFinite(dtSeconds) || dtSeconds <= 0.0) return level;
        double remaining = level - metabolismPerSecond * dtSeconds;
        return remaining <= MIN_LEVEL_EPSILON ? 0.0 : remaining;
    }

    /**
     * Tolerance gained by one dose. The data declares one gain per level row,
     * so a stronger dose builds tolerance faster; being already tolerant
     * sensitises the next dose a little further.
     */
    public static double gainTolerance(double tolerance, double levelTolerance)
    {
        double gain = Math.max(0.0, levelTolerance) * (1.0 + 0.5 * clamp01(tolerance));
        return clamp01(clamp01(tolerance) + gain);
    }

    /** Tolerance lost over {@code seconds} of abstention (or any elapsed time). */
    public static double decayTolerance(double tolerance, double seconds)
    {
        if (!Double.isFinite(seconds) || seconds <= 0.0) return clamp01(tolerance);
        return clamp01(tolerance - TOLERANCE_DECAY_PER_S * seconds);
    }

    /**
     * Addiction gained by one dose. The data declares one gain per level row
     * ("1-2 级轻、5 级明显"); tolerance makes the same level a little more
     * addictive (the body needs more for the same effect).
     */
    public static double gainAddiction(double addiction, double levelAddiction, double tolerance)
    {
        double gain = Math.max(0.0, levelAddiction) * (1.0 + 0.5 * clamp01(tolerance));
        return clamp01(clamp01(addiction) + gain);
    }

    /** Addiction lost while no level is active. */
    public static double decayAddiction(double addiction, double seconds)
    {
        if (!Double.isFinite(seconds) || seconds <= 0.0) return clamp01(addiction);
        return clamp01(addiction - ADDICTION_DECAY_PER_S * seconds);
    }

    /**
     * Withdrawal amplifier from the peak level reached: levels 1-2 are mild
     * (amplifier 0), 3-4 moderate (1) and 5 obvious (2).
     */
    public static int withdrawalAmplifier(int peakLevel)
    {
        if (peakLevel <= 2) return 0;
        if (peakLevel <= 4) return 1;
        return MAX_WITHDRAWAL_AMPLIFIER;
    }

    /** True when the player has no active level but is addicted enough to withdraw. */
    public static boolean isWithdrawing(double addiction, double activeLevel)
    {
        return clamp01(addiction) >= WITHDRAWAL_THRESHOLD
                && (!Double.isFinite(activeLevel) || activeLevel <= MIN_LEVEL_EPSILON);
    }

    /** Formats a dose for tooltips/commands: one decimal place, e.g. "0.5 g". */
    public static String formatGrams(double grams)
    {
        return String.format(java.util.Locale.ROOT, "%.1f", roundDose(grams));
    }
}
