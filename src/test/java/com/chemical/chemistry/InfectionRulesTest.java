package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.3b pure-JUnit contract of the infection table: the shipped
 * {@code infection.json} probabilities, infection gain, thresholds, the
 * antibiotic course, the disinfectant window, the DoT exclusion and the
 * same-tick maximum. No Minecraft bootstrap is needed; the world-facing NBT and
 * event wiring live in {@code item.InfectionState} and are not asserted here.
 */
class InfectionRulesTest
{
    @BeforeEach
    void resetRules()
    {
        InfectionRules.reload();
        SafetyRegistry.setInfectionPolicy(true, SafetyRegistry.DEFAULT_INFECTION_MAX_LEVEL, true);
    }

    @AfterEach
    void restorePolicy()
    {
        SafetyRegistry.setInfectionPolicy(true, SafetyRegistry.DEFAULT_INFECTION_MAX_LEVEL, true);
        InfectionRules.reload();
    }

    // ------------------------------------------------------------ shipped data ----

    @Test
    void shippedWoundChancesMatchTheDesign()
    {
        assertEquals(0.20, InfectionRules.chanceFor(InfectionRules.BLADE), 1e-9);
        assertEquals(0.10, InfectionRules.chanceFor(InfectionRules.CHEMICAL_BURN), 1e-9);
        assertEquals(0.02, InfectionRules.chanceFor(InfectionRules.OTHER), 1e-9);
        assertEquals(0.0, InfectionRules.chanceFor("unknown_kind"), 1e-9);
        assertEquals(0.0, InfectionRules.chanceFor(null), 1e-9);
    }

    @Test
    void shippedGainDecayAndThresholdsMatchTheDesign()
    {
        assertEquals(20.0, InfectionRules.minGain(), 1e-9);
        assertEquals(35.0, InfectionRules.maxGain(), 1e-9);
        assertEquals(25.0, InfectionRules.threshold(1), 1e-9);
        assertEquals(55.0, InfectionRules.threshold(2), 1e-9);
        assertEquals(85.0, InfectionRules.threshold(3), 1e-9);
        assertTrue(Double.isNaN(InfectionRules.threshold(0)));
        assertTrue(Double.isNaN(InfectionRules.threshold(4)));
        assertEquals(5.0, InfectionRules.decayAmount(), 1e-9);
        assertEquals(1200L, InfectionRules.decayIntervalTicks());
        assertEquals(2400L, InfectionRules.disinfectWindowTicks());
        assertEquals(600L, InfectionRules.immuneTicks());
        assertEquals(40L, InfectionRules.symptomIntervalTicks());
    }

    @Test
    void levelRowsAreCompleteAndFollowTheDesignSymptoms()
    {
        assertEquals(3, InfectionRules.maxLevel());
        for (int level = 1; level <= InfectionRules.MAX_LEVEL; level++)
        {
            InfectionRules.SymptomLevel row = InfectionRules.level(level).orElse(null);
            assertNotNull(row, "missing infection level " + level);
            assertEquals(level, row.level());
            assertTrue(row.damageHpPerSecond() > 0.0, "level " + level + " must drain health");
        }

        List<InfectionRules.MobEffectRef> level1 = InfectionRules.level(1).orElseThrow().effects();
        assertTrue(hasEffect(level1, "minecraft:weakness"), "level 1 weakness: " + level1);

        List<InfectionRules.MobEffectRef> level2 = InfectionRules.level(2).orElseThrow().effects();
        assertTrue(hasEffect(level2, "minecraft:mining_fatigue"), "level 2 mining fatigue: " + level2);
        assertTrue(hasEffect(level2, "minecraft:slowness"), "level 2 slowness: " + level2);

        InfectionRules.SymptomLevel level3 = InfectionRules.level(3).orElseThrow();
        assertTrue(level3.damageHpPerSecond()
                        > InfectionRules.level(2).orElseThrow().damageHpPerSecond(),
                "level 3 must hurt more than level 2");
        assertTrue(hasEffect(level3.effects(), "minecraft:slowness"));
        assertTrue(level3.blindnessChancePerSymptom() > 0.0);
        assertEquals(10.0, level3.blindnessDurationS(), 1e-9);
        assertTrue(InfectionRules.level(0).isEmpty());
        assertTrue(InfectionRules.level(4).isEmpty());
    }

    @Test
    void rolledGainStaysInsideTheConfiguredRange()
    {
        Random random = new Random(7L);
        for (int i = 0; i < 1000; i++)
        {
            int gain = InfectionRules.rollGain(random);
            assertTrue(gain >= 20 && gain <= 35, "gain out of range: " + gain);
        }
        assertEquals(20, InfectionRules.gainFor(0.0));
        assertEquals(35, InfectionRules.gainFor(0.999999));
    }

