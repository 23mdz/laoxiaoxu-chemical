package com.chemical.chemistry.template;

import com.chemical.chemistry.template.TemplateConditions.Environment;
import com.chemical.chemistry.template.TemplateConditions.Evaluation;
import com.chemical.chemistry.template.TemplateConditions.Evidence;
import com.chemical.chemistry.template.TemplateConditions.Execution;
import com.chemical.chemistry.template.TemplateConditions.Requirement;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the template condition gate. The bundled table covers part of the forty
 * templates; each authored window is evaluated on four gates (temperature,
 * pressure, catalyst, UV). A template without authored conditions stays
 * UNKNOWN and an environment that is incomplete or outside a window can never
 * produce EXECUTABLE.
 */
class TemplateConditionsTest
{
    private static final String VALID = "{\"schema\":1,\"conditions\":[{"
            + "\"template\":\"tpl_probe\",\"min_temp_k\":350,\"max_temp_k\":450,"
            + "\"min_pressure_kpa\":80,\"max_pressure_kpa\":200,"
            + "\"catalyst\":[\"nickel\"],\"uv\":false}]}";

    private static Requirement requirement(List<String> catalysts, boolean uv)
    {
        return new Requirement("tpl_probe", 350.0, 450.0, 80.0, 200.0, catalysts, uv);
    }

    private static Environment environment(double tempK, double pressureKpa, List<String> catalysts, boolean uv)
    {
        return new Environment(tempK, pressureKpa, catalysts, uv);
    }

    @Test
    void bundledConditionsCoverPartOfTheFortyTemplates()
    {
        assertEquals(24, TemplateConditions.ensureLoaded(),
                "V15 authors conditions for part of the forty templates, not a fabricated full set");
        assertEquals(40, ReactionTemplateRegistry.all().size());
        assertTrue(TemplateConditions.count() < ReactionTemplateRegistry.all().size(),
                "templates without authored conditions must stay UNKNOWN");
        List<String> ids = TemplateConditions.all().stream().map(Requirement::templateId).toList();
        assertEquals(ids.stream().sorted().toList(), ids, "all() must be sorted by template id");
    }

    @Test
    void everyConditionEntryNamesARegisteredTemplate()
    {
        for (Requirement requirement : TemplateConditions.all())
        {
            assertTrue(ReactionTemplateRegistry.find(requirement.templateId()).isPresent(),
                    "condition entry names an unknown template: " + requirement.templateId());
            assertTrue(requirement.minTempK() <= requirement.maxTempK(), requirement.templateId());
            assertTrue(requirement.minPressureKpa() <= requirement.maxPressureKpa(), requirement.templateId());
        }
    }

    @Test
    void everyRequiredCatalystIsAShippedSubstance()
    {
        ReactionTemplateRegistry.SpeciesLookup species = TemplateTestData.speciesLookup();
        for (Requirement requirement : TemplateConditions.all())
            for (String catalyst : requirement.catalysts())
                assertTrue(species.find(catalyst).isPresent(),
                        requirement.templateId() + " names unknown catalyst " + catalyst);
    }

    @Test
    void aTemplateWithoutAuthoredConditionsStaysUnknown()
    {
        Evaluation evaluation = TemplateConditions.evaluate("tpl_no_such_template",
                environment(380.0, 120.0, List.of("sulfuric_acid"), true));
        assertEquals(Execution.UNKNOWN, evaluation.execution());
        assertFalse(evaluation.executable());
        assertTrue(evaluation.unmet().stream().anyMatch(reason -> reason.contains("no authored conditions")),
                evaluation.unmet().toString());
        assertEquals(Execution.UNKNOWN, TemplateConditions.executionState("", null));
    }

    @Test
    void anAbsentEnvironmentIsConditionalNotExecutable()
    {
        Evaluation evaluation = TemplateConditions.evaluate("tpl_esterification", null);
        assertEquals(Execution.CONDITIONAL, evaluation.execution());
        assertFalse(evaluation.executable());
        assertTrue(evaluation.unmet().stream().anyMatch(reason -> reason.contains("environment not provided")),
                evaluation.unmet().toString());
    }

    @Test
    void aKnownTemplateBecomesExecutableOnlyWithACompleteSatisfyingEnvironment()
    {
        Evaluation good = TemplateConditions.evaluate("tpl_esterification",
                environment(360.0, 120.0, List.of("sulfuric_acid"), false));
        assertEquals(Execution.EXECUTABLE, good.execution());
        assertTrue(good.executable());
        assertTrue(good.unmet().isEmpty());

        Evaluation noCatalyst = TemplateConditions.evaluate("tpl_esterification",
                environment(360.0, 120.0, List.of(), false));
        assertEquals(Execution.CONDITIONAL, noCatalyst.execution());
        assertFalse(noCatalyst.executable());
        assertTrue(noCatalyst.unmet().stream().anyMatch(reason -> reason.contains("catalyst")),
                noCatalyst.unmet().toString());
    }

