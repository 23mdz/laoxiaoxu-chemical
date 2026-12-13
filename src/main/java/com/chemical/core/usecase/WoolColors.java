package com.chemical.core.usecase;

import java.util.Locale;

/**
 * Maps an arbitrary ARGB colour to the closest of the sixteen wool colours.
 *
 * <p>This is a plain integer table (no Minecraft types) so the mapping can be
 * unit-tested headlessly. The RGB values are the vanilla dye/wool texture
 * colours; the match runs in HSV: near-grey colours round to the white/grey/
 * black ramp and the remaining colours compare by hue (a pale yellow dye must
 * still land on yellow, not on white, so hue dominates and saturation only
 * breaks ties).</p>
 */
public final class WoolColors
{
    /** The sixteen wool colours in the vanilla dye order. */
    public enum WoolColor
    {
        WHITE(0xF9FFFE),
        ORANGE(0xF9801D),
        MAGENTA(0xC74EBD),
        LIGHT_BLUE(0x3AB3DA),
        YELLOW(0xFED83D),
        LIME(0x80C71F),
        PINK(0xF38BAA),
        GRAY(0x474F52),
        LIGHT_GRAY(0x9D9D97),
        CYAN(0x169C9C),
        PURPLE(0x8932B8),
        BLUE(0x3C44AA),
        BROWN(0x835432),
        GREEN(0x5E7C16),
        RED(0xB02E26),
        BLACK(0x1D1D21);

        private final int rgb;

        WoolColor(int rgb)
        {
            this.rgb = rgb;
        }

        /** Texture RGB, 0xRRGGBB. */
        public int rgb()
        {
            return rgb;
        }

        /** Lower-case id, e.g. {@code "light_blue"}. */
        public String id()
        {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    /** Below this HSV saturation a colour is treated as a grey/white/black. */
    public static final double GREY_SATURATION = 0.12;
    /** White above this HSV value... */
    private static final double WHITE_VALUE = 0.85;
    /** ...light grey above this one... */
    private static final double LIGHT_GREY_VALUE = 0.55;
    /** ...grey above this one, black below. */
    private static final double GREY_VALUE = 0.20;

    private WoolColors()
    {
    }

    /** Closest wool colour for an ARGB value (alpha ignored). */
    public static WoolColor nearest(int argb)
    {
        int red = (argb >> 16) & 0xFF;
        int green = (argb >> 8) & 0xFF;
        int blue = argb & 0xFF;
        double[] hsv = hsv(red, green, blue);
        if (hsv[1] < GREY_SATURATION)
        {
            if (hsv[2] >= WHITE_VALUE) return WoolColor.WHITE;
            if (hsv[2] >= LIGHT_GREY_VALUE) return WoolColor.LIGHT_GRAY;
            if (hsv[2] >= GREY_VALUE) return WoolColor.GRAY;
            return WoolColor.BLACK;
        }
        WoolColor best = WoolColor.WHITE;
        double bestDistance = Double.MAX_VALUE;
        for (WoolColor color : WoolColor.values())
        {
            if (color == WoolColor.WHITE || color == WoolColor.GRAY
                    || color == WoolColor.LIGHT_GRAY || color == WoolColor.BLACK)
                continue;
            int rgb = color.rgb();
            double[] candidate = hsv((rgb >> 16) & 0xFF, (rgb >> 8) & 0xFF, rgb & 0xFF);
            double hueDistance = Math.abs(hsv[0] - candidate[0]);
            if (hueDistance > 180.0) hueDistance = 360.0 - hueDistance;
            // Hue dominates: a pale yellow is still yellow. Value separates
            // orange from brown (same hue, different brightness).
            double distance = hueDistance / 180.0 * 1.0
                    + Math.abs(hsv[2] - candidate[2]) * 0.15
                    + Math.abs(hsv[1] - candidate[1]) * 0.05;
            if (distance < bestDistance)
            {
                bestDistance = distance;
                best = color;
            }
        }
        return best;
    }

    /** HSV of one RGB colour: hue 0..360, saturation 0..1, value 0..1. */
    public static double[] hsv(int red, int green, int blue)
    {
        double r = clamp(red / 255.0);
        double g = clamp(green / 255.0);
        double b = clamp(blue / 255.0);
        double max = Math.max(r, Math.max(g, b));
        double min = Math.min(r, Math.min(g, b));
        double delta = max - min;
        double hue;
        if (delta < 1.0e-9) hue = 0.0;
        else if (max == r) hue = 60.0 * (((g - b) / delta) % 6.0);
        else if (max == g) hue = 60.0 * (((b - r) / delta) + 2.0);
        else hue = 60.0 * (((r - g) / delta) + 4.0);
        if (hue < 0.0) hue += 360.0;
        double saturation = max <= 1.0e-9 ? 0.0 : delta / max;
        return new double[] {hue, saturation, max};
    }

    private static double clamp(double value)
    {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
