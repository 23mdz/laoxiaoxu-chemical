package com.chemical.reaction;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.AcidityRegistry;
import com.chemical.chemistry.PhCalculator;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.debug.StubHost;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.6-2 reaction channels, end to end through the registry, the batch engine
 * and the ODE adapter. No Minecraft level is needed: the engine runs on
 * {@link StubHost} + {@link SimpleChemicalContainer}.
 *
 * <p>Covered:</p>
 * <ul>
 *   <li>two channels of the same substrate with different Ea/orders produce a
 *       temperature-dependent distribution (no fixed ratio anywhere);</li>
 *   <li>channel condition screening: solvent ids, pH window, functional group
 *       tags, temperature window, catalyst activity/poisoning/regeneration and
 *       dominant phase;</li>
 *   <li>channel metrics (rate + cumulative product) exposed by the engine;</li>
 *   <li>an intermediate produced by one channel is a valid reactant of the next
 *       channel (same network, later ticks);</li>
 *   <li>the legacy single-channel reaction stays byte-for-byte compatible
 *       (registry parse, ODE path, no channel metrics);</li>
 *   <li>registry validation (conservation, duplicate ids, missing kinetics,
 *       mixed top-level stoichiometry) and channel species indexing;</li>
 *   <li>mass conservation and determinism of the multi-channel network.</li>
 * </ul>
 */
class ReactionChannelTest
{
    private static final Set<String> FLAGS = Set.of("REACTOR", "MIXES");
    private static final double MOLAR_MASS = 60.05;
    private static final double SUBSTRATE_MASS = 60.05;
    private static boolean substancesRegistered;

    /** Ids registered by each test, removed in {@link #cleanup()}. */
    private final List<String> reactionIds = new ArrayList<>();

    // ------------------------------------------------------------------ fixtures --

