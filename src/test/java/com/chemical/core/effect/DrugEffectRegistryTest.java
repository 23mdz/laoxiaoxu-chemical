package com.chemical.core.effect;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.3a drug registry assertions: for every one of the eight dimensions the
 * shipped {@code drugs.json} maps level to effect parameters, and the tolerance /
 * addiction / withdrawal curve behaves as designed. Everything here is pure
 * JUnit — no Forge, no server, no Minecraft effect ids are resolved.
 */
class DrugEffectRegistryTest
{
    private static EffectRegistry.Dimension dimension(String id)
    {
        EffectRegistry.loadBuiltin();
        EffectRegistry.Dimension dimension = EffectRegistry.dimension(id).orElse(null);
        assertNotNull(dimension, "missing drug dimension " + id);
        return dimension;
    }

    private static EffectRegistry.Level level(String id, int level)
    {
        EffectRegistry.Level row = dimension(id).level(level).orElse(null);
        assertNotNull(row, "missing level " + level + " of dimension " + id);
        return row;
    }

    private static List<Integer> amplifiers(String id)
    {
        List<Integer> amps = new ArrayList<>();
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
            amps.add(level(id, level).amplifier());
        return amps;
    }

    private static List<Double> durations(String id)
    {
        List<Double> values = new ArrayList<>();
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
            values.add(level(id, level).durationS());
        return values;
    }

    private static void assertNonDecreasing(List<Integer> values)
    {
        for (int i = 1; i < values.size(); i++)
            assertTrue(values.get(i) >= values.get(i - 1),
                    "amplifiers must not decrease: " + values);
    }

    private static void assertStrictlyIncreasing(List<Double> values)
    {
        for (int i = 1; i < values.size(); i++)
            assertTrue(values.get(i) > values.get(i - 1),
                    "durations must strictly increase: " + values);
    }

    private static boolean hasExtra(EffectRegistry.Level row, String effectId)
    {
        for (EffectRegistry.ExtraEffect extra : row.extraEffects())
            if (extra.effect().equals(effectId)) return true;
        return false;
    }

    // ------------------------------------------------ one assertion per dimension

    @Test
    void analgesicLevelsMapToDamageReductionAndAddiction()
    {
        EffectRegistry.Dimension dimension = dimension("analgesic");
        assertTrue(dimension.isComplete());
        assertEquals("minecraft:weakness", dimension.withdrawalEffect());

        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
            assertEquals("minecraft:damage_resistance", level("analgesic", level).effect());
        List<Integer> amps = amplifiers("analgesic");
        assertNonDecreasing(amps);
        assertEquals(0, amps.get(0));
        assertEquals(4, amps.get(4), "level 5 analgesic must reach full damage reduction (amplifier 4)");
        assertStrictlyIncreasing(durations("analgesic"));
        assertTrue(level("analgesic", 5).addiction() > level("analgesic", 1).addiction(),
                "level 5 analgesic is more addictive than level 1");
        assertFalse(level("analgesic", 1).hasSideEffect(), "level 1 has no post-effect debuff");
        assertTrue(level("analgesic", 5).hasSideEffect());
        assertTrue(level("analgesic", 5).sideDurationS() > level("analgesic", 2).sideDurationS());
    }

    @Test
    void antipyreticClearsMoreDebuffsPerLevel()
    {
        EffectRegistry.Dimension dimension = dimension("antipyretic");
        assertTrue(dimension.isComplete());
        assertFalse(dimension.hasWithdrawal(), "medical dimension has no withdrawal debuff");

        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
            assertEquals("minecraft:regeneration", level("antipyretic", level).effect());
        int previous = 0;
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
        {
            int cures = level("antipyretic", level).cures().size();
            assertTrue(cures >= previous, "cure count must not decrease");
            previous = cures;
        }
        assertEquals(4, level("antipyretic", 5).cures().size());
        assertTrue(level("antipyretic", 5).cures().contains("minecraft:poison"));
        assertTrue(level("antipyretic", 5).cures().contains("minecraft:wither"));
        assertStrictlyIncreasing(durations("antipyretic"));
        assertFalse(level("antipyretic", 5).hasSideEffect(), "antipyretic has almost no side effects");
    }

