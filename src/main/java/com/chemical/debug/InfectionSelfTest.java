package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.chemistry.InfectionDamage;
import com.chemical.chemistry.InfectionRules;
import com.chemical.chemistry.SafetyRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;

import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * V1.3b SELFTEST guard for the infection system. The JUnit
 * {@code InfectionRulesTest} asserts the same table in a plain JVM; this check
 * runs inside the real server data pack, so a missing {@code infection.json},
 * a damage-type data entry that failed to load, or a changed probability table
 * cannot pass CI.
 *
 * <p>Every wound kind, the thresholds, the antibiotic course, the disinfectant
 * window, the DoT exclusion and the same-tick maximum get at least one anchor.
 * The world-facing NBT/event wiring is exercised by a running server and is not
 * claimed here.</p>
 */
public final class InfectionSelfTest
{
    private InfectionSelfTest()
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

    public static int run(ServerLevel level)
    {
        failures = 0;
        try
        {
            woundChances();
            gainAndThresholds();
            symptomLevels();
            antibioticCourse();
            disinfectant();
            dotExclusion();
            sameTickMaximum();
            safetyPolicy();
            damageTypes(level);
        }
        finally
        {
            SafetyRegistry.setInfectionPolicy(true, SafetyRegistry.DEFAULT_INFECTION_MAX_LEVEL, true);
        }
        ChemicalMod.LOGGER.info("infection self-test: {} failure(s)", failures);
        return failures;
    }

    private static void woundChances()
    {
        check("blade wound chance is 20%",
                Math.abs(InfectionRules.chanceFor(InfectionRules.BLADE) - 0.20) < 1e-9);
        check("chemical burn chance is 10%",
                Math.abs(InfectionRules.chanceFor(InfectionRules.CHEMICAL_BURN) - 0.10) < 1e-9);
        check("other wound chance is 2%",
                Math.abs(InfectionRules.chanceFor(InfectionRules.OTHER) - 0.02) < 1e-9);
    }

    private static void gainAndThresholds()
    {
        Random random = new Random(42L);
        boolean inRange = true;
        for (int i = 0; i < 200; i++)
        {
            int gain = InfectionRules.rollGain(random);
            if (gain < InfectionRules.minGain() || gain > InfectionRules.maxGain())
                inRange = false;
        }
        check("one wound adds 20..35 infection points", inRange
                && InfectionRules.minGain() == 20.0 && InfectionRules.maxGain() == 35.0);
        check("infection levels start at 25 / 55 / 85",
                InfectionRules.threshold(1) == 25.0
                        && InfectionRules.threshold(2) == 55.0
                        && InfectionRules.threshold(3) == 85.0);
        check("level mapping: 24->0, 25->1, 55->2, 85->3",
                InfectionRules.levelFor(24.0) == 0
                        && InfectionRules.levelFor(25.0) == 1
                        && InfectionRules.levelFor(54.9) == 1
                        && InfectionRules.levelFor(55.0) == 2
                        && InfectionRules.levelFor(85.0) == 3
                        && InfectionRules.levelFor(100.0) == 3);
        check("self-decay removes 5 points per 60 s (30 -> 25 after 1200 ticks)",
                Math.abs(InfectionRules.applyDecay(30.0, 1200L) - 25.0) < 1e-9);
    }

    private static void symptomLevels()
    {
        check("level 1 applies weakness and drains health",
                InfectionRules.level(1).map(row -> row.dealsDamage()
                        && hasEffect(row.effects(), "minecraft:weakness")).orElse(false));
        check("level 2 adds mining fatigue and slowness",
                InfectionRules.level(2).map(row ->
                        hasEffect(row.effects(), "minecraft:mining_fatigue")
                                && hasEffect(row.effects(), "minecraft:slowness"))
                        .orElse(false));
        check("level 3 drains more health and can blind",
                InfectionRules.level(3).map(row -> row.damageHpPerSecond()
                        > InfectionRules.level(1).map(InfectionRules.SymptomLevel::damageHpPerSecond)
                        .orElse(0.0) && row.blindnessChancePerSymptom() > 0.0).orElse(false));
    }