    @BeforeEach
    void registerFixtures()
    {
        if (substancesRegistered) return;
        substancesRegistered = true;
        register("p36_substrate", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
        register("p36_product_a", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
        register("p36_product_b", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
        register("p36_product_c", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
        register("p36_intermediate", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
        register("p36_inert", "C6H14", SubstanceState.LIQUID, 0.659, 86.18);
        register("p36_solvent_org", "C2H6O", SubstanceState.LIQUID, 0.789, 46.07);
        register("p36_catalyst", "H2SO4", SubstanceState.LIQUID, 1.84, 98.08);
        register("p36_poison", "S", SubstanceState.LIQUID, 2.07, 32.06);
        register("p36_regenerant", "H2", SubstanceState.LIQUID, 1.0, 2.016);
        register("p36_acid", "HCl", SubstanceState.LIQUID, 1.0, 36.46);
        register("p36_base", "NaOH", SubstanceState.LIQUID, 1.0, 40.0);
        register("p36_gas_substrate", "C2H4O2", SubstanceState.GAS, 1.0, MOLAR_MASS);
        if (SubstanceManager.get("water").isEmpty())
            register("water", "H2O", SubstanceState.LIQUID, 1.0, 18.02);
        AcidityRegistry.register(new AcidityRegistry.Entry("p36_acid", false, true, 0.0));
        AcidityRegistry.register(new AcidityRegistry.Entry("p36_base", true, true, 0.0));
        // a substrate with a declared functional group (P3 extras), used by the
        // functional-group channel condition
        if (SubstanceManager.get("p36_aromatic_substrate").isEmpty())
            SubstanceManager.register(new Substance("p36_aromatic_substrate", "C2H4O2",
                            "Aromatic substrate", "Aromatic substrate", SubstanceState.LIQUID,
                            0xFFFFFFFF, 1.0, MOLAR_MASS, -50.0, 200.0, Set.of()),
                    new SpeciesExtras(List.of("aromatic"), List.of(), List.of(), List.of()));
        if (SubstanceManager.get("p36_plain_substrate").isEmpty())
            register("p36_plain_substrate", "C2H4O2", SubstanceState.LIQUID, 1.0, MOLAR_MASS);
    }

    @AfterEach
    void cleanup()
    {
        for (String id : reactionIds) ReactionRegistry.remove(id);
        reactionIds.clear();
    }

    private static void register(String id, String formula, SubstanceState state,
                                 double density, double molarMass)
    {
        if (SubstanceManager.get(id).isPresent()) return;
        SubstanceManager.register(new Substance(id, formula, id, id, state,
                0xFFFFFFFF, density, molarMass, -100.0, 200.0, Set.of()));
    }

    private Reaction parseAndRegister(String json)
    {
        Reaction reaction = ReactionRegistry.parse(JsonParser.parseString(json).getAsJsonObject());
        assertNotNull(reaction, "fixture must parse: " + json);
        ReactionRegistry.register(reaction);
        reactionIds.add(reaction.id());
        return reaction;
    }

    private static SimpleChemicalContainer container(double temperatureC, int capacity,
                                                     String... idGrams)
    {
        SimpleChemicalContainer container = new SimpleChemicalContainer(capacity);
        for (int i = 0; i < idGrams.length; i += 2)
            container.insert(idGrams[i], Double.parseDouble(idGrams[i + 1]));
        container.setTemperature(temperatureC);
        return container;
    }

    /** Heater power exactly balancing the kernel's 1.5 W/K ambient loss at this temperature. */
    private static double holdingPower(double temperatureC)
    {
        return 1.5 * (temperatureC - 25.0);
    }

    private static ReactionEngine engine(SimpleChemicalContainer container, double temperatureC)
    {
        StubHost host = new StubHost(container, FLAGS)
                .withHeaterPower(holdingPower(temperatureC));
        return new ReactionEngine(host);
    }

    private static void run(ReactionEngine engine, int ticks)
    {
        for (int i = 0; i < ticks; i++) engine.tick();
    }

    private static double totalMass(SimpleChemicalContainer container)
    {
        double total = 0;
        for (double mass : container.getContents().values()) total += mass;
        return total;
    }

    private static List<String> channelIds(List<Reaction.Channel> channels)
    {
        return channels.stream().map(Reaction.Channel::id).collect(Collectors.toList());
    }

    // --------------------------------------------------------------- reaction JSON --

    /**
     * Two channels consuming the same substrate: a low-Ea first-order channel
     * and a high-Ea second-order channel. The parent reaction declares no
     * stoichiometry/kinetics of its own (channels replace them).
     */
    private static final String PARALLEL_JSON = """
            {
              "id": "p36_parallel",
              "name_en": "P36 Parallel Channels",
              "name_zh": "P36 双通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "low_ea",
                  "name_en": "Low Ea channel",
                  "name_zh": "低活化能通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"}
                },
                {
                  "id": "high_ea",
                  "name_en": "High Ea channel",
                  "name_zh": "高活化能通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 2e-4,
                    "activation_energy_kj_per_mol": 100,
                    "orders": {"p36_substrate": 2}, "solver": "ode"}
                }
              ]
            }
            """;

    private static final String SOLVENT_JSON = """
            {
              "id": "p36_solvent_channels",
              "name_en": "P36 Solvent Channels",
              "name_zh": "P36 溶剂通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "aqueous",
                  "name_en": "Aqueous medium",
                  "name_zh": "水相通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"solvents": ["water"]}
                },
                {
                  "id": "organic",
                  "name_en": "Organic medium",
                  "name_zh": "有机相通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"solvents": ["p36_solvent_org"]}
                }
              ]
            }
            """;

    private static final String PH_JSON = """
            {
              "id": "p36_ph_channels",
              "name_en": "P36 pH Channels",
              "name_zh": "P36 pH 通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "acid",
                  "name_en": "Acid channel",
                  "name_zh": "酸通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"ph_range": [0, 3]}
                },
                {
                  "id": "base",
                  "name_en": "Base channel",
                  "name_zh": "碱通道",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"ph_range": [10, 14]}
                }
              ]
            }
            """;

    private static final String GROUP_JSON = """
            {
              "id": "p36_group_channels",
              "name_en": "P36 Functional Group Channels",
              "name_zh": "P36 官能团通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "aromatic",
                  "name_en": "Aromatic channel",
                  "name_zh": "芳环通道",
                  "inputs": [{"id": "p36_aromatic_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_aromatic_substrate": 1}, "solver": "ode"},
                  "conditions": {"functional_groups": ["aromatic"]}
                },
                {
                  "id": "hydroxyl",
                  "name_en": "Hydroxyl channel",
                  "name_zh": "羟基通道",
                  "inputs": [{"id": "p36_aromatic_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_aromatic_substrate": 1}, "solver": "ode"},
                  "conditions": {"functional_groups": ["hydroxyl"]}
                }
              ]
            }
            """;

    private static final String PHASE_JSON = """
            {
              "id": "p36_phase_channels",
              "name_en": "P36 Phase Channels",
              "name_zh": "P36 相态通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "gas_phase",
                  "name_en": "Gas phase channel",
                  "inputs": [{"id": "p36_gas_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10,
                    "orders": {"p36_gas_substrate": 1}, "solver": "ode"},
                  "conditions": {"phase": "gas"}
                },
                {
                  "id": "liquid_phase",
                  "name_en": "Liquid phase channel",
                  "inputs": [{"id": "p36_gas_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10,
                    "orders": {"p36_gas_substrate": 1}, "solver": "ode"},
                  "conditions": {"phase": "liquid"}
                },
                {
                  "id": "aqueous_phase",
                  "name_en": "Aqueous phase channel",
                  "inputs": [{"id": "p36_gas_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_c", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.01,
                    "activation_energy_kj_per_mol": 10,
                    "orders": {"p36_gas_substrate": 1}, "solver": "ode"},
                  "conditions": {"phase": "aqueous"}
                }
              ]
            }
            """;

    private static final String CATALYST_JSON = """
            {
              "id": "p36_catalyst_channels",
              "name_en": "P36 Catalyst Channels",
              "name_zh": "P36 催化剂通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "clean",
                  "name_en": "Poison-sensitive channel",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"poison_ids": ["p36_poison"],
                                 "regeneration_ids": ["p36_regenerant"]}
                },
                {
                  "id": "resistant",
                  "name_en": "Poison-resistant channel",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"}
                },
                {
                  "id": "deactivatable",
                  "name_en": "Catalyst activity channel",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_c", "grams": 60.05}],
                  "catalysts": [{"id": "p36_catalyst", "grams": 1.0}],
                  "kinetics": {"rate_constant_per_s": 0.02,
                    "activation_energy_kj_per_mol": 20,
                    "orders": {"p36_substrate": 1}, "solver": "ode"},
                  "conditions": {"min_catalyst_activity": 0.5}
                }
              ]
            }
            """;

    private static final String INTERMEDIATE_JSON = """
            {
              "id": "p36_intermediate_channels",
              "name_en": "P36 Intermediate Channels",
              "name_zh": "P36 中间体通道",
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "channels": [
                {
                  "id": "first",
                  "name_en": "Substrate to intermediate",
                  "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                  "outputs": [{"id": "p36_intermediate", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.05,
                    "activation_energy_kj_per_mol": 0,
                    "orders": {"p36_substrate": 1}, "solver": "ode"}
                },
                {
                  "id": "second",
                  "name_en": "Intermediate to product",
                  "inputs": [{"id": "p36_intermediate", "grams": 60.05}],
                  "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                  "kinetics": {"rate_constant_per_s": 0.05,
                    "activation_energy_kj_per_mol": 0,
                    "orders": {"p36_intermediate": 1}, "solver": "ode"}
                }
              ]
            }
            """;

    private static final String LEGACY_JSON = """
            {
              "id": "p36_legacy",
              "name_en": "P36 Legacy Single Channel",
              "name_zh": "P36 旧单通道",
              "inputs": [{"id": "p36_substrate", "grams": 60.05}],
              "outputs": [{"id": "p36_product_a", "grams": 60.05}],
              "vessel_flags": ["REACTOR"],
              "min_temperature": 10,
              "max_temperature": 200,
              "kinetics": {"rate_constant_per_s": 0.02,
                "activation_energy_kj_per_mol": 20,
                "orders": {"p36_substrate": 1}, "solver": "ode"}
            }
            """;

    // ------------------------------------------------------------------ tests --

    @Test
    void twoChannelsOfTheSameSubstrateShiftDistributionWithTemperature()
    {
        Reaction reaction = parseAndRegister(PARALLEL_JSON);
        assertEquals(List.of("low_ea", "high_ea"), channelIds(reaction.channels()));
        assertTrue(reaction.inputs().isEmpty() && reaction.outputs().isEmpty(),
                "channel stoichiometry must replace the top-level one");
        assertNull(reaction.kinetics(), "channeled reactions carry kinetics per channel");

        SimpleChemicalContainer cold = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        SimpleChemicalContainer hot = container(120.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        run(engine(cold, 25.0), 400);
        run(engine(hot, 120.0), 400);

        double coldA = cold.getMass("p36_product_a");
        double coldB = cold.getMass("p36_product_b");
        double hotA = hot.getMass("p36_product_a");
        double hotB = hot.getMass("p36_product_b");
        System.out.println("[ReactionChannelTest] 25 C: A=" + coldA + " g, B=" + coldB
                + " g; 120 C: A=" + hotA + " g, B=" + hotB + " g");

        double coldFractionA = coldA / (coldA + coldB);
        double hotFractionA = hotA / (hotA + hotB);
        assertTrue(coldFractionA > 0.95,
                "at 25 C the low-Ea channel must dominate: fraction A=" + coldFractionA);
        assertTrue(hotFractionA < 0.5,
                "at 120 C the high-Ea channel must dominate: fraction A=" + hotFractionA);
        assertTrue(coldFractionA - hotFractionA > 0.5,
                "temperature must change the distribution by a wide margin");
        assertEquals(SUBSTRATE_MASS, totalMass(cold) - 2000.0, 1.0e-6,
                "the multi-channel network conserves mass (cold)");
        assertEquals(SUBSTRATE_MASS, totalMass(hot) - 2000.0, 1.0e-6,
                "the multi-channel network conserves mass (hot)");
    }

    @Test
    void channelMetricsExposeRateAndCumulativeProduct()
    {
        parseAndRegister(PARALLEL_JSON);
        SimpleChemicalContainer vessel = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        ReactionEngine engine = engine(vessel, 25.0);
        run(engine, 100);

        List<ReactionEngine.ChannelMetric> metrics = engine.channelMetrics();
        assertEquals(2, metrics.size(), "one metric entry per compiled channel");
        Map<String, ReactionEngine.ChannelMetric> byId = new LinkedHashMap<>();
        for (ReactionEngine.ChannelMetric metric : metrics) byId.put(metric.channelId(), metric);
        assertTrue(byId.containsKey("low_ea") && byId.containsKey("high_ea"));
        ReactionEngine.ChannelMetric low = byId.get("low_ea");
        assertEquals("p36_parallel", low.reactionId());
        assertEquals("Low Ea channel", low.nameEn());
        assertEquals("低活化能通道", low.nameZh());
        for (ReactionEngine.ChannelMetric metric : metrics)
        {
            assertTrue(Double.isFinite(metric.rateMolPerTick()));
            assertTrue(Double.isFinite(metric.cumulativeExtentMol()));
            assertTrue(Double.isFinite(metric.cumulativeProductGrams()));
            assertTrue(metric.cumulativeExtentMol() >= 0.0);
        }
        assertTrue(low.cumulativeExtentMol() > byId.get("high_ea").cumulativeExtentMol(),
                "the fast channel must have the larger cumulative extent");
        assertTrue(low.cumulativeProductsGrams().getOrDefault("p36_product_a", 0.0) > 0.0,
                "the per-product breakdown names the channel product");
        assertEquals(low.cumulativeProductGrams(),
                low.cumulativeProductsGrams().values().stream().mapToDouble(Double::doubleValue).sum(),
                1.0e-12, "the per-product breakdown sums to the channel product mass");
        double extent = low.cumulativeExtentMol() + byId.get("high_ea").cumulativeExtentMol();
        double consumed = (SUBSTRATE_MASS - vessel.getMass("p36_substrate")) / MOLAR_MASS;
        assertEquals(consumed, extent, Math.max(1.0e-9, consumed * 0.02),
                "channel extents account for the consumed substrate");
        double producedGrams = low.cumulativeProductGrams() + byId.get("high_ea").cumulativeProductGrams();
        assertEquals(SUBSTRATE_MASS - vessel.getMass("p36_substrate"), producedGrams,
                Math.max(1.0e-6, 0.02 * SUBSTRATE_MASS),
                "cumulative channel product mass matches the reacted mass");

        // the same numbers are reachable through the plain map API used by the panel
        Map<String, Double> rates = engine.getChannelRatesMolPerTick();
        assertTrue(rates.containsKey("p36_parallel#low_ea"));
        assertTrue(rates.containsKey("p36_parallel#high_ea"));
        Map<String, Double> cumulative = engine.getChannelCumulativeMol();
        assertEquals(extent, cumulative.get("p36_parallel#low_ea")
                + cumulative.get("p36_parallel#high_ea"), 1.0e-12);
    }

    @Test
    void solventConditionSwitchesTheActiveChannel()
    {
        Reaction reaction = parseAndRegister(SOLVENT_JSON);
        SimpleChemicalContainer aqueous = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "water", "500.0");
        SimpleChemicalContainer organic = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "p36_solvent_org", "500.0");
        SimpleChemicalContainer both = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "water", "250.0",
                "p36_solvent_org", "250.0");

        assertEquals(List.of("aqueous"), channelIds(
                OdeReactionAdapter.eligibleChannels(reaction, aqueous)));
        assertEquals(List.of("organic"), channelIds(
                OdeReactionAdapter.eligibleChannels(reaction, organic)));
        assertEquals(List.of("aqueous", "organic"), channelIds(
                OdeReactionAdapter.eligibleChannels(reaction, both)));

        run(engine(aqueous, 25.0), 300);
        run(engine(organic, 25.0), 300);
        run(engine(both, 25.0), 300);
        assertEquals(60.05, totalMass(aqueous) - 2500.0, 1.0e-6);
        assertTrue(aqueous.getMass("p36_product_a") > 1.0,
                "water must activate the aqueous channel");
        assertTrue(aqueous.getMass("p36_product_b") < 1.0e-9,
                "the organic channel must not run in pure water");
        assertTrue(organic.getMass("p36_product_b") > 1.0,
                "the organic solvent must activate the organic channel");
        assertTrue(organic.getMass("p36_product_a") < 1.0e-9,
                "the aqueous channel must not run in the organic medium");
        // both media present: both channels compile and compete by their rates
        double a = both.getMass("p36_product_a");
        double b = both.getMass("p36_product_b");
        assertTrue(a > 1.0 && b > 1.0, "both media must let both channels run: " + a + "/" + b);
        assertEquals(a, b, Math.max(0.5, 0.2 * Math.max(a, b)),
                "identical channel kinetics must give a near-equal split");
    }

    @Test
    void phConditionSelectsTheAcidOrBaseChannel()
    {
        Reaction reaction = parseAndRegister(PH_JSON);
        SimpleChemicalContainer acidic = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "water", "500.0",
                "p36_acid", "3.65");
        SimpleChemicalContainer basic = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "water", "500.0",
                "p36_base", "4.0");
        SimpleChemicalContainer neutral = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "water", "500.0");

        OptionalDouble acidPh = PhCalculator.estimate(acidic);
        OptionalDouble basePh = PhCalculator.estimate(basic);
        assertTrue(acidPh.isPresent() && acidPh.getAsDouble() < 3.0, "acid feed must be acidic");
        assertTrue(basePh.isPresent() && basePh.getAsDouble() > 10.0, "base feed must be basic");
        assertEquals(List.of("acid"), channelIds(OdeReactionAdapter.eligibleChannels(reaction, acidic)));
        assertEquals(List.of("base"), channelIds(OdeReactionAdapter.eligibleChannels(reaction, basic)));
        assertTrue(OdeReactionAdapter.eligibleChannels(reaction, neutral).isEmpty(),
                "a neutral solution is outside both pH windows");

        run(engine(acidic, 25.0), 200);
        run(engine(basic, 25.0), 200);
        run(engine(neutral, 25.0), 50);
        assertTrue(acidic.getMass("p36_product_a") > 1.0, "the acid channel must run");
        assertTrue(acidic.getMass("p36_product_b") < 1.0e-9, "the base channel is gated out");
        assertTrue(basic.getMass("p36_product_b") > 1.0, "the base channel must run");
        assertTrue(basic.getMass("p36_product_a") < 1.0e-9, "the acid channel is gated out");
        assertTrue(neutral.getMass("p36_product_a") < 1.0e-12
                && neutral.getMass("p36_product_b") < 1.0e-12,
                "no channel may run outside its pH window");
        assertEquals(60.05, totalMass(acidic) - 2503.65, 1.0e-6);
    }