    @Test
    void antibioticLevelFiveClearsEveryNegativeEffect()
    {
        EffectRegistry.Dimension dimension = dimension("antibiotic");
        assertTrue(dimension.isComplete());

        List<String> last = level("antibiotic", 5).cures();
        assertTrue(last.size() >= 8, "level 5 antibiotic clears every listed negative effect: " + last);
        for (String cure : List.of("minecraft:poison", "minecraft:hunger", "minecraft:wither",
                "minecraft:dig_slowdown", "minecraft:movement_slowdown", "minecraft:weakness",
                "minecraft:blindness", "minecraft:confusion"))
            assertTrue(last.contains(cure), "level 5 antibiotic must clear " + cure);
        assertTrue(last.size() > level("antibiotic", 1).cures().size());
        assertStrictlyIncreasing(durations("antibiotic"));
        assertTrue(level("antibiotic", 5).amplifier() > level("antibiotic", 1).amplifier());
    }

    @Test
    void antihistamineCuresIrritantsAndKeepsDrowsySideEffect()
    {
        EffectRegistry.Dimension dimension = dimension("antihistamine");
        assertTrue(dimension.isComplete());

        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
        {
            EffectRegistry.Level row = level("antihistamine", level);
            assertEquals("minecraft:regeneration", row.effect());
            assertTrue(row.cures().contains("minecraft:confusion"), "antihistamine cures the irritant nausea");
            assertTrue(row.hasSideEffect());
            assertEquals("minecraft:movement_slowdown", row.sideEffect());
        }
        assertTrue(level("antihistamine", 5).cures().size() > level("antihistamine", 1).cures().size());
        assertTrue(level("antihistamine", 5).sideDurationS() > level("antihistamine", 1).sideDurationS());
    }

    @Test
    void anestheticDurationsSpanFiveToThirtySeconds()
    {
        EffectRegistry.Dimension dimension = dimension("anesthetic");
        assertTrue(dimension.isComplete());
        assertEquals("minecraft:damage_resistance", level("anesthetic", 1).effect());
        assertEquals(5.0, durations("anesthetic").get(0), 1.0E-9);
        assertEquals(30.0, durations("anesthetic").get(4), 1.0E-9,
                "design-drug-effects §3: level 5 anesthesia lasts 30 s");
        assertStrictlyIncreasing(durations("anesthetic"));
        List<Integer> amps = amplifiers("anesthetic");
        assertNonDecreasing(amps);
        assertEquals(4, amps.get(4));
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
            assertTrue(hasExtra(level("anesthetic", level), "minecraft:dig_slowdown"),
                    "anesthetised players cannot operate precision equipment");
        assertEquals("minecraft:weakness", dimension.withdrawalEffect());
    }

    @Test
    void stimulantBoostsMovementMiningAndAttack()
    {
        EffectRegistry.Dimension dimension = dimension("stimulant");
        assertTrue(dimension.isComplete());
        assertEquals("minecraft:movement_speed", level("stimulant", 1).effect());
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
        {
            EffectRegistry.Level row = level("stimulant", level);
            assertTrue(hasExtra(row, "minecraft:dig_speed"), "stimulant boosts mining");
            assertTrue(hasExtra(row, "minecraft:damage_boost"), "stimulant boosts attack");
            assertEquals("minecraft:movement_slowdown", row.sideEffect(), "post-effect fatigue");
        }
        assertTrue(hasExtra(level("stimulant", 5), "minecraft:night_vision"),
                "level 5 stimulant also grants night vision");
        List<Integer> amps = amplifiers("stimulant");
        assertNonDecreasing(amps);
        assertTrue(amps.get(4) > amps.get(0));
        assertEquals("minecraft:movement_slowdown", dimension.withdrawalEffect());
    }

