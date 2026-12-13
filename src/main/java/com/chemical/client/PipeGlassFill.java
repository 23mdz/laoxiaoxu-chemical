package com.chemical.client;

/**
 * V11.1: pure arithmetic behind the transparent pipe's inner liquid column.
 *
 * <p>Geometry is in pixels (one block = 16 px), matching the
 * {@code pipe_core} / {@code pipe_stub_*} models: the pipe bore is the 3 x 3
 * cube from 6.5 to 9.5, so a column of radius {@value #RADIUS} px sits just
 * inside it. Kept free of Minecraft types so {@code PipeFillTest} can pin the
 * 0 / half / full / over-capacity behaviour without a client.</p>
 */
public final class PipeGlassFill
{
    private PipeGlassFill()
    {
    }

    /** Buffer capacity of one pipe block, in millilitres. */
    public static final int CAPACITY_ML = 250;
    /** Bottom of the drawn column, in pixels. */
    public static final float BOTTOM_Y = 7.0f;
    /** Column height at 100 % fill, in pixels. */
    public static final float COLUMN_HEIGHT = 2.0f;
    /** Column radius, in pixels (the bore half-width is 1.5). */
    public static final float RADIUS = 1.4f;
    /** Bubbles only appear above this fill fraction. */
    public static final float MIN_BUBBLE_FILL = 0.2f;
    /** One bubble above the minimum, two from here up. */
    public static final float SECOND_BUBBLE_FILL = 0.6f;
    /** Edge length of one white bubble dot, in pixels. */
    public static final float BUBBLE_SIZE = 0.28f;

    /**
     * Fill fraction in 0..1. Non-finite / non-positive volume and a
     * non-positive capacity all read as empty; over-capacity clamps to full.
     */
    public static float fillFraction(double totalVolume, int capacity)
    {
        if (!Double.isFinite(totalVolume) || totalVolume <= 0.0 || capacity <= 0) return 0f;
        double fraction = totalVolume / capacity;
        if (!(fraction > 0.0)) return 0f;
        return (float) Math.min(1.0, fraction);
    }

    /** Top of the liquid column in pixels (7.0 at empty, 9.0 at full). */
    public static float columnTopY(float fraction)
    {
        float clamped = Math.max(0f, Math.min(1f, fraction));
        return BOTTOM_Y + COLUMN_HEIGHT * clamped;
    }

    /** True when the ARGB colour has any visible alpha. */
    public static boolean visible(int argb)
    {
        return (argb >>> 24) != 0;
    }

    /**
     * Colour to draw: the estimate when the pipe holds something and the colour
     * is visible, otherwise transparent (0). Empty pipes and unknown
     * substances draw nothing.
     */
    public static int liquidArgb(double totalVolume, int capacity, int estimatedArgb)
    {
        if (fillFraction(totalVolume, capacity) <= 0f) return 0;
        return visible(estimatedArgb) ? estimatedArgb : 0;
    }

    /** 0, 1 or 2 white bubble dots for the current fill. */
    public static int bubbleCount(float fraction)
    {
        if (fraction <= MIN_BUBBLE_FILL) return 0;
        return fraction >= SECOND_BUBBLE_FILL ? 2 : 1;
    }

    /**
     * Vertical centre of one bubble, in pixels. The position is a pure function
     * of the client-visible time (game time + partial tick) so it animates
     * without any cached state: sine between the column bottom and top.
     */
    public static float bubbleCenterY(float fraction, double ticks, int index)
    {
        float top = columnTopY(fraction);
        double phase = ticks * 0.09 + index * 1.7;
        double unit = Math.sin(phase) * 0.5 + 0.5;
        return BOTTOM_Y + (float) (unit * (top - BOTTOM_Y));
    }
}