    @Test
    void functionalGroupConditionRequiresADeclaredGroup()
    {
        Reaction reaction = parseAndRegister(GROUP_JSON);
        SimpleChemicalContainer aromatic = container(25.0, 4000, "p36_aromatic_substrate", "60.05");
        SimpleChemicalContainer plain = container(25.0, 4000, "p36_plain_substrate", "60.05");
        assertEquals(List.of("aromatic"),
                channelIds(OdeReactionAdapter.eligibleChannels(reaction, aromatic)));
        assertTrue(OdeReactionAdapter.eligibleChannels(reaction, plain).isEmpty(),
                "a channel requiring an aromatic substrate must not match a plain one");

        run(engine(aromatic, 25.0), 200);
        assertTrue(aromatic.getMass("p36_product_a") > 5.0,
                "the aromatic channel must run on the tagged substrate");
        assertTrue(aromatic.getMass("p36_product_b") < 1.0e-12,
                "the hydroxyl channel cannot run without the tag");
    }

    @Test
    void phaseConditionSelectsTheDominantPhaseChannel()
    {
        Reaction reaction = parseAndRegister(PHASE_JSON);
        SimpleChemicalContainer gas = container(25.0, 5000, "p36_gas_substrate", "3.2");
        SimpleChemicalContainer liquid = container(25.0, 10000,
                "p36_gas_substrate", "3.2", "p36_inert", "2000.0");
        SimpleChemicalContainer aqueous = container(25.0, 10000,
                "p36_gas_substrate", "3.2", "water", "2000.0");
        assertEquals(Reaction.ChannelConditions.Phase.GAS,
                OdeReactionAdapter.dominantPhase(gas));
        assertEquals(Reaction.ChannelConditions.Phase.LIQUID,
                OdeReactionAdapter.dominantPhase(liquid));
        assertEquals(Reaction.ChannelConditions.Phase.AQUEOUS,
                OdeReactionAdapter.dominantPhase(aqueous));
        assertEquals(List.of("gas_phase"),
                channelIds(OdeReactionAdapter.eligibleChannels(reaction, gas)));
        assertEquals(List.of("liquid_phase"),
                channelIds(OdeReactionAdapter.eligibleChannels(reaction, liquid)));
        assertEquals(List.of("aqueous_phase"),
                channelIds(OdeReactionAdapter.eligibleChannels(reaction, aqueous)));
    }

