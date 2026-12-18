package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V3.3 chemical glossary data + loader. The registry is plain Java, so the
 * bundled document, the tolerant loader, the cross-link resolver and reload all
 * run in a headless JUnit JVM.
 */
class GlossaryRegistryTest
{
    private static final List<String> REQUIRED_IDS = List.of(
            "oxidation", "reduction", "half_cell", "nucleophile", "electrophile",
            "catalysis", "activation_energy", "equilibrium", "activity", "mole",
            "equivalent", "polymerization", "esterification", "hydrolysis",
            "route", "alias");

    private static final String TWO_TERMS = """
            {
              "schema": 1,
              "terms": [
                {
                  "id": "alpha",
                  "term_en": "Alpha",
                  "term_zh": "阿尔法",
                  "definition_en": "The first test term.",
                  "definition_zh": "第一个测试词条。",
                  "links": ["beta", "ghost", "alpha", ""]
                },
                {
                  "id": "beta",
                  "term_en": "Beta",
                  "term_zh": "贝塔",
                  "definition_en": "The second test term.",
                  "definition_zh": "第二个测试词条。",
                  "links": []
                }
              ]
            }
            """;

    @TempDir
    Path dataDir;

    @BeforeEach
    void clearBeforeTest()
    {
        GlossaryRegistry.clear();
    }

    @AfterEach
    void clearAfterTest()
    {
        GlossaryRegistry.clear();
    }

    @Test
    void bundledDocumentHasSixteenBilingualTerms()
    {
        assertEquals(16, GlossaryRegistry.loadBuiltin(), "the shipped dictionary must load");
        List<GlossaryRegistry.Term> terms = GlossaryRegistry.all();
        assertTrue(terms.size() >= 12 && terms.size() <= 20,
                "the glossary should ship 12-20 terms, got " + terms.size());
        Set<String> ids = Set.copyOf(terms.stream().map(GlossaryRegistry.Term::id).toList());
        for (String id : REQUIRED_IDS)
            assertTrue(ids.contains(id), "missing required term " + id);
        for (GlossaryRegistry.Term term : terms)
        {
            assertFalse(term.termEn().isBlank(), term.id() + " has no English term");
            assertFalse(term.termZh().isBlank(), term.id() + " has no Chinese term");
            assertFalse(term.definitionEn().isBlank(), term.id() + " has no English definition");
            assertFalse(term.definitionZh().isBlank(), term.id() + " has no Chinese definition");
            assertTrue(term.definitionEn().length() > 20, term.id() + " English definition is too short");
            assertTrue(term.definitionZh().length() > 8, term.id() + " Chinese definition is too short");
        }
    }

    @Test
    void everyBundledLinkResolvesToAShippedTerm()
    {
        GlossaryRegistry.loadBuiltin();
        Set<String> ids = Set.copyOf(GlossaryRegistry.all().stream()
                .map(GlossaryRegistry.Term::id).toList());
        for (GlossaryRegistry.Term term : GlossaryRegistry.all())
        {
            assertFalse(term.links().contains(term.id()), term.id() + " links to itself");
            for (String link : term.links())
                assertTrue(ids.contains(link), term.id() + " links to missing term " + link);
            assertEquals(term.links(), GlossaryRegistry.links(term.id()).stream()
                    .map(GlossaryRegistry.Term::id).toList(),
                    "resolved links of " + term.id() + " must keep the declared order");
        }
    }

    @Test
    void findAndLinksIgnoreUnknownBlankAndSelfReferences()
    {
        assertEquals(2, GlossaryRegistry.loadJson(TWO_TERMS, "test"));

        assertTrue(GlossaryRegistry.find("alpha").isPresent());
        assertEquals("Alpha", GlossaryRegistry.find("alpha").orElseThrow().termEn());
        assertTrue(GlossaryRegistry.find("ghost").isEmpty());
        assertTrue(GlossaryRegistry.find(null).isEmpty());
        assertTrue(GlossaryRegistry.find("  ").isEmpty());

        // beta resolves; ghost, alpha (self) and the blank link are ignored
        assertEquals(List.of("beta"), GlossaryRegistry.links("alpha").stream()
                .map(GlossaryRegistry.Term::id).toList());
        assertTrue(GlossaryRegistry.links("ghost").isEmpty());
        assertTrue(GlossaryRegistry.links(null).isEmpty());
    }

    @Test
    void forwardLinksResolveOnceTheTargetArrives()
    {
        String first = """
                {"schema":1,"terms":[{"id":"one","term_en":"One","term_zh":"一",
                "definition_en":"A term whose link arrives later.","definition_zh":"目标稍后才出现的词条。",
                "links":["two"]}]}
                """;
        String second = """
                {"schema":1,"terms":[{"id":"two","term_en":"Two","term_zh":"二",
                "definition_en":"The later target.","definition_zh":"稍后出现的目标词条。","links":[]}]}
                """;

        assertEquals(1, GlossaryRegistry.loadJson(first, "first"));
        assertTrue(GlossaryRegistry.links("one").isEmpty(), "a missing target is ignored");
        assertEquals(1, GlossaryRegistry.loadJson(second, "second"));
        assertEquals(1, GlossaryRegistry.links("one").size());
        assertEquals("two", GlossaryRegistry.links("one").get(0).id());
    }