    @Test
    void sedativeSlowsResistsDamageAndSleepsAtLevelFive()
    {
        EffectRegistry.Dimension dimension = dimension("sedative");
        assertTrue(dimension.isComplete());
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
        {
            EffectRegistry.Level row = level("sedative", level);
            assertEquals("minecraft:movement_slowdown", row.effect());
            assertTrue(hasExtra(row, "minecraft:damage_resistance"), "sedation raises damage resistance");
            assertEquals("minecraft:confusion", row.sideEffect(), "waking dizziness");
        }
        assertTrue(hasExtra(level("sedative", 5), "minecraft:blindness"),
                "level 5 sedative approximates passing out");
        List<Integer> amps = amplifiers("sedative");
        assertNonDecreasing(amps);
        assertEquals(3, amps.get(4));
        assertEquals("minecraft:confusion", dimension.withdrawalEffect());
    }

    @Test
    void hallucinogenRampsNauseaAndImpairsAim()
    {
        EffectRegistry.Dimension dimension = dimension("hallucinogen");
        assertTrue(dimension.isComplete());
        for (int level = 1; level <= EffectRegistry.MAX_LEVEL; level++)
        {
            EffectRegistry.Level row = level("hallucinogen", level);
            assertEquals("minecraft:confusion", row.effect(), "vanilla nausea is the screen distortion");
            assertTrue(hasExtra(row, "minecraft:weakness"), "aim deviation while hallucinating");
        }
        assertFalse(hasExtra(level("hallucinogen", 3), "minecraft:blindness"));
        assertTrue(hasExtra(level("hallucinogen", 4), "minecraft:blindness"));
        assertTrue(hasExtra(level("hallucinogen", 5), "minecraft:blindness"));
        List<Integer> amps = amplifiers("hallucinogen");
        assertNonDecreasing(amps);
        assertTrue(amps.get(4) > amps.get(0));
        assertEquals("minecraft:confusion", dimension.withdrawalEffect());
    }

    // ---------------------------------------------------- registry / dose data

    @Test
    void shippedTableAuthorsAllEightDimensions()
    {
        EffectRegistry.reload();
        assertEquals(EffectRegistry.BUILTIN_DIMENSIONS, List.copyOf(EffectRegistry.dimensionIds()),
                "the eight dimensions must be authored in design order");
        assertEquals(8, EffectRegistry.dimensions().size());
        for (String id : EffectRegistry.BUILTIN_DIMENSIONS)
        {
            EffectRegistry.Dimension dimension = dimension(id);
            assertTrue(dimension.isComplete(), id + " must author levels 1..5");
            assertEquals(5, dimension.levels().size());
        }
        assertEquals(8, EffectRegistry.drugIds().size());
        for (EffectRegistry.Drug drug : EffectRegistry.drugs())
        {
            assertFalse(drug.dimensions().isEmpty());
            for (String dimensionId : drug.dimensions())
                assertTrue(EffectRegistry.dimension(dimensionId).isPresent(),
                        "drug " + drug.id() + " references unknown dimension " + dimensionId);
        }
        assertEquals("aspirin", EffectRegistry.defaultDrugId());
    }

    @Test
    void doseThresholdsAreGramPrecisionAndMonotonic()
    {
        for (EffectRegistry.Drug drug : EffectRegistry.drugs())
        {
            for (Map.Entry<String, double[]> entry : drug.doseThresholds().entrySet())
            {
                double[] thresholds = entry.getValue();
                for (int i = 0; i < thresholds.length; i++)
                {
                    double threshold = thresholds[i];
                    assertEquals(Math.round(threshold * 10.0) / 10.0, threshold, 1.0E-9,
                            "thresholds must sit on the 0.1 g grid: " + drug.id() + " " + entry.getKey());
                    if (i > 0)
                        assertTrue(threshold > thresholds[i - 1],
                                "thresholds must strictly increase: " + drug.id() + " " + entry.getKey());
                }
            }
        }

        // Aspirin: 0.5 g tablet -> level 3; 1.6 g -> level 5; sub-resolution dose -> 0.
        assertEquals(1, EffectRegistry.levelForDose("aspirin", "analgesic", 0.1));
        assertEquals(3, EffectRegistry.levelForDose("aspirin", "analgesic", 0.5));
        assertEquals(5, EffectRegistry.levelForDose("aspirin", "analgesic", 1.6));
        assertEquals(0, EffectRegistry.levelForDose("aspirin", "analgesic", 0.04));
        assertEquals(0, EffectRegistry.levelForDose("aspirin", "sedative", 1.6),
                "a drug only acts on the dimensions it declares");
        assertEquals(0, EffectRegistry.levelForDose("unobtainium", "analgesic", 1.0));

        assertEquals(0.5, DrugMetabolism.roundDose(0.54), 1.0E-9);
        assertEquals(0.6, DrugMetabolism.roundDose(0.55), 1.0E-9);
        assertEquals(0.0, DrugMetabolism.roundDose(0.04), 1.0E-9);
        assertEquals(100.0, DrugMetabolism.roundDose(500.0), 1.0E-9, "dose clamps at 100 g");
    }

