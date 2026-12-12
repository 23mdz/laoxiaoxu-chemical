package com.chemical.client;

/**
 * P2.9b: colour look-up tables shared by the vessel renderer, the block-entity
 * render cache and the JUnit coverage.
 *
 * <p>Deliberately free of Minecraft types: the tint of the contents fill and of
 * the in-world pressure gauge are plain integer arithmetic, so the exact
 * colours can be verified without booting the game.</p>
 */
public final class VesselRenderColors
{
    /** Colour that completely impure contents blend towards (grey-white). */
    public static final int IMPURE_GREY = 0xD8D8D8;

    /** Gauge colour while the pressure is below half the limit. */
    public static final int PRESSURE_GREEN = 0x46D06A;
    /** Gauge colour while the pressure approaches the limit. */
    public static final int PRESSURE_YELLOW = 0xFFD23F;
    /** Gauge colour at or above the limit (and for an unusable limit). */
    public static final int PRESSURE_RED = 0xFF4B4B;

    private VesselRenderColors()
    {
    }

    /**
     * Tints the dominant substance colour by the mass-weighted purity of the
     * contents: pure contents keep their own colour and completely impure
     * contents turn {@link #IMPURE_GREY}. Values in between are a linear mix
     * per channel; the purity is clamped to 0..1.
     *
     * <p>A missing purity ({@code NaN}) returns the dominant colour unchanged,
     * so a legacy container without purity data renders exactly as before and
     * an empty container keeps its white fallback.</p>
     */
    public static int purityTint(int dominant, double purity)
    {
        int base = dominant & 0xFFFFFF;
        if (!Double.isFinite(purity)) return base;
        return mix(base, IMPURE_GREY, Math.max(0.0, Math.min(1.0, purity)));
    }

    /**
     * Gauge colour for a pressure reading: green below half the limit, yellow
     * below the limit and red at or above it. A non-finite or non-positive
     * limit cannot prove the vessel safe and therefore reads red; a negative
     * or non-finite pressure is treated as 0.
     */
    public static int pressureTint(double kpa, double limitKpa)
    {
        if (!Double.isFinite(limitKpa) || limitKpa <= 0.0) return PRESSURE_RED;
        double pressure = Double.isFinite(kpa) ? Math.max(0.0, kpa) : 0.0;
        if (pressure < 0.5 * limitKpa) return PRESSURE_GREEN;
        if (pressure < limitKpa) return PRESSURE_YELLOW;
        return PRESSURE_RED;
    }

    /** Linear mix of two 0xRRGGBB colours; {@code t} 1 keeps {@code from}. */
    private static int mix(int from, int to, double t)
    {
        int r = mixChannel((from >> 16) & 0xFF, (to >> 16) & 0xFF, t);
        int g = mixChannel((from >> 8) & 0xFF, (to >> 8) & 0xFF, t);
        int b = mixChannel(from & 0xFF, to & 0xFF, t);
        return (r << 16) | (g << 8) | b;
    }

    private static int mixChannel(int from, int to, double t)
    {
        return (int) Math.round(from * t + to * (1.0 - t));
    }
}
