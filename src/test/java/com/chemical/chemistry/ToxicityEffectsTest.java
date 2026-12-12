package com.chemical.chemistry;

import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.chemistry.hazard.ToxicityEffects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V1.2: the pure-JUnit contract of the six-class toxicity dispatcher.
 *
 * <p>No Minecraft bootstrap is needed: {@link ToxicityEffects} owns the whole
 * per-class parameter table and reads only {@link HazardRegistry},
 * {@link GasHazards} and {@link SafetyRegistry}. The world-facing application
 * (particles, {@code MobEffectInstance}, chat hints) is not asserted here; it
 * needs a running server.</p>
 */
class ToxicityEffectsTest
{
    private static final ToxicClass[] KNOWN_CLASSES = {
            ToxicClass.CORROSIVE_GAS, ToxicClass.ASPHYXIANT, ToxicClass.NERVE_AGENT,
            ToxicClass.FLUORIDE, ToxicClass.PULMONARY_IRRITANT, ToxicClass.SYSTEMIC_POISON
    };

    @BeforeEach
    void resetClassPolicy()
    {
        for (String key : SafetyRegistry.TOXIC_CLASSES)
            SafetyRegistry.setToxicClassPolicy(key, true, SafetyRegistry.DEFAULT_HAZARD_MAX_LEVEL);
    }

    @AfterEach
    void restoreClassPolicy()
    {
        for (String key : SafetyRegistry.TOXIC_CLASSES)
            SafetyRegistry.setToxicClassPolicy(key, true, SafetyRegistry.DEFAULT_HAZARD_MAX_LEVEL);
    }

    // ------------------------------------------------------------- level 0 ----

    @Test
    void levelZeroIsInertForEveryClass()
    {
        for (ToxicClass toxicClass : ToxicClass.values())
        {
            assertTrue(ToxicityEffects.plan(toxicClass, 0).isNone(), toxicClass + " level 0");
            assertTrue(ToxicityEffects.plan(toxicClass, -3).isNone(), toxicClass + " negative level");
            ToxicityEffects.Plan none = ToxicityEffects.none(toxicClass);
            assertTrue(none.isNone());
            assertEquals(0, none.level());
            assertEquals(0, none.immediate().size());
            assertEquals(0, none.delayed().size());
            assertFalse(none.hasDelayed());
        }
    }

    // --------------------------------------------------------- corrosive_gas ----

