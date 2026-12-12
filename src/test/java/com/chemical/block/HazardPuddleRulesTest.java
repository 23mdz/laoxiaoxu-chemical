package com.chemical.block;

import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.SafetyRegistry;
import com.chemical.container.IChemicalContainer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.4-P3.7 pure-JUnit contract of {@link HazardPuddleRules}: puddle type and
 * level selection, monotonic armour damage, tiered block burn-through, poison
 * duration scaling and the mass-conserving acid + base neutralization.
 *
 * <p>No Minecraft bootstrap: the rules class uses the classpath hazard/flags
 * tables exactly like {@code HazardSelfTest}.</p>
 */
class HazardPuddleRulesTest
{
    @BeforeEach
    void resetHazardPolicyAndTable()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            SafetyRegistry.setHazardPolicy(dimension.key(), true, HazardRegistry.MAX_LEVEL);
        HazardRegistry.reload();
    }

    @AfterEach
    void restoreHazardPolicy()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            SafetyRegistry.setHazardPolicy(dimension.key(), true, HazardRegistry.MAX_LEVEL);
    }

    // -------------------------------------------------------- puddle choice ----

    @Test
    void acidCorrosiveLevelChoosesAnAcidPuddle()
    {
        HazardPuddleRules.PuddleSpec hydrochloric =
                HazardPuddleRules.select(Map.of("hydrochloric_acid", 10.0));
        assertEquals(HazardPuddleRules.PuddleType.ACID, hydrochloric.type());
        assertEquals(4, hydrochloric.level());
        assertEquals("hydrochloric_acid", hydrochloric.substanceId());

        HazardPuddleRules.PuddleSpec sulfuric =
                HazardPuddleRules.select(Map.of("sulfuric_acid", 10.0));
        assertEquals(HazardPuddleRules.PuddleType.ACID, sulfuric.type());
        assertEquals(5, sulfuric.level());
    }

    @Test
    void flammableAndToxicDimensionsWinWhenTheyAreTheHighestHazard()
    {
        HazardPuddleRules.PuddleSpec ethanol = HazardPuddleRules.select(Map.of("ethanol", 10.0));
        assertEquals(HazardPuddleRules.PuddleType.FLAMMABLE, ethanol.type());
        assertEquals(3, ethanol.level());

        // benzene: flammable 3 but toxic 4, so the toxic level wins
        HazardPuddleRules.PuddleSpec benzene = HazardPuddleRules.select(Map.of("benzene", 10.0));
        assertEquals(HazardPuddleRules.PuddleType.TOXIC, benzene.type());
        assertEquals(4, benzene.level());
    }

    @Test
    void inertOrEmptyContentsLeaveNoPuddleAndTheDominantMassWins()
    {
        assertFalse(HazardPuddleRules.select(Map.of()).isPresent());
        assertFalse(HazardPuddleRules.select(null).isPresent());
        assertFalse(HazardPuddleRules.select(Map.of("water", 100.0)).isPresent());
        assertFalse(HazardPuddleRules.selectForSubstance("water").isPresent());
        assertFalse(HazardPuddleRules.selectForSubstance(null).isPresent());

        // the dominant component is still the acid even when water is present
        HazardPuddleRules.PuddleSpec mixed = HazardPuddleRules.select(
                new LinkedHashMap<>(Map.of("water", 5.0, "sulfuric_acid", 100.0)));
        assertEquals(HazardPuddleRules.PuddleType.ACID, mixed.type());
        assertEquals(5, mixed.level());

        // water dominates this time, so the spill is inert
        assertFalse(HazardPuddleRules.select(
                new LinkedHashMap<>(Map.of("water", 100.0, "sulfuric_acid", 5.0))).isPresent());
    }

    @Test
    void serverCapIsAppliedToTheSelectedLevel()
    {
        SafetyRegistry.setHazardPolicy("corrosive", true, 2);
        HazardPuddleRules.PuddleSpec capped =
                HazardPuddleRules.select(Map.of("sulfuric_acid", 10.0));
        assertEquals(HazardPuddleRules.PuddleType.ACID, capped.type());
        assertEquals(2, capped.level());
        // the annotated data is untouched by the policy
        assertEquals(5, HazardRegistry.rawLevel("sulfuric_acid", HazardRegistry.Dimension.CORROSIVE));
    }

    // ------------------------------------------------------- damage / effects ----

    @Test
    void armourDamageIsMonotonicWithTheAcidLevel()
    {
        int previous = -1;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            int damage = HazardPuddleRules.armorDamagePerHit(level);
            assertTrue(damage >= previous, "armour damage dropped at level " + level);
            assertTrue(damage >= 0);
            previous = damage;
        }
        assertEquals(0, HazardPuddleRules.armorDamagePerHit(1));
        assertEquals(1, HazardPuddleRules.armorDamagePerHit(2));
        assertEquals(3, HazardPuddleRules.armorDamagePerHit(3));
        assertEquals(6, HazardPuddleRules.armorDamagePerHit(4));
        assertEquals(12, HazardPuddleRules.armorDamagePerHit(5));
        assertEquals(12, HazardPuddleRules.armorDamagePerHit(99), "clamped to level 5");
        assertEquals(HazardPuddleRules.armorDamagePerHit(1), HazardPuddleRules.armorDamagePerHit(0),
                "level 0 clamps to level 1");
    }

    @Test
    void contactDamageGrowsWithTheAcidLevel()
    {
        double previous = 0.0;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            double damage = HazardPuddleRules.acidContactDamage(level);
            assertTrue(damage > previous, "acid contact damage must grow at level " + level);
            previous = damage;
        }
        assertEquals(0.5, HazardPuddleRules.acidContactDamage(1), 1.0e-9);
        assertEquals(3.0, HazardPuddleRules.acidContactDamage(5), 1.0e-9);
    }

    @Test
    void poisonDurationIsGradedByToxicLevel()
    {
        int previous = 0;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            int ticks = HazardPuddleRules.poisonDurationTicks(level);
            assertTrue(ticks > previous, "poison duration must grow at level " + level);
            previous = ticks;
        }
        assertEquals(80, HazardPuddleRules.poisonDurationTicks(1));
        assertEquals(300, HazardPuddleRules.poisonDurationTicks(5));
        // amplifier is tiered, never negative and capped at II
        assertEquals(0, HazardPuddleRules.poisonAmplifier(1));
        assertEquals(1, HazardPuddleRules.poisonAmplifier(3));
        assertEquals(2, HazardPuddleRules.poisonAmplifier(5));
        assertEquals(2, HazardPuddleRules.poisonAmplifier(99));
    }

    @Test
    void onlyLevelThreeAndAboveBurnBlocksAndOnlyLevelFiveEatsMetal()
    {
        assertFalse(HazardPuddleRules.canCorrodeBlock(2, 1.0f, false));
        assertTrue(HazardPuddleRules.canCorrodeBlock(3, 1.5f, false));
        assertFalse(HazardPuddleRules.canCorrodeBlock(3, 1.5f, true), "metal waits for level 5");
        assertTrue(HazardPuddleRules.canCorrodeBlock(4, 3.0f, false));
        assertFalse(HazardPuddleRules.canCorrodeBlock(4, 4.0f, false));
        assertTrue(HazardPuddleRules.canCorrodeBlock(5, 4.0f, true));
        assertFalse(HazardPuddleRules.canCorrodeBlock(5, -1.0f, false), "indestructible blocks survive");
        assertTrue(HazardPuddleRules.canCorrodeBlock(5, 2.0f, false), "level 5 eats soft blocks");
        assertTrue(HazardPuddleRules.destructionChance(3) > 0.0);
        assertTrue(HazardPuddleRules.destructionChance(5) > HazardPuddleRules.destructionChance(3));
        assertEquals(0.0, HazardPuddleRules.destructionChance(2));
    }

    @Test
    void levelHelpersClampAndExposeTheRepresentativeAcid()
    {
        assertEquals(1, HazardPuddleRules.clampLevel(0));
        assertEquals(1, HazardPuddleRules.clampLevel(-5));
        assertEquals(5, HazardPuddleRules.clampLevel(99));
        assertEquals("hydrochloric_acid", HazardPuddleRules.representativeAcid(4));
        assertEquals("sulfuric_acid", HazardPuddleRules.representativeAcid(5));
        assertEquals(100.0, HazardPuddleRules.acidMassForLevel(1), 1.0e-9);
        assertEquals(500.0, HazardPuddleRules.acidMassForLevel(5), 1.0e-9);
        assertTrue(HazardPuddleRules.explodesWhenIgnited(4));
        assertFalse(HazardPuddleRules.explodesWhenIgnited(3));
    }

    // ------------------------------------------------------- neutralization ----

    @Test
    void neutralizationConservesMassForHydrochloricAcidAndSodiumHydroxide()
    {
        HazardPuddleRules.Neutralization reaction = HazardPuddleRules.neutralize(
                "hydrochloric_acid", 36.5, "sodium_hydroxide", 40.0);

        assertTrue(reaction.reacted());
        assertTrue(reaction.acidFullyConsumed());
        assertEquals(0.0, reaction.acidLeft(), 1.0e-9);
        assertEquals(0.0, reaction.baseLeft(), 1.0e-9);
        assertEquals(36.5, reaction.acidConsumed(), 1.0e-9);
        assertEquals(40.0, reaction.baseConsumed(), 1.0e-9);
        assertEquals(76.5, reaction.consumedMass(), 1.0e-9);

        assertEquals(76.5, reaction.productMass(), 1.0e-9, "products must conserve the consumed mass");
        assertEquals(58.5, reaction.products().get("sodium_chloride"), 1.0e-9);
        assertEquals(18.0, reaction.products().get("water"), 1.0e-9);
    }

    @Test
    void sulfuricAcidNeutralizesTwoHydroxidesAndStaysMassBalanced()
    {
        HazardPuddleRules.Neutralization reaction = HazardPuddleRules.neutralize(
                "sulfuric_acid", 98.0, "sodium_hydroxide", 80.0);

        assertTrue(reaction.acidFullyConsumed());
        assertEquals(178.0, reaction.consumedMass(), 1.0e-9);
        assertEquals(178.0, reaction.productMass(), 1.0e-9);
        assertEquals(142.0, reaction.products().get("sodium_sulfate"), 1.0e-9);
        assertEquals(36.0, reaction.products().get("water"), 1.0e-9);
    }

    @Test
    void theScarceReagentLimitsTheReactionAndLeavesTheExcess()
    {
        HazardPuddleRules.Neutralization acidExcess = HazardPuddleRules.neutralize(
                "hydrochloric_acid", 100.0, "sodium_hydroxide", 20.0);
        assertTrue(acidExcess.reacted());
        assertFalse(acidExcess.acidFullyConsumed());
        assertEquals(20.0, acidExcess.baseConsumed(), 1.0e-9);
        assertEquals(18.25, acidExcess.acidConsumed(), 1.0e-9);
        assertEquals(81.75, acidExcess.acidLeft(), 1.0e-9);
        assertEquals(38.25, acidExcess.consumedMass(), 1.0e-9);
        assertEquals(38.25, acidExcess.productMass(), 1.0e-9);

        HazardPuddleRules.Neutralization baseExcess = HazardPuddleRules.neutralize(
                "hydrochloric_acid", 36.5, "sodium_hydroxide", 80.0);
        assertTrue(baseExcess.reacted());
        assertTrue(baseExcess.acidFullyConsumed());
        assertEquals(40.0, baseExcess.baseConsumed(), 1.0e-9);
        assertEquals(40.0, baseExcess.baseLeft(), 1.0e-9);
        assertEquals(76.5, baseExcess.productMass(), 1.0e-9);
    }

    @Test
    void additionalBasePairsAlsoConserveMass()
    {
        HazardPuddleRules.Neutralization calcium = HazardPuddleRules.neutralize(
                "hydrochloric_acid", 73.0, "calcium_hydroxide", 74.0);
        assertTrue(calcium.acidFullyConsumed());
        assertEquals(147.0, calcium.productMass(), 1.0e-9);
        assertEquals(111.0, calcium.products().get("calcium_chloride"), 1.0e-9);
        assertEquals(36.0, calcium.products().get("water"), 1.0e-9);

        HazardPuddleRules.Neutralization ammonia = HazardPuddleRules.neutralize(
                "hydrochloric_acid", 36.5, "ammonia", 17.0);
        assertTrue(ammonia.acidFullyConsumed());
        assertEquals(53.5, ammonia.productMass(), 1.0e-9);
        assertEquals(53.5, ammonia.products().get("ammonium_chloride"), 1.0e-9);
    }

    @Test
    void unsupportedOrDegeneratePairsAreInert()
    {
        HazardPuddleRules.Neutralization unsupported = HazardPuddleRules.neutralize(
                "sulfuric_acid", 98.0, "calcium_hydroxide", 74.0);
        assertFalse(unsupported.reacted());
        assertEquals(0.0, unsupported.productMass(), 1.0e-9);
        assertEquals(98.0, unsupported.acidLeft(), 1.0e-9);
        assertEquals(74.0, unsupported.baseLeft(), 1.0e-9);
        assertFalse(HazardPuddleRules.canNeutralize("sulfuric_acid", "calcium_hydroxide"));
        assertTrue(HazardPuddleRules.canNeutralize("hydrochloric_acid", "sodium_hydroxide"));

        assertFalse(HazardPuddleRules.neutralize(null, 10.0, "sodium_hydroxide", 10.0).reacted());
        assertFalse(HazardPuddleRules.neutralize("hydrochloric_acid", 0.0, "sodium_hydroxide", 10.0).reacted());
        assertFalse(HazardPuddleRules.neutralize("hydrochloric_acid", 10.0, null, 10.0).reacted());
    }

    // ---------------------------------------------------------- base detection ----

    @Test
    void baseFlagsAndAqueousPhSelectANeutralizer()
    {
        assertTrue(HazardPuddleRules.isBaseSubstance("sodium_hydroxide"));
        assertTrue(HazardPuddleRules.isBaseSubstance("calcium_hydroxide"));
        assertTrue(HazardPuddleRules.isBaseSubstance("ammonia"));
        assertFalse(HazardPuddleRules.isBaseSubstance("hydrochloric_acid"));
        assertFalse(HazardPuddleRules.isBaseSubstance("water"));
        assertFalse(HazardPuddleRules.isBaseSubstance(null));

        assertTrue(HazardPuddleRules.isBasic(containerOf("sodium_hydroxide", 40.0)));
        assertFalse(HazardPuddleRules.isBasic(containerOf("water", 100.0)));
        assertFalse(HazardPuddleRules.isBasic(null));
    }

    @Test
    void baseCandidatesAreOrderedByMassAndSkipAcids()
    {
        FakeContainer container = new FakeContainer(1000);
        container.contents.put("hydrochloric_acid", 100.0);
        container.contents.put("sodium_hydroxide", 20.0);
        container.contents.put("calcium_hydroxide", 40.0);

        assertEquals(java.util.List.of("calcium_hydroxide", "sodium_hydroxide"),
                HazardPuddleRules.baseCandidates(container));
        assertEquals(java.util.List.of(), HazardPuddleRules.baseCandidates(containerOf("water", 100.0)));
    }

    private static FakeContainer containerOf(String substanceId, double grams)
    {
        FakeContainer container = new FakeContainer(1000);
        container.contents.put(substanceId, grams);
        return container;
    }

    /** Minimal pure container for the base/pH check (no Minecraft NBT involved). */
    private static final class FakeContainer implements IChemicalContainer
    {
        private final Map<String, Double> contents = new LinkedHashMap<>();
        private final int capacity;
        private double temperature = 20.0;
        private boolean sealed;

        FakeContainer(int capacity)
        {
            this.capacity = capacity;
        }

        @Override
        public int getCapacity()
        {
            return capacity;
        }

        @Override
        public void setCapacity(int capacity)
        {
        }

        @Override
        public Map<String, Double> getContents()
        {
            return contents;
        }

        @Override
        public double insert(String substanceId, double grams)
        {
            contents.merge(substanceId, grams, Double::sum);
            return 0.0;
        }

        @Override
        public double extract(String substanceId, double grams)
        {
            double present = contents.getOrDefault(substanceId, 0.0);
            double taken = Math.min(present, grams);
            if (taken >= present) contents.remove(substanceId);
            else contents.put(substanceId, present - taken);
            return taken;
        }

        @Override
        public double getMass(String substanceId)
        {
            return contents.getOrDefault(substanceId, 0.0);
        }

        @Override
        public double getVolume(String substanceId)
        {
            return getMass(substanceId);
        }

        @Override
        public double getTotalVolume()
        {
            double total = 0.0;
            for (double mass : contents.values()) total += mass;
            return total;
        }

        @Override
        public void clear()
        {
            contents.clear();
        }

        @Override
        public double getTemperature()
        {
            return temperature;
        }

        @Override
        public void setTemperature(double celsius)
        {
            this.temperature = celsius;
        }

        @Override
        public boolean isSealed()
        {
            return sealed;
        }

        @Override
        public void setSealed(boolean sealed)
        {
            this.sealed = sealed;
        }
    }
}