    @Test
    void catalystPoisoningAndRegenerationAreChannelLevel()
    {
        Reaction reaction = parseAndRegister(CATALYST_JSON);
        SimpleChemicalContainer poisoned = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0", "p36_poison", "1.0");
        // poison present, no regenerant: only the resistant channel qualifies
        assertEquals(List.of("resistant"),
                channelIds(OdeReactionAdapter.eligibleChannels(reaction, poisoned)));
        ReactionEngine engine = engine(poisoned, 25.0);
        run(engine, 100);
        assertTrue(poisoned.getMass("p36_product_b") > 0.5,
                "the resistant channel must run while the catalyst is poisoned");
        assertTrue(poisoned.getMass("p36_product_a") < 1.0e-12,
                "the poison-sensitive channel must stay blocked");

        // regeneration substance appears: the poisoned channel re-qualifies
        poisoned.insert("p36_regenerant", 1.0);
        assertTrue(channelIds(OdeReactionAdapter.eligibleChannels(reaction, poisoned))
                        .containsAll(List.of("clean", "resistant")),
                "regeneration must re-enable the poison-sensitive channel");
        double before = poisoned.getMass("p36_product_a");
        run(engine, 100);
        assertTrue(poisoned.getMass("p36_product_a") > before + 0.5,
                "the regenerated channel must produce after regeneration");

        // catalyst activity window: 0.6 g of a 1.0 g charge is enough, 0.2 g is not
        SimpleChemicalContainer active = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_catalyst", "0.6");
        SimpleChemicalContainer spent = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_catalyst", "0.2");
        assertTrue(channelIds(OdeReactionAdapter.eligibleChannels(reaction, active))
                .contains("deactivatable"));
        assertFalse(channelIds(OdeReactionAdapter.eligibleChannels(reaction, spent))
                .contains("deactivatable"));
    }