    // -------------------------------------------------------------- thresholds ----

    @Test
    void levelForUsesTheThresholdsAndClampsOutOfRangeValues()
    {
        assertEquals(0, InfectionRules.levelFor(-10.0));
        assertEquals(0, InfectionRules.levelFor(0.0));
        assertEquals(0, InfectionRules.levelFor(24.999));
        assertEquals(1, InfectionRules.levelFor(25.0));
        assertEquals(1, InfectionRules.levelFor(54.999));
        assertEquals(2, InfectionRules.levelFor(55.0));
        assertEquals(2, InfectionRules.levelFor(84.999));
        assertEquals(3, InfectionRules.levelFor(85.0));
        assertEquals(3, InfectionRules.levelFor(100.0));
        assertEquals(3, InfectionRules.levelFor(999.0));
        assertEquals(0.0, InfectionRules.clampInfection(Double.NaN), 1e-9);
        assertEquals(100.0, InfectionRules.clampInfection(1.0e9), 1e-9);
    }

    // -------------------------------------------------------------- antibiotics ----

    @Test
    void antibioticCourseDropsExactlyOneLevel()
    {
        double afterFirst = InfectionRules.afterAntibioticCourse(90.0);
        assertEquals(55.0, afterFirst, 1e-9);
        double afterSecond = InfectionRules.afterAntibioticCourse(afterFirst);
        assertEquals(25.0, afterSecond, 1e-9);
        double afterThird = InfectionRules.afterAntibioticCourse(afterSecond);
        assertEquals(0.0, afterThird, 1e-9);

        assertEquals(0.0, InfectionRules.afterAntibioticCourse(25.0), 1e-9);
        assertEquals(0.0, InfectionRules.afterAntibioticCourse(0.0), 1e-9);
        assertEquals(1, InfectionRules.coursesToClear(1));
        assertEquals(2, InfectionRules.coursesToClear(2));
        assertEquals(3, InfectionRules.coursesToClear(3));
    }

    @Test
    void selfDecayRemovesOneStepPerMinuteAndNeverGoesNegative()
    {
        assertEquals(30.0, InfectionRules.applyDecay(30.0, 0L), 1e-9);
        assertEquals(30.0, InfectionRules.applyDecay(30.0, 1199L), 1e-9);
        assertEquals(25.0, InfectionRules.applyDecay(30.0, 1200L), 1e-9);
        assertEquals(20.0, InfectionRules.applyDecay(30.0, 2400L), 1e-9);
        assertEquals(0.0, InfectionRules.applyDecay(3.0, 6000L), 1e-9);
    }

    // ------------------------------------------------------------- disinfectant ----

    @Test
    void disinfectantWindowMultipliesOrBlocksNewInfection()
    {
        assertEquals(0.0, InfectionRules.disinfectMultiplier(), 1e-9);
        assertEquals(0.0, InfectionRules.effectiveChance(InfectionRules.BLADE,
                true, true, false), 1e-9);
        assertEquals(0.20, InfectionRules.effectiveChance(InfectionRules.BLADE,
                false, true, false), 1e-9);
        assertEquals(5.0, InfectionRules.disinfectDoseG(), 1e-9);
        assertTrue(InfectionRules.disinfectWindowTicks() > 0L);
    }

    @Test
    void disinfectantsAreMatchedByIdAndByFlag()
    {
        assertTrue(InfectionRules.isDisinfectant("hydrogen_peroxide", Set.of()));
        assertTrue(InfectionRules.isDisinfectant("IODINE", Set.of()));
        assertTrue(InfectionRules.isDisinfectant("sodium_hypochlorite", Set.of()));
        assertTrue(InfectionRules.isDisinfectant("custom", Set.of("disinfectant")));
        assertFalse(InfectionRules.isDisinfectant("water", Set.of("solvent")));
        assertFalse(InfectionRules.isDisinfectant(null, Set.of()));
        assertFalse(InfectionRules.isDisinfectant("", Set.of()));
    }

    // -------------------------------------------------------------------- PvP ----

    @Test
    void pvpSwitchOnlyAffectsPlayerCausedWounds()
    {
        assertEquals(0.0, InfectionRules.effectiveChance(InfectionRules.BLADE,
                false, false, true), 1e-9);
        assertEquals(0.20, InfectionRules.effectiveChance(InfectionRules.BLADE,
                false, false, false), 1e-9);
        assertEquals(0.02, InfectionRules.effectiveChance(InfectionRules.OTHER,
                false, false, false), 1e-9);
    }

    // -------------------------------------------------------------------- DoT ----

