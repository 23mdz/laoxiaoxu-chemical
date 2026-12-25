package com.chemical.content;

import com.chemical.chemistry.SubstanceManager;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Schema 4 {@code guides}: read-only guide documents whose text fields are
 * translation keys.
 *
 * <p>Covers manifest gating (schema 1-3 keep their meaning and reject the
 * schema 4 kind), valid/empty/broken/missing guide files, per-guide limits,
 * duplicate ids inside and across packs, P2a isolation (a bad guide only
 * empties the guides partition, gameplay stays applied, earlier guides are
 * untouched), explicit disabling through the existing disabled/removed list,
 * and the built-in 5-chapter/20-page lab manual matching the existing
 * {@code chemical.guide.*} keys.</p>
 */
class ContentPackGuideTest
{
    private static final String GUIDE_ID = "test_guide";
    private static int counter;
    private static int substanceCounter;
    private final List<String> cleanupSubstances = new ArrayList<>();

    @TempDir
    Path temp;

    @BeforeEach
    @AfterEach
    void cleanup()
    {
        for (String id : cleanupSubstances) SubstanceManager.remove(id);
        cleanupSubstances.clear();
        ContentPackLoader.clearTrackingForTests();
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

    private static String firstWarning(ContentPackLoadReport report)
    {
        return String.join(" | ", report.warnings());
    }

    private static String substanceJson(String id)
    {
        return "{\"id\":\"" + id + "\",\"name_en\":\"" + id + "\",\"name_zh\":\"" + id
                + "\",\"formula\":\"H2O\",\"state\":\"liquid\",\"color\":\"#112233\","
                + "\"density\":1.0,\"molar_mass\":18.0}";
    }

    private String nextSubstanceId()
    {
        String id = "p2a_guide_sub_" + (++substanceCounter);
        cleanupSubstances.add(id);
        return id;
    }

    private static JsonObject page(String titleKey, String... lineKeys)
    {
        JsonObject page = new JsonObject();
        page.addProperty("title_key", titleKey);
        JsonArray lines = new JsonArray();
        for (String key : lineKeys) lines.add(key);
        page.add("line_keys", lines);
        return page;
    }

    private static JsonObject chapter(String titleKey, JsonObject... pages)
    {
        JsonObject chapter = new JsonObject();
        chapter.addProperty("title_key", titleKey);
        JsonArray array = new JsonArray();
        for (JsonObject page : pages) array.add(page);
        chapter.add("pages", array);
        return chapter;
    }

    private static JsonObject guide(String id, JsonObject... chapters)
    {
        JsonObject guide = new JsonObject();
        guide.addProperty("id", id);
        guide.addProperty("version", 1);
        guide.addProperty("title_key", "chemical.guide.test.title");
        JsonArray array = new JsonArray();
        for (JsonObject chapter : chapters) array.add(chapter);
        guide.add("chapters", array);
        return guide;
    }

    private static String guidesDocument(JsonObject... guides)
    {
        JsonObject document = new JsonObject();
        document.addProperty("schema", 1);
        JsonArray array = new JsonArray();
        for (JsonObject guide : guides) array.add(guide);
        document.add("guides", array);
        return document.toString();
    }

    private Path simplePack(String guideId, String... lineKeys) throws IOException
    {
        return writePack(manifest(4, Map.of(ContentPackManifest.GUIDES, List.of("guides.json"))),
                Map.of("guides.json", guidesDocument(guide(guideId,
                        chapter("chemical.guide.test.chapter",
                                page("chemical.guide.test.page", lineKeys))))));
    }

    // ------------------------------------------------------- manifest gating --

    @Test
    void schemaThreeAndOlderRejectTheGuidesKind()
    {
        for (int schema : new int[]{2, 3})
        {
            IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                    () -> parse(manifest(schema, Map.of(ContentPackManifest.GUIDES,
                            List.of("guides.json")))), "schema " + schema);
            assertTrue(error.getMessage().contains(ContentPackManifest.GUIDES),
                    error.getMessage());
            assertTrue(error.getMessage().contains("schema_version"), error.getMessage());
        }
        ContentPackManifest schemaOne = parse("{\"schema_version\":1}");
        assertEquals(1, schemaOne.schemaVersion());
        assertTrue(schemaOne.contentPaths(ContentPackManifest.GUIDES).isEmpty());
    }