    @Test
    void intermediateFromOneChannelFeedsTheNextChannel()
    {
        Reaction reaction = parseAndRegister(INTERMEDIATE_JSON);
        assertTrue(ReactionRegistry.candidatesFor(Set.of("p36_intermediate")).contains(reaction),
                "a channel output must be a registry candidate key");
        SimpleChemicalContainer vessel = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        run(engine(vessel, 25.0), 400);
        double product = vessel.getMass("p36_product_b");
        System.out.println("[ReactionChannelTest] intermediate chain: substrate="
                + vessel.getMass("p36_substrate") + " g, intermediate="
                + vessel.getMass("p36_intermediate") + " g, product=" + product + " g");
        assertTrue(product > 20.0,
                "the second channel must consume the intermediate produced by the first: "
                        + product + " g");
        assertTrue(vessel.getMass("p36_substrate") < 1.0, "the first channel consumes the substrate");
        assertEquals(SUBSTRATE_MASS, totalMass(vessel) - 2000.0, 1.0e-6,
                "the two-channel network conserves mass");
    }

    @Test
    void legacySingleChannelReactionIsUnchanged()
    {
        Reaction reaction = parseAndRegister(LEGACY_JSON);
        assertFalse(reaction.hasChannels(), "a reaction without channels has no channel list");
        assertTrue(reaction.channels().isEmpty());
        assertTrue(OdeReactionAdapter.supports(reaction),
                "legacy ODE kinetics still make the reaction supported");
        SimpleChemicalContainer vessel = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        assertTrue(OdeReactionAdapter.eligibleChannels(reaction, vessel).isEmpty(),
                "the legacy single channel is not exposed as a reaction channel");
        ReactionEngine engine = engine(vessel, 25.0);
        run(engine, 300);
        assertTrue(vessel.getMass("p36_product_a") > 30.0, "the legacy ODE path still reacts");
        assertTrue(engine.getLastOdeRatesMolPerTick().containsKey("p36_legacy"),
                "the panel rates keep the reaction id key");
        assertTrue(engine.channelMetrics().isEmpty(),
                "a legacy reaction contributes no channel metrics");
        assertEquals(SUBSTRATE_MASS, totalMass(vessel) - 2000.0, 1.0e-6);

        // the pre-P3.6-2 programmatic constructor must stay source compatible
        Reaction programmatic = new Reaction("p36_programmatic", "n", "n", "none",
                List.of(new Reaction.Amount("p36_substrate", 60.05, 0.0, 1.0, "container")),
                List.of(), List.of("REACTOR"), 10.0, 200.0, false, false, false, 100,
                0.0, new Reaction.Kinetics(0.02, 20.0, false, 1.0,
                        Map.of("p36_substrate", 1), Reaction.Solver.ODE),
                null, List.of(new Reaction.Amount("p36_product_a", 60.05, 1.0, 1.0, "container")),
                0, List.of());
        assertFalse(programmatic.hasChannels());
        ReactionRegistry.register(programmatic);
        reactionIds.add(programmatic.id());
        assertTrue(OdeReactionAdapter.supports(programmatic));
    }

