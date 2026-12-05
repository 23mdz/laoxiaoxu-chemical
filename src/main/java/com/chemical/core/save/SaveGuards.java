package com.chemical.core.save;

import java.util.ArrayList;
import java.util.List;

/**
 * Defensive helpers shared by save schemas.
 *
 * <p>Legacy saves can contain stale, out-of-range or non-finite numbers (an
 * old clamp bug, a manually edited NBT, a datapack experiment). Migration and
 * default code must never persist such a value back into a world, so every
 * numeric normalisation funnels through these guards:</p>
 * <ul>
 *   <li>NaN/Infinity are replaced by a finite fallback rather than clamped to
 *   a surprising bound;</li>
 *   <li>in-range values pass through unchanged;</li>
 *   <li>out-of-range values clamp to the nearest bound;</li>
 *   <li>strings and lists are bounded so a corrupted tag cannot allocate an
 *   arbitrarily large in-memory structure during load.</li>
 * </ul>
 */
public final class SaveGuards
{
    /** Longest string a migration may copy into a normalised tag. */
    public static final int MAX_STRING_LENGTH = 4096;
    /** Longest string list a migration may copy. */
    public static final int MAX_LIST_ITEMS = 1024;

    private SaveGuards()
    {
    }

    public static double clamp(double value, double min, double max)
    {
        if (min > max) throw new IllegalArgumentException("min > max");
        if (!Double.isFinite(value)) return Double.isFinite(min) ? min : 0.0;
        return Math.max(min, Math.min(max, value));
    }

    public static int clamp(int value, int min, int max)
    {
        if (min > max) throw new IllegalArgumentException("min > max");
        return Math.max(min, Math.min(max, value));
    }

    public static long clamp(long value, long min, long max)
    {
        if (min > max) throw new IllegalArgumentException("min > max");
        return Math.max(min, Math.min(max, value));
    }

    /** Finite pass-through; any NaN/Infinity is replaced by {@code fallback}. */
    public static double finite(double value, double fallback)
    {
        return Double.isFinite(value) ? value : fallback;
    }

    /** Bounded string; {@code null} becomes the fallback, overlong values are cut. */
    public static String bounded(String value, int maxLength, String fallback)
    {
        if (value == null) return fallback;
        if (maxLength < 0) throw new IllegalArgumentException("maxLength < 0");
        return value.length() <= maxLength ? value : value.substring(0, maxLength);
    }

    /** Copy of a string list with at most {@code maxItems} bounded entries. */
    public static List<String> boundedStrings(List<String> values, int maxItems, int maxLength)
    {
        if (values == null || values.isEmpty()) return List.of();
        if (maxItems < 0) throw new IllegalArgumentException("maxItems < 0");
        List<String> copy = new ArrayList<>(Math.min(values.size(), maxItems));
        for (int index = 0; index < values.size() && index < maxItems; index++)
        {
            String value = values.get(index);
            copy.add(value == null ? "" : bounded(value, maxLength, ""));
        }
        return List.copyOf(copy);
    }
}
