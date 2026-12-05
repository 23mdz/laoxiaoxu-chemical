package com.chemical.core.polymer;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.FormulaParser;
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
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P3.7: the shipped {@code data/chemical/polymer/*.json} descriptors must load,
 * agree with the substance registry and never present a model estimate as a
 * measurement.
 */
class PolymerDataTest
{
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
        throw new IllegalStateException("cannot locate data/chemical from "
                + Path.of("").toAbsolutePath());
    }

    private static Map<String, Substance> substances()
    {
        Map<String, Substance> substances = new LinkedHashMap<>();
        for (Path file : jsonFiles(dataDir().resolve("substances")))
        {
            JsonElement root = read(file);
            JsonArray array = root.isJsonArray() ? root.getAsJsonArray()
                    : root.getAsJsonObject().getAsJsonArray("substances");
            for (JsonElement element : array)
            {
                JsonObject object = element.getAsJsonObject();
                String id = object.get("id").getAsString();
                substances.put(id, new Substance(
                        id,
                        object.get("formula").getAsString(),
                        object.has("name_en") ? object.get("name_en").getAsString() : id,
                        object.has("name_zh") ? object.get("name_zh").getAsString() : id,
                        SubstanceState.from(object.get("state").getAsString()),
                        0xFFFFFFFF,
                        object.get("density").getAsDouble(),
                        object.get("molar_mass").getAsDouble(),
                        object.has("melting_c") ? object.get("melting_c").getAsDouble() : 0.0,
                        object.has("boiling_c") ? object.get("boiling_c").getAsDouble() : 100.0,
                        Set.of()));
            }
        }
        return substances;
    }

    private static List<Path> jsonFiles(Path directory)
    {
        try (Stream<Path> files = Files.list(directory))
        {
            return files.filter(path -> path.getFileName().toString().endsWith(".json"))
                    .sorted().toList();
        }
        catch (Exception e)
        {
            throw new IllegalStateException("cannot list " + directory, e);
        }
    }

    private static JsonElement read(Path file)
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

    private static List<PolymerDescriptor> descriptors()
    {
        List<PolymerDescriptor> descriptors = new ArrayList<>();
        Path directory = dataDir().resolve("polymer");
        assertTrue(Files.isDirectory(directory), "missing polymer data directory " + directory);
        for (Path file : jsonFiles(directory))
        {
            List<PolymerDescriptor> parsed = PolymerCatalog.parse(read(file));
            descriptors.addAll(parsed);
        }
        return List.copyOf(descriptors);
    }

    private static PolymerDescriptor descriptor(String id)
    {
        return descriptors().stream()
                .filter(value -> value.substanceId().equals(id))
                .findFirst()
                .orElseThrow(() -> new AssertionError("missing polymer descriptor " + id));
    }

    @Test
    void shippedDescriptorsLoadAndAgreeWithSubstances()
    {
        Map<String, Substance> substances = substances();
        List<PolymerDescriptor> descriptors = descriptors();
        assertTrue(descriptors.size() >= 2, "expected polyethylene and polystyrene descriptors");
        Map<String, PolymerDescriptor> byId = new LinkedHashMap<>();
        for (PolymerDescriptor descriptor : descriptors) byId.put(descriptor.substanceId(), descriptor);
        assertTrue(byId.containsKey("polyethylene"), "polyethylene descriptor missing");
        assertTrue(byId.containsKey("polystyrene"), "polystyrene descriptor missing");

        List<String> problems = PolymerCatalog.validate(descriptors, id ->
                java.util.Optional.ofNullable(substances.get(id)));
        assertTrue(problems.isEmpty(), "polymer data problems: " + problems);

        for (PolymerDescriptor descriptor : descriptors)
        {
            Substance substance = substances.get(descriptor.substanceId());
            assertTrue(substance != null, "unknown substance " + descriptor.substanceId());
            assertEquals(substance.formula(), descriptor.repeatUnitFormula());
            assertEquals(substance.density(), descriptor.densityGPerCm3(), 1.0e-9);
            assertEquals(FormulaParser.parse(descriptor.repeatUnitFormula()).molarMass(),
                    descriptor.repeatUnitMolarMassGPerMol(), 0.005);
            assertTrue(substances.containsKey(descriptor.monomerId()),
                    "unknown monomer " + descriptor.monomerId());
        }
    }

    @Test
    void polyethyleneWeightsAreComputedAndMarkedEstimated()
    {
        PolymerDescriptor polyethylene = descriptor("polyethylene");
        assertEquals(PolymerCategory.THERMOPLASTIC, polyethylene.category());
        assertEquals("ethene", polyethylene.monomerId());
        assertEquals(1200.0, polyethylene.averageDegreeOfPolymerization(), 1.0e-9);
        assertEquals(4.0, polyethylene.polydispersityIndex(), 1.0e-9);
        assertEquals(1200.0 * 28.054, polyethylene.numberAverageMolarMassGPerMol(), 1.0e-6);
        assertEquals(1200.0 * 28.054 * 4.0,
                polyethylene.weightAverageMolarMassGPerMol(), 1.0e-6);
        assertEquals(4.0, polyethylene.computedPolydispersityIndex(), 1.0e-12);
        assertTrue(polyethylene.molecularWeightsEstimated());
        assertEquals(PolymerDescriptor.Basis.ESTIMATED, polyethylene.numberAverageBasis());
        assertFalse(polyethylene.note().isBlank());
        assertTrue(polyethylene.recycling().supports(RecyclingRoute.MECHANICAL));
        assertTrue(polyethylene.recycling().supports(RecyclingRoute.PYROLYSIS));
        assertFalse(polyethylene.isCrosslinked());
        assertTrue(polyethylene.processing().contains(ProcessingMethod.EXTRUSION));
    }

    @Test
    void polystyreneDissolvesSoItDeclaresTheSolventRoute()
    {
        PolymerDescriptor polystyrene = descriptor("polystyrene");
        assertEquals(800.0 * 104.152, polystyrene.numberAverageMolarMassGPerMol(), 1.0e-6);
        assertEquals(800.0 * 104.152 * 2.2,
                polystyrene.weightAverageMolarMassGPerMol(), 1.0e-6);
        assertEquals(2.2, polystyrene.computedPolydispersityIndex(), 1.0e-12);
        assertEquals(100.0, polystyrene.glassTransitionCelsius(), 1.0e-12);
        assertTrue(polystyrene.recycling().supports(RecyclingRoute.SOLVENT));
        assertTrue(polystyrene.processing().contains(ProcessingMethod.SOLUTION_CASTING));
        assertTrue(polystyrene.molecularWeightsEstimated());
    }

    @Test
    void everyPolymerFlaggedSubstanceHasADescriptor()
    {
        List<PolymerDescriptor> descriptors = descriptors();
        Set<String> described = new java.util.HashSet<>();
        for (PolymerDescriptor descriptor : descriptors) described.add(descriptor.substanceId());
        List<String> missing = new ArrayList<>();
        for (Substance substance : substances().values())
            if (substance.flags().contains("polymer") && !described.contains(substance.id()))
                missing.add(substance.id());
        assertTrue(missing.isEmpty(), "polymer-flagged substances without descriptor: " + missing);
    }

    @Test
    void malformedEntriesAreRejectedInsteadOfGuessed()
    {
        String valid = """
                {
                  "polymers": [{
                    "id": "polyethylene",
                    "category": "THERMOPLASTIC",
                    "monomer": "ethene",
                    "repeat_unit": {"formula": "C2H4", "molar_mass_g_per_mol": 28.054},
                    "degree_of_polymerization": 1200,
                    "polydispersity_index": 4.0,
                    "molecular_weight_basis": "ESTIMATED",
                    "crosslink_fraction": 0.0,
                    "glass_transition_c": -120.0,
                    "density_g_cm3": 0.94,
                    "mechanical": {"tensile_strength_mpa": 25.0,
                      "elongation_at_break_percent": 500.0, "youngs_modulus_mpa": 800.0,
                      "basis": "ESTIMATED"},
                    "processing": ["EXTRUSION"],
                    "recycling": {"routes": ["MECHANICAL"], "note": "regrind"},
                    "note": "estimate"
                  }]
                }
                """;
        assertEquals(1, PolymerCatalog.parse(JsonParser.parseString(valid)).size());

        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"THERMOPLASTIC\"", "\"PLASTIC\""))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"degree_of_polymerization\": 1200",
                        "\"degree_of_polymerization\": 0"))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"polydispersity_index\": 4.0",
                        "\"polydispersity_index\": 0.5"))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"molar_mass_g_per_mol\": 28.054",
                        "\"molar_mass_g_per_mol\": 30.0"))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"note\": \"estimate\"",
                        "\"note\": \"\""))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"routes\": [\"MECHANICAL\"]",
                        "\"routes\": []"))));
        assertThrows(IllegalArgumentException.class, () -> PolymerCatalog.parse(
                JsonParser.parseString(valid.replace("\"MECHANICAL\"", "\"LANDFILL\""))));
    }

    @Test
    void duplicateIdsInOneDocumentAreRejected()
    {
        String one = """
                {
                  "id": "polyethylene",
                  "category": "THERMOPLASTIC",
                  "monomer": "ethene",
                  "repeat_unit": {"formula": "C2H4", "molar_mass_g_per_mol": 28.054},
                  "degree_of_polymerization": 1200,
                  "polydispersity_index": 4.0,
                  "molecular_weight_basis": "ESTIMATED",
                  "glass_transition_c": -120.0,
                  "density_g_cm3": 0.94,
                  "mechanical": {"tensile_strength_mpa": 25.0,
                    "elongation_at_break_percent": 500.0, "youngs_modulus_mpa": 800.0,
                    "basis": "ESTIMATED"},
                  "processing": ["EXTRUSION"],
                  "recycling": {"routes": ["MECHANICAL"]},
                  "note": "estimate"
                }
                """;
        String duplicate = "{\"polymers\": [" + one + "," + one + "]}";
        assertThrows(IllegalArgumentException.class,
                () -> PolymerCatalog.parse(JsonParser.parseString(duplicate)));
    }

    @Test
    void missingSubstanceIsReportedByValidation()
    {
        List<PolymerDescriptor> descriptors = descriptors();
        Function<String, java.util.Optional<Substance>> lookup = id ->
                "polyethylene".equals(id)
                        ? java.util.Optional.ofNullable(substances().get(id))
                        : java.util.Optional.empty();
        List<String> problems = PolymerCatalog.validate(descriptors, lookup);
        assertTrue(problems.stream().anyMatch(problem -> problem.contains("no registered substance")),
                "expected missing-substance problems, got " + problems);
    }
}