    @Test
    void schemaFourAcceptsGuidesAndStillCarriesSchemaThreeKinds()
    {
        ContentPackManifest manifest = parse(manifest(4, Map.of(
                ContentPackManifest.GUIDES, List.of("guides.json"),
                ContentPackManifest.CHAINS, List.of("chains.json"))));
        assertTrue(manifest.isSupported());
        assertEquals(4, manifest.schemaVersion());
        assertEquals(List.of("guides.json"), manifest.contentPaths(ContentPackManifest.GUIDES));
        assertEquals(List.of("chains.json"), manifest.contentPaths(ContentPackManifest.CHAINS));
        assertTrue(ContentPackManifest.CONTENT_KINDS.contains(ContentPackManifest.GUIDES));
        assertEquals(List.of(ContentPackManifest.GUIDES), ContentPackManifest.V4_CONTENT_KINDS);
    }

    // --------------------------------------------------------- valid guides --

    @Test
    void validGuidePackIsParsedReportedAndInstalled() throws IOException
    {
        String document = guidesDocument(
                guide("g1",
                        chapter("chemical.guide.test.c1",
                                page("chemical.guide.test.p1", "chemical.guide.test.l1",
                                        "chemical.guide.test.l2"),
                                page("chemical.guide.test.p2", "chemical.guide.test.l3")),
                        chapter("chemical.guide.test.c2",
                                page("chemical.guide.test.p3", "chemical.guide.test.l4"))),
                guide("g2",
                        chapter("chemical.guide.test.c3",
                                page("chemical.guide.test.p4", "chemical.guide.test.l5"))));
        Path dir = writePack(manifest(4, Map.of(ContentPackManifest.GUIDES,
                        List.of("guides.json"))),
                Map.of("guides.json", document));
        ContentPackLoadReport report = load(dir);

        assertTrue(report.success(), report.summary());
        assertEquals(4, report.schemaVersion());
        assertEquals(2, report.loadedCount(ContentPackLoadReport.GUIDES));
        assertTrue(report.summary().contains("2 guide(s)"), report.summary());
        assertEquals(2, ContentPackRuntime.guides().size());
        ContentPackGuide g1 = ContentPackRuntime.findGuide("g1").orElseThrow();
        assertEquals(1, g1.version());
        assertEquals("chemical.guide.test.title", g1.titleKey());
        assertEquals(2, g1.chapters().size());
        assertEquals("chemical.guide.test.c1", g1.chapters().get(0).titleKey());
        assertEquals(2, g1.chapters().get(0).pages().size());
        assertEquals(List.of("chemical.guide.test.l1", "chemical.guide.test.l2"),
                g1.chapters().get(0).pages().get(0).lineKeys());
        assertTrue(ContentPackRuntime.findGuide("missing").isEmpty());
        assertTrue(ContentPackRuntime.findGuide(null).isEmpty());
    }