    @Test
    void registryRejectsInvalidChannelData()
    {
        // channel output does not balance the input mass/elements
        assertNull(parse("""
                {"id": "p36_bad_conservation",
                 "channels": [{"id": "c1",
                   "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                   "outputs": [{"id": "p36_product_a", "grams": 50.0}],
                   "kinetics": {"rate_constant_per_s": 0.01,
                     "activation_energy_kj_per_mol": 10,
                     "orders": {"p36_substrate": 1}, "solver": "ode"}}]}
                """), "a channel with an unbalanced output must be rejected");

        // duplicate channel ids
        assertNull(parse("""
                {"id": "p36_bad_duplicate",
                 "channels": [
                   {"id": "same",
                    "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                    "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                    "kinetics": {"rate_constant_per_s": 0.01,
                      "activation_energy_kj_per_mol": 10,
                      "orders": {"p36_substrate": 1}, "solver": "ode"}},
                   {"id": "same",
                    "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                    "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                    "kinetics": {"rate_constant_per_s": 0.01,
                      "activation_energy_kj_per_mol": 10,
                      "orders": {"p36_substrate": 1}, "solver": "ode"}}]}
                """), "duplicate channel ids must be rejected");

        // missing channel kinetics
        assertNull(parse("""
                {"id": "p36_bad_kinetics",
                 "channels": [{"id": "c1",
                   "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                   "outputs": [{"id": "p36_product_a", "grams": 60.05}]}]}
                """), "a channel without ODE kinetics must be rejected");

        // channels plus a top-level kinetic step would double the stoichiometry
        assertNull(parse("""
                {"id": "p36_bad_mixed",
                 "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                 "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                 "kinetics": {"rate_constant_per_s": 0.01,
                   "activation_energy_kj_per_mol": 10,
                   "orders": {"p36_substrate": 1}, "solver": "ode"},
                 "channels": [{"id": "c1",
                   "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                   "outputs": [{"id": "p36_product_b", "grams": 60.05}],
                   "kinetics": {"rate_constant_per_s": 0.01,
                     "activation_energy_kj_per_mol": 10,
                     "orders": {"p36_substrate": 1}, "solver": "ode"}}]}
                """), "channels must replace the top-level stoichiometry");

        // unknown phase token
        assertNull(parse("""
                {"id": "p36_bad_phase",
                 "channels": [{"id": "c1",
                   "inputs": [{"id": "p36_substrate", "grams": 60.05}],
                   "outputs": [{"id": "p36_product_a", "grams": 60.05}],
                   "kinetics": {"rate_constant_per_s": 0.01,
                     "activation_energy_kj_per_mol": 10,
                     "orders": {"p36_substrate": 1}, "solver": "ode"},
                   "conditions": {"phase": "plasma"}}]}
                """), "an unknown phase must be rejected");

        // empty channels array is not a channel declaration: the legacy gate applies
        assertNull(parse("""
                {"id": "p36_empty_channels", "channels": []}
                """), "op=none without kinetics is still rejected");
        Reaction legacyTopped = parse(LEGACY_JSON.replace("p36_legacy", "p36_empty_channels_ok"));
        assertNotNull(legacyTopped);
        assertTrue(legacyTopped.channels().isEmpty());
    }