    @Test
    void temperatureGateRejectsBelowAndAboveTheWindow()
    {
        Requirement requirement = requirement(List.of(), false);
        assertTrue(requirement.unmet(environment(349.9, 120.0, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("temperature")), "below min temperature must be unmet");
        assertTrue(requirement.unmet(environment(450.1, 120.0, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("temperature")), "above max temperature must be unmet");
        assertTrue(requirement.unmet(environment(350.0, 120.0, List.of(), false)).isEmpty(),
                "bounds are inclusive");
        assertTrue(requirement.unmet(environment(450.0, 120.0, List.of(), false)).isEmpty(),
                "bounds are inclusive");
        assertEquals(Execution.EXECUTABLE,
                requirement.execution(environment(400.0, 120.0, List.of(), false)));
    }

    @Test
    void pressureGateRejectsBelowAndAboveTheWindow()
    {
        Requirement requirement = requirement(List.of(), false);
        assertTrue(requirement.unmet(environment(400.0, 79.9, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("pressure")), "below min pressure must be unmet");
        assertTrue(requirement.unmet(environment(400.0, 200.1, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("pressure")), "above max pressure must be unmet");
        assertTrue(requirement.unmet(environment(400.0, 80.0, List.of(), false)).isEmpty());
        assertTrue(requirement.unmet(environment(400.0, 200.0, List.of(), false)).isEmpty());
    }

    @Test
    void catalystGateRequiresOneOfTheDeclaredSubstances()
    {
        Requirement requirement = requirement(List.of("nickel", "copper"), false);
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("catalyst")), "missing catalyst must be unmet");
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of("iron"), false)).stream()
                .anyMatch(reason -> reason.contains("catalyst")), "another catalyst must not satisfy the gate");
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of("nickel"), false)).isEmpty());
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of("copper"), false)).isEmpty());
        assertEquals(Execution.EXECUTABLE,
                requirement.execution(environment(400.0, 120.0, List.of("nickel"), false)));
    }

    @Test
    void uvGateRequiresIlluminationOnlyWhenAuthored()
    {
        Requirement uv = requirement(List.of(), true);
        assertTrue(uv.unmet(environment(400.0, 120.0, List.of(), false)).stream()
                .anyMatch(reason -> reason.contains("UV")), "missing UV must be unmet");
        assertTrue(uv.unmet(environment(400.0, 120.0, List.of(), true)).isEmpty());
        assertEquals(Execution.EXECUTABLE, uv.execution(environment(400.0, 120.0, List.of(), true)));

        Requirement noUv = requirement(List.of(), false);
        assertTrue(noUv.unmet(environment(400.0, 120.0, List.of(), true)).isEmpty(),
                "UV present must not fail a template that does not require it");
    }

    @Test
    void allFourGatesMustPassTogether()
    {
        Requirement requirement = requirement(List.of("nickel"), true);
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of("nickel"), true)).isEmpty());
        assertEquals(Execution.EXECUTABLE,
                requirement.execution(environment(400.0, 120.0, List.of("nickel"), true)));

        assertEquals(Execution.CONDITIONAL,
                requirement.execution(environment(300.0, 120.0, List.of("nickel"), true)));
        assertEquals(Execution.CONDITIONAL,
                requirement.execution(environment(400.0, 50.0, List.of("nickel"), true)));
        assertEquals(Execution.CONDITIONAL,
                requirement.execution(environment(400.0, 120.0, List.of(), true)));
        assertEquals(Execution.CONDITIONAL,
                requirement.execution(environment(400.0, 120.0, List.of("nickel"), false)));
        assertEquals(Execution.CONDITIONAL,
                requirement.execution(new Environment(null, null, null, false)));
    }

    @Test
    void unconstrainedAxesDoNotGateTheCandidate()
    {
        Requirement requirement = requirement(List.of(), false);
        assertTrue(requirement.unmet(environment(400.0, 120.0, List.of("anything"), true)).isEmpty(),
                "extra catalysts and UV are harmless when not required");
        assertEquals(Execution.EXECUTABLE,
                requirement.execution(environment(400.0, 120.0, List.of(), false)));
    }

    @Test
    void missingEnvironmentValuesAreReportedAsNotProvided()
    {
        Requirement requirement = requirement(List.of("nickel"), true);
        List<String> unmet = requirement.unmet(new Environment(null, 120.0, List.of("nickel"), true));
        assertTrue(unmet.stream().anyMatch(reason -> reason.contains("temperature not provided")), unmet.toString());
        assertFalse(requirement.execution(new Environment(null, 120.0, List.of("nickel"), true)) == Execution.EXECUTABLE);
        assertTrue(requirement.unmet(new Environment(400.0, null, List.of("nickel"), true)).stream()
                .anyMatch(reason -> reason.contains("pressure not provided")));
    }

    @Test
    void parserRejectsMalformedDocuments()
    {
        List<String> documents = new ArrayList<>();
        documents.add("not json");
        documents.add("[]");
        documents.add("{}");
        documents.add(VALID.replace("\"schema\":1", "\"schema\":2"));
        documents.add(VALID.replace("\"uv\":false", "\"uv\":\"no\""));
        documents.add(VALID.replace("\"min_temp_k\":350", "\"min_temp_k\":500"));
        documents.add(VALID.replace("\"max_pressure_kpa\":200", "\"max_pressure_kpa\":-1"));
        documents.add(VALID.replace("\"catalyst\":[\"nickel\"]", "\"catalyst\":\"nickel\""));
        documents.add(VALID.replace("\"template\":\"tpl_probe\"", "\"template\":\"Bad/Id\""));
        documents.add(VALID.replace("\"uv\":false", "\"uv\":false,\"extra\":1"));
        documents.add(VALID.substring(0, VALID.lastIndexOf('}')) + ",\"extra\":1}");
        documents.add("{\"schema\":1,\"conditions\":[]}");
        documents.add(VALID.replace("\"catalyst\":[\"nickel\"]", "\"catalyst\":[\"nickel\",\"Bad/Catalyst\"]"));
        documents.add(VALID.substring(0, VALID.indexOf(",\"min_pressure_kpa\":80")) + "}]}");
        documents.add("{\"schema\":1,\"conditions\":[{\"template\":\"tpl_probe\",\"min_temp_k\":350,"
                + "\"max_temp_k\":450,\"min_pressure_kpa\":80,\"max_pressure_kpa\":200,"
                + "\"catalyst\":[],\"uv\":false},{\"template\":\"tpl_probe\",\"min_temp_k\":350,"
                + "\"max_temp_k\":450,\"min_pressure_kpa\":80,\"max_pressure_kpa\":200,"
                + "\"catalyst\":[],\"uv\":false}]}");

        for (String document : documents)
            assertThrows(IllegalArgumentException.class, () -> TemplateConditions.parse(document),
                    "document must be rejected: " + document);
    }

    @Test
    void parserAcceptsValidDocumentAndNormalisesIds()
    {
        String document = VALID.replace("\"tpl_probe\"", "\"TPL_Probe\"")
                .replace("[\"nickel\"]", "[\"Nickel\",\"NICKEL\"]");
        List<Requirement> parsed = TemplateConditions.parse(document);
        assertEquals(1, parsed.size());
        Requirement requirement = parsed.get(0);
        assertEquals("tpl_probe", requirement.templateId());
        assertEquals(List.of("nickel"), requirement.catalysts());
        assertEquals(350.0, requirement.minTempK());
        assertEquals(450.0, requirement.maxTempK());
        assertEquals(80.0, requirement.minPressureKpa());
        assertEquals(200.0, requirement.maxPressureKpa());
        assertFalse(requirement.uv());
    }

    @Test
    void parserAcceptsNoOptionalCatalystAndNoUv()
    {
        String document = VALID.replace("[\"nickel\"]", "[]");
        Requirement requirement = TemplateConditions.parse(document).get(0);
        assertTrue(requirement.catalysts().isEmpty());
        assertFalse(requirement.uv());
    }

    @Test
    void environmentRejectsImpossibleValues()
    {
        assertThrows(IllegalArgumentException.class, () -> new Environment(0.0, 100.0, List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new Environment(-1.0, 100.0, List.of(), false));
        assertThrows(IllegalArgumentException.class, () -> new Environment(400.0, -1.0, List.of(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new Environment(Double.NaN, 100.0, List.of(), false));
        assertEquals(List.of(), new Environment(null, null, null, false).catalysts());
    }

    @Test
    void scientificAxisMapsOnlyDocumentedConfidenceTokens()
    {
        assertEquals(Evidence.ESTIMATED, Evidence.fromConfidence("estimated"));
        assertEquals(Evidence.LITERATURE, Evidence.fromConfidence("LITERATURE"));
        assertEquals(Evidence.LITERATURE, Evidence.fromConfidence("VERIFIED"));
        assertEquals(Evidence.DATA_SUPPORTED, Evidence.fromConfidence("data_supported"));
        assertEquals(Evidence.UNKNOWN, Evidence.fromConfidence(""));
        assertEquals(Evidence.UNKNOWN, Evidence.fromConfidence(null));
        assertNull(Execution.fromToken("MAYBE"));
        assertEquals(Execution.CONDITIONAL, Execution.fromToken("conditional"));
        assertNull(Evidence.fromToken("GUESS"));
    }

    @Test
    void windowValidationRejectsInvertedRanges()
    {
        assertThrows(IllegalArgumentException.class,
                () -> new Requirement("tpl_probe", 450.0, 350.0, 80.0, 200.0, List.of(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new Requirement("tpl_probe", 350.0, 450.0, 200.0, 80.0, List.of(), false));
        assertThrows(IllegalArgumentException.class,
                () -> new Requirement("tpl_probe", 350.0, 450.0, 80.0, 200.0, List.of("Bad/Catalyst"), false));
    }
}