    @Test
    void emptyGuidesArrayIsAcceptedWithoutInstallingAGuide() throws IOException
    {
        Path dir = writePack(manifest(4, Map.of(ContentPackManifest.GUIDES,
                        List.of("guides.json"))),
                Map.of("guides.json", guidesDocument()));
        ContentPackLoadReport report = load(dir);

        assertTrue(report.success(), report.summary());
        assertEquals(0, report.loadedCount(ContentPackLoadReport.GUIDES));
        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.findGuide(GUIDE_ID).isEmpty());
    }

    @Test
    void guideFilesDoNotNeedASchemaThreeContentSection() throws IOException
    {
        // Schema 4 + guides alone, and schema 3 without guides, both stay valid.
        Path guideDir = simplePack(GUIDE_ID, "chemical.guide.test.line");
        assertTrue(load(guideDir).success());
        ContentPackRuntime.reset();
        ContentPackRegistry.reset();

        Path legacyDir = writePack("{\"schema_version\":3}", Map.of());
        ContentPackLoadReport legacy = load(legacyDir);
        assertTrue(legacy.success(), legacy.summary());
        assertTrue(ContentPackRuntime.guides().isEmpty());
    }

    // --------------------------------------------------------- broken guides --

    @Test
    void malformedGuideJsonOnlyRejectsTheGuidePartition() throws IOException
    {
        String substance = nextSubstanceId();
        Path dir = writePack(manifest(4, Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.GUIDES, List.of("guides.json"))),
                Map.of("substances.json", "[" + substanceJson(substance) + "]",
                        "guides.json", "{\"schema\":1,\"guides\":["));
        ContentPackLoadReport report = load(dir);

        // P2a (ADR-001 D4): the bad guide empties only the guides partition;
        // the same pack's gameplay content still lands.
        assertFalse(report.success(), report.summary());
        assertTrue(report.gameplayApplied(), report.summary());
        assertTrue(report.appliedGameplayOnly(), report.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.REJECTED, report.guideStatus());
        assertTrue(SubstanceManager.get(substance).isPresent(), "gameplay substance must be applied");
        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared());
        assertTrue(ContentPackRuntime.guideRejected());
        assertTrue(firstWarning(report).contains("invalid JSON"), firstWarning(report));
        assertTrue(report.errors().isEmpty(), "guide errors are warnings, not gameplay errors");
    }

    @Test
    void unknownDocumentFieldsAndWrongDocumentSchemaOnlyRejectGuides() throws IOException
    {
        List<String> documents = List.of(
                "{\"schema\":1,\"guides\":[],\"extra\":true}",
                "{\"schema\":2,\"guides\":[]}",
                "{\"schema\":1}");
        List<String> expected = List.of("unknown document field", "unsupported document schema",
                "missing 'guides' array");
        for (int i = 0; i < documents.size(); i++)
        {
            String substance = nextSubstanceId();
            Path dir = writePack(manifest(4, Map.of(
                            ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                            ContentPackManifest.GUIDES, List.of("guides.json"))),
                    Map.of("substances.json", "[" + substanceJson(substance) + "]",
                            "guides.json", documents.get(i)));
            ContentPackLoadReport report = load(dir);
            assertFalse(report.success(), report.summary());
            assertTrue(report.appliedGameplayOnly(), report.summary());
            assertEquals(ContentPackLoadReport.GuideStatus.REJECTED, report.guideStatus());
            assertTrue(SubstanceManager.get(substance).isPresent(),
                    "gameplay substance must be applied for " + expected.get(i));
            assertTrue(firstWarning(report).contains(expected.get(i)), firstWarning(report));
        }
    }

    @Test
    void badGuideEntriesAreRejected()
    {
        List<String> labels = new ArrayList<>();
        List<JsonObject> variants = new ArrayList<>();

        JsonObject missingId = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        missingId.remove("id");
        labels.add("missing id");
        variants.add(missingId);

        JsonObject blankId = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        blankId.addProperty("id", "  ");
        labels.add("blank id");
        variants.add(blankId);

        JsonObject zeroVersion = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        zeroVersion.addProperty("version", 0);
        labels.add("zero version");
        variants.add(zeroVersion);

        JsonObject fractionalVersion = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        fractionalVersion.addProperty("version", 1.5);
        labels.add("fractional version");
        variants.add(fractionalVersion);

        JsonObject stringVersion = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        stringVersion.addProperty("version", "one");
        labels.add("string version");
        variants.add(stringVersion);

        JsonObject blankTitle = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        blankTitle.addProperty("title_key", " ");
        labels.add("blank guide title key");
        variants.add(blankTitle);

        JsonObject noChapters = guide(GUIDE_ID);
        labels.add("no chapters");
        variants.add(noChapters);

        JsonObject noPages = guide(GUIDE_ID, chapter("chemical.guide.test.c"));
        labels.add("no pages");
        variants.add(noPages);

        JsonObject noLines = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p")));
        labels.add("no lines");
        variants.add(noLines);

        JsonObject blankLine = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        blankLine.getAsJsonArray("chapters").get(0).getAsJsonObject()
                .getAsJsonArray("pages").get(0).getAsJsonObject()
                .getAsJsonArray("line_keys").set(0, JsonParser.parseString("\" \""));
        labels.add("blank line key");
        variants.add(blankLine);

        JsonObject unknownField = guide(GUIDE_ID,
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        unknownField.addProperty("unexpected", true);
        labels.add("unknown guide field");
        variants.add(unknownField);

        JsonObject tooManyChapters = guide(GUIDE_ID);
        JsonArray chapterArray = new JsonArray();
        for (int i = 0; i <= ContentPackGuide.MAX_CHAPTERS; i++)
            chapterArray.add(chapter("chemical.guide.test.c" + i,
                    page("chemical.guide.test.p", "chemical.guide.test.l")));
        tooManyChapters.add("chapters", chapterArray);
        labels.add("too many chapters");
        variants.add(tooManyChapters);

        JsonObject tooManyPages = guide(GUIDE_ID);
        JsonArray pagesArray = new JsonArray();
        for (int i = 0; i <= ContentPackGuide.MAX_PAGES_PER_CHAPTER; i++)
            pagesArray.add(page("chemical.guide.test.p" + i, "chemical.guide.test.l"));
        JsonObject tooManyPagesChapter = new JsonObject();
        tooManyPagesChapter.addProperty("title_key", "chemical.guide.test.c");
        tooManyPagesChapter.add("pages", pagesArray);
        tooManyPages.add("chapters", new JsonArray());
        tooManyPages.getAsJsonArray("chapters").add(tooManyPagesChapter);
        labels.add("too many pages per chapter");
        variants.add(tooManyPages);

        JsonObject tooManyTotalPages = guide(GUIDE_ID);
        JsonArray totalChapterArray = new JsonArray();
        for (int c = 0; c < 5; c++)
        {
            JsonArray chapterPages = new JsonArray();
            for (int p = 0; p < ContentPackGuide.MAX_PAGES_PER_CHAPTER; p++)
                chapterPages.add(page("chemical.guide.test.p" + p, "chemical.guide.test.l"));
            JsonObject chapter = new JsonObject();
            chapter.addProperty("title_key", "chemical.guide.test.c" + c);
            chapter.add("pages", chapterPages);
            totalChapterArray.add(chapter);
        }
        tooManyTotalPages.add("chapters", totalChapterArray);
        labels.add("too many total pages");
        variants.add(tooManyTotalPages);

        JsonObject tooManyLines = guide(GUIDE_ID, chapter("chemical.guide.test.c",
                page("chemical.guide.test.p")));
        JsonArray tooManyLineArray = tooManyLines.getAsJsonArray("chapters").get(0)
                .getAsJsonObject().getAsJsonArray("pages").get(0).getAsJsonObject()
                .getAsJsonArray("line_keys");
        for (int i = 0; i <= ContentPackGuide.MAX_LINES_PER_PAGE; i++)
            tooManyLineArray.add("chemical.guide.test.l" + i);
        labels.add("too many lines");
        variants.add(tooManyLines);

        for (int i = 0; i < variants.size(); i++)
        {
            String label = labels.get(i);
            String substance = nextSubstanceId();
            try
            {
                Path dir = writePack(manifest(4, Map.of(
                                ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                                ContentPackManifest.GUIDES, List.of("guides.json"))),
                        Map.of("substances.json", "[" + substanceJson(substance) + "]",
                                "guides.json", guidesDocument(variants.get(i))));
                ContentPackLoadReport report = load(dir);
                assertFalse(report.success(), label + ": " + report.summary());
                assertTrue(report.appliedGameplayOnly(), label + ": " + report.summary());
                assertTrue(SubstanceManager.get(substance).isPresent(),
                        label + ": gameplay must still apply");
                assertTrue(firstWarning(report).contains("guides[0]"),
                        label + ": " + firstWarning(report));
            }
            catch (IOException e)
            {
                throw new AssertionError(label + " could not be written", e);
            }
        }
        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRegistry.loaded(), "the gameplay partition was applied");
    }

    @Test
    void missingGuideFileOnlyRejectsTheGuidePartition() throws IOException
    {
        String substance = nextSubstanceId();
        Path dir = writePack(manifest(4, Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.GUIDES, List.of("guides/missing.json"))),
                Map.of("substances.json", "[" + substanceJson(substance) + "]"));
        ContentPackLoadReport report = load(dir);

        assertFalse(report.success(), report.summary());
        assertTrue(report.appliedGameplayOnly(), report.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.REJECTED, report.guideStatus());
        assertTrue(SubstanceManager.get(substance).isPresent(), "gameplay substance must be applied");
        assertTrue(firstWarning(report).contains("content file not found"), firstWarning(report));
        assertTrue(ContentPackRuntime.guides().isEmpty());
    }

    // -------------------------------------------------------------- atomicity --

    @Test
    void rejectedGuidePacksLeavePreviouslyAppliedGuideUntouched() throws IOException
    {
        Path good = simplePack("stable_guide", "chemical.guide.stable.line");
        assertTrue(load(good).success());
        assertEquals(List.of("chemical.guide.stable.line"),
                ContentPackRuntime.findGuide("stable_guide").orElseThrow()
                        .chapters().get(0).pages().get(0).lineKeys());

        JsonObject bad = guide("stable_guide",
                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                        "chemical.guide.test.l")));
        bad.remove("id");
        Path badGuide = writePack(manifest(4, Map.of(ContentPackManifest.GUIDES,
                        List.of("guides.json"))),
                Map.of("guides.json", guidesDocument(bad)));
        ContentPackLoadReport failed = load(badGuide);
        assertFalse(failed.success(), failed.summary());
        assertTrue(failed.appliedGameplayOnly(), failed.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.REJECTED, failed.guideStatus());
        assertEquals(List.of("chemical.guide.stable.line"),
                ContentPackRuntime.findGuide("stable_guide").orElseThrow()
                        .chapters().get(0).pages().get(0).lineKeys());
        String packIdAfterBad = ContentPackRegistry.packId();

        // A future schema version is rejected before reading the guide file.
        Path future = writePack(manifest(5, Map.of(ContentPackManifest.GUIDES,
                        List.of("guides.json"))),
                Map.of("guides.json", guidesDocument(guide("future_guide",
                        chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                                "chemical.guide.test.l"))))));
        ContentPackLoadReport futureReport = load(future);
        assertFalse(futureReport.success(), futureReport.summary());
        assertEquals(ContentPackLoadReport.GameplayStatus.REJECTED,
                futureReport.gameplayStatus());
        assertTrue(firstError(futureReport).contains("newer than supported schema"),
                firstError(futureReport));
        assertEquals(packIdAfterBad, ContentPackRegistry.packId(),
                "a rejected manifest must not replace the registry snapshot");
        assertEquals(1, ContentPackRuntime.guides().size());
        assertTrue(ContentPackRuntime.findGuide("future_guide").isEmpty());
    }

    @Test
    void duplicateGuideIdsInsideOnePackOnlyRejectGuides() throws IOException
    {
        String substance = nextSubstanceId();
        Path dir = writePack(manifest(4, Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.GUIDES, List.of("first.json", "second.json"))),
                Map.of("substances.json", "[" + substanceJson(substance) + "]",
                        "first.json", guidesDocument(guide("dup_guide",
                                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                                        "chemical.guide.test.l")))),
                        "second.json", guidesDocument(guide("dup_guide",
                                chapter("chemical.guide.test.c2", page("chemical.guide.test.p2",
                                        "chemical.guide.test.l2"))))));
        ContentPackLoadReport report = load(dir);

        assertFalse(report.success(), report.summary());
        assertTrue(report.appliedGameplayOnly(), report.summary());
        assertTrue(SubstanceManager.get(substance).isPresent(), "gameplay substance must be applied");
        assertTrue(firstWarning(report).contains("duplicate guide id 'dup_guide'"),
                firstWarning(report));
        assertTrue(ContentPackRuntime.guides().isEmpty());
    }

    @Test
    void duplicateGuideIdsAcrossPacksOnlyRejectTheLaterGuides() throws IOException
    {
        Path first = simplePack("shared_guide", "chemical.guide.first.line");
        assertTrue(load(first).success());

        String substance = nextSubstanceId();
        Path second = writePack(manifest(4, Map.of(
                        ContentPackManifest.SUBSTANCES, List.of("substances.json"),
                        ContentPackManifest.GUIDES, List.of("guides.json"))),
                Map.of("substances.json", "[" + substanceJson(substance) + "]",
                        "guides.json", guidesDocument(guide("shared_guide",
                                chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                                        "chemical.guide.second.line"))))));
        ContentPackLoadReport report = load(second);

        assertFalse(report.success(), report.summary());
        assertTrue(report.appliedGameplayOnly(), report.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.REJECTED, report.guideStatus());
        assertTrue(SubstanceManager.get(substance).isPresent(), "second pack gameplay must apply");
        assertTrue(firstWarning(report).contains("duplicate guide id 'shared_guide'"),
                firstWarning(report));
        assertEquals(List.of("chemical.guide.first.line"),
                ContentPackRuntime.findGuide("shared_guide").orElseThrow()
                        .chapters().get(0).pages().get(0).lineKeys());
    }

    // --------------------------------------------------- explicit disabling --

    @Test
    void manifestDisabledListMatchingGuideIdDisablesItAndSignalsState() throws IOException
    {
        Path dir = writePack("""
                {"schema_version":4,"disabled":["p2a_disabled_guide"],
                 "content":{"guides":["guides.json"]}}
                """,
                Map.of("guides.json", guidesDocument(guide("p2a_disabled_guide",
                        chapter("chemical.guide.test.c", page("chemical.guide.test.p",
                                "chemical.guide.test.l"))))));
        ContentPackLoadReport report = load(dir);

        assertTrue(report.success(), report.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.APPLIED, report.guideStatus());
        assertEquals(0, report.loadedCount(ContentPackLoadReport.GUIDES));
        assertTrue(ContentPackRuntime.guides().isEmpty(), "disabled guide must not be installed");
        assertTrue(ContentPackRuntime.guideDeclared(), "the guides section is still declared");
        assertTrue(ContentPackRuntime.guideDisabledSignal());
        assertFalse(ContentPackRuntime.guideRejected());
        assertTrue(firstWarning(report).contains("disabled"), firstWarning(report));
    }

    @Test
    void crossPackDisabledListMatchingGuideIdHidesGuideButKeepsGameplay() throws IOException
    {
        Path first = simplePack("p2a_shared_disable_guide", "chemical.guide.shared.line");
        assertTrue(load(first).success());
        assertEquals(1, ContentPackRuntime.guides().size());

        String substance = nextSubstanceId();
        Path second = writePack("""
                {"schema_version":4,"disabled":["p2a_shared_disable_guide"],
                 "content":{"substances":["substances.json"]}}
                """,
                Map.of("substances.json", "[" + substanceJson(substance) + "]"));
        ContentPackLoadReport report = load(second);

        assertTrue(report.success(), report.summary());
        assertEquals(ContentPackLoadReport.GuideStatus.NONE, report.guideStatus());
        assertTrue(SubstanceManager.get(substance).isPresent(), "gameplay must still apply");
        assertTrue(ContentPackRuntime.guides().isEmpty(), "disabled guide must be hidden");
        assertTrue(ContentPackRuntime.findGuide("p2a_shared_disable_guide").isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared());
        assertTrue(ContentPackRuntime.guideDisabledSignal());
    }

    @Test
    void deletionOnlyRemovedListMatchingGuideIdDisablesAnInstalledGuide() throws IOException
    {
        Path first = simplePack("p2a_removed_guide", "chemical.guide.removed.line");
        assertTrue(load(first).success());
        assertEquals(1, ContentPackRuntime.guides().size());

        ContentPackLoader.apply(ContentPackManifest.parse(JsonParser.parseString(
                "{\"schema_version\":1,\"removed\":[\"p2a_removed_guide\"]}")
                .getAsJsonObject()));

        assertTrue(ContentPackRuntime.guides().isEmpty());
        assertTrue(ContentPackRuntime.guideDeclared());
        assertTrue(ContentPackRuntime.guideDisabledSignal());
    }

    // -------------------------------------------------- built-in lab manual --

    @Test
    void builtInLabManualGuideKeepsTheFiveChapterTwentyPageStructure() throws IOException
    {
        Path data = ContentPackTestSupport.DATA_CHEMICAL;
        assertTrue(Files.isRegularFile(data.resolve("content_pack.json")),
                "the mod ships data/chemical/content_pack.json");
        ContentPack pack = ContentPack.load(data, PackIdentity.Source.BASE_OFFICIAL);
        assertEquals(4, pack.manifest().schemaVersion());
        assertEquals(1, pack.guides().size(), "the built-in pack declares one guide");
        ContentPackLoadReport report = pack.apply();
        assertTrue(report.success(), report.summary());
        assertEquals(1, report.loadedCount(ContentPackLoadReport.GUIDES));
        assertTrue(report.summary().contains("1 guide(s)"), report.summary());

        ContentPackGuide guide = ContentPackRuntime.findGuide("chemical_lab_manual").orElseThrow();
        assertEquals(1, guide.version());
        assertEquals("chemical.lab_manual.title", guide.titleKey());
        assertEquals(5, guide.chapters().size());
        assertEquals(20, ContentPackRuntime.guides().get(0).chapters().stream()
                .mapToInt(chapter -> chapter.pages().size()).sum());

        Path langFile = data.getParent().getParent().resolve("assets").resolve("chemical")
                .resolve("lang").resolve("en_us.json");
        JsonObject lang = JsonParser.parseString(Files.readString(langFile,
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertTrue(lang.has(guide.titleKey()), guide.titleKey());

        int[] pagesPerChapter = {4, 3, 3, 5, 5};
        int[] linesPerPage = {4, 4, 4, 4, 2};
        int totalLines = 0;
        for (int c = 0; c < pagesPerChapter.length; c++)
        {
            ContentPackGuide.Chapter chapter = guide.chapters().get(c);
            assertEquals("chemical.guide.chapter." + (c + 1), chapter.titleKey());
            assertTrue(lang.has(chapter.titleKey()), chapter.titleKey());
            assertEquals(pagesPerChapter[c], chapter.pages().size(), "chapter " + (c + 1));
            for (int p = 0; p < chapter.pages().size(); p++)
            {
                ContentPackGuide.Page page = chapter.pages().get(p);
                String pageKey = "chemical.guide.page." + (c + 1) + "." + (p + 1) + ".title";
                assertEquals(pageKey, page.titleKey());
                assertTrue(lang.has(page.titleKey()), page.titleKey());
                assertEquals(linesPerPage[c], page.lineKeys().size(),
                        pageKey + " lines");
                for (int line = 0; line < page.lineKeys().size(); line++)
                {
                    String lineKey = "chemical.guide.page." + (c + 1) + "." + (p + 1)
                            + ".line." + (line + 1);
                    assertEquals(lineKey, page.lineKeys().get(line));
                    assertTrue(lang.has(lineKey), lineKey);
                    totalLines++;
                }
            }
        }
        assertEquals(20, guide.chapters().stream().mapToInt(chapter -> chapter.pages().size()).sum());
        assertEquals(70, totalLines, "the legacy 5/20 pages carry 70 line keys");
        assertTrue(lang.has("chemical.lab_manual.title"));
    }
}
