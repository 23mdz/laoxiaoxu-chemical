package com.chemical.core.search;

/**
 * Logs through the mod logger when Forge is up; falls back to silence in the
 * pure-JUnit environment so the search core stays testable.
 */
final class SearchLog
{
    private SearchLog()
    {
    }

    static void warn(String message, Object... args)
    {
        try
        {
            com.chemical.ChemicalMod.LOGGER.warn(message, args);
        }
        catch (Throwable ignored)
        {
            // Pure-JUnit runs have no Forge logger; tolerance is the point.
        }
    }
}
