package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.container.SimpleChemicalContainer;
import com.chemical.core.species.impl.SpeciesExtras;
import com.chemical.core.usecase.UseInference;
import com.chemical.debug.StubHost;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionEngine;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V14-02/V14-03 runtime wiring: element table and five-layer elemental
 * substances are installed into {@code SubstanceManager}, authored substances
 * keep id/formula priority, and a registered element is recognised by use
 * inference without touching the use rules.
 */
class ElementSubstancesTest
{
    /** Ids registered inside one test; removed in {@link #cleanup()}. */
    private final List<String> fixtures = new ArrayList<>();
    private final List<String> reactionIds = new ArrayList<>();
    private final Map<String, Substance> preexisting = new LinkedHashMap<>();
    private final Map<String, SpeciesExtras> preexistingExtras = new LinkedHashMap<>();
    private final Set<String> preexistingElementIds = new LinkedHashSet<>();

    @BeforeEach
    void snapshotState()
    {
        for (Substance substance : SubstanceManager.all())
        {
            if (substance.hasFlag(ElementSubstances.ELEMENT_FLAG))
            {
                preexistingElementIds.add(substance.id());
            }
            else
            {
                preexisting.put(substance.id(), substance);
                preexistingExtras.put(substance.id(),
                        SubstanceManager.extras(substance.id()).orElse(SpeciesExtras.EMPTY));
            }
        }
    }

    @AfterEach
    void cleanup()
    {
        // Remove every adapter record added by this test (including stale
        // records left by a profile override) and every test fixture.
        List<String> elementIds = new ArrayList<>();
        for (Substance substance : SubstanceManager.all())
            if (substance.hasFlag(ElementSubstances.ELEMENT_FLAG)
                    && !preexistingElementIds.contains(substance.id()))
                elementIds.add(substance.id());
        for (String id : elementIds) SubstanceManager.remove(id);
        for (String id : fixtures)
            if (!preexisting.containsKey(id)) SubstanceManager.remove(id);
        fixtures.clear();
        for (String id : reactionIds) ReactionRegistry.remove(id);
        reactionIds.clear();

        // Removal clears by-formula entries unconditionally; put the
        // pre-test owners back.
        for (Substance substance : preexisting.values())
        {
            Substance current = SubstanceManager.byFormula(substance.formula()).orElse(null);
            if (current == null || !current.id().equals(substance.id()))
                SubstanceManager.register(substance,
                        preexistingExtras.getOrDefault(substance.id(), SpeciesExtras.EMPTY));
        }
        preexisting.clear();
        preexistingExtras.clear();
        preexistingElementIds.clear();
        SubstanceLayersRegistry.reload();
    }

    @Test
    void bundledElementsAndElementalSubstancesAreRegistered()
    {
        ElementSubstances.LoadReport report = ElementSubstances.registerBuiltin();
        assertTrue(report.ok(), () -> "load errors: " + report.errors());
        assertEquals(60, report.elements());
        assertEquals(62, report.substances());
        assertEquals(4, report.explicitSubstances());
        assertEquals(58, report.generatedSubstances());
        assertEquals(62, report.registered());
        assertEquals(0, report.skipped());
        assertEquals(60, ElementRegistry.size());
        assertEquals(62, SubstanceLayersRegistry.size());

        for (SubstanceLayers.ElementalSubstance record : SubstanceLayersRegistry.substances().values())
        {
            Substance substance = SubstanceManager.get(record.id()).orElseThrow(
                    () -> new AssertionError("missing SubstanceManager entry for " + record.id()));
            assertEquals(record.formula(), substance.formula(), record.id());
            assertEquals(record.name(), substance.nameEn(), record.id());
            assertEquals(record.nameZh(), substance.nameZh(), record.id());
            assertEquals(record.generated()
                            ? Set.of(ElementSubstances.ELEMENT_FLAG, ElementSubstances.GENERATED_FLAG)
                            : Set.of(ElementSubstances.ELEMENT_FLAG),
                    substance.flags(), record.id());
            assertTrue(substance.molarMass() > 0.0, record.id());
            assertTrue(substance.density() > 0.0, record.id());
        }

        assertTrue(SubstanceManager.get("element_c").isEmpty(), "C uses the authored profile records");
        assertTrue(SubstanceManager.get("element_o").isEmpty(), "O uses the authored profile records");

        Substance graphite = SubstanceManager.get("carbon_graphite").orElseThrow();
        Substance diamond = SubstanceManager.get("carbon_diamond").orElseThrow();
        Substance dioxygen = SubstanceManager.get("oxygen_dioxygen").orElseThrow();
        Substance ozone = SubstanceManager.get("oxygen_ozone").orElseThrow();
        assertEquals(SubstanceState.SOLID, graphite.state());
        assertEquals(SubstanceState.SOLID, diamond.state());
        assertEquals(SubstanceState.GAS, dioxygen.state());
        assertEquals(SubstanceState.GAS, ozone.state());
        assertEquals(2.267, graphite.density(), 1e-9);
        assertEquals(3.515, diamond.density(), 1e-9);
        assertEquals(3652.0, graphite.meltingC(), 1e-9);
        assertEquals(0.001429, dioxygen.density(), 1e-9);
        assertEquals(-218.79, dioxygen.meltingC(), 1e-9);
        assertEquals(-182.96, dioxygen.boilingC(), 1e-9);
        assertEquals(12.011, graphite.molarMass(), 1e-9);
        assertEquals(31.998, dioxygen.molarMass(), 1e-9);
        assertEquals(47.997, ozone.molarMass(), 1e-9);

        Substance hydrogen = SubstanceManager.get("element_h").orElseThrow();
        Substance iron = SubstanceManager.get("element_fe").orElseThrow();
        Substance bromine = SubstanceManager.get("element_br").orElseThrow();
        Substance mercury = SubstanceManager.get("element_hg").orElseThrow();
        assertEquals(SubstanceState.GAS, hydrogen.state());
        assertEquals(SubstanceState.SOLID, iron.state());
        assertEquals(SubstanceState.LIQUID, bromine.state());
        assertEquals(SubstanceState.LIQUID, mercury.state());
        assertEquals(1.008, hydrogen.molarMass(), 1e-9);
        assertEquals(55.845, iron.molarMass(), 1e-9);

        // Elements missing from FormulaParser.MASSES must still resolve through
        // the adapter's fallback so all 60 elements register.
        assertEquals(50.9415, SubstanceManager.get("element_v").orElseThrow().molarMass(), 1e-9);
        assertEquals(72.630, SubstanceManager.get("element_ge").orElseThrow().molarMass(), 1e-9);
        assertEquals(132.90545, SubstanceManager.get("element_cs").orElseThrow().molarMass(), 1e-9);
        assertEquals(138.90547, SubstanceManager.get("element_la").orElseThrow().molarMass(), 1e-9);
    }

