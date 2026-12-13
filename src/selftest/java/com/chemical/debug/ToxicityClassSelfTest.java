package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.GasHazards;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.chemistry.hazard.HazardClassifier;
import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.chemistry.hazard.ToxicityEffects;

import java.util.List;
import java.util.Set;

/**
 * V1.2 SELFTEST guard for the six toxicity classes. The JUnit
 * {@code ToxicityEffectsTest} asserts the same table in a plain JVM; this check
 * runs inside the real server data pack, so a missing rule file or a class that
 * silently stopped being classified cannot pass CI.
 *
 * <p>Each class gets at least one shipped-data anchor plus its resolved effect
 * plan. The nerve-agent anchor uses the classifier's abstract rule and a
 * synthetic substance because no shipped substance matches it yet (by design:
 * no synthesis data is shipped).</p>
 */
public final class ToxicityClassSelfTest
{
    private ToxicityClassSelfTest()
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
        failures = 0;
        corrosiveGas();
        asphyxiant();
        nerveAgent();
        fluoride();
        pulmonaryIrritant();
        systemicPoison();
        unknownFallback();
        safetyCap();
        return failures;
    }

    private static void corrosiveGas()
    {
        check("chlorine is classified corrosive_gas",
                HazardRegistry.toxicClass("chlorine") == ToxicClass.CORROSIVE_GAS);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(
                HazardRegistry.toxicClass("chlorine"), HazardRegistry.MAX_LEVEL);
        check("corrosive_gas level 5 deals damage, wears armour and asks for red particles",
                plan.damageHp() > 0.0 && plan.armorDamage() > 0 && plan.redParticles());
    }

    private static void asphyxiant()
    {
        check("carbon monoxide is classified asphyxiant",
                HazardRegistry.toxicClass("carbon_monoxide") == ToxicClass.ASPHYXIANT);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.ASPHYXIANT, 5);
        check("asphyxiant applies weakness + darkness and oxygen damage",
                plan.damageHp() > 0.0
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS)
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.DARKNESS));
        check("carbon monoxide suppresses the chat hint",
                ToxicityEffects.exposureHint(ToxicClass.ASPHYXIANT, "carbon_monoxide").isEmpty());
    }

    private static void nerveAgent()
    {
        HazardAssessment assessment = HazardClassifier.classify(
                substance("game_nerve_agent", "C4H10NO3P", SubstanceState.LIQUID, "toxic"));
        check("the abstract organophosphate rule classifies nerve_agent",
                assessment.toxicClass() == ToxicClass.NERVE_AGENT);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(assessment.toxicClass(), 5);
        check("nerve_agent slows first and delivers delayed harm",
                hasPotion(plan.immediate(), ToxicityEffects.Kind.SLOWNESS)
                        && hasPotion(plan.delayed(), ToxicityEffects.Kind.HARM)
                        && plan.delayedTicks() > 0);
    }

    private static void fluoride()
    {
        HazardAssessment assessment = HazardClassifier.classify(
                substance("hydrofluoric_acid", "HF", SubstanceState.GAS, "toxic", "corrosive"));
        check("HF is classified fluoride", assessment.toxicClass() == ToxicClass.FLUORIDE);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(assessment.toxicClass(), 5);
        check("fluoride burns and leaves long weakness + mining fatigue",
                plan.damageHp() > 0.0
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS)
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.MINING_FATIGUE));
    }

    private static void pulmonaryIrritant()
    {
        check("sulfur dioxide is classified pulmonary_irritant",
                HazardRegistry.toxicClass("sulfur_dioxide") == ToxicClass.PULMONARY_IRRITANT);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.PULMONARY_IRRITANT, 5);
        check("pulmonary_irritant has a 10..20 s delayed oedema phase",
                plan.delayedTicks() >= 200 && plan.delayedTicks() <= 400
                        && hasPotion(plan.delayed(), ToxicityEffects.Kind.POISON)
                        && hasPotion(plan.delayed(), ToxicityEffects.Kind.HARM));
    }

    private static void systemicPoison()
    {
        check("benzene is classified systemic_poison",
                HazardRegistry.toxicClass("benzene") == ToxicClass.SYSTEMIC_POISON);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.SYSTEMIC_POISON, 5);
        check("systemic_poison applies nausea + weakness + slow poison",
                hasPotion(plan.immediate(), ToxicityEffects.Kind.NAUSEA)
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.WEAKNESS)
                        && hasPotion(plan.immediate(), ToxicityEffects.Kind.POISON));
    }

    private static void unknownFallback()
    {
        HazardAssessment assessment = HazardClassifier.classify(
                substance("unclassified_probe", "Xx2", SubstanceState.GAS));
        check("an unclassifiable substance stays UNKNOWN",
                assessment.toxicClass() == ToxicClass.UNKNOWN);
        ToxicityEffects.Plan plan = ToxicityEffects.plan(ToxicClass.UNKNOWN, 3);
        ToxicityEffects.Potion poison = plan.immediate().stream()
                .filter(potion -> potion.kind() == ToxicityEffects.Kind.POISON)
                .findFirst().orElse(null);
        check("UNKNOWN keeps the generic poison curve (level 3)",
                plan.isLegacyFallback() && poison != null
                        && poison.durationTicks() == GasHazards.poisonDurationTicks(3)
                        && poison.amplifier() == GasHazards.poisonAmplifier(3));
    }

    private static void safetyCap()
    {
        try
        {
            SafetyRegistry.setToxicClassPolicy("asphyxiant", true, 2);
            ToxicityEffects.Plan capped = ToxicityEffects.plan(ToxicClass.ASPHYXIANT, 5);
            check("server toxicity cap clamps the class level to 2", capped.level() == 2);
            SafetyRegistry.setToxicClassPolicy("asphyxiant", false, 5);
            check("disabled toxic class produces no effect",
                    ToxicityEffects.plan(ToxicClass.ASPHYXIANT, 5).isNone());
        }
        finally
        {
            SafetyRegistry.setToxicClassPolicy("asphyxiant", true, HazardRegistry.MAX_LEVEL);
        }
    }

    private static boolean hasPotion(List<ToxicityEffects.Potion> potions, ToxicityEffects.Kind kind)
    {
        for (ToxicityEffects.Potion potion : potions)
            if (potion.kind() == kind) return true;
        return false;
    }

    private static Substance substance(String id, String formula, SubstanceState state, String... flags)
    {
        return new Substance(id, formula, id, id, state, 0xFFFFFFFF, 1.0, 100.0,
                -100.0, 200.0, Set.of(flags));
    }
}
