package com.chemical.chemistry;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.1/P3.2/P3.3: the pure-JUnit contract of {@link HazardRegistry} and the
 * per-dimension hazard policy in {@link SafetyRegistry}. No Minecraft
 * bootstrap is needed: the table is read from the classpath resources.
 */
class HazardSelfTest
{
    private static final String TEST_WHERE = "hazard-self-test";

    @BeforeEach
    void resetTableAndPolicy()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            SafetyRegistry.setHazardPolicy(dimension.key(), true, HazardRegistry.MAX_LEVEL);
        HazardRegistry.reload();
    }

    @Test
    void defaultFlagsMapToLevelThreeOnlyForTheLegacyHazardFlags()
    {
        // Not annotated in hazards.json yet: the legacy flags decide.
        assertEquals(3, HazardRegistry.rawLevel("crotonaldehyde", HazardRegistry.Dimension.TOXIC));
        assertEquals(3, HazardRegistry.rawLevel("crotonaldehyde", HazardRegistry.Dimension.FLAMMABLE));
        assertEquals(0, HazardRegistry.rawLevel("crotonaldehyde", HazardRegistry.Dimension.CORROSIVE));
        assertEquals(0, HazardRegistry.rawLevel("crotonaldehyde", HazardRegistry.Dimension.REACTIVE));

        assertEquals(3, HazardRegistry.rawLevel("bromine", HazardRegistry.Dimension.CORROSIVE));
        assertEquals(3, HazardRegistry.rawLevel("bromine", HazardRegistry.Dimension.TOXIC));

        // A solvent flag is not a hazard flag.
        assertEquals(0, HazardRegistry.rawLevel("water", HazardRegistry.Dimension.TOXIC));
        assertEquals(0, HazardRegistry.rawLevel("water", HazardRegistry.Dimension.FLAMMABLE));
        // A base without toxic/flammable/corrosive flags is inert.
        assertEquals(0, HazardRegistry.rawLevel("sodium_bicarbonate", HazardRegistry.Dimension.TOXIC));
        assertEquals(0, HazardRegistry.rawLevel("sodium_bicarbonate", HazardRegistry.Dimension.REACTIVE));
    }

    @Test
    void unknownSubstanceIsInertAndUnsourced()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            assertEquals(0, HazardRegistry.level("no_such_substance", dimension));
        assertTrue(HazardRegistry.source("no_such_substance").isEmpty());
        assertEquals(0.0, HazardRegistry.confidence("no_such_substance"));
        assertFalse(HazardRegistry.isAnnotated("no_such_substance"));
        assertEquals(0, HazardRegistry.level(null, HazardRegistry.Dimension.TOXIC));
        assertTrue(HazardRegistry.source(null).isEmpty());
    }

    @Test
    void serverCapAndEnableClampTheEffectiveLevel()
    {
        HazardRegistry.applyJson("""
                {"substances": [
                  {"id": "test_solvent", "levels": {"corrosive": 5, "toxic": 2},
                   "source": "ESTIMATED (unit test)", "confidence": 0.4}
                ]}
                """, TEST_WHERE);
        assertEquals(5, HazardRegistry.level("test_solvent", HazardRegistry.Dimension.CORROSIVE));

        SafetyRegistry.setHazardPolicy("corrosive", true, 2);
        assertEquals(2, HazardRegistry.level("test_solvent", HazardRegistry.Dimension.CORROSIVE));
        // The data keeps the annotated value; only the policy is applied.
        assertEquals(5, HazardRegistry.rawLevel("test_solvent", HazardRegistry.Dimension.CORROSIVE));
        // Other dimensions are untouched by another dimension's cap.
        assertEquals(2, HazardRegistry.level("test_solvent", HazardRegistry.Dimension.TOXIC));

        SafetyRegistry.setHazardPolicy("corrosive", false, HazardRegistry.MAX_LEVEL);
        assertEquals(0, HazardRegistry.level("test_solvent", HazardRegistry.Dimension.CORROSIVE));
        assertTrue(SafetyRegistry.clampHazardLevel("corrosive", 4) == 0);
    }

    @Test
    void capAndSwitchAreClampedIntoTheLegalRange()
    {
        SafetyRegistry.setHazardPolicy("toxic", true, 99);
        assertEquals(HazardRegistry.MAX_LEVEL, SafetyRegistry.hazardMaxLevel("toxic"));
        SafetyRegistry.setHazardPolicy("toxic", true, -3);
        assertEquals(0, SafetyRegistry.hazardMaxLevel("toxic"));
        assertTrue(SafetyRegistry.hazardEnabled("TOXIC"));
        assertTrue(SafetyRegistry.hazardEnabled("unknown_dimension_is_forgiving"));
        assertFalse(SafetyRegistry.hazardEnabled(null));
    }

    @Test
    void reloadRebuildsTheClasspathTable()
    {
        HazardRegistry.applyJson("""
                {"substances": [
                  {"id": "water", "levels": {"toxic": 4},
                   "source": "ESTIMATED (unit test)", "confidence": 0.3}
                ]}
                """, TEST_WHERE);
        assertTrue(HazardRegistry.isAnnotated("water"));
        assertEquals(4, HazardRegistry.rawLevel("water", HazardRegistry.Dimension.TOXIC));

        HazardRegistry.reload();
        assertFalse(HazardRegistry.isAnnotated("water"));
        // Water has only the "solvent" flag, so the fallback is inert again.
        assertEquals(0, HazardRegistry.rawLevel("water", HazardRegistry.Dimension.TOXIC));
    }

    @Test
    void malformedEntriesAreSkippedOrClampedInsteadOfThrowing()
    {
        HazardRegistry.applyJson("""
                {
                  "dimensions": {
                    "corrosive": {"levels": [
                      {"level": 9, "damage_hp": 3.0},
                      {"level": 1, "damage_hp": -1.0}
                    ]}
                  },
                  "substances": [
                    {"id": "toleration_probe", "levels": {"toxic": 9, "bogus": 4}},
                    {"levels": {"toxic": 3}},
                    "not-an-object"
                  ]
                }
                """, TEST_WHERE);
        assertEquals(5, HazardRegistry.rawLevel("toleration_probe", HazardRegistry.Dimension.TOXIC));
        assertEquals(0, HazardRegistry.rawLevel("toleration_probe", HazardRegistry.Dimension.REACTIVE));
        assertEquals(1, HazardRegistry.annotatedCount());
        // The invalid effect row and the negative damage are ignored, not fatal.
        assertTrue(HazardRegistry.effect(HazardRegistry.Dimension.CORROSIVE, 5).isNone());

        assertThrows(IllegalArgumentException.class,
                () -> HazardRegistry.applyJson("{not json", TEST_WHERE));
    }

    @Test
    void everyDimensionHasFiveDistinguishableEffectLevels()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
        {
            HazardRegistry.Effect level0 = HazardRegistry.effect(dimension, 0);
            assertTrue(level0.isNone(), dimension + " level 0 must be inert");

            HazardRegistry.Effect previous = level0;
            for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
            {
                HazardRegistry.Effect current = HazardRegistry.effect(dimension, level);
                assertTrue(current.damageHp() > previous.damageHp(),
                        dimension + " level " + level + " must raise damage over level " + (level - 1));
                assertTrue(current.durationS() >= previous.durationS(), dimension + " duration must not fall");
                assertTrue(current.radiusBlocks() >= previous.radiusBlocks(), dimension + " radius must not fall");
                assertTrue(current.armorDamage() >= previous.armorDamage(), dimension + " armour damage must not fall");
                assertTrue(current.penetration() >= previous.penetration(), dimension + " penetration must not fall");
                assertTrue(current.penetration() <= 1.0, dimension + " penetration stays within 0..1");
                previous = current;
            }
            assertTrue(previous.damageHp() >= 3.0, dimension + " level 5 must be clearly dangerous");
            assertTrue(previous.durationS() > level0.durationS(), dimension + " level 5 must last");
        }
    }

    @Test
    void effectRequestsAreClampedIntoTheCurveRange()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
        {
            assertEquals(HazardRegistry.effect(dimension, 0), HazardRegistry.effect(dimension, -7));
            assertEquals(HazardRegistry.effect(dimension, HazardRegistry.MAX_LEVEL),
                    HazardRegistry.effect(dimension, 99));
        }
        assertTrue(HazardRegistry.effect(null, 3).isNone());
        assertEquals(4, HazardRegistry.Dimension.values().length);
    }

    @Test
    void coreAnnotationsAreCompleteAndSourced()
    {
        assertEquals(40, HazardRegistry.annotatedCount());
        boolean[] dimensionHasSeriousHazard = new boolean[HazardRegistry.Dimension.values().length];
        for (String substance : HazardRegistry.annotatedIds())
        {
            String source = HazardRegistry.source(substance).orElse("");
            assertFalse(source.isBlank(), substance + " must carry an SDS/GHS/ESTIMATED source");
            assertTrue(source.startsWith("GHS") || source.startsWith("SDS") || source.startsWith("ESTIMATED"),
                    substance + " source must name its provenance: " + source);
            double confidence = HazardRegistry.confidence(substance);
            assertTrue(confidence > 0.0 && confidence <= 1.0, substance + " confidence out of 0..1");

            int sum = 0;
            for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            {
                int level = HazardRegistry.rawLevel(substance, dimension);
                assertTrue(level >= 0 && level <= HazardRegistry.MAX_LEVEL,
                        substance + " " + dimension + " level out of 0..5");
                sum += level;
                if (level >= 3) dimensionHasSeriousHazard[dimension.ordinal()] = true;
            }
            assertTrue(sum > 0, substance + " is annotated but has no hazard level");
        }
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            assertTrue(dimensionHasSeriousHazard[dimension.ordinal()],
                    dimension + " needs at least one annotated substance at level >= 3");
    }

    @Test
    void sdsAnchorsMatchTheGameBalanceTable()
    {
        // Strong acids / bases.
        assertEquals(5, HazardRegistry.rawLevel("sulfuric_acid", HazardRegistry.Dimension.CORROSIVE));
        assertEquals(4, HazardRegistry.rawLevel("hydrochloric_acid", HazardRegistry.Dimension.CORROSIVE));
        assertEquals(1, HazardRegistry.rawLevel("citric_acid", HazardRegistry.Dimension.CORROSIVE));
        assertEquals(4, HazardRegistry.rawLevel("sodium_hydroxide", HazardRegistry.Dimension.CORROSIVE));
        // Toxic gases.
        assertEquals(5, HazardRegistry.rawLevel("chlorine", HazardRegistry.Dimension.TOXIC));
        assertEquals(5, HazardRegistry.rawLevel("carbon_monoxide", HazardRegistry.Dimension.TOXIC));
        assertEquals(5, HazardRegistry.rawLevel("hydrogen_cyanide", HazardRegistry.Dimension.TOXIC));
        // Flammable gases and solvents.
        assertEquals(5, HazardRegistry.rawLevel("hydrogen", HazardRegistry.Dimension.FLAMMABLE));
        assertEquals(5, HazardRegistry.rawLevel("diethyl_ether", HazardRegistry.Dimension.FLAMMABLE));
        assertEquals(3, HazardRegistry.rawLevel("ethanol", HazardRegistry.Dimension.FLAMMABLE));
        // Oxidizers / water-reactive agents.
        assertEquals(4, HazardRegistry.rawLevel("potassium_permanganate", HazardRegistry.Dimension.REACTIVE));
        assertEquals(5, HazardRegistry.rawLevel("sodium", HazardRegistry.Dimension.REACTIVE));
        // The annotation overrides the flag shorthand (benzene flags only say flammable).
        assertEquals(4, HazardRegistry.rawLevel("benzene", HazardRegistry.Dimension.TOXIC));
    }
}
