package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

/**
 * SELFTEST guard for the shipped bleach + acid accident data. The JUnit
 * HazardSelfTest already drives the reaction end-to-end; this check runs in
 * the real server data pack so a deleted/misnamed JSON cannot pass CI.
 */
public final class BleachDataSelfTest
{
    private BleachDataSelfTest()
    {
    }

    private static int failures;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run()
    {
        Reaction reaction = ReactionRegistry.get("bleach_acid_chlorine").orElse(null);
        check("shipped bleach_acid_chlorine reaction is registered", reaction != null);
        if (reaction != null)
        {
            boolean chlorine = reaction.outputs().stream()
                    .anyMatch(o -> "chlorine".equals(o.id()));
            check("bleach_acid_chlorine declares chlorine output", chlorine);
        }
        check("chlorine is TOXIC level 5 in hazard registry",
                HazardRegistry.level("chlorine", HazardRegistry.Dimension.TOXIC) >= 5);
        return failures;
    }
}
