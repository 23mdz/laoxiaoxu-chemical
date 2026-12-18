package com.chemical.chemistry;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V16 glossary keyword search: the shipped {@code route} and {@code alias}
 * terms, declared aliases, tolerant alias parsing and the backward-compatible
 * six-argument term shape.
 */
class GlossarySearchTest
{
    @BeforeEach
    void clearBefore()
    {
        GlossaryRegistry.clear();
    }

    @AfterEach
    void clearAfter()
    {
        GlossaryRegistry.clear();
    }

    private static List<String> ids(List<GlossaryRegistry.Term> terms)
    {
        return terms.stream().map(GlossaryRegistry.Term::id).toList();
    }

    @Test
    void routeKeywordFindsTheRouteTermAndItsAliases()
    {
        GlossaryRegistry.loadBuiltin();
        List<GlossaryRegistry.Term> hits = GlossaryRegistry.search("route");
        assertFalse(hits.isEmpty(), "searching route must find the shipped route term");
        assertEquals("route", hits.get(0).id());
        List<GlossaryRegistry.Term> aliasHits = GlossaryRegistry.search("route_search");
        assertEquals("route", aliasHits.get(0).id());
        assertEquals(ids(hits), ids(GlossaryRegistry.search("  ROUTE  ")),
                "search is case- and space-insensitive");
        assertTrue(GlossaryRegistry.find("route").orElseThrow().aliases().contains("route_search"));
        assertTrue(GlossaryRegistry.find("route").orElseThrow().aliases().contains("路线搜索"));
    }

    @Test
    void aliasKeywordFindsTheAliasTermAndOtherTermAliases()
    {
        GlossaryRegistry.loadBuiltin();
        List<GlossaryRegistry.Term> hits = GlossaryRegistry.search("alias");
        assertFalse(hits.isEmpty());
        assertEquals("alias", hits.get(0).id());
        assertTrue(GlossaryRegistry.find("alias").orElseThrow().aliases().contains("aliases"));
        assertEquals("alias", GlossaryRegistry.search("synonym").get(0).id());

        List<String> redox = ids(GlossaryRegistry.search("redox"));
        assertTrue(redox.contains("oxidation"), "the oxidation alias redox must resolve: " + redox);
        assertTrue(redox.contains("reduction"), "the reduction alias redox_reduction must resolve: " + redox);
    }

    @Test
    void searchMatchesEnglishChineseNamesAndDefinitions()
    {
        GlossaryRegistry.loadBuiltin();
        assertEquals("hydrolysis", GlossaryRegistry.search("hydrolysis").get(0).id());
        assertEquals("hydrolysis", GlossaryRegistry.search("Hydrolysis").get(0).id());
        assertEquals("hydrolysis", GlossaryRegistry.search("水解").get(0).id());
        assertEquals("route", GlossaryRegistry.search("pathway").get(0).id());
        assertFalse(GlossaryRegistry.search("reaction").isEmpty(),
                "definition text is searchable as a fallback");
    }

    @Test
    void unknownOrBlankKeywordReturnsNoMatches()
    {
        GlossaryRegistry.loadBuiltin();
        assertTrue(GlossaryRegistry.search("zzz_no_such_keyword").isEmpty());
        assertTrue(GlossaryRegistry.search(null).isEmpty());
        assertTrue(GlossaryRegistry.search("").isEmpty());
        assertTrue(GlossaryRegistry.search("   ").isEmpty());
    }

    @Test
    void aliasesParseFromJsonAndLegacySixArgumentConstructorStillWorks()
    {
        String json = """
                {
                  "schema": 1,
                  "terms": [
                    {
                      "id": "probe",
                      "term_en": "Probe",
                      "term_zh": "探针",
                      "definition_en": "A probe term for alias parsing.",
                      "definition_zh": "用于别名解析的探针词条。",
                      "aliases": ["alias_one", "alias_one", "alias_two"],
                      "links": []
                    }
                  ]
                }
                """;
        assertEquals(1, GlossaryRegistry.loadJson(json, "test"));
        GlossaryRegistry.Term probe = GlossaryRegistry.find("probe").orElseThrow();
        assertEquals(List.of("alias_one", "alias_two"), probe.aliases(), "duplicate aliases are kept once");
        assertEquals("probe", GlossaryRegistry.search("alias_two").get(0).id());

        GlossaryRegistry.Term legacy = new GlossaryRegistry.Term("legacy", "Legacy", "旧词条",
                "A legacy term with no aliases.", "没有别名的旧词条。", List.of());
        assertTrue(legacy.aliases().isEmpty());
    }

    @Test
    void malformedAliasArraysAreIgnoredWithoutLosingTheTerm()
    {
        String json = """
                {
                  "terms": [
                    {
                      "id": "not_array",
                      "term_en": "Not array",
                      "term_zh": "非数组",
                      "definition_en": "Aliases are not an array here.",
                      "definition_zh": "这里的别名不是数组。",
                      "aliases": "alias_one"
                    },
                    {
                      "id": "mixed",
                      "term_en": "Mixed",
                      "term_zh": "混合",
                      "definition_en": "Aliases contain a non-string entry.",
                      "definition_zh": "别名中有非字符串条目。",
                      "aliases": [7, "good_alias", "  "]
                    }
                  ]
                }
                """;
        assertEquals(2, GlossaryRegistry.loadJson(json, "test"));
        assertTrue(GlossaryRegistry.find("not_array").isPresent());
        assertTrue(GlossaryRegistry.find("not_array").orElseThrow().aliases().isEmpty());
        assertEquals(List.of("good_alias"), GlossaryRegistry.find("mixed").orElseThrow().aliases());
    }

    @Test
    void bundledDictionaryKeepsSixteenTermsIncludingRouteAndAlias()
    {
        assertEquals(16, GlossaryRegistry.loadBuiltin());
        assertTrue(GlossaryRegistry.find("route").isPresent());
        assertTrue(GlossaryRegistry.find("alias").isPresent());
        GlossaryRegistry.Term route = GlossaryRegistry.find("route").orElseThrow();
        GlossaryRegistry.Term alias = GlossaryRegistry.find("alias").orElseThrow();
        assertFalse(route.definitionEn().isBlank());
        assertFalse(route.definitionZh().isBlank());
        assertFalse(route.aliases().isEmpty());
        assertFalse(alias.aliases().isEmpty());
        assertTrue(GlossaryRegistry.links("alias").stream()
                .anyMatch(term -> term.id().equals("route")));
    }
}
