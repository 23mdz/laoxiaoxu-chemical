package com.chemical.core.sandbox;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FunctionalGroupMatcherTest
{
    private static final String AROMATIC_CH_JSON = """
            {
              "id": "aromatic_ch_json",
              "name": "Aromatic C-H (JSON)",
              "description": "ring carbon with two C neighbours and at least one H",
              "atoms": [
                {"label": "c", "element": "C", "charge": 0,
                 "implicit_h": {"min": 1, "max": 3}, "degree": 2},
                {"label": "c1", "element": "C"},
                {"label": "c2", "element": "C"}
              ],
              "bonds": [
                {"first": "c", "second": "c1", "orders": [1, 2]},
                {"first": "c", "second": "c2", "orders": [1, 2]}
              ]
            }
            """;

    @Test
    void jsonPatternMatchesAromaticCHAcrossSubstrates()
    {
        FunctionalGroupPattern pattern = PatternJson.parse(AROMATIC_CH_JSON);
        assertEquals("aromatic_ch_json", pattern.id());
        assertEquals(3, pattern.atoms().size());
        assertEquals(2, pattern.bonds().size());

        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        assertEquals(12, matcher.match(SandboxTestData.benzene(), pattern).size());
        assertEquals(10, matcher.match(SandboxTestData.toluene(), pattern).size());
        assertEquals(10, matcher.match(SandboxTestData.phenol(), pattern).size());
        assertEquals(0, matcher.match(SandboxTestData.methanol(), pattern).size());
        assertEquals(0, matcher.match(SandboxTestData.acetone(), pattern).size());
    }

    @Test
    void matcherWorksOnExplicitHydrogenAuthoringToo()
    {
        FunctionalGroupPattern pattern = PatternJson.parse(AROMATIC_CH_JSON);
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        assertEquals(12, matcher.match(SandboxTestData.benzeneExplicitHydrogens(), pattern).size());
    }

    @Test
    void matchesAreDeterministicAndSortedByDeclarationOrder()
    {
        FunctionalGroupPattern pattern = PatternJson.parse(AROMATIC_CH_JSON);
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        List<PatternMatch> first = matcher.match(SandboxTestData.benzene(), pattern);
        List<PatternMatch> second = new FunctionalGroupMatcher().match(SandboxTestData.benzene(), pattern);
        assertEquals(first, second);
        for (int i = 1; i < first.size(); i++)
        {
            int previous = first.get(i - 1).atom("c");
            int current = first.get(i).atom("c");
            assertTrue(previous <= current, "matches must be sorted by host atom index");
        }
        PatternMatch match = first.get(0);
        assertEquals(3, match.atoms().size());
        assertEquals(3, match.indices().size());
    }

    @Test
    void codeDefinedPatternIsAnOpenExtensionPoint()
    {
        FunctionalGroupPattern aromatic = FunctionalGroupPattern.builder("aromatic_ch_code", "Aromatic C-H (code)")
                .atom(PatternAtom.builder("c").element("C").charge(0).implicitHydrogens(1, 3).degree(2).build())
                .atom("c1", "C")
                .atom("c2", "C")
                .bond("c", "c1", 1, 2)
                .bond("c", "c2", 1, 2)
                .build();
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        assertEquals(12, matcher.match(SandboxTestData.benzene(), aromatic).size());

        FunctionalGroupPattern carbonyl = FunctionalGroupPattern.builder("carbonyl", "Carbonyl")
                .atom(PatternAtom.builder("c").element("C").degreeRange(1, 3).build())
                .atom(PatternAtom.builder("o").element("O").implicitHydrogens(0).degree(1).build())
                .bond("c", "o", 2)
                .build();
        List<PatternMatch> carbonylMatches = matcher.match(SandboxTestData.acetone(), carbonyl);
        assertEquals(1, carbonylMatches.size());
        assertEquals(3, carbonylMatches.get(0).atom("o"));
    }

    @Test
    void elementChargeAndDegreeConstraintsAreEnforced()
    {
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        FunctionalGroupPattern positivelyChargedCarbon = FunctionalGroupPattern.builder("c_plus", "C+")
                .atom(PatternAtom.builder("c").element("C").charge(1).build())
                .build();
        assertEquals(0, matcher.match(SandboxTestData.benzene(), positivelyChargedCarbon).size());

        FunctionalGroupPattern degreeOneCarbon = FunctionalGroupPattern.builder("c_degree1", "terminal C")
                .atom(PatternAtom.builder("c").element("C").degree(1).build())
                .build();
        assertEquals(2, matcher.match(SandboxTestData.ethane(), degreeOneCarbon).size());
        assertEquals(0, matcher.match(SandboxTestData.benzene(), degreeOneCarbon).size());

        FunctionalGroupPattern hydrogenBonded = FunctionalGroupPattern.builder("c_h_exact", "CH3")
                .atom(PatternAtom.builder("c").element("C").implicitHydrogens(3).build())
                .build();
        assertEquals(2, matcher.match(SandboxTestData.ethane(), hydrogenBonded).size());
        assertEquals(0, matcher.match(SandboxTestData.ethene(), hydrogenBonded).size());
    }

    @Test
    void matchAllReturnsEveryGroupsMatchesInOrder()
    {
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher();
        FunctionalGroupPattern aromatic = PatternJson.parse(AROMATIC_CH_JSON);
        FunctionalGroupPattern terminalCarbon = FunctionalGroupPattern.builder("terminal_c", "Terminal C")
                .atom(PatternAtom.builder("c").element("C").degree(1).build())
                .build();
        Map<String, List<PatternMatch>> matches = matcher.matchAll(SandboxTestData.toluene(),
                List.of(aromatic, terminalCarbon));
        assertEquals(List.of("aromatic_ch_json", "terminal_c"), List.copyOf(matches.keySet()));
        assertEquals(10, matches.get("aromatic_ch_json").size());
        assertEquals(1, matches.get("terminal_c").size());
        assertTrue(matcher.matches(SandboxTestData.toluene(), terminalCarbon));
        assertFalse(matcher.matches(SandboxTestData.benzene(), terminalCarbon));
    }

    @Test
    void cacheStoresCandidatesAndMatchesAndReportsStats()
    {
        FunctionalGroupPattern pattern = PatternJson.parse(AROMATIC_CH_JSON);
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher(4);
        assertEquals(12, matcher.match(SandboxTestData.benzene(), pattern).size());
        assertEquals(1, matcher.cacheMisses());
        assertEquals(0, matcher.cacheHits());
        assertEquals(1, matcher.cacheSize());

        assertEquals(12, matcher.match(SandboxTestData.benzene(), pattern).size());
        assertEquals(1, matcher.cacheHits());
        List<Integer> candidates = matcher.candidates(SandboxTestData.benzene(), pattern, "c");
        assertEquals(6, candidates.size());
        assertEquals(1, matcher.cacheSize());

        assertEquals(10, matcher.match(SandboxTestData.toluene(), pattern).size());
        assertEquals(2, matcher.cacheHits());
        assertEquals(2, matcher.cacheMisses());
        assertEquals(2, matcher.cacheSize());

        matcher.clearCache();
        assertEquals(0, matcher.cacheHits());
        assertEquals(0, matcher.cacheMisses());
        assertEquals(0, matcher.cacheSize());
    }

    @Test
    void cacheCapacityEvictsLeastRecentlyUsedEntry()
    {
        FunctionalGroupMatcher matcher = new FunctionalGroupMatcher(2);
        FunctionalGroupPattern aromatic = PatternJson.parse(AROMATIC_CH_JSON);
        FunctionalGroupPattern terminal = FunctionalGroupPattern.builder("terminal_c", "Terminal C")
                .atom(PatternAtom.builder("c").element("C").degree(1).build())
                .build();
        matcher.match(SandboxTestData.benzene(), aromatic);
        matcher.match(SandboxTestData.benzene(), terminal);
        matcher.match(SandboxTestData.toluene(), aromatic);
        assertTrue(matcher.cacheEvictions() >= 1, "cache capacity 2 must evict");
        assertTrue(matcher.cacheSize() <= 2);
    }

    @Test
    void jsonElementListsAndRangeObjectsAreParsed()
    {
        FunctionalGroupPattern pattern = PatternJson.parse("""
                {
                  "id": "range_probe",
                  "name": "Range probe",
                  "atoms": [
                    {"label": "x", "elements": ["C", "N"],
                     "charge": {"min": 0, "max": 1},
                     "implicit_h": 2,
                     "degree": {"min": 1}}
                  ]
                }
                """);
        PatternAtom atom = pattern.atom("x").orElseThrow();
        assertEquals(java.util.Set.of("C", "N"), atom.elements());
        assertEquals(IntRange.between(0, 1), atom.charge());
        assertEquals(IntRange.of(2), atom.implicitHydrogens());
        assertEquals(IntRange.between(1, Integer.MAX_VALUE), atom.degree());
    }

    @Test
    void jsonPatternListsSupportArrayAndContainerForms()
    {
        String single = """
                {"id": "p1", "name": "P1", "atoms": [{"label": "c", "element": "C"}]}
                """;
        String second = """
                {"id": "p2", "name": "P2", "atoms": [{"label": "o", "element": "O"}]}
                """;
        List<FunctionalGroupPattern> array = PatternJson.parsePatterns("[" + single + "," + second + "]");
        assertEquals(2, array.size());
        assertEquals("p2", array.get(1).id());
        List<FunctionalGroupPattern> container =
                PatternJson.parsePatterns("{\"patterns\":[" + single + "," + second + "]}");
        assertEquals(2, container.size());
    }

    @Test
    void malformedJsonIsRejectedWithClearErrors()
    {
        assertThrows(SandboxException.class, () -> PatternJson.parse("{"));
        assertThrows(SandboxException.class, () -> PatternJson.parse("{}"));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "name": "X", "atoms": [{"label": "c", "element": "C"}], "typo": 1}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "name": "X", "atoms": [{"label": "c", "element": "C"}],
                 "bonds": [{"first": "c", "second": "missing", "order": 1}]}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "name": "X", "atoms": [{"label": "c", "element": "C"}, {"label": "o"}],
                 "bonds": [{"first": "c", "second": "o", "order": 4}]}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "name": "X", "atoms": [{"label": "c", "degree": {"min": 3, "max": 1}}]}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "name": "X", "atoms": [{"label": "c",}],}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": "x", "id": "y", "name": "X", "atoms": [{"label": "c"}]}
                """));
        assertThrows(SandboxException.class, () -> PatternJson.parse("""
                {"id": null, "id": "y", "name": "X", "atoms": [{"label": "c"}]}
                """));
    }
}
