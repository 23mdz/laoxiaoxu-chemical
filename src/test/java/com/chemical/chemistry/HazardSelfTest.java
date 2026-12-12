package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.debug.StubHost;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.1/P3.2/P3.3: the pure-JUnit contract of {@link HazardRegistry} and the
 * per-dimension hazard policy in {@link SafetyRegistry}. No Minecraft
 * bootstrap is needed: the table is read from the classpath resources.
 *
 * <p>P3.8/P3.9/P3.11 extend the suite with the gas-inhalation rules
 * ({@link GasHazards}), the activated-carbon adsorption rule, the product
 * hazard trigger and the pre-accident warning, including a reaction-registry
 * case that proves the chlorine accident comes from the engine's actual
 * products instead of a hard-coded substance id.</p>
 */
class HazardSelfTest
{
    private static final String TEST_WHERE = "hazard-self-test";

    /** First-stage bleach + acid reaction: hypochlorite + HCl -> Cl2. */
    private static final String CHLORINE_CHAIN_JSON = """
            {
              "id": "p38_bleach_acid_chlorine",
              "name_en": "Bleach + acid accident",
              "name_zh": "漂白液 + 酸事故",
              "vessel_flags": ["REACTOR", "MIXES"],
              "min_temperature": 15,
              "max_temperature": 80,
              "inputs": [
                {"id": "sodium_hypochlorite", "grams": 74.44},
                {"id": "hydrochloric_acid", "grams": 72.92}
              ],
              "outputs": [
                {"id": "chlorine", "grams": 70.9},
                {"id": "sodium_chloride", "grams": 58.44},
                {"id": "water", "grams": 18.02}
              ],
              "kinetics": {
                "rate_constant_per_s": 0.002,
                "activation_energy_kj_per_mol": 15,
                "orders": {"sodium_hypochlorite": 1, "hydrochloric_acid": 1},
                "solver": "ode"
              },
              "enthalpy_kj_per_mol": -30.0
            }
            """;

    /**
     * Balanced twin with a corrosive input but inert products: the engine must
     * not fire an accident, so the trigger cannot come from the inputs or a
     * reserved id.
     */
    private static final String INERT_CHAIN_JSON = """
            {
              "id": "p38_bleach_acid_inert",
              "name_en": "Corrosive input, inert products",
              "name_zh": "腐蚀性原料, 惰性产物",
              "vessel_flags": ["REACTOR", "MIXES"],
              "min_temperature": 15,
              "max_temperature": 80,
              "inputs": [
                {"id": "sodium_hydroxide", "grams": 40.0},
                {"id": "hydrochloric_acid", "grams": 36.46}
              ],
              "outputs": [
                {"id": "sodium_chloride", "grams": 58.44},
                {"id": "water", "grams": 18.02}
              ],
              "kinetics": {
                "rate_constant_per_s": 0.002,
                "activation_energy_kj_per_mol": 15,
                "orders": {"sodium_hydroxide": 1, "hydrochloric_acid": 1},
                "solver": "ode"
              },
              "enthalpy_kj_per_mol": -30.0
            }
            """;

    private final java.util.List<String> registeredReactions = new java.util.ArrayList<>();
    private final java.util.List<String> registeredSubstances = new java.util.ArrayList<>();

    @BeforeEach
    void resetTableAndPolicy()
    {
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            SafetyRegistry.setHazardPolicy(dimension.key(), true, HazardRegistry.MAX_LEVEL);
        HazardRegistry.reload();
    }