    @Test
    void corrosiveGasBurnsScalesArmourWearAndAsksForRedHaze()
    {
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.CORROSIVE_GAS, level);
            assertEquals(ToxicClass.CORROSIVE_GAS, plan.toxicClass());
            assertEquals(level, plan.level());
            assertEquals(0.5 + 0.5 * level, plan.damageHp(), 1.0e-9, "damage at level " + level);
            assertEquals(2 * level, plan.armorDamage(), "armour wear at level " + level);
            assertTrue(plan.redParticles(), "corrosive gas asks for the red haze");
            assertTrue(plan.immediate().isEmpty(), "corrosive gas is damage + armour, not a potion");
            assertFalse(plan.hasDelayed());
        }
        assertTrue(ToxicityEffects.plan(ToxicClass.CORROSIVE_GAS, 5).damageHp()
                > ToxicityEffects.plan(ToxicClass.CORROSIVE_GAS, 4).damageHp());
    }

    // ------------------------------------------------------------ asphyxiant ----

    @Test
    void asphyxiantWeakensDarkensAndDealsOxygenDeprivationDamage()
    {
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.ASPHYXIANT, level);
            assertEquals(0.5 + 0.5 * level, plan.damageHp(), 1.0e-9);
            ToxicityEffects.Potion weakness = potion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS);
            ToxicityEffects.Potion darkness = potion(plan.immediate(), ToxicityEffects.Kind.DARKNESS);
            assertEquals(100 + 40 * level, weakness.durationTicks());
            assertEquals(level >= 4 ? 1 : 0, weakness.amplifier());
            assertEquals(80 + 40 * level, darkness.durationTicks());
            assertEquals(0, darkness.amplifier());
            assertFalse(plan.redParticles());
            assertFalse(plan.hasDelayed());
        }
    }

    @Test
    void carbonMonoxideKeepsTheAsphyxiantEffectButSuppressesItsChatHint()
    {
        ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.ASPHYXIANT, 5);
        assertFalse(plan.isNone());

        assertEquals("", ToxicityEffects.exposureHint(ToxicClass.ASPHYXIANT, "carbon_monoxide"),
                "CO must stay silent (odourless)");
        assertEquals("", ToxicityEffects.exposureHint(ToxicClass.ASPHYXIANT, "minecraft:carbon_monoxide"));
        assertTrue(ToxicityEffects.isSilentAsphyxiant("CARBON_MONOXIDE"));
        assertEquals(ToxicityEffects.ASPHYXIANT_HINT,
                ToxicityEffects.exposureHint(ToxicClass.ASPHYXIANT, "hydrogen_cyanide"));
        assertEquals("", ToxicityEffects.exposureHint(ToxicClass.CORROSIVE_GAS, "chlorine"),
                "only the asphyxiant class carries an exposure hint");
    }

    // ----------------------------------------------------------- nerve_agent ----

    @Test
    void nerveAgentSlowsFirstAndDeliversHarmAfterAShorteningDelay()
    {
        int previousDelay = Integer.MAX_VALUE;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.NERVE_AGENT, level);
            assertEquals(0.0, plan.damageHp(), 1.0e-9, "the harm is delayed, not instant");
            ToxicityEffects.Potion slowness = potion(plan.immediate(), ToxicityEffects.Kind.SLOWNESS);
            assertEquals(level >= 5 ? 2 : level >= 3 ? 1 : 0, slowness.amplifier());
            ToxicityEffects.Potion harm = potion(plan.delayed(), ToxicityEffects.Kind.HARM);
            assertEquals(Math.max(0, level - 2), harm.amplifier());
            assertEquals(Math.max(60, 220 - 30 * level), plan.delayedTicks());
            assertTrue(plan.delayedTicks() < previousDelay, "higher levels must act faster");
            previousDelay = plan.delayedTicks();
            assertTrue(plan.hasDelayed());
        }
        // Level 5 acts within a few seconds: 70 ticks = 3.5 s.
        assertEquals(70, ToxicityEffects.plan(ToxicClass.NERVE_AGENT, 5).delayedTicks());
    }

    // -------------------------------------------------------------- fluoride ----

    @Test
    void fluorideBurnsAndLeavesLongWeaknessAndMiningFatigue()
    {
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.FLUORIDE, level);
            assertTrue(plan.damageHp() > 0.0, "fluoride burns on contact");
            ToxicityEffects.Potion weakness = potion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS);
            ToxicityEffects.Potion fatigue = potion(plan.immediate(), ToxicityEffects.Kind.MINING_FATIGUE);
            assertEquals(200 + 100 * level, weakness.durationTicks());
            assertEquals(weakness.durationTicks(), fatigue.durationTicks());
            assertTrue(weakness.durationTicks() >= 300, "the debuff is long (>= 15 s)");
            assertEquals(level >= 4 ? 1 : 0, weakness.amplifier());
            assertEquals(level >= 3 ? 1 : 0, fatigue.amplifier());
            assertFalse(plan.hasDelayed());
        }
    }

    // ---------------------------------------------------- pulmonary_irritant ----

    @Test
    void pulmonaryIrritantStartsWithMildSymptomsAndDelaysOedemaByTenToTwentySeconds()
    {
        int previousDelay = Integer.MAX_VALUE;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.PULMONARY_IRRITANT, level);
            assertTrue(plan.damageHp() > 0.0);
            potion(plan.immediate(), ToxicityEffects.Kind.NAUSEA);
            potion(plan.immediate(), ToxicityEffects.Kind.SLOWNESS);
            assertEquals(Math.max(0, (level - 1) / 2),
                    potion(plan.delayed(), ToxicityEffects.Kind.HARM).amplifier());
            ToxicityEffects.Potion poison = potion(plan.delayed(), ToxicityEffects.Kind.POISON);
            assertEquals(100 + 40 * level, poison.durationTicks());
            assertEquals(level >= 4 ? 1 : 0, poison.amplifier());
            assertEquals(400 - 40 * level, plan.delayedTicks(),
                    "10..20 s of latency, shorter at a higher level");
            assertTrue(plan.delayedTicks() >= 200 && plan.delayedTicks() <= 400,
                    "the comment's 10..20 s window must match the ticks");
            assertTrue(plan.delayedTicks() < previousDelay);
            previousDelay = plan.delayedTicks();
        }
    }

    // ------------------------------------------------------ systemic_poison ----

    @Test
    void systemicPoisonNauseatesWeakensAndDamagesSlowly()
    {
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.SYSTEMIC_POISON, level);
            assertTrue(plan.damageHp() > 0.0);
            ToxicityEffects.Potion nausea = potion(plan.immediate(), ToxicityEffects.Kind.NAUSEA);
            ToxicityEffects.Potion weakness = potion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS);
            ToxicityEffects.Potion poison = potion(plan.immediate(), ToxicityEffects.Kind.POISON);
            assertEquals(100 + 40 * level, nausea.durationTicks());
            assertEquals(100 + 40 * level, weakness.durationTicks());
            assertEquals(120 + 80 * level, poison.durationTicks());
            assertEquals(level >= 5 ? 2 : level >= 3 ? 1 : 0, poison.amplifier());
            assertFalse(plan.redParticles());
            assertFalse(plan.hasDelayed());
        }
    }

    // --------------------------------------------------------- UNKNOWN fallback ----

    @Test
    void unknownSubstanceFallsBackToTheGenericToxicCurveWithoutGuessingAClass()
    {
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.UNKNOWN, level);
            assertEquals(ToxicClass.UNKNOWN, plan.toxicClass());
            assertEquals(level, plan.level());
            assertTrue(plan.isLegacyFallback());
            assertEquals(HazardRegistry.effect(HazardRegistry.Dimension.TOXIC, level).damageHp(),
                    plan.damageHp(), 1.0e-9);
            ToxicityEffects.Potion poison = potion(plan.immediate(), ToxicityEffects.Kind.POISON);
            assertEquals(GasHazards.poisonDurationTicks(level), poison.durationTicks());
            assertEquals(GasHazards.poisonAmplifier(level), poison.amplifier());
            assertEquals(0, plan.armorDamage(), "the fallback does not invent armour wear");
            assertFalse(plan.redParticles(), "the fallback does not invent a class colour");
            assertFalse(plan.hasDelayed(), "the fallback has no class-specific delayed phase");
        }
        // Null class is UNKNOWN too, never guessed.
        assertEquals(ToxicClass.UNKNOWN, ToxicityEffects.plan(null, 5).toxicClass());
    }

    // ------------------------------------------------------------- carbon ----

    @Test
    void activatedCarbonRemovesOneLevelAndHalvesDurations()
    {
        ToxicityEffects.Plan base = ToxicityEffects.plan(ToxicClass.CORROSIVE_GAS, 5);
        ToxicityEffects.Plan carbon = ToxicityEffects.plan(ToxicClass.CORROSIVE_GAS, 5, true);
        assertEquals(4, carbon.level(), "carbon removes one class level");
        assertEquals(0.5 + 0.5 * 4, carbon.damageHp(), 1.0e-9,
                "damage follows the lower level");
        assertEquals(2 * 4, carbon.armorDamage(), "armour follows the lower level");
        assertTrue(carbon.damageHp() < base.damageHp());

        ToxicityEffects.Plan fluoride = ToxicityEffects.plan(ToxicClass.FLUORIDE, 5, true);
        assertEquals(4, fluoride.level());
        assertEquals(300, potion(fluoride.immediate(), ToxicityEffects.Kind.WEAKNESS).durationTicks(),
                "a 600-tick level-4 debuff is halved");

        // The UNKNOWN fallback keeps the pre-V1.2 rule exactly.
        ToxicityEffects.Plan legacy = ToxicityEffects.plan(ToxicClass.UNKNOWN, 5, true);
        assertEquals(4, legacy.level());
        assertEquals(150, potion(legacy.immediate(), ToxicityEffects.Kind.POISON).durationTicks());
        assertEquals(GasHazards.poisonAmplifier(4),
                potion(legacy.immediate(), ToxicityEffects.Kind.POISON).amplifier());

        // At level 1 the carbon fully adsorbs the poison.
        assertTrue(ToxicityEffects.plan(ToxicClass.UNKNOWN, 1, true).isNone());
    }

    // ------------------------------------------------------------ safety ----

    @Test
    void perClassSwitchAndCapApplyToThePlan()
    {
        SafetyRegistry.setToxicClassPolicy("fluoride", true, 2);
        ToxicityEffects.Plan capped = ToxicityEffects.plan(ToxicClass.FLUORIDE, 5);
        assertEquals(2, capped.level(), "the server cap clamps the class level");
        assertEquals(1.0, capped.damageHp(), 1.0e-9);
        assertEquals(400, potion(capped.immediate(), ToxicityEffects.Kind.WEAKNESS).durationTicks());

        SafetyRegistry.setToxicClassPolicy("fluoride", false, 5);
        assertTrue(ToxicityEffects.plan(ToxicClass.FLUORIDE, 5).isNone(),
                "a disabled class produces no effect");
        assertEquals(0, ToxicityEffects.effectiveLevel(ToxicClass.FLUORIDE, 5));
        assertTrue(SafetyRegistry.clampToxicClassLevel("fluoride", 4) == 0);

        SafetyRegistry.setToxicClassPolicy("fluoride", true, 99);
        assertEquals(HazardRegistry.MAX_LEVEL, SafetyRegistry.toxicClassMaxLevel("fluoride"));
        SafetyRegistry.setToxicClassPolicy("fluoride", true, -3);
        assertEquals(0, SafetyRegistry.toxicClassMaxLevel("fluoride"));
        assertTrue(ToxicityEffects.plan(ToxicClass.FLUORIDE, 5).isNone());

        // Unknown keys stay forgiving, like the dimension policy.
        assertTrue(SafetyRegistry.toxicClassEnabled("not_a_class"));
        assertEquals(HazardRegistry.MAX_LEVEL, SafetyRegistry.toxicClassMaxLevel("not_a_class"));
        assertFalse(SafetyRegistry.toxicClassEnabled(null));
        assertEquals(HazardRegistry.MAX_LEVEL, SafetyRegistry.toxicClassMaxLevel(null));
        assertEquals(0, SafetyRegistry.clampToxicClassLevel(null, 5));
    }

    // -------------------------------------------------------- warning class ----

    @Test
    void imminentToxicPicksTheMostToxicProductForTheWarning()
    {
        GasHazards.ImminentToxic chlorine = GasHazards.imminentToxic(
                Map.of("chlorine", 10.0, "water", 100.0)).orElseThrow();
        assertEquals("chlorine", chlorine.substanceId());
        assertEquals(ToxicClass.CORROSIVE_GAS, chlorine.toxicClass());
        assertEquals(5, chlorine.level());

        GasHazards.ImminentToxic co = GasHazards.imminentToxic(
                Map.of("carbon_monoxide", 1.0)).orElseThrow();
        assertEquals(ToxicClass.ASPHYXIANT, co.toxicClass());

        assertTrue(GasHazards.imminentToxic(Map.of("water", 10.0)).isEmpty());
        assertTrue(GasHazards.imminentToxic(Map.of("chlorine", 0.0)).isEmpty());
        assertTrue(GasHazards.imminentToxic(Map.of()).isEmpty());
        assertTrue(GasHazards.imminentToxic(null).isEmpty());
    }

    @Test
    void warningHintNamesTheClassButNeverGuessesUnknownOrCarbonMonoxide()
    {
        assertTrue(ToxicityEffects.warningHint(ToxicClass.CORROSIVE_GAS, "chlorine")
                .contains("corrosive gas"));
        assertTrue(ToxicityEffects.warningHint(ToxicClass.NERVE_AGENT, "x").contains("nerve"));
        assertTrue(ToxicityEffects.warningHint(ToxicClass.FLUORIDE, "hydrogen_fluoride").contains("fluoride"));
        assertTrue(ToxicityEffects.warningHint(ToxicClass.PULMONARY_IRRITANT, "phosgene")
                .contains("pulmonary"));
        assertTrue(ToxicityEffects.warningHint(ToxicClass.SYSTEMIC_POISON, "benzene").contains("systemic"));
        assertEquals("", ToxicityEffects.warningHint(ToxicClass.UNKNOWN, "chlorine"),
                "an unknown class must not be guessed in the warning");
        assertEquals("", ToxicityEffects.warningHint(ToxicClass.ASPHYXIANT, "carbon_monoxide"),
                "the CO warning is silent");
        assertEquals("Warning: asphyxiant gas",
                ToxicityEffects.warningHint(ToxicClass.ASPHYXIANT, "hydrogen_cyanide"));
        assertEquals("", ToxicityEffects.warningHint(null, "chlorine"));
    }

    // ------------------------------------------------------------- helpers ----

    private static ToxicityEffects.Potion potion(java.util.List<ToxicityEffects.Potion> potions,
                                                 ToxicityEffects.Kind kind)
    {
        return potions.stream().filter(potion -> potion.kind() == kind).findFirst()
                .orElseThrow(() -> new AssertionError("missing " + kind + " in " + potions));
    }
}
