package com.chemical.core.species;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.DataSpeciesCatalog;
import com.chemical.chemistry.DataSpeciesCatalog.Amount;
import com.chemical.chemistry.FormulaParser;
import com.chemical.chemistry.SubstanceManager;
import com.chemical.core.species.SpeciesApi.Atom;
import com.chemical.core.species.SpeciesApi.Phase;
import com.chemical.core.species.SpeciesApi.PropertyValue;
import com.chemical.core.species.SpeciesApi.SpeciesDescriptor;
import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.species.impl.ConservationValidator;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.SpeciesExtras;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.1: compatibility and content tests against the real substance/reaction
 * JSON. Old entries (no P3 fields) must keep loading; the authored structures
 * must match their formulas; every stoichiometric reaction must conserve mass,
 * elements and charge.
 */
class SpeciesJsonDataTest
{
    private static final Set<String> PSEUDO_REACTIONS = Set.of("evaporate_water", "dry_contents");
    private static DataSpeciesCatalog sharedCatalog;

    // ------------------------------------------------------------------
    // helpers
    // ------------------------------------------------------------------

    private static Path dataDir()
    {
        Path direct = Path.of("src", "main", "resources", "data", "chemical");
        if (Files.isDirectory(direct)) return direct;
        Path parent = Path.of("").toAbsolutePath().normalize().getParent();
        if (parent != null)
        {
            Path nested = parent.resolve("src/main/resources/data/chemical");
            if (Files.isDirectory(nested)) return nested;
        }
        throw new IllegalStateException("cannot locate data/chemical from " + Path.of("").toAbsolutePath());
    }