    @Test
    void registryIndexesAndFindsChannelSpecies()
    {
        Reaction reaction = parseAndRegister(PARALLEL_JSON);
        assertTrue(ReactionRegistry.candidatesFor(Set.of("p36_substrate")).contains(reaction),
                "a channel input must be a candidate key");
        assertTrue(ReactionRegistry.reactionsProducing("p36_product_b").contains(reaction),
                "a channel output must be indexed as produced");
        assertTrue(ReactionRegistry.reactionsConsuming("p36_substrate").contains(reaction));
        assertFalse(ReactionRegistry.reactionsProducing("p36_product_b").isEmpty());
    }

    @Test
    void multiChannelNetworkIsConservativeAndDeterministic()
    {
        parseAndRegister(PARALLEL_JSON);
        Map<String, Double> first = runParallel();
        Map<String, Double> second = runParallel();
        assertEquals(first.keySet(), second.keySet());
        for (Map.Entry<String, Double> entry : first.entrySet())
            assertEquals(entry.getValue(), second.get(entry.getKey()), 1.0e-12,
                    "same input must give the same result for " + entry.getKey());
        double mass = 0;
        for (double value : first.values()) mass += value;
        System.out.println("[ReactionChannelTest] deterministic network contents=" + first);
        assertEquals(2000.0 + SUBSTRATE_MASS, mass, 1.0e-6,
                "the network must conserve total mass");
    }

    private static Map<String, Double> runParallel()
    {
        SimpleChemicalContainer vessel = container(25.0, 4000,
                "p36_substrate", "60.05", "p36_inert", "2000.0");
        run(engine(vessel, 25.0), 300);
        return new LinkedHashMap<>(vessel.getContents());
    }

    /** Parses without registering; used by the rejection tests. */
    private static Reaction parse(String json)
    {
        Reaction reaction = ReactionRegistry.parse(JsonParser.parseString(json).getAsJsonObject());
        if (reaction != null) ReactionRegistry.remove(reaction.id());
        return reaction;
    }
}