    @Test
    void authoredSubstancesKeepIdAndFormulaPriority()
    {
        Substance authoredCarbon = fixture("v14w_carbon", "C", "Authored carbon", SubstanceState.SOLID);
        Substance authoredOxygen = fixture("v14w_oxygen", "O2", "Authored oxygen", SubstanceState.GAS);
        Substance authoredSodium = fixture("v14w_sodium", "Na", "Authored sodium", SubstanceState.SOLID);
        Substance authoredIron = fixture("element_fe", "Fe", "Authored iron", SubstanceState.SOLID);

        ElementSubstances.LoadReport report = ElementSubstances.registerBuiltin();
        assertTrue(report.ok(), () -> "load errors: " + report.errors());
        assertEquals(60, report.elements());
        assertEquals(62, report.substances());
        assertEquals(61, report.registered());
        assertEquals(1, report.skipped());

        assertSame(authoredIron, SubstanceManager.get("element_fe").orElseThrow(),
                "an authored element_<symbol> id must not be replaced");
        assertFalse(SubstanceManager.get("element_fe").orElseThrow()
                .hasFlag(ElementSubstances.ELEMENT_FLAG));
        assertSame(authoredCarbon, SubstanceManager.get("v14w_carbon").orElseThrow());
        assertSame(authoredOxygen, SubstanceManager.get("v14w_oxygen").orElseThrow());
        assertSame(authoredSodium, SubstanceManager.get("v14w_sodium").orElseThrow());

        assertEquals("v14w_carbon", SubstanceManager.byFormula("C").orElseThrow().id());
        assertEquals("v14w_oxygen", SubstanceManager.byFormula("O2").orElseThrow().id());
        assertEquals("v14w_sodium", SubstanceManager.byFormula("Na").orElseThrow().id());
        assertEquals("element_fe", SubstanceManager.byFormula("Fe").orElseThrow().id());
        assertEquals("element_ti", SubstanceManager.byFormula("Ti").orElseThrow().id());

        // Profile records still exist by id; they just do not take over the
        // formula lookup owned by the authored substance.
        assertTrue(SubstanceManager.get("carbon_graphite").isPresent());
        assertTrue(SubstanceManager.get("carbon_diamond").isPresent());
        assertTrue(SubstanceManager.get("oxygen_dioxygen").isPresent());
        assertTrue(SubstanceManager.get("oxygen_ozone").isPresent());
    }