    @AfterEach
    void unregisterFixtures()
    {
        for (String id : registeredReactions) ReactionRegistry.remove(id);
        registeredReactions.clear();
        for (String id : registeredSubstances) SubstanceManager.remove(id);
        registeredSubstances.clear();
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

    // ------------------------------------------------ P3.8 gas inhalation ----

    @Test
    void everyToxicLevelChangesTheInhalationOutcome()
    {
        int previousRadius = 0;
        int previousDuration = 0;
        int previousAmplifier = 0;
        for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
        {
            int radius = GasHazards.inhalationRadiusBlocks(level);
            int duration = GasHazards.poisonDurationTicks(level);
            int amplifier = GasHazards.poisonAmplifier(level);
            assertTrue(radius > previousRadius, "level " + level + " must widen the cloud");
            assertTrue(duration > previousDuration, "level " + level + " must lengthen the poison");
            assertTrue(amplifier >= previousAmplifier, "level " + level + " must not weaken the poison");
            assertTrue(amplifier <= 2, "amplifier stays inside the vanilla poison range");
            previousRadius = radius;
            previousDuration = duration;
            previousAmplifier = amplifier;
        }
        // Every dimension exposes a defined curve for every level (P3.12 scope).
        for (HazardRegistry.Dimension dimension : HazardRegistry.Dimension.values())
            for (int level = 1; level <= HazardRegistry.MAX_LEVEL; level++)
            {
                HazardRegistry.Effect effect = HazardRegistry.effect(dimension, level);
                assertFalse(effect.isNone(), dimension + " level " + level + " must be defined");
                assertTrue(effect.damageHp() > 0.0, dimension + " level " + level + " must hurt");
            }

        GasHazards.Inhalation chlorine = GasHazards.inhalation("chlorine", false);
        assertEquals(5, chlorine.level());
        assertEquals(6, chlorine.radiusBlocks());
        assertEquals(300, chlorine.durationTicks());
        assertEquals(2, chlorine.amplifier());
        assertEquals(4.0, chlorine.damageHp(), 1e-9);
        assertFalse(chlorine.adsorbed());
    }

    @Test
    void activatedCarbonHalvesTheDurationAndDropsOneToxicLevel()
    {
        GasHazards.Inhalation base = GasHazards.inhalation("chlorine", false);
        GasHazards.Inhalation carbon = GasHazards.inhalation("chlorine", true);
        assertEquals(4, carbon.level(), "carbon removes one toxic level");
        assertEquals(base.durationTicks() / 2, carbon.durationTicks(),
                "carbon halves the poison duration");
        assertEquals(150, carbon.durationTicks());
        assertEquals(1, carbon.amplifier(), "level 4 poison is one amplifier weaker than level 5");
        assertEquals(5, carbon.radiusBlocks(), "the level 4 cloud is smaller");
        assertTrue(carbon.adsorbed());
        assertTrue(base.isToxic() && carbon.isToxic());

        // At level 1 the carbon fully adsorbs the poison.
        GasHazards.Inhalation adsorbed = GasHazards.inhalation("potassium_nitrate", true);
        assertEquals(0, adsorbed.level());
        assertEquals(0, adsorbed.durationTicks());
        assertFalse(adsorbed.isToxic());

        assertTrue(GasHazards.isAdsorbent("charcoal"));
        assertTrue(GasHazards.isAdsorbent("activated_carbon"));
        assertTrue(GasHazards.isAdsorbent("minecraft:charcoal"));
        assertFalse(GasHazards.isAdsorbent("coal"));
        assertFalse(GasHazards.isAdsorbent(""));
        assertFalse(GasHazards.isAdsorbent(null));
    }

    // ------------------------------------------ P3.9 interaction accident ----

    @Test
    void everyProductHazardDimensionTriggers()
    {
        List<GasHazards.Accident> chlorine = GasHazards.accidents(Map.of("chlorine", 10.0));
        assertEquals(2, chlorine.size(), "chlorine is both toxic and corrosive");
        assertEquals(HazardRegistry.Dimension.TOXIC, chlorine.get(0).dimension());
        assertEquals(5, chlorine.get(0).level());
        assertTrue(chlorine.stream().anyMatch(
                a -> a.dimension() == HazardRegistry.Dimension.CORROSIVE && a.level() == 3));

        assertTrue(GasHazards.accidents(Map.of("hydrogen", 1.0)).stream()
                .anyMatch(a -> a.dimension() == HazardRegistry.Dimension.FLAMMABLE && a.level() == 5));
        assertTrue(GasHazards.accidents(Map.of("sulfuric_acid", 1.0)).stream()
                .anyMatch(a -> a.dimension() == HazardRegistry.Dimension.CORROSIVE && a.level() == 5));
        assertTrue(GasHazards.accidents(Map.of("water", 1.0)).isEmpty());
        assertTrue(GasHazards.accidents(Map.of()).isEmpty());
        assertTrue(GasHazards.carriesAccidentHazard("chlorine"));
        assertFalse(GasHazards.carriesAccidentHazard("water"));
    }

    @Test
    void chlorineChainFiresFromTheEngineProductsInsteadOfAReservedId()
    {
        registerGasChainSubstances();
        Reaction chlorineReaction = registerReaction(CHLORINE_CHAIN_JSON);
        SimpleChemicalContainer container = bleachVessel();
        ReactionEngine engine = new ReactionEngine(
                new StubHost(container, Set.of("REACTOR", "MIXES")));
        run(engine, 3);
        Map<String, Double> products = engine.getLastAccidentProducts();
        String produced = chlorineReaction.outputs().stream()
                .map(Reaction.Amount::id)
                .filter(id -> HazardRegistry.level(id, HazardRegistry.Dimension.TOXIC) > 0)
                .findFirst().orElseThrow();
        assertTrue(products.containsKey(produced),
                "the engine must report the hazardous product " + produced + ", got " + products
                        + " (active=" + engine.getActiveReaction()
                        + ", rates=" + engine.getLastOdeRatesMolPerTick()
                        + ", contents=" + container.getContents()
                        + ", T=" + container.getTemperature() + ")");
        assertTrue(products.get(produced) > 0.0, "the reported product must have a positive mass");
        assertFalse(products.containsKey("hydrochloric_acid"),
                "inputs must not be reported as products");
        assertEquals(5, HazardRegistry.level(produced, HazardRegistry.Dimension.TOXIC));
        assertEquals(HazardRegistry.Dimension.TOXIC,
                GasHazards.accidents(products).get(0).dimension());

        // The twin reaction has a corrosive input but inert products; nothing
        // may fire, so the trigger is product-driven.
        ReactionRegistry.remove(chlorineReaction.id());
        Reaction inertReaction = registerReaction(INERT_CHAIN_JSON);
        SimpleChemicalContainer inertContainer = inertVessel();
        ReactionEngine inertEngine = new ReactionEngine(
                new StubHost(inertContainer, Set.of("REACTOR", "MIXES")));
        run(inertEngine, 3);
        assertEquals(2, inertReaction.outputs().size());
        assertTrue(inertEngine.getLastAccidentProducts().isEmpty(),
                "inert products must not trigger an accident, got "
                        + inertEngine.getLastAccidentProducts());
    }

    @Test
    void shippedBleachAcidDataProducesChlorineThroughTheRegistry()
    {
        registerGasChainSubstances();
        Reaction shipped = registerShippedReaction("bleach_acid.json");
        assertEquals("bleach_acid_chlorine", shipped.id());
        assertTrue(ReactionRegistry.get("bleach_acid_chlorine").isPresent(),
                "the shipped bleach + acid reaction must be published in ReactionRegistry");
        assertTrue(shipped.outputs().stream().anyMatch(output -> "chlorine".equals(output.id())),
                "the shipped reaction must declare chlorine as a product: " + shipped.outputs());
        assertEquals(5, HazardRegistry.level("chlorine", HazardRegistry.Dimension.TOXIC),
                "chlorine must carry the level-5 TOXIC hazard");

        SimpleChemicalContainer container = bleachVessel();
        ReactionEngine engine = new ReactionEngine(new StubHost(container, Set.of("REACTOR")));
        // One tick: the data's k0 drives the batch to completion quickly, and the
        // accident ledger only holds the last ODE step's net products.
        run(engine, 1);
        Map<String, Double> products = engine.getLastAccidentProducts();
        assertTrue(products.containsKey("chlorine"),
                "the engine must actually produce chlorine from the shipped data, got " + products
                        + " (active=" + engine.getActiveReaction()
                        + ", rates=" + engine.getLastOdeRatesMolPerTick()
                        + ", contents=" + container.getContents()
                        + ", T=" + container.getTemperature() + ")");
        assertTrue(container.getContents().containsKey("chlorine"),
                "the vessel must actually contain the chlorine product, got " + container.getContents());
        assertTrue(products.get("chlorine") > 0.0, "the produced chlorine must have a positive mass");
        assertTrue(GasHazards.accidents(products).stream().anyMatch(accident ->
                        accident.dimension() == HazardRegistry.Dimension.TOXIC && accident.level() == 5),
                "the accident must report level-5 toxic chlorine, got " + GasHazards.accidents(products));
    }

    @Test
    void warningFiresOneSecondBeforeAnAccident()
    {
        assertEquals(20, GasHazards.WARNING_TICKS, "the warning lasts one second");
        assertTrue(GasHazards.warningRequired(279.0, 300.0, Map.of()),
                "a sealed vessel at 90 % of the limit warns");
        assertFalse(GasHazards.warningRequired(100.0, 300.0, Map.of()));
        assertTrue(GasHazards.warningRequired(0.0, 300.0, Map.of("chlorine", 70.9)),
                "an imminent toxic product warns");
        assertTrue(GasHazards.warningRequired(0.0, 300.0, Map.of("hydrogen", 2.0)),
                "an imminent flammable product warns");
        assertTrue(GasHazards.warningRequired(0.0, 300.0, Map.of("sulfuric_acid", 98.0)),
                "an imminent corrosive product warns");
        assertFalse(GasHazards.warningRequired(0.0, 300.0, Map.of("water", 18.0)),
                "inert products do not warn");
    }

    // ----------------------------------------------------------- fixtures ----

    private static SimpleChemicalContainer bleachVessel()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert("sodium_hypochlorite", 74.44);
        container.insert("hydrochloric_acid", 72.92);
        container.setTemperature(25.0);
        return container;
    }