    // ------------------------------------------- tolerance / addiction / level

    @Test
    void toleranceGrowsPerDoseReducesTheLevelAndDecaysOverTime()
    {
        double tolerance = 0.0;
        for (int dose = 0; dose < 5; dose++)
            tolerance = DrugMetabolism.gainTolerance(tolerance, 0.14);
        assertTrue(tolerance > 0.6 && tolerance <= 1.0,
                "five level-5 doses build strong tolerance: " + tolerance);

        assertEquals(5, DrugMetabolism.effectiveLevel(5.0, 0.0));
        assertTrue(DrugMetabolism.effectiveLevel(5.0, tolerance) < 5,
                "tolerance must reduce the felt level");
        assertEquals(1, DrugMetabolism.effectiveLevel(1.0, 0.06),
                "a single level-1 dose still reads as level 1 after its own tolerance gain");

        double decayed = DrugMetabolism.decayTolerance(tolerance, 120.0);
        assertTrue(decayed < tolerance, "tolerance recovers while abstinent: " + decayed);
        assertEquals(0.0, DrugMetabolism.decayTolerance(0.9, 600.0), 1.0E-9,
                "a full tolerance clears in about ten minutes");
        assertEquals(0.15, DrugMetabolism.decayTolerance(0.30, 100.0), 1.0E-9);

        assertEquals(4.0, DrugMetabolism.decayLevel(5.0, 0.05, 20.0), 1.0E-9,
                "20 s at 0.05 level/s metabolises exactly one level");
        assertEquals(0.0, DrugMetabolism.decayLevel(0.5, 0.05, 20.0), 1.0E-9);
    }

    @Test
    void addictionWithdrawalIsMildAtLowLevelAndObviousAtFive()
    {
        assertEquals(0, DrugMetabolism.withdrawalAmplifier(1), "level 1-2 withdrawal is mild");
        assertEquals(0, DrugMetabolism.withdrawalAmplifier(2));
        assertEquals(1, DrugMetabolism.withdrawalAmplifier(3));
        assertEquals(1, DrugMetabolism.withdrawalAmplifier(4));
        assertEquals(2, DrugMetabolism.withdrawalAmplifier(5), "level 5 withdrawal is obvious");

        double addiction = 0.0;
        for (int dose = 0; dose < 5; dose++)
            addiction = DrugMetabolism.gainAddiction(addiction, 0.12, 0.0);
        assertTrue(addiction > DrugMetabolism.WITHDRAWAL_THRESHOLD,
                "repeated level-5 doses cross the withdrawal threshold: " + addiction);
        assertTrue(DrugMetabolism.isWithdrawing(addiction, 0.0));
        assertFalse(DrugMetabolism.isWithdrawing(addiction, 3.0),
                "an active level suppresses withdrawal");
        assertFalse(DrugMetabolism.isWithdrawing(0.4, 0.0), "below the threshold there is no withdrawal");

        double recovered = DrugMetabolism.decayAddiction(addiction, 900.0);
        assertTrue(recovered < DrugMetabolism.WITHDRAWAL_THRESHOLD,
                "withdrawal ends after abstention: " + recovered);
        assertEquals(DrugMetabolism.WITHDRAWAL_THRESHOLD,
                DrugMetabolism.gainAddiction(DrugMetabolism.WITHDRAWAL_THRESHOLD - 0.02, 0.02, 0.0),
                1.0E-9,
                "one more dose can cross the threshold");
    }
}
