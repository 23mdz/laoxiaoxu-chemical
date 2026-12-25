package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * P4.4-1: schema 3 of {@code content_pack.json}.
 *
 * <p>Manifest-level tests cover the v1/v2 compatibility gate (schema 2 may not
 * declare a schema 3 kind), the merge behaviour and the path validation. Loader
 * tests cover the five new kinds ({@code ionic_reactions}, {@code electrolytes},
 * {@code equilibria}, {@code sandbox_templates}, {@code chains}): a valid v3
 * pack reports their counts, while malformed payloads, unknown fields, unknown
 * species and unbalanced ionic reactions are rejected atomically.</p>
 */
class ContentPackV3Test
{
    private static Map<String, Boolean> ownedBuiltins;
    private static int counter;

    @TempDir
    Path temp;

    @BeforeAll
    static void prepare()
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances("water", "hydrogen");
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    @AfterAll
    static void finish()
    {
        ContentPackTestSupport.release(ownedBuiltins);
    }

    @AfterEach
    void cleanup()
    {
        // v3 kinds now reach the runtime registries as well; the electrolyte
        // overlay must be dropped so the next test can re-declare the same ids
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();
    }

    // -------------------------------------------------------------- helpers --

    private static ContentPackManifest parse(String json)
    {
        return ContentPackManifest.parse(JsonParser.parseString(json).getAsJsonObject());
    }

    private static String manifest(int schemaVersion, Map<String, List<String>> content)
    {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", schemaVersion);
        JsonObject section = new JsonObject();
        for (Map.Entry<String, List<String>> entry : content.entrySet())
        {
            JsonArray paths = new JsonArray();
            for (String path : entry.getValue()) paths.add(path);
            section.add(entry.getKey(), paths);
        }
        root.add("content", section);
        return root.toString();
    }