    @Test
    void brokenEntriesAreSkippedWithoutFailingTheDocument()
    {
        String mixed = """
                {"schema":1,"terms":[
                  {"id":"good","term_en":"Good","term_zh":"好",
                   "definition_en":"A complete entry.","definition_zh":"完整词条。","links":[]},
                  {"id":"no_definition","term_en":"Incomplete","term_zh":"不完整",
                   "definition_en":"only one language"},
                  {"id":"BAD-ID","term_en":"Bad","term_zh":"坏",
                   "definition_en":"invalid id chars","definition_zh":"非法 id。","links":[]},
                  {"term_en":"No id","term_zh":"无 id",
                   "definition_en":"missing id","definition_zh":"缺少 id。","links":[]}
                ]}
                """;

        assertEquals(1, GlossaryRegistry.loadJson(mixed, "mixed"));
        assertTrue(GlossaryRegistry.find("good").isPresent());
        assertFalse(GlossaryRegistry.find("no_definition").isPresent());
        assertFalse(GlossaryRegistry.find("BAD-ID").isPresent());
        assertEquals(1, GlossaryRegistry.size());
    }

    @Test
    void unsupportedSchemaIsRejectedAndNonSchemaArrayStillLoads()
    {
        String schemaTwo = """
                {"schema":2,"terms":[{"id":"future","term_en":"Future","term_zh":"未来",
                "definition_en":"A document from a newer schema.","definition_zh":"来自更高版本的文档。","links":[]}]}
                """;
        assertEquals(0, GlossaryRegistry.loadJson(schemaTwo, "schema-2"));
        assertTrue(GlossaryRegistry.find("future").isEmpty());

        String bareArray = """
                [{"id":"bare","term_en":"Bare","term_zh":"裸数组",
                "definition_en":"A bare array document.","definition_zh":"裸数组文档。","links":[]}]
                """;
        assertEquals(1, GlossaryRegistry.loadJson(bareArray, "bare-array"));
        assertTrue(GlossaryRegistry.find("bare").isPresent());
    }

    @Test
    void unparsableDocumentNeverThrows()
    {
        assertEquals(0, GlossaryRegistry.loadJson("{not json", "broken"));
        assertEquals(0, GlossaryRegistry.loadJson("", "empty"));
        assertEquals(0, GlossaryRegistry.loadJson("42", "number"));
        assertEquals(0, GlossaryRegistry.loadJson("{\"schema\":1}", "no-terms"));
        assertTrue(GlossaryRegistry.all().isEmpty());
    }

    @Test
    void laterFileOverridesADuplicateId()
    {
        String first = """
                {"schema":1,"terms":[{"id":"same","term_en":"Old","term_zh":"旧",
                "definition_en":"The old definition.","definition_zh":"旧定义。","links":[]}]}
                """;
        String second = """
                {"schema":1,"terms":[{"id":"same","term_en":"New","term_zh":"新",
                "definition_en":"The new definition.","definition_zh":"新定义。","links":[]}]}
                """;
        assertEquals(1, GlossaryRegistry.loadJson(first, "first"));
        assertEquals(1, GlossaryRegistry.loadJson(second, "second"));
        assertEquals(1, GlossaryRegistry.size());
        assertEquals("New", GlossaryRegistry.find("same").orElseThrow().termEn());
    }

    @Test
    void directoryLoadMergesGoodFilesAndSkipsBrokenOnes() throws IOException
    {
        Files.writeString(dataDir.resolve("01-good.json"), TWO_TERMS, StandardCharsets.UTF_8);
        Files.writeString(dataDir.resolve("02-broken.json"), "{oops", StandardCharsets.UTF_8);

        assertEquals(2, GlossaryRegistry.loadDirectory(dataDir));
        assertTrue(GlossaryRegistry.find("alpha").isPresent());
        assertTrue(GlossaryRegistry.find("beta").isPresent());

        GlossaryRegistry.clear();
        assertEquals(0, GlossaryRegistry.loadDirectory(dataDir.resolve("missing")));
        assertEquals(0, GlossaryRegistry.loadDirectory(null));
    }

    @Test
    void reloadRebuildsTheBundledDictionary()
    {
        assertEquals(1, GlossaryRegistry.loadJson(
                "{\"terms\":[{\"id\":\"temporary\",\"term_en\":\"Temporary\",\"term_zh\":\"临时\","
                        + "\"definition_en\":\"A temporary test term.\",\"definition_zh\":\"临时测试词条。\","
                        + "\"links\":[]}]}", "temporary"));
        assertEquals(1, GlossaryRegistry.size());

        assertEquals(16, GlossaryRegistry.reload());
        assertTrue(GlossaryRegistry.find("temporary").isEmpty(), "reload drops earlier documents");
        assertTrue(GlossaryRegistry.find("oxidation").isPresent());
    }

    @Test
    void builtinLoadIsIdempotent()
    {
        int first = GlossaryRegistry.loadBuiltin();
        int second = GlossaryRegistry.loadBuiltin();
        assertEquals(first, second);
        assertEquals(16, GlossaryRegistry.all().size());
        assertTrue(GlossaryRegistry.isLoaded());
    }
}
