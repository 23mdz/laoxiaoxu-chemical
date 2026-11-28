package com.chemical.chemistry;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Records substance ids that a container / renderer asked for but that are not
 * registered (deleted content pack, legacy save). {@code getOrFallback} keeps
 * working with a placeholder, but the misses are no longer silent: the
 * {@code /chemistry audit content} command and the reference validator report
 * them.
 */
public final class MissingReferences
{
    private static final Map<String, Integer> MISSING = new ConcurrentHashMap<>();

    private MissingReferences()
    {
    }

    public static void record(String id)
    {
        if (id != null) MISSING.merge(id, 1, Integer::sum);
    }

    public static Map<String, Integer> all()
    {
        return Map.copyOf(MISSING);
    }

    public static boolean contains(String id)
    {
        return MISSING.containsKey(id);
    }

    public static void clear()
    {
        MISSING.clear();
    }
}
