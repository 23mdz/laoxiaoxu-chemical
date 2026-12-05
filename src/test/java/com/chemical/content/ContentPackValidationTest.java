package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Negative tests for the content-pack validation: every malformed pack must be
 * rejected atomically (no substance/reaction left behind) and the returned
 * report must stay bounded.
 */
class ContentPackValidationTest
{
    private static final List<String> TOUCHED_SUBSTANCES = new ArrayList<>();
    private static final List<String> TOUCHED_REACTIONS = new ArrayList<>();
    private static Map<String, Boolean> ownedBuiltins;
    private static int counter;

    @TempDir
    Path temp;

    @BeforeAll
    static void prepare()
    {
        ownedBuiltins = ContentPackTestSupport.ensureSubstances("water", "hydrogen");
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
        for (String id : TOUCHED_REACTIONS) ReactionRegistry.remove(id);
        for (String id : TOUCHED_SUBSTANCES) SubstanceManager.remove(id);
        TOUCHED_REACTIONS.clear();
        TOUCHED_SUBSTANCES.clear();
        ContentPackRegistry.reset();
    }

    // ------------------------------------------------------------ helpers --

    private static String substanceJson(String id)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + id + "\",\"name_zh\":\"" + id
                + "\",\"formula\":\"H2O\",\"state\":\"liquid\",\"color\":\"#112233\","
                + "\"density\":1.0,\"molar_mass\":18.02}";
    }

    private static String waterReactionJson(String id)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + id + "\",\"name_zh\":\"" + id
                + "\",\"op\":\"none\",\"inputs\":[{\"id\":\"water\",\"grams\":18.02}],"
                + "\"outputs\":[{\"id\":\"water\",\"grams\":18.02}],"
                + "\"kinetics\":{\"solver\":\"ode\",\"rate_constant_per_s\":0.001}}";
    }

    private static String array(String... entries)
    {
        JsonArray array = new JsonArray();
        for (String entry : entries)
            array.add(JsonParser.parseString(entry).getAsJsonObject());
        return array.toString();
    }

    private static String wrapped(String arrayKey, String arrayJson)
    {
        JsonObject root = new JsonObject();
        root.add(arrayKey, JsonParser.parseString(arrayJson).getAsJsonArray());
        return root.toString();
    }

    private static String manifestV2(Map<String, List<String>> content)
    {
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", 2);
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

    private static String manifestV2(String kind, String file)
    {
        return manifestV2(Map.of(kind, List.of(file)));
    }

    private static String manifestV2(String kind, List<String> files)
    {
        return manifestV2(Map.of(kind, files));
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
        ContentPackLoadReport report = ContentPackLoader.loadDirectory(directory);
        for (String id : report.appliedSubstanceIds())
            if (!TOUCHED_SUBSTANCES.contains(id)) TOUCHED_SUBSTANCES.add(id);
        for (String id : report.appliedReactionIds())
            if (!TOUCHED_REACTIONS.contains(id)) TOUCHED_REACTIONS.add(id);
        return report;
    }

    private static String firstError(ContentPackLoadReport report)
    {
        return report.errors().isEmpty() ? "" : String.join(" | ", report.errors());
    }

    private void registerSubstance(String id)
    {
        SubstanceManager.register(SubstanceManager.parseSubstance(
                JsonParser.parseString(substanceJson(id)).getAsJsonObject()));
        TOUCHED_SUBSTANCES.add(id);
    }

    private void registerReaction(String id)
    {
        Reaction reaction = ReactionRegistry.parse(
                JsonParser.parseString(waterReactionJson(id)).getAsJsonObject());
        ReactionRegistry.register(reaction);
        TOUCHED_REACTIONS.add(id);
    }

    private static void assertRejectedAtomically(ContentPackLoadReport report, String... substanceIds)
    {
        assertFalse(report.success(), report.summary());
        assertFalse(report.errors().isEmpty(), "a rejected pack must explain why");
        for (String id : substanceIds)
            assertTrue(SubstanceManager.get(id).isEmpty(), id + " must not stay registered");
    }

    // ------------------------------------------------------------- tests --

    @Test
    void missingManifestIsRejected() throws IOException
    {
        Path dir = Files.createDirectory(temp.resolve("empty"));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
        assertTrue(firstError(report).contains("content_pack.json"), firstError(report));
    }

    @Test
    void malformedJsonIsRejected() throws IOException
    {
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", "{\"substances\": [ }"));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
    }

    @Test
    void unknownSubstanceReferenceInAReactionIsRejected() throws IOException
    {
        String reaction = "{\"id\":\"bad_unknown_ref\",\"op\":\"none\","
                + "\"inputs\":[{\"id\":\"bad_missing_substance\",\"grams\":10}],"
                + "\"outputs\":[{\"id\":\"bad_missing_substance\",\"grams\":10}],"
                + "\"kinetics\":{\"solver\":\"ode\",\"rate_constant_per_s\":0.001}}";
        Path dir = writePack(manifestV2(Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.REACTIONS, List.of("reactions.json"))),
                Map.of("substances.json", array(substanceJson("bad_unknown_pack_sub")),
                        "reactions.json", wrapped("reactions", array(reaction))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_unknown_pack_sub");
        assertTrue(firstError(report).contains("unknown substance"), firstError(report));
    }

    @Test
    void duplicateSubstanceIdInsideOnePackIsRejected() throws IOException
    {
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json",
                        array(substanceJson("bad_dup_inside"), substanceJson("bad_dup_inside"))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_dup_inside");
        assertTrue(firstError(report).contains("duplicate"), firstError(report));
    }

    @Test
    void duplicateGlobalSubstanceIdIsRejected() throws IOException
    {
        registerSubstance("bad_dup_global");
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", array(substanceJson("bad_dup_global"))));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success());
        assertTrue(firstError(report).contains("already registered"), firstError(report));
        assertTrue(SubstanceManager.get("bad_dup_global").isPresent(),
                "the globally registered substance must stay intact");
    }

    @Test
    void duplicateGlobalReactionIdIsRejected() throws IOException
    {
        registerReaction("bad_dup_reaction");
        Path dir = writePack(manifestV2(ContentPackManifest.REACTIONS, "reactions.json"),
                Map.of("reactions.json",
                        wrapped("reactions", array(waterReactionJson("bad_dup_reaction")))));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success());
        assertTrue(firstError(report).contains("already registered"), firstError(report));
        assertTrue(ReactionRegistry.get("bad_dup_reaction").isPresent());
    }

    @Test
    void pathTraversalIsRejected() throws IOException
    {
        String manifest = "{\"schema_version\":2,\"content\":{\"substances\":[\"../outside.json\"]}}";
        Path dir = writePack(manifest, Map.of());
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
        assertTrue(firstError(report).contains(".."), firstError(report));
    }

    @Test
    void absoluteContentPathIsRejected() throws IOException
    {
        String absolute = temp.resolve("outside.json").toAbsolutePath().toString();
        String manifest = manifestV2(ContentPackManifest.SUBSTANCES, absolute);
        Path dir = writePack(manifest, Map.of());
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
        assertTrue(firstError(report).contains("relative"), firstError(report));
    }

    @Test
    void nonJsonContentFileIsRejected() throws IOException
    {
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.txt"),
                Map.of("substances.txt", array(substanceJson("bad_txt_sub"))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_txt_sub");
        assertTrue(firstError(report).contains(".json"), firstError(report));
    }

    @Test
    void oversizedFileIsRejected() throws IOException
    {
        String base = array(substanceJson("bad_big_sub"));
        StringBuilder padded = new StringBuilder(base);
        while (padded.length() <= ContentPack.MAX_FILE_BYTES) padded.append(' ');
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", padded.toString()));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_big_sub");
        assertTrue(firstError(report).contains("limit"), firstError(report));
    }

    @Test
    void fileAtTheExactSizeLimitIsAccepted() throws IOException
    {
        String base = array(substanceJson("bad_exact_sub"));
        StringBuilder padded = new StringBuilder(base);
        while (padded.length() < ContentPack.MAX_FILE_BYTES) padded.append(' ');
        assertEquals(ContentPack.MAX_FILE_BYTES, padded.length());
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", padded.toString()));
        ContentPackLoadReport report = load(dir);
        assertTrue(report.success(), report.summary());
        assertTrue(SubstanceManager.get("bad_exact_sub").isPresent());
    }

    @Test
    void tooManyDeclaredFilesIsRejected() throws IOException
    {
        List<String> paths = new ArrayList<>();
        for (int i = 0; i <= ContentPack.MAX_FILES_PER_PACK; i++) paths.add("file" + i + ".json");
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, paths), Map.of());
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
        assertTrue(firstError(report).contains(String.valueOf(ContentPack.MAX_FILES_PER_PACK)),
                firstError(report));
    }

    @Test
    void tooManyEntriesIsRejected() throws IOException
    {
        StringBuilder entries = new StringBuilder("[");
        for (int i = 0; i < ContentPack.MAX_CONTENT_ENTRIES; i++) entries.append("{}, ");
        entries.append("{}]");
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", entries.toString()));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report);
        assertTrue(firstError(report).contains(String.valueOf(ContentPack.MAX_CONTENT_ENTRIES)),
                firstError(report));
    }

    @Test
    void nonFiniteNumberIsRejected() throws IOException
    {
        String entry = "{\"id\":\"bad_nan_sub\",\"formula\":\"H2O\",\"state\":\"liquid\","
                + "\"color\":\"#112233\",\"molar_mass\":\"NaN\"}";
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "substances.json"),
                Map.of("substances.json", array(entry)));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_nan_sub");
        assertTrue(firstError(report).contains("non-finite"), firstError(report));
    }

    @Test
    void futureSchemaIsRejectedWithoutCrashing() throws IOException
    {
        JsonObject manifest = new JsonObject();
        manifest.addProperty("schema_version", 99);
        Path dir = writePack(manifest.toString(),
                Map.of("substances.json", array(substanceJson("bad_future_sub"))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_future_sub");
        assertTrue(firstError(report).contains("schema"), firstError(report));
    }

    @Test
    void contentSectionOnSchemaOneIsRejected() throws IOException
    {
        String manifest = "{\"schema_version\":1,\"content\":{\"substances\":[\"substances.json\"]}}";
        Path dir = writePack(manifest,
                Map.of("substances.json", array(substanceJson("bad_v1_content_sub"))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_v1_content_sub");
    }

    @Test
    void failedPackLeavesNoPartiallyRegisteredSubstances() throws IOException
    {
        String reaction = "{\"id\":\"bad_partial_rxn\",\"op\":\"none\","
                + "\"inputs\":[{\"id\":\"bad_partial_a\",\"grams\":18.02}],"
                + "\"outputs\":[{\"id\":\"bad_missing_partner\",\"grams\":18.02}],"
                + "\"kinetics\":{\"solver\":\"ode\",\"rate_constant_per_s\":0.001}}";
        Path dir = writePack(manifestV2(Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.REACTIONS, List.of("reactions.json"))),
                Map.of("substances.json",
                                array(substanceJson("bad_partial_a"), substanceJson("bad_partial_b")),
                        "reactions.json", wrapped("reactions", array(reaction))));
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_partial_a", "bad_partial_b");
        assertTrue(ReactionRegistry.get("bad_partial_rxn").isEmpty());
        assertFalse(report.appliedSubstanceIds().contains("bad_partial_a"));
    }

    @Test
    void reportListsAreBoundedAndFlagTruncation() throws IOException
    {
        List<String> paths = new ArrayList<>();
        for (int i = 0; i < 200; i++) paths.add("missing" + i + ".json");
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, paths), Map.of());
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success());
        assertTrue(report.errors().size() <= ContentPackLoadReport.MAX_REPORT_ENTRIES,
                "errors were not bounded: " + report.errors().size());
        assertTrue(report.truncated(), "truncation must be flagged");
    }

    @Test
    void v1ManifestStillAppliesItsDeletionList() throws IOException
    {
        registerSubstance("v1_deleted_substance");
        assertTrue(SubstanceManager.get("v1_deleted_substance").isPresent());
        String manifest = "{\"schema_version\":1,\"disabled\":[\"v1_deleted_substance\"]}";
        Path dir = writePack(manifest, Map.of());
        ContentPackLoadReport report = load(dir);
        assertTrue(report.success(), report.summary());
        assertTrue(SubstanceManager.get("v1_deleted_substance").isEmpty());
        assertTrue(report.removedIds().contains("v1_deleted_substance"));
        assertTrue(report.warnings().stream().anyMatch(warning -> warning.contains("deletion-only")),
                report.warnings().toString());
    }

    @Test
    void routeWithUnknownStepIsRejected() throws IOException
    {
        String route = "{\"id\":\"bad_route\",\"target\":\"water\","
                + "\"raw_materials\":[\"water\"],\"steps\":[\"missing_reaction_step\"]}";
        Path dir = writePack(manifestV2(ContentPackManifest.ROUTES, "routes.json"),
                Map.of("routes.json", wrapped("routes", array(route))));
        ContentPackLoadReport report = load(dir);
        assertFalse(report.success());
        assertTrue(firstError(report).contains("not a known reaction"), firstError(report));
    }

    @Test
    void symbolicLinkEscapeIsRejected() throws IOException
    {
        Path outside = Files.writeString(temp.resolve("outside.json"),
                array(substanceJson("bad_symlink_sub")), StandardCharsets.UTF_8);
        Path dir = writePack(manifestV2(ContentPackManifest.SUBSTANCES, "link.json"), Map.of());
        Path link = dir.resolve("link.json");
        try
        {
            Files.createSymbolicLink(link, outside);
        }
        catch (IOException | UnsupportedOperationException e)
        {
            Assumptions.assumeTrue(false, "symbolic links are not available: " + e);
        }
        ContentPackLoadReport report = load(dir);
        assertRejectedAtomically(report, "bad_symlink_sub");
    }
}
