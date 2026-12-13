package com.chemical.block.compactor;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.5 pure rules of the solid compactor: mass conservation, density-driven
 * block mass/capacity, the rule/die/pressure limits and the failure reasons.
 *
 * <p>No Minecraft bootstrap: {@link CompactorRules} only reads Gson and the
 * classpath. The shipped {@code data/chemical/compactor/rules.json} is on the
 * test runtime classpath, so the assertions run against the real data table.
 * Tests that install their own table restore the shipped one afterwards.</p>
 */
class CompactorRulesTest
{
    private static final double EPS = 1.0e-9;

    @BeforeEach
    void loadShippedRules()
    {
        CompactorRules.reload();
    }

    @AfterEach
    void restoreShippedRules()
    {
        CompactorRules.reload();
    }

    // ------------------------------------------------------------- shipped data ----

    @Test
    void shippedPressLimitsAndRuleCountAreLoaded()
    {
        assertEquals(6000.0, CompactorRules.press().pressureKpa(), EPS);
        assertEquals(400.0, CompactorRules.press().dieVolumeMl(), EPS);
        assertEquals(0.65, CompactorRules.press().compactionRatio(), EPS);
        assertTrue(CompactorRules.ruleCount() >= 30,
                "the shipped table must keep at least 30 explicit rules, got "
                        + CompactorRules.ruleCount());
        assertTrue(CompactorRules.hasExplicitRule("sulfur"));
        assertTrue(CompactorRules.hasExplicitRule("potassium_nitrate"));
        assertTrue(CompactorRules.hasExplicitRule("silver_nitrate"));
        // every solid without an entry falls back to the permissive default
        assertTrue(CompactorRules.ruleFor("definitely_not_a_substance").allowed());
        assertTrue(CompactorRules.ruleFor("definitely_not_a_substance")
                .maxBlockMassG() >= 600.0);
    }

    // ---------------------------------------------------------- mass conservation ----

    @Test
    void massIsConservedAndVolumeComesFromDensity()
    {
        CompactorRules.Verdict verdict = CompactorRules.evaluate("sulfur", 2.07, 200.0);
        assertTrue(verdict.ok(), "200 g of sulfur must be accepted");
        CompactorRules.Batch batch = verdict.batch();
        assertNotNull(batch);
        assertEquals(200.0, batch.massG(), EPS, "block mass equals the input mass");
        assertEquals(2.07, batch.density(), EPS);
        assertEquals(200.0 / 2.07, batch.looseVolumeMl(), 1.0e-6);
        assertEquals(200.0 / 2.07 * 0.65, batch.blockVolumeMl(), 1.0e-6);
        assertEquals(3000.0, batch.requiredPressureKpa(), EPS);
        assertEquals(6000.0, batch.appliedPressureKpa(), EPS);
        assertEquals(0.0, batch.fuelTicks(), EPS);
        assertTrue(batch.explosivePrecursor());
    }

    @Test
    void everyAcceptedBatchKeepsTheWholeChargeInOneBlock()
    {
        for (double mass : new double[]{5.0, 42.5, 200.0, 599.0})
        {
            CompactorRules.Verdict verdict = CompactorRules.evaluate("sulfur", 2.07, mass);
            assertTrue(verdict.ok(), "sulfur " + mass + " g must be accepted");
            assertEquals(mass, verdict.batch().massG(), EPS,
                    "no mass may be lost or added by pressing");
        }
    }

    // -------------------------------------------------------- density -> block mass ----

    @Test
    void densityCapsOneBlockWhenTheDieVolumeBindsFirst()
    {
        // 1.4 g/mL x 400 mL = 560 g < the rule's 600 g block limit
        assertEquals(560.0, CompactorRules.maxBlockMassG("acetylsalicylic_acid", 1.4), 1.0e-6);
        CompactorRules.Verdict heavy = CompactorRules.evaluate("acetylsalicylic_acid", 1.4, 590.0);
        assertFalse(heavy.ok());
        assertEquals(CompactorRules.Reason.DIE_OVER_CAPACITY, heavy.reason());
        assertEquals(400.0, heavy.limit(), EPS);
        // 550 g / 1.4 = 392.9 mL still fits the die
        assertTrue(CompactorRules.evaluate("acetylsalicylic_acid", 1.4, 550.0).ok());
    }

    @Test
    void denseSubstancesAreLimitedByTheRuleNotTheDie()
    {
        // copper: 8.96 g/mL x 400 mL = 3584 mL of capacity, so 800 g (the rule)
        assertEquals(800.0, CompactorRules.maxBlockMassG("copper", 8.96), EPS);
        assertTrue(CompactorRules.evaluate("copper", 8.96, 800.0).ok());
        assertFalse(CompactorRules.evaluate("copper", 8.96, 800.5).ok());
        assertEquals(CompactorRules.Reason.ABOVE_MAX_BLOCK_MASS,
                CompactorRules.evaluate("copper", 8.96, 800.5).reason());
    }

    @Test
    void polyethyleneDensityBindsBeforeItsRuleMaximum()
    {
        assertEquals(376.0, CompactorRules.maxBlockMassG("polyethylene", 0.94), 1.0e-6);
        assertTrue(CompactorRules.evaluate("polyethylene", 0.94, 375.0).ok());
        CompactorRules.Verdict verdict = CompactorRules.evaluate("polyethylene", 0.94, 400.0);
        assertEquals(CompactorRules.Reason.DIE_OVER_CAPACITY, verdict.reason());
        assertFalse(CompactorRules.evaluate("polyethylene", 0.94, 9.0).ok(),
                "10 g is the polyethylene minimum");
    }