    private static List<Path> jsonFiles(Path directory)
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonArray entries(Path file)
    {
        try
        {
            JsonElement root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
            return root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static synchronized DataSpeciesCatalog catalog()
    {
        if (sharedCatalog != null) return sharedCatalog;
        List<Substance> substances = new ArrayList<>();
        Map<String, SpeciesExtras> extras = new LinkedHashMap<>();
        Path dir = dataDir().resolve("substances");
        for (Path file : jsonFiles(dir))
        {
            for (JsonElement element : entries(file))
            {
                JsonObject object = element.getAsJsonObject();
                Substance substance = SubstanceManager.parseSubstance(object);
                substances.add(substance);
                extras.put(substance.id(), DataSpeciesCatalog.parseExtras(object, substance.formula()));
            }
        }
        sharedCatalog = DataSpeciesCatalog.of(substances, extras);
        return sharedCatalog;
    }

    private static SpeciesExtras parseExtras(String json, String formula)
    {
        return DataSpeciesCatalog.parseExtras(JsonParser.parseString(json).getAsJsonObject(), formula);
    }

    private static Map<String, Integer> atomCounts(SpeciesDescriptor descriptor)
    {
        Map<String, Integer> counts = new TreeMap<>();
        descriptor.graph().orElseThrow().atoms().forEach(a -> counts.merge(a.element(), 1, Integer::sum));
        return counts;
    }

    private static int totalCharge(SpeciesDescriptor descriptor)
    {
        int total = 0;
        for (Atom atom : descriptor.graph().orElseThrow().atoms()) total += atom.formalCharge();
        return total;
    }

    // ------------------------------------------------------------------
    // JSON compatibility
    // ------------------------------------------------------------------

    @Test
    void legacyEntryWithoutOptionalFieldsStillLoads()
    {
        String old = """
                {
                  "id": "p3_legacy_test_ethanol",
                  "formula": "C2H5OH",
                  "name_en": "Legacy Ethanol",
                  "name_zh": "Legacy Ethanol",
                  "state": "liquid",
                  "color": "#E8E8F0",
                  "density": 0.789,
                  "molar_mass": 46.07,
                  "melting_c": -114,
                  "boiling_c": 78,
                  "flags": ["flammable"]
                }
                """;
        JsonObject object = JsonParser.parseString(old).getAsJsonObject();
        Substance substance = SubstanceManager.parseSubstance(object);
        SpeciesExtras extras = DataSpeciesCatalog.parseExtras(object, substance.formula());
        assertEquals(SpeciesExtras.EMPTY, extras);

        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(substance), Map.of(substance.id(), extras));
        SpeciesDescriptor descriptor = catalog.require(new SpeciesId("p3_legacy_test_ethanol"));
        assertEquals("C2H5OH", descriptor.formula());
        assertEquals(Phase.LIQUID, descriptor.phase());
        assertTrue(descriptor.functionalGroups().isEmpty());
        assertTrue(descriptor.graph().isEmpty());
        assertTrue(descriptor.properties().isEmpty());
    }

    @Test
    void allSubstancesMapToDescriptors()
    {
        DataSpeciesCatalog catalog = catalog();
        assertEquals(208, catalog.size());

        SpeciesDescriptor water = catalog.require(new SpeciesId("water"));
        assertEquals("H2O", water.formula());
        assertEquals(Phase.LIQUID, water.phase());
        assertTrue(catalog.find("urotropine").isPresent());
        assertEquals(Phase.SOLID, catalog.require(new SpeciesId("urotropine")).phase());

        // HCl(aq): the state annotation is not part of the composition
        SpeciesDescriptor acid = catalog.require(new SpeciesId("hydrochloric_acid"));
        assertEquals(Phase.AQUEOUS, acid.phase());
        FormulaParser.Composition hcl = FormulaParser.parse(acid.formula());
        assertEquals(1, hcl.count("H"));
        assertEquals(1, hcl.count("Cl"));

        for (SpeciesId id : catalog.ids())
        {
            SpeciesDescriptor descriptor = catalog.require(id);
            assertNotNull(descriptor.formula());
            assertNotNull(descriptor.phase());
        }
    }

    @Test
    void structuresFunctionalGroupsAndPropertiesAreExposed()
    {
        DataSpeciesCatalog catalog = catalog();

        SpeciesDescriptor ethanol = catalog.require(new SpeciesId("ethanol"));
        assertTrue(ethanol.functionalGroups().stream().anyMatch(g -> g.name().equals("hydroxyl")));
        assertTrue(ethanol.graph().isPresent());
        assertEquals(9, ethanol.graph().orElseThrow().atoms().size());
        assertEquals(8, ethanol.graph().orElseThrow().bonds().size());
        assertEquals(0, totalCharge(ethanol));
        PropertyValue density = ethanol.property("density").orElseThrow();
        assertEquals(789.0, density.value());
        assertEquals("kg/m3", density.unit());
        assertFalse(density.source().isBlank());
        assertTrue(density.confidence() >= 0.0 && density.confidence() <= 1.0);
        assertTrue(density.validAt(300.0));
        assertFalse(density.validAt(500.0));
        assertFalse(density.estimate());
        assertEquals(351.5, ethanol.property("boiling_point").orElseThrow().value());

        SpeciesDescriptor acetic = catalog.require(new SpeciesId("acetic_acid"));
        assertTrue(acetic.functionalGroups().stream().anyMatch(g -> g.name().equals("carboxyl")));
        assertTrue(acetic.property("heat_capacity_liquid").orElseThrow().estimate());

        SpeciesDescriptor benzene = catalog.require(new SpeciesId("benzene"));
        assertTrue(benzene.functionalGroups().stream().anyMatch(g -> g.name().equals("aromatic")));
        assertEquals(12, benzene.graph().orElseThrow().atoms().size());
        assertEquals(12, benzene.graph().orElseThrow().bonds().size());

        assertGraph(catalog, "water", 3, 2);
        assertGraph(catalog, "methane", 5, 4);
        assertGraph(catalog, "ethyl_acetate", 14, 13);
        assertGraph(catalog, "acetone", 10, 9);
        assertGraph(catalog, "phenol", 13, 13);
    }

    private static void assertGraph(DataSpeciesCatalog catalog, String id, int atoms, int bonds)
    {
        SpeciesDescriptor descriptor = catalog.require(new SpeciesId(id));
        assertTrue(descriptor.graph().isPresent(), id);
        assertEquals(atoms, descriptor.graph().orElseThrow().atoms().size(), id);
        assertEquals(bonds, descriptor.graph().orElseThrow().bonds().size(), id);
        assertEquals(0, totalCharge(descriptor), id);
    }

    @Test
    void structureAtomsMatchFormulaComposition()
    {
        for (SpeciesId id : catalog().ids())
        {
            SpeciesDescriptor descriptor = catalog().require(id);
            if (descriptor.graph().isEmpty()) continue;
            Map<String, Integer> fromGraph = atomCounts(descriptor);
            Map<String, Integer> fromFormula = new TreeMap<>(FormulaParser.parse(descriptor.formula()).elements());
            assertEquals(fromFormula, fromGraph, "structure/formula mismatch for " + id);
        }
    }

    @Test
    void isomersFromRealDataStayDistinct()
    {
        DataSpeciesCatalog catalog = catalog();
        SpeciesDescriptor xylene = catalog.require(new SpeciesId("xylene"));
        SpeciesDescriptor ethylbenzene = catalog.require(new SpeciesId("ethylbenzene"));
        assertEquals("C8H10", xylene.formula());
        assertEquals(xylene.formula(), ethylbenzene.formula());
        assertFalse(xylene.functionalGroups().equals(ethylbenzene.functionalGroups()));
        assertEquals(Phase.LIQUID, xylene.phase());
        assertEquals(Phase.LIQUID, ethylbenzene.phase());

        SpeciesDescriptor glucose = catalog.require(new SpeciesId("glucose"));
        SpeciesDescriptor fructose = catalog.require(new SpeciesId("fructose"));
        assertEquals(glucose.formula(), fructose.formula());
        assertFalse(glucose.id().equals(fructose.id()));
    }

    @Test
    void invalidOptionalFieldsAreRejected()
    {
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"properties": [{"name": "density", "value": 1.0, "unit": "kg/m3",
                                 "source": "test", "confidence": 1.5}]}
                """, "H2O"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"structure": {"atoms": [{"element": "H"}, {"element": "O"}],
                               "bonds": [{"first": 0, "second": 2, "order": 1}]}}
                """, "H2O"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"structure": {"atoms": [{"element": "H"}, {"element": "H"}]}}
                """, "H2O"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"functional_groups": "hydroxyl"}
                """, "C2H5OH"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"properties": [
                  {"name": "density", "value": 1.0, "unit": "kg/m3", "source": "a", "confidence": 0.5},
                  {"name": "density", "value": 2.0, "unit": "kg/m3", "source": "b", "confidence": 0.5}
                ]}
                """, "H2O"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"properties": [{"name": "density", "value": 1.0, "unit": "kg/m3",
                                 "source": "test", "confidence": 0.5, "estimate": "yes"}]}
                """, "H2O"));
        assertThrows(IllegalArgumentException.class, () -> parseExtras("""
                {"structure": {"atoms": [{"element": "H"}]}}
                """, "Xx2"));
    }

    @Test
    void formulaParserHandlesStateAnnotationsAndHydrates()
    {
        FormulaParser.Composition hcl = FormulaParser.parse("HCl(aq)");
        assertEquals(1, hcl.count("H"));
        assertEquals(1, hcl.count("Cl"));
        assertEquals(36.458, hcl.molarMass(), 1.0e-6);

        FormulaParser.Composition hydrate = FormulaParser.parse("CuSO4·5H2O");
        assertEquals(1, hydrate.count("Cu"));
        assertEquals(1, hydrate.count("S"));
        assertEquals(9, hydrate.count("O"));
        assertEquals(10, hydrate.count("H"));

        FormulaParser.Composition hydroxide = FormulaParser.parse("Ca(OH)2");
        assertEquals(1, hydroxide.count("Ca"));
        assertEquals(2, hydroxide.count("O"));
        assertEquals(2, hydroxide.count("H"));
    }

    // ------------------------------------------------------------------
    // conservation on real reactions
    // ------------------------------------------------------------------

    @Test
    void allStoichiometricReactionsConserveMassElementsAndCharge()
    {
        DataSpeciesCatalog catalog = catalog();
        List<Path> reactionFiles = jsonFiles(dataDir().resolve("reactions")).stream()
                .filter(path -> !path.getFileName().toString().equals("template_conditions.json"))
                .toList();
        int total = 0;
        int checked = 0;
        List<String> failures = new ArrayList<>();
        for (Path file : reactionFiles)
        {
            JsonElement root = readJson(file);
            JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("reactions");
            for (JsonElement element : array)
            {
                JsonObject reaction = element.getAsJsonObject();
                total++;
                String id = reaction.get("id").getAsString();
                String op = reaction.has("op") ? reaction.get("op").getAsString() : "none";
                if (!"none".equalsIgnoreCase(op)) continue;
                if (PSEUDO_REACTIONS.contains(id)) continue;
                // P3.6-3 channel reactions keep their stoichiometry on the channels:
                // their per-channel balance is checked by P36MultiChannelDataTest.
                if (reaction.has("channels")) continue;
                List<Amount> inputs = amounts(reaction.getAsJsonArray("inputs"));
                List<Amount> outputs = amounts(reaction.getAsJsonArray("outputs"));
                ConservationValidator.Report report = catalog.checkReaction(inputs, outputs);
                checked++;
                if (!report.conserved())
                    failures.add(file.getFileName() + ":" + id + " -> " + report.summary());
            }
        }
        assertEquals(147, total, "reaction count: 134 legacy + 13 P3.6-3 multi-channel reactions");
        assertEquals(125, checked,
                "legacy stoichiometric steps only; unit operations, pseudo reactions and channels are excluded");
        assertTrue(failures.isEmpty(), String.join("\n", failures));
    }

    private static JsonElement readJson(Path file)
    {
        try
        {
            return JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot read " + file, e);
        }
    }

    private static List<Amount> amounts(JsonArray array)
    {
        List<Amount> out = new ArrayList<>();
        if (array == null) return out;
        for (JsonElement element : array)
        {
            JsonObject amount = element.getAsJsonObject();
            out.add(new Amount(amount.get("id").getAsString(), amount.get("grams").getAsDouble()));
        }
        return out;
    }

    @Test
    void unbalancedAndUnknownReactionsAreRejected()
    {
        Substance hydrogen = new Substance("p3_test_hydrogen", "H2", "H2", "H2", SubstanceState.GAS,
                0, 9.0e-5, 2.016, -259, -253, Set.of());
        Substance oxygen = new Substance("p3_test_oxygen", "O2", "O2", "O2", SubstanceState.GAS,
                0, 1.43e-3, 32.0, -219, -183, Set.of());
        Substance water = new Substance("p3_test_water", "H2O", "H2O", "H2O", SubstanceState.LIQUID,
                0, 1.0, 18.02, 0, 100, Set.of());
        DataSpeciesCatalog catalog = DataSpeciesCatalog.of(List.of(hydrogen, oxygen, water), Map.of());

        // 2 H2 + O2 -> 2 H2O is fine, 1 H2O is not (missing H and O)
        ConservationValidator.Report balanced = catalog.checkReaction(
                List.of(new Amount("p3_test_hydrogen", 4.032), new Amount("p3_test_oxygen", 32.0)),
                List.of(new Amount("p3_test_water", 36.04)));
        assertTrue(balanced.conserved(), balanced.summary());

        ConservationValidator.Report unbalanced = catalog.checkReaction(
                List.of(new Amount("p3_test_hydrogen", 2.016), new Amount("p3_test_oxygen", 32.0)),
                List.of(new Amount("p3_test_water", 18.02)));
        assertFalse(unbalanced.conserved());
        assertTrue(unbalanced.has(Kind.ELEMENT), unbalanced.summary());
        assertTrue(unbalanced.has(Kind.MASS), unbalanced.summary());

        ConservationValidator.Report unknown = catalog.checkReaction(
                List.of(new Amount("p3_test_missing", 1.0)), List.of(new Amount("p3_test_water", 1.0)));
        assertTrue(unknown.has(Kind.UNKNOWN_SPECIES), unknown.summary());

        ConservationValidator.Report invalidAmount = catalog.checkReaction(
                List.of(new Amount("p3_test_hydrogen", 0.0)), List.of());
        assertTrue(invalidAmount.has(Kind.INVALID_AMOUNT), invalidAmount.summary());

        Substance badFormula = new Substance("p3_test_bad", "Xx2", "Xx2", "Xx2", SubstanceState.SOLID,
                0, 1.0, 10.0, 0, 100, Set.of());
        ConservationValidator.Report invalidFormula = DataSpeciesCatalog
                .of(List.of(badFormula), Map.of())
                .checkReaction(List.of(new Amount("p3_test_bad", 10.0)), List.of());
        assertTrue(invalidFormula.has(Kind.INVALID_FORMULA), invalidFormula.summary());
    }

    // ------------------------------------------------------------------
    // legacy API compatibility
    // ------------------------------------------------------------------

    @Test
    void legacySubstanceManagerApiAndExtrasStayCompatible()
    {
        String id = "p3_test_registered_with_extras";
        Substance substance = new Substance(id, "CH3OH", "Methanol Test", "Methanol Test",
                SubstanceState.LIQUID, 0, 0.792, 32.04, -98, 65, Set.of("solvent"));
        SpeciesExtras extras = parseExtras("""
                {"functional_groups": ["hydroxyl"],
                 "properties": [{"name": "density", "value": 792.0, "unit": "kg/m3",
                                  "source": "test", "confidence": 0.5, "estimate": true}]}
                """, "CH3OH");
        try
        {
            SubstanceManager.register(substance, extras);
            assertTrue(SubstanceManager.get(id).isPresent());
            assertEquals(extras, SubstanceManager.extras(id).orElseThrow());
            assertTrue(SubstanceManager.allExtras().containsKey(id));

            DataSpeciesCatalog catalog = DataSpeciesCatalog.fromRegistered();
            SpeciesDescriptor descriptor = catalog.require(new SpeciesId(id));
            assertTrue(descriptor.functionalGroups().stream().anyMatch(g -> g.name().equals("hydroxyl")));
            assertEquals(792.0, descriptor.property("density").orElseThrow().value());
            assertTrue(descriptor.property("density").orElseThrow().estimate());
        }
        finally
        {
            SubstanceManager.remove(id);
        }
        assertTrue(SubstanceManager.get(id).isEmpty());
        assertTrue(SubstanceManager.extras(id).isEmpty());
    }
}