    private Path writePack(String manifest, Map<String, String> files) throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("pack" + (++counter)));
        Files.writeString(dir.resolve("content_pack.json"), manifest, StandardCharsets.UTF_8);
        for (Map.Entry<String, String> entry : files.entrySet())
        {
            Path file = dir.resolve(entry.getKey());
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, entry.getValue(), StandardCharsets.UTF_8);
        }
        return dir;
    }

    private static ContentPackLoadReport load(Path directory)
    {
        return ContentPackLoader.loadDirectory(directory);
    }

    private static String firstError(ContentPackLoadReport report)
    {
        return String.join(" | ", report.errors());
    }

    private static String ion(String id, String formula, String display, int charge, String kind,
                              String elementsJson)
    {
        return "{\"id\":\"" + id + "\",\"formula\":\"" + formula + "\",\"display_formula\":\""
                + display + "\",\"charge\":" + charge + ",\"kind\":\"" + kind + "\","
                + "\"aqueous\":true,\"elements\":" + elementsJson + ",\"source\":\"test\","
                + "\"valid_temperature_k\":[273.15,373.15],\"note\":\"test ion\"}";
    }

    private static String ionsDocument(String... entries)
    {
        return "{\"schema\":1,\"ions\":[" + String.join(",", entries) + "]}";
    }

    private static final String HYDRON = ion("v3_hydron", "H", "H+", 1, "CATION", "{\"H\":1}");
    private static final String HYDROXIDE =
            ion("v3_hydroxide", "OH", "OH-", -1, "ANION", "{\"O\":1,\"H\":1}");

    private static final String EQUILIBRIA = """
            {
              "schema": 1,
              "equilibria": [
                {
                  "id": "v3_water_autoionization",
                  "acid": "water",
                  "conjugate_base": "v3_hydroxide",
                  "type": "acid",
                  "strength": "weak",
                  "pka": 14.0,
                  "enthalpy_kj_mol": 55.8,
                  "reference_temperature_k": 298.15,
                  "valid_temperature_k": [273.15, 373.15],
                  "source": "test",
                  "note": "H2O <=> H+ + OH-"
                }
              ]
            }
            """;

    private static final String IONIC_REACTIONS = """
            {
              "schema": 1,
              "ionic_reactions": [
                {
                  "id": "v3_neutralization",
                  "name_en": "Neutralisation",
                  "name_zh": "中和",
                  "note": "H+ + OH- -> H2O",
                  "inputs": [
                    {"species": "v3_hydron", "coefficient": 1},
                    {"species": "v3_hydroxide", "coefficient": 1}
                  ],
                  "outputs": [{"species": "water", "coefficient": 1}]
                }
              ]
            }
            """;

    private static final String SANDBOX_TEMPLATES = """
            {
              "schema": 1,
              "templates": [
                {
                  "id": "v3_water_formation",
                  "family": "ACID_BASE",
                  "slots": [
                    {"key": "acid", "role": "REACTANT",
                     "capabilities": ["STRONG_ACID"], "stoichiometry": 1},
                    {"key": "base", "role": "REACTANT",
                     "capabilities": ["STRONG_BASE"], "stoichiometry": 1}
                  ],
                  "products": [{"species": "water", "stoichiometry": 1}]
                }
              ]
            }
            """;

    private static final String CHAINS = """
            {
              "schema": 1,
              "chains": [
                {
                  "id": "v3_water_chain",
                  "name_en": "Water chain",
                  "name_zh": "水链",
                  "target": "water",
                  "raw_materials": ["water"],
                  "steps": ["v3_water_formation"],
                  "note": "one-step chain"
                }
              ]
            }
            """;

    private static Map<String, List<String>> allKinds(String suffix)
    {
        Map<String, List<String>> content = new LinkedHashMap<>();
        for (String kind : ContentPackManifest.CONTENT_KINDS)
        {
            if (ContentPackManifest.V4_CONTENT_KINDS.contains(kind)) continue;
            content.put(kind, List.of(kind + suffix));
        }
        return content;
    }

    // -------------------------------------------------------- manifest tests --

    @Test
    void currentSchemaIsFour()
    {
        assertEquals(4, ContentPackManifest.CURRENT_SCHEMA);
        assertEquals(4, ContentPackManifest.empty().schemaVersion());
        assertEquals(11, ContentPackManifest.CONTENT_KINDS.size());
        assertEquals(5, ContentPackManifest.V3_CONTENT_KINDS.size());
        assertEquals(1, ContentPackManifest.V4_CONTENT_KINDS.size());
    }

    @Test
    void schemaTwoRejectsEverySchemaThreeContentKind()
    {
        for (String kind : ContentPackManifest.V3_CONTENT_KINDS)
        {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(manifest(2, Map.of(kind, List.of("payload.json")))), kind);
            assertTrue(error.getMessage().contains(kind), error.getMessage());
            assertTrue(error.getMessage().contains("schema_version"), error.getMessage());
        }
    }

    @Test
    void schemaOneRejectsContentSectionAndSchemaThreeKinds()
    {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parse(manifest(1, Map.of(ContentPackManifest.CHAINS, List.of("chains.json")))));
        assertTrue(error.getMessage().contains("schema_version"), error.getMessage());
    }

    @Test
    void schemaThreeAcceptsEveryContentKindInDeclarationOrder()
    {
        ContentPackManifest manifest = parse(manifest(3, allKinds(".json")));
        assertEquals(3, manifest.schemaVersion());
        assertTrue(manifest.isSupported());
        assertTrue(manifest.hasContent());
        for (String kind : ContentPackManifest.CONTENT_KINDS)
        {
            if (ContentPackManifest.V4_CONTENT_KINDS.contains(kind)) continue;
            assertEquals(List.of(kind + ".json"), manifest.contentPaths(kind), kind);
        }
    }

    @Test
    void schemaThreeStillRejectsUnknownContentKind()
    {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parse(manifest(3, Map.of("blocks", List.of("a.json")))));
        assertTrue(error.getMessage().contains("blocks"), error.getMessage());
    }

    @Test
    void futureSchemaIsParsedButUnsupported()
    {
        int future = ContentPackManifest.CURRENT_SCHEMA + 1;
        ContentPackManifest manifest = parse("{\"schema_version\":" + future + "}");
        assertEquals(future, manifest.schemaVersion());
        assertFalse(manifest.isSupported());
    }

    @Test
    void schemaThreePathsAreValidated()
    {
        String traversal = manifest(3, Map.of(ContentPackManifest.EQUILIBRIA,
                List.of("../outside.json")));
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> parse(traversal));
        assertTrue(error.getMessage().contains(".."), error.getMessage());

        String absolutePath = temp.resolve("outside.json").toAbsolutePath().toString();
        String absolute = manifest(3, Map.of(ContentPackManifest.CHAINS, List.of(absolutePath)));
        IllegalArgumentException absoluteError = assertThrows(IllegalArgumentException.class,
                () -> parse(absolute));
        assertTrue(absoluteError.getMessage().contains("relative"), absoluteError.getMessage());
    }

    @Test
    void mergeUnionsSchemaThreeKindsAndKeepsLowerSchema()
    {
        ContentPackManifest first = parse(manifest(3, Map.of(
                ContentPackManifest.IONIC_REACTIONS, List.of("ionic.json"),
                ContentPackManifest.ELECTROLYTES, List.of("ions.json"))));
        ContentPackManifest second = parse(manifest(3, Map.of(
                ContentPackManifest.IONIC_REACTIONS, List.of("ionic.json", "ionic2.json"),
                ContentPackManifest.CHAINS, List.of("chains.json"))));
        ContentPackManifest merged = ContentPackManifest.merge(first, second);
        assertEquals(3, merged.schemaVersion());
        assertEquals(List.of("ionic.json", "ionic2.json"),
                merged.contentPaths(ContentPackManifest.IONIC_REACTIONS));
        assertEquals(List.of("ions.json"), merged.contentPaths(ContentPackManifest.ELECTROLYTES));
        assertEquals(List.of("chains.json"), merged.contentPaths(ContentPackManifest.CHAINS));

        // documented pre-v3 rule: the merged manifest keeps the lower version even
        // though it then carries schema 3 paths; only declared files are gated
        ContentPackManifest older = parse(manifest(2, Map.of(
                ContentPackManifest.REACTIONS, List.of("reactions.json"))));
        ContentPackManifest mixed = ContentPackManifest.merge(older, second);
        assertEquals(2, mixed.schemaVersion());
        assertEquals(List.of("chains.json"), mixed.contentPaths(ContentPackManifest.CHAINS));
        assertEquals(List.of("ionic.json", "ionic2.json"),
                mixed.contentPaths(ContentPackManifest.IONIC_REACTIONS));
    }

    // ---------------------------------------------------------- loader tests --

    @Test
    void schemaThreePackLoadsAllNewKindsAndReportsThem() throws IOException
    {
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.ELECTROLYTES, List.of("ions.json"),
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"),
                        ContentPackManifest.IONIC_REACTIONS, List.of("ionic_reactions.json"),
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"),
                        ContentPackManifest.CHAINS, List.of("chains.json"))),
                Map.of("ions.json", ionsDocument(HYDRON, HYDROXIDE),
                        "equilibria.json", EQUILIBRIA,
                        "ionic_reactions.json", IONIC_REACTIONS,
                        "sandbox_templates.json", SANDBOX_TEMPLATES,
                        "chains.json", CHAINS));
        ContentPackLoadReport report = load(dir);

        assertTrue(report.success(), report.summary());
        assertTrue(report.errors().isEmpty(), firstError(report));
        assertEquals(3, report.schemaVersion());
        assertEquals(2, report.loadedCount(ContentPackLoadReport.ELECTROLYTES));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.EQUILIBRIA));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.IONIC_REACTIONS));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.SANDBOX_TEMPLATES));
        assertEquals(1, report.loadedCount(ContentPackLoadReport.CHAINS));
        assertEquals(0, report.loadedCount(ContentPackLoadReport.REACTIONS));

        assertTrue(ContentPackRegistry.loaded(), "the applied pack is inspectable");
        assertEquals(3, ContentPackRegistry.schemaVersion());
        assertEquals(Set.of("v3_hydron", "v3_hydroxide"),
                ContentPackRegistry.electrolytes().keySet());
        assertEquals(Set.of("v3_water_autoionization"),
                ContentPackRegistry.equilibria().keySet());
        assertEquals(Set.of("v3_neutralization"), ContentPackRegistry.ionicReactions().keySet());
        assertEquals(Set.of("v3_water_formation"), ContentPackRegistry.sandboxTemplates().keySet());
        assertEquals(Set.of("v3_water_chain"), ContentPackRegistry.chains().keySet());
        assertEquals(List.of("v3_water_formation"),
                ContentPackRegistry.chains().get("v3_water_chain").steps());
        assertTrue(report.summary().contains("ionic reaction(s)"), report.summary());
    }

    @Test
    void schemaTwoManifestDeclaringASchemaThreeKindIsRejectedAtomically() throws IOException
    {
        Path dir = writePack(manifest(2, Map.of(
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"))),
                Map.of("sandbox_templates.json", SANDBOX_TEMPLATES));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("sandbox_templates"), firstError(report));
        assertTrue(firstError(report).contains("schema_version"), firstError(report));
        assertFalse(ContentPackRegistry.loaded(), "a rejected manifest must not install a pack");
    }

    @Test
    void unbalancedIonicReactionIsRejected() throws IOException
    {
        String unbalanced = """
                {
                  "schema": 1,
                  "ionic_reactions": [
                    {
                      "id": "v3_bad_charge",
                      "inputs": [{"species": "v3_hydron", "coefficient": 1}],
                      "outputs": [{"species": "v3_hydron", "coefficient": 2}]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.ELECTROLYTES, List.of("ions.json"),
                        ContentPackManifest.IONIC_REACTIONS, List.of("ionic_reactions.json"))),
                Map.of("ions.json", ionsDocument(HYDRON, HYDROXIDE),
                        "ionic_reactions.json", unbalanced));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("charge balanced"), firstError(report));
        assertFalse(ContentPackRegistry.loaded());
    }

    @Test
    void ionicallyUnbalancedElementsAreRejected() throws IOException
    {
        String unbalanced = """
                {
                  "schema": 1,
                  "ionic_reactions": [
                    {
                      "id": "v3_bad_elements",
                      "inputs": [{"species": "water", "coefficient": 1}],
                      "outputs": [{"species": "hydrogen", "coefficient": 1}]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.ELECTROLYTES, List.of("ions.json"),
                        ContentPackManifest.IONIC_REACTIONS, List.of("ionic_reactions.json"))),
                Map.of("ions.json", ionsDocument(HYDRON, HYDROXIDE),
                        "ionic_reactions.json", unbalanced));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("element balanced"), firstError(report));
    }

    @Test
    void unknownSpeciesInIonicReactionIsRejected() throws IOException
    {
        String unknown = """
                {
                  "schema": 1,
                  "ionic_reactions": [
                    {
                      "id": "v3_unknown_species",
                      "inputs": [{"species": "v3_missing_ion", "coefficient": 1}],
                      "outputs": [{"species": "water", "coefficient": 1}]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.IONIC_REACTIONS, List.of("ionic_reactions.json"))),
                Map.of("ionic_reactions.json", unknown));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown input species"), firstError(report));
    }

    @Test
    void malformedEquilibriumAndUnknownFieldAreRejected() throws IOException
    {
        String unknownField = """
                {
                  "schema": 1,
                  "equilibria": [
                    {
                      "id": "v3_bad_equilibrium",
                      "acid": "water",
                      "type": "acid",
                      "strength": "weak",
                      "pka": 14.0,
                      "valid_temperature_k": [273.15, 373.15],
                      "source": "test",
                      "surprise": true
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"))),
                Map.of("equilibria.json", unknownField));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown field"), firstError(report));

        String weakWithoutPka = """
                {
                  "schema": 1,
                  "equilibria": [
                    {
                      "id": "v3_weak_without_pka",
                      "acid": "water",
                      "type": "acid",
                      "strength": "weak",
                      "valid_temperature_k": [273.15, 373.15],
                      "source": "test"
                    }
                  ]
                }
                """;
        Path second = writePack(manifest(3, Map.of(
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"))),
                Map.of("equilibria.json", weakWithoutPka));
        ContentPackLoadReport secondReport = load(second);
        assertFalse(secondReport.success(), secondReport.summary());
        assertTrue(firstError(secondReport).contains("pKa"), firstError(secondReport));
    }

    @Test
    void equilibriumWithUnknownSpeciesIsRejected() throws IOException
    {
        String unknownAcid = """
                {
                  "schema": 1,
                  "equilibria": [
                    {
                      "id": "v3_unknown_acid",
                      "acid": "v3_missing_acid",
                      "type": "acid",
                      "strength": "strong",
                      "valid_temperature_k": [273.15, 373.15],
                      "source": "test"
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"))),
                Map.of("equilibria.json", unknownAcid));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown acid species"), firstError(report));
    }

    @Test
    void sandboxTemplateWithUnknownProductIsRejected() throws IOException
    {
        String badTemplate = """
                {
                  "schema": 1,
                  "templates": [
                    {
                      "id": "v3_bad_template",
                      "family": "ACID_BASE",
                      "slots": [
                        {"key": "acid", "role": "REACTANT",
                         "capabilities": ["STRONG_ACID"], "stoichiometry": 1}
                      ],
                      "products": [{"species": "v3_missing_product", "stoichiometry": 1}]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"))),
                Map.of("sandbox_templates.json", badTemplate));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown substance"), firstError(report));
    }

    @Test
    void chainWithUnknownStepIsRejected() throws IOException
    {
        String badChain = """
                {
                  "schema": 1,
                  "chains": [
                    {
                      "id": "v3_bad_chain",
                      "target": "water",
                      "steps": ["v3_missing_template"]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.CHAINS, List.of("chains.json"))),
                Map.of("chains.json", badChain));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown sandbox template"), firstError(report));
    }

    @Test
    void chainTargetMustBeProducedByTheLastStep() throws IOException
    {
        String badChain = """
                {
                  "schema": 1,
                  "chains": [
                    {
                      "id": "v3_target_mismatch",
                      "target": "hydrogen",
                      "steps": ["v3_water_formation"]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"),
                        ContentPackManifest.CHAINS, List.of("chains.json"))),
                Map.of("sandbox_templates.json", SANDBOX_TEMPLATES,
                        "chains.json", badChain));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("not produced by the last step"), firstError(report));
    }

    @Test
    void unknownDocumentFieldIsRejected() throws IOException
    {
        String badDocument = """
                {
                  "schema": 1,
                  "equilibria": [],
                  "mystery": []
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"))),
                Map.of("equilibria.json", badDocument));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("unknown document field"), firstError(report));
    }

    @Test
    void malformedElectrolyteDocumentIsRejected() throws IOException
    {
        String badIons = """
                {
                  "schema": 1,
                  "ions": [
                    {
                      "id": "v3_bad_ion",
                      "formula": "H",
                      "display_formula": "H+",
                      "charge": 1,
                      "kind": "ANION",
                      "aqueous": true,
                      "elements": {"H": 1},
                      "source": "test",
                      "valid_temperature_k": [373.15, 273.15]
                    }
                  ]
                }
                """;
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.ELECTROLYTES, List.of("ions.json"))),
                Map.of("ions.json", badIons));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("rejected"), firstError(report));
    }

    @Test
    void duplicateIdsInsideOneSchemaThreeKindAreRejected() throws IOException
    {
        List<String> chains = new ArrayList<>();
        for (int i = 0; i < 2; i++)
            chains.add("""
                    {"id": "v3_duplicate_chain", "target": "water",
                     "steps": ["v3_water_formation"]}""");
        String duplicated = "{\"schema\":1,\"chains\":[" + String.join(",", chains) + "]}";
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"),
                        ContentPackManifest.CHAINS, List.of("chains.json"))),
                Map.of("sandbox_templates.json", SANDBOX_TEMPLATES,
                        "chains.json", duplicated));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success(), report.summary());
        assertTrue(firstError(report).contains("duplicate chain id"), firstError(report));
    }

    @Test
    void schemaThreePackDoesNotTouchSubstanceOrReactionTables() throws IOException
    {
        Map<String, String> dumps = Map.of(
                "ions.json", ionsDocument(HYDRON, HYDROXIDE),
                "equilibria.json", EQUILIBRIA,
                "ionic_reactions.json", IONIC_REACTIONS,
                "sandbox_templates.json", SANDBOX_TEMPLATES,
                "chains.json", CHAINS);
        Path dir = writePack(manifest(3, Map.of(
                        ContentPackManifest.ELECTROLYTES, List.of("ions.json"),
                        ContentPackManifest.EQUILIBRIA, List.of("equilibria.json"),
                        ContentPackManifest.IONIC_REACTIONS, List.of("ionic_reactions.json"),
                        ContentPackManifest.SANDBOX_TEMPLATES, List.of("sandbox_templates.json"),
                        ContentPackManifest.CHAINS, List.of("chains.json"))),
                dumps);
        ContentPackLoadReport report = load(dir);
        assertTrue(report.success(), report.summary());
        assertTrue(report.appliedSubstanceIds().isEmpty());
        assertTrue(report.appliedReactionIds().isEmpty());
        assertTrue(SubstanceManager.get("v3_hydron").isEmpty(),
                "electrolytes are declarations, not substance registrations");
        assertTrue(SubstanceManager.get("water").isPresent(),
                "the pre-registered reference substances stay intact");
        assertTrue(report.warnings().isEmpty(), report.warnings().toString());
    }
}
