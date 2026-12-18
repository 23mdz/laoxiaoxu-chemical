package com.chemical.core.flowsheet;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.Iterator;
import java.util.TreeSet;

/**
 * V9-b port preference rules for the distillation process unit.
 *
 * <p>A single-block column names its faces {@code up}/{@code down} (the
 * original V9-a convention). A multiblock distillation tower declares semantic
 * ports {@code distillate} and {@code bottoms}, and the flowsheet compiler
 * publishes those semantic names as the unit's output-stream keys. The
 * historical preference list put {@code up} (respectively {@code down}) first,
 * which silently swapped the two products for a semantic tower; this helper
 * puts the semantic names first and keeps the legacy face order unchanged
 * otherwise.</p>
 *
 * <pre>
 *   distillate: "distillate", "up", facing, "east", "west", "north", "south", "down"
 *   bottoms:    "bottoms", "down", "east", "west", "north", "south", facing, "up"
 * </pre>
 *
 * <p>When both ports resolve to the same key the bottoms port is dropped; when
 * neither preference matches (non-standard output keys) the two lowest keys in
 * natural order are used, as before.</p>
 */
public final class DistillationPortPreferences
{
    public static final String DISTILLATE = "distillate";
    public static final String BOTTOMS = "bottoms";
    public static final String LEGACY_DISTILLATE = "up";
    public static final String LEGACY_BOTTOMS = "down";

    private DistillationPortPreferences()
    {
    }

    /** Resolved output keys; either may be null when the column has that few ports. */
    public record Ports(@Nullable String distillate, @Nullable String bottoms)
    {
    }

    /** Resolves the distillate/bottoms output keys for a column facing. */
    public static Ports resolve(Collection<String> outputKeys, @Nullable String facing)
    {
        if (outputKeys == null || outputKeys.isEmpty()) return new Ports(null, null);
        String distillate = pick(outputKeys, DISTILLATE, LEGACY_DISTILLATE, facing,
                "east", "west", "north", "south", LEGACY_BOTTOMS);
        String bottoms = pick(outputKeys, BOTTOMS, LEGACY_BOTTOMS,
                "east", "west", "north", "south", facing, LEGACY_DISTILLATE);
        if (bottoms != null && bottoms.equals(distillate)) bottoms = null;
        if (distillate == null && bottoms == null)
        {
            TreeSet<String> sorted = new TreeSet<>(outputKeys);
            Iterator<String> iterator = sorted.iterator();
            if (iterator.hasNext()) distillate = iterator.next();
            if (iterator.hasNext()) bottoms = iterator.next();
        }
        return new Ports(distillate, bottoms);
    }

    @Nullable
    public static String distillatePort(Collection<String> outputKeys, @Nullable String facing)
    {
        return resolve(outputKeys, facing).distillate();
    }

    @Nullable
    public static String bottomsPort(Collection<String> outputKeys, @Nullable String facing)
    {
        return resolve(outputKeys, facing).bottoms();
    }

    @Nullable
    private static String pick(Collection<String> available, String... preferred)
    {
        for (String candidate : preferred)
        {
            if (candidate != null && available.contains(candidate)) return candidate;
        }
        return null;
    }
}