    // --------------------------------------------------------------- rejection rules ----

    @Test
    void massRulesRejectBelowMinimumAndAboveMaximum()
    {
        CompactorRules.Verdict low = CompactorRules.evaluate("sulfur", 2.07, 4.9);
        assertEquals(CompactorRules.Reason.BELOW_MIN_MASS, low.reason());
        assertEquals(5.0, low.limit(), EPS);
        assertNull(low.batch());

        CompactorRules.Verdict high = CompactorRules.evaluate("sulfur", 2.07, 601.0);
        assertEquals(CompactorRules.Reason.ABOVE_MAX_BLOCK_MASS, high.reason());
        assertEquals(600.0, high.limit(), EPS);
        assertNull(high.batch());

        assertEquals(CompactorRules.Reason.EMPTY,
                CompactorRules.evaluate("sulfur", 2.07, 0.0).reason());
        assertEquals(CompactorRules.Reason.EMPTY,
                CompactorRules.evaluate("sulfur", 2.07, Double.NaN).reason());
    }

    @Test
    void deniedSubstancesAreRejectedAndUnknownOnesAreNotGuessed()
    {
        CompactorRules.Verdict denied = CompactorRules.evaluate("silver_nitrate", 4.35, 100.0);
        assertEquals(CompactorRules.Reason.SUBSTANCE_NOT_ALLOWED, denied.reason());
        assertFalse(denied.ok());

        assertEquals(CompactorRules.Reason.UNKNOWN_SUBSTANCE,
                CompactorRules.evaluate("", 2.0, 100.0).reason());
        assertEquals(CompactorRules.Reason.UNKNOWN_SUBSTANCE,
                CompactorRules.evaluate(null, 2.0, 100.0).reason());
        assertEquals(CompactorRules.Reason.UNKNOWN_SUBSTANCE,
                CompactorRules.evaluate("sulfur", 0.0, 100.0).reason(),
                "a missing density cannot be turned into a block");
        assertEquals(CompactorRules.Reason.UNKNOWN_SUBSTANCE,
                CompactorRules.evaluate("sulfur", Double.NaN, 100.0).reason());
    }

    @Test
    void pressureAndRuleTableOverridesComeFromData()
    {
        CompactorRules.applyJson("""
                {
                  "schema": 1,
                  "press": {"pressure_kpa": 6000.0, "die_volume_ml": 400.0,
                            "compaction_ratio": 0.5},
                  "default": {"allowed": false, "min_mass_g": 10.0,
                              "max_block_mass_g": 100.0,
                              "required_pressure_kpa": 9000.0},
                  "substances": [
                    {"id": "test_powder", "allowed": true, "min_mass_g": 10.0,
                     "max_block_mass_g": 100.0, "required_pressure_kpa": 9000.0}
                  ]
                }
                """);
        assertEquals(CompactorRules.Reason.PRESSURE_LIMIT,
                CompactorRules.evaluate("test_powder", 2.0, 50.0).reason(),
                "a substance needing 9000 kPa cannot be pressed by a 6000 kPa press");
        assertEquals(CompactorRules.Reason.SUBSTANCE_NOT_ALLOWED,
                CompactorRules.evaluate("unlisted_powder", 2.0, 50.0).reason(),
                "an allowed=false default makes the table a whitelist");
        // reload restores the shipped table
        CompactorRules.reload();
        assertTrue(CompactorRules.evaluate("sulfur", 2.07, 200.0).ok());
        assertFalse(CompactorRules.hasExplicitRule("test_powder"));
    }

    @Test
    void fuelAndPrecursorMarkersAreDataDriven()
    {
        assertEquals(1200.0, CompactorRules.fuelTicks("carbon", 100.0), EPS);
        assertEquals(0.0, CompactorRules.fuelTicks("sulfur", 100.0), EPS);
        assertEquals(0.0, CompactorRules.fuelTicks("carbon", 0.0), EPS);
        assertTrue(CompactorRules.isExplosivePrecursor("potassium_nitrate"));
        assertTrue(CompactorRules.isExplosivePrecursor("ammonium_nitrate"));
        assertFalse(CompactorRules.isExplosivePrecursor("sodium_chloride"));
        assertFalse(CompactorRules.isExplosivePrecursor("definitely_not_a_substance"));
    }

    @Test
    void reasonMessageKeysAreStable()
    {
        assertEquals("chemical.compactor.msg.ok", CompactorRules.Reason.OK.messageKey());
        assertEquals("chemical.compactor.msg.die_over_capacity",
                CompactorRules.Reason.DIE_OVER_CAPACITY.messageKey());
        assertEquals("chemical.compactor.msg.pressure_limit",
                CompactorRules.Reason.PRESSURE_LIMIT.messageKey());
        assertFalse(CompactorRules.Reason.OK.isFailure());
        for (CompactorRules.Reason reason : CompactorRules.Reason.values())
            if (reason != CompactorRules.Reason.OK)
                assertTrue(reason.isFailure(), reason + " must be a failure");
    }
}