    private static SimpleChemicalContainer inertVessel()
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert("sodium_hydroxide", 40.0);
        container.insert("hydrochloric_acid", 36.46);
        container.setTemperature(25.0);
        return container;
    }

    private static void run(ReactionEngine engine, int ticks)
    {
        for (int i = 0; i < ticks; i++) engine.tick();
    }

    private void registerGasChainSubstances()
    {
        registerSubstance("sodium_hypochlorite", "NaClO", SubstanceState.LIQUID, 1.11, 74.44);
        registerSubstance("hydrochloric_acid", "HCl", SubstanceState.LIQUID, 1.18, 36.46);
        registerSubstance("chlorine", "Cl2", SubstanceState.GAS, 0.00321, 70.9);
        registerSubstance("sodium_chloride", "NaCl", SubstanceState.SOLID, 2.16, 58.44);
        registerSubstance("sodium_hydroxide", "NaOH", SubstanceState.LIQUID, 2.13, 40.0);
        registerSubstance("water", "H2O", SubstanceState.LIQUID, 1.0, 18.02);
    }

    private void registerSubstance(String id, String formula, SubstanceState state,
                                   double density, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, state,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, Set.of()));
        registeredSubstances.add(id);
    }

    private Reaction registerReaction(String json)
    {
        Reaction reaction = ReactionRegistry.parse(JsonParser.parseString(json).getAsJsonObject());
        assertNotNull(reaction, "fixture must parse: " + json);
        ReactionRegistry.register(reaction);
        registeredReactions.add(reaction.id());
        return reaction;
    }

    /** Loads and registers one reaction from the shipped {@code data/chemical} resources. */
    private Reaction registerShippedReaction(String fileName)
    {
        String path = "/data/chemical/reactions/" + fileName;
        try (java.io.InputStream in = HazardSelfTest.class.getResourceAsStream(path))
        {
            assertNotNull(in, "shipped reaction data must be on the test classpath: " + path);
            var root = JsonParser.parseReader(new java.io.InputStreamReader(
                    in, java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
            Reaction reaction = ReactionRegistry.parse(
                    root.getAsJsonArray("reactions").get(0).getAsJsonObject());
            assertNotNull(reaction, "shipped reaction must parse: " + path);
            ReactionRegistry.register(reaction);
            registeredReactions.add(reaction.id());
            return reaction;
        }
        catch (java.io.IOException e)
        {
            throw new AssertionError("cannot read shipped reaction data: " + path, e);
        }
    }
}