    @Test
    void profileOverrideReplacesGeneratedPlaceholderInSubstanceManager()
    {
        ElementSubstances.LoadReport initial = ElementSubstances.registerBuiltin();
        assertTrue(initial.ok(), () -> "load errors: " + initial.errors());
        assertTrue(SubstanceManager.get("element_fe").isPresent());

        String profile = """
                {"element":"Fe","substances":[{
                  "id":"iron_metal","formula":"Fe","name":"Iron","name_zh":"铁",
                  "allotrope":"alpha",
                  "structure":{"kind":"crystal","crystal_system":"body-centered cubic","atoms":["Fe"],
                    "status":"LITERATURE","source":"test"},
                  "properties":{"density":{"value":7.874,"unit":"g/cm3",
                    "status":"LITERATURE","source":"test"}},
                  "status":"LITERATURE","source":"test"}]}
                """;
        SubstanceLayersRegistry.LoadReport applied =
                SubstanceLayersRegistry.applyProfile(profile, "element-substances-test");
        assertTrue(applied.ok(), () -> "profile errors: " + applied.errors());

        ElementSubstances.LoadReport override = ElementSubstances.registerCurrent();
        assertTrue(override.ok(), () -> "override errors: " + override.errors());
        assertTrue(SubstanceManager.get("element_fe").isEmpty(),
                "the generated placeholder must be gone once a profile overrides it");
        Substance iron = SubstanceManager.get("iron_metal").orElseThrow();
        assertEquals("Fe", iron.formula());
        assertEquals("Iron", iron.nameEn());
        assertEquals(7.874, iron.density(), 1e-9);
        assertTrue(iron.hasFlag(ElementSubstances.ELEMENT_FLAG));
        assertFalse(iron.hasFlag(ElementSubstances.GENERATED_FLAG));
        assertEquals("iron_metal", SubstanceManager.byFormula("Fe").orElseThrow().id());

        ElementSubstances.LoadReport restored = ElementSubstances.registerBuiltin();
        assertTrue(restored.ok(), () -> "reload errors: " + restored.errors());
        assertTrue(SubstanceManager.get("iron_metal").isEmpty());
        assertTrue(SubstanceManager.get("element_fe").isPresent());
        assertEquals("element_fe", SubstanceManager.byFormula("Fe").orElseThrow().id());
    }

    @Test
    void autoRegisteredElementIsSeenByUseInference()
    {
        ElementSubstances.LoadReport report = ElementSubstances.registerBuiltin();
        assertTrue(report.ok(), () -> "load errors: " + report.errors());
        UseInference.reload();

        Substance iron = SubstanceManager.get("element_fe").orElseThrow();
        assertTrue(iron.hasFlag(ElementSubstances.ELEMENT_FLAG));
        UseInference.Uses uses = UseInference.infer(iron,
                SubstanceManager.extras(iron.id()).orElse(SpeciesExtras.EMPTY));
        assertTrue(uses.known(), () -> "expected an inferred use for element_fe: " + uses);
        assertTrue(uses.hasUse("material"), () -> "use ids: " + uses.useIds());
        assertTrue(uses.hasUse("building"), () -> "use ids: " + uses.useIds());
        assertTrue(uses.use("material").orElseThrow().source().contains("uses.json"),
                "the inferred use must come from the shipped use rules");
    }

    @Test
    void autoRegisteredElementParticipatesInReactionEngine()
    {
        ElementSubstances.LoadReport report = ElementSubstances.registerBuiltin();
        assertTrue(report.ok(), () -> "load errors: " + report.errors());
        fixture("v14w_iron_oxide", "FeO", "Iron(II) oxide", SubstanceState.SOLID);

        String json = """
                {
                  "id": "v14w_iron_oxidation",
                  "name_en": "Iron + dioxygen",
                  "name_zh": "铁 + 氧气",
                  "vessel_flags": ["REACTOR", "MIXES"],
                  "min_temperature": 15,
                  "max_temperature": 1000,
                  "inputs": [
                    {"id": "element_fe", "grams": 55.845},
                    {"id": "oxygen_dioxygen", "grams": 15.999}
                  ],
                  "outputs": [
                    {"id": "v14w_iron_oxide", "grams": 71.844}
                  ],
                  "kinetics": {
                    "rate_constant_per_s": 0.05,
                    "activation_energy_kj_per_mol": 5,
                    "orders": {"element_fe": 1, "oxygen_dioxygen": 1},
                    "solver": "ode"
                  },
                  "enthalpy_kj_per_mol": -100.0
                }
                """;
        Reaction reaction = ReactionRegistry.parse(JsonParser.parseString(json).getAsJsonObject());
        assertNotNull(reaction, "the fixture reaction must parse");
        ReactionRegistry.register(reaction);
        reactionIds.add(reaction.id());

        SimpleChemicalContainer container = new SimpleChemicalContainer(30000);
        container.insert("element_fe", 55.845);
        container.insert("oxygen_dioxygen", 15.999);
        container.setTemperature(25.0);
        ReactionEngine engine = new ReactionEngine(new StubHost(container, Set.of("REACTOR", "MIXES")));
        for (int i = 0; i < 20; i++) engine.tick();

        double produced = container.getContents().getOrDefault("v14w_iron_oxide", 0.0);
        assertTrue(produced > 0.0, () -> "element_fe did not react: contents="
                + container.getContents() + ", active=" + engine.getActiveReaction()
                + ", rates=" + engine.getLastOdeRatesMolPerTick());
    }

    private Substance fixture(String id, String formula, String name, SubstanceState state)
    {
        Substance existing = SubstanceManager.get(id).orElse(null);
        if (existing != null) return existing;
        Substance created = new Substance(id, formula, name, name, state, 0xFF808080, 1.0,
                FormulaParser.parse(formula).molarMass(), -50.0, 150.0, Set.of());
        SubstanceManager.register(created);
        fixtures.add(id);
        return created;
    }
}