    @Test
    void damageOverTimeSourcesAreExcluded()
    {
        for (String messageId : List.of("in_fire", "on_fire", "lava", "hot_floor",
                "campfire", "starve", "wither", "drown", "freeze", "fall",
                "fly_into_wall", "cramming", "out_of_world", "generic",
                "chemical.infection"))
            assertTrue(InfectionRules.isIgnoredSource(messageId), messageId);

        for (String messageId : List.of("player", "mob", "arrow", "explosion",
                "chemical.chemical_burn"))
            assertFalse(InfectionRules.isIgnoredSource(messageId), messageId);

        assertTrue(InfectionRules.isIgnoredSource(null));
        assertTrue(InfectionRules.isIgnoredSource(""));
        assertTrue(InfectionRules.isChemicalBurnMessage("chemical.chemical_burn"));
        assertTrue(InfectionRules.isChemicalBurnMessage("chemical:chemical_burn"));
        assertFalse(InfectionRules.isChemicalBurnMessage("magic"));
    }

    @Test
    void woundCooldownsSeparateBladeFromAcidTicks()
    {
        assertEquals(0, InfectionRules.cooldownTicks(InfectionRules.BLADE));
        assertEquals(200, InfectionRules.cooldownTicks(InfectionRules.CHEMICAL_BURN));
        assertEquals(20, InfectionRules.cooldownTicks(InfectionRules.OTHER));
        assertTrue(InfectionRules.canRoll(InfectionRules.BLADE, 100L, 99L));
        assertFalse(InfectionRules.canRoll(InfectionRules.CHEMICAL_BURN, 300L, 200L));
        assertTrue(InfectionRules.canRoll(InfectionRules.CHEMICAL_BURN, 400L, 200L));
        assertTrue(InfectionRules.canRoll(InfectionRules.OTHER, 100L, 0L));
    }

    // --------------------------------------------------------- same-tick maximum ----

    @Test
    void upgradeChanceKeepsTheSameTickMaximumExact()
    {
        double previous = 0.10;
        double next = 0.20;
        double upgrade = InfectionRules.upgradeChance(previous, next);
        assertEquals(1.0 / 9.0, upgrade, 1e-9);
        assertEquals(0.20, previous + (1.0 - previous) * upgrade, 1e-9);

        assertEquals(0.0, InfectionRules.upgradeChance(0.20, 0.10), 1e-9);
        assertEquals(0.0, InfectionRules.upgradeChance(0.20, 0.20), 1e-9);
        assertEquals(0.0, InfectionRules.upgradeChance(1.0, 0.5), 1e-9);
        assertEquals(1.0, InfectionRules.upgradeChance(0.999, 1.0), 1e-9);
        double clamped = InfectionRules.upgradeChance(-1.0, 2.0);
        assertEquals(1.0, clamped, 1e-9);
    }

    // ------------------------------------------------------- safety registry cap ----

    @Test
    void safetyRegistrySwitchAndCapGateTheInfectionLevel()
    {
        SafetyRegistry.setInfectionPolicy(true, 3, true);
        assertEquals(3, SafetyRegistry.clampInfectionLevel(3));
        assertEquals(0, SafetyRegistry.clampInfectionLevel(0));

        SafetyRegistry.setInfectionPolicy(true, 1, false);
        assertEquals(1, SafetyRegistry.clampInfectionLevel(3));
        assertEquals(1, SafetyRegistry.infectionMaxLevel());
        assertFalse(SafetyRegistry.infectionPvp());

        SafetyRegistry.setInfectionPolicy(false, 3, true);
        assertFalse(SafetyRegistry.enableInfection());
        assertEquals(0, SafetyRegistry.clampInfectionLevel(3));

        SafetyRegistry.setInfectionPolicy(true, 99, true);
        assertEquals(3, SafetyRegistry.infectionMaxLevel(), "cap clamps to 3");
        SafetyRegistry.setInfectionPolicy(true, -5, true);
        assertEquals(0, SafetyRegistry.infectionMaxLevel(), "cap clamps to 0");
    }

    // ------------------------------------------------------------ parser resilience ----

    @Test
    void malformedTableStaysInertInsteadOfThrowing()
    {
        InfectionRules.applyJson("{\"schema\": 1}", "test");
        assertEquals(0.0, InfectionRules.chanceFor(InfectionRules.BLADE), 1e-9);
        assertEquals(25.0, InfectionRules.threshold(1), 1e-9);
        assertEquals(1, InfectionRules.levelFor(25.0));
        // Restore the shipped table for the following tests.
        InfectionRules.reload();
        assertEquals(0.20, InfectionRules.chanceFor(InfectionRules.BLADE), 1e-9);
    }

    private static boolean hasEffect(List<InfectionRules.MobEffectRef> effects, String effect)
    {
        for (InfectionRules.MobEffectRef ref : effects)
            if (ref.effect().equals(effect)) return true;
        return false;
    }
}