    private static void antibioticCourse()
    {
        double level3 = 90.0;
        double level2 = InfectionRules.afterAntibioticCourse(level3);
        double level1 = InfectionRules.afterAntibioticCourse(level2);
        double cleared = InfectionRules.afterAntibioticCourse(level1);
        check("antibiotic courses: level 3 needs 3 doses (90 -> 55 -> 25 -> 0)",
                Math.abs(level2 - 55.0) < 1e-9 && Math.abs(level1 - 25.0) < 1e-9
                        && cleared == 0.0);
        check("courses_to_clear is 1 / 2 / 3 for levels 1 / 2 / 3",
                InfectionRules.coursesToClear(1) == 1
                        && InfectionRules.coursesToClear(2) == 2
                        && InfectionRules.coursesToClear(3) == 3);
        check("clearing grants 30 s of immunity",
                InfectionRules.immuneTicks() == 600L);
    }

    private static void disinfectant()
    {
        check("H2O2 / iodine / hypochlorite are disinfectants by id",
                InfectionRules.isDisinfectant("hydrogen_peroxide", Set.of())
                        && InfectionRules.isDisinfectant("iodine", Set.of())
                        && InfectionRules.isDisinfectant("sodium_hypochlorite", Set.of()));
        check("the disinfectant substance flag also qualifies",
                InfectionRules.isDisinfectant("custom_antiseptic", Set.of("disinfectant")));
        check("the preventive window is 120 s and blocks infection",
                InfectionRules.disinfectWindowTicks() == 2400L
                        && InfectionRules.effectiveChance(InfectionRules.BLADE,
                        true, true, false) == 0.0);
    }

    private static void dotExclusion()
    {
        check("damage-over-time ids never roll infection",
                InfectionRules.isIgnoredSource("on_fire")
                        && InfectionRules.isIgnoredSource("lava")
                        && InfectionRules.isIgnoredSource("wither"));
        check("a sword hit is not a damage-over-time source",
                !InfectionRules.isIgnoredSource("player")
                        && !InfectionRules.isIgnoredSource("slash"));
        check("chemical burn message ids are recognised",
                InfectionRules.isChemicalBurnMessage("chemical.chemical_burn"));
    }

    private static void sameTickMaximum()
    {
        double upgrade = InfectionRules.upgradeChance(0.10, 0.20);
        check("same tick: a second higher chance upgrades the roll exactly",
                Math.abs(0.10 + 0.90 * upgrade - 0.20) < 1e-9);
        check("PvP can be disabled independently of PvE",
                InfectionRules.effectiveChance(InfectionRules.BLADE, false, false, true) == 0.0
                        && InfectionRules.effectiveChance(InfectionRules.BLADE,
                        false, false, false) > 0.0);
    }

    private static void safetyPolicy()
    {
        SafetyRegistry.setInfectionPolicy(false, 3, false);
        check("the SafetyRegistry switch disables every infection level",
                SafetyRegistry.clampInfectionLevel(3) == 0
                        && !SafetyRegistry.enableInfection());
        SafetyRegistry.setInfectionPolicy(true, 1, false);
        check("the SafetyRegistry cap clamps level 3 to 1 and reports PvP off",
                SafetyRegistry.clampInfectionLevel(3) == 1
                        && SafetyRegistry.infectionMaxLevel() == 1
                        && !SafetyRegistry.infectionPvp());
    }

    private static void damageTypes(ServerLevel level)
    {
        boolean registered = false;
        boolean infectionMessage = false;
        boolean chemicalBurnMessage = false;
        try
        {
            var registry = level.registryAccess().registryOrThrow(Registries.DAMAGE_TYPE);
            registered = registry.containsKey(ResourceLocation.tryParse("chemical:infection"))
                    && registry.containsKey(ResourceLocation.tryParse("chemical:chemical_burn"));
            DamageSource infection = InfectionDamage.infection(level);
            infectionMessage = "chemical.infection".equals(infection.getMsgId());
            chemicalBurnMessage = "chemical.chemical_burn"
                    .equals(InfectionDamage.chemicalBurn(level).getMsgId());
        }
        catch (RuntimeException e)
        {
            ChemicalMod.LOGGER.error("infection damage-type check threw", e);
        }
        check("chemical:infection and chemical:chemical_burn data entries load", registered);
        check("infection damage uses the chemical.infection death message",
                infectionMessage);
        check("chemical burn damage reports the chemical.chemical_burn message",
                chemicalBurnMessage);
    }

    private static boolean hasEffect(List<InfectionRules.MobEffectRef> effects, String effect)
    {
        for (InfectionRules.MobEffectRef ref : effects)
            if (ref.effect().equals(effect)) return true;
        return false;
    }
}
