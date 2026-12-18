package com.chemical.reaction.generator;

import com.chemical.chemistry.template.ReactionFamilyTemplate;
import com.chemical.chemistry.template.ReactionTemplateRegistry;
import com.chemical.chemistry.template.TemplateConditions;
import com.chemical.chemistry.template.TemplateConditions.Environment;
import com.chemical.chemistry.template.TemplateEvidence;
import com.chemical.reaction.generator.ProposalEngine.TemplateCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the dual axis of proposal candidates. The scientific axis is the
 * four-class evidence of {@link TemplateEvidence}; the execution axis comes
 * from the authored condition gate. UNKNOWN (no conditions) is never executable
 * and an environment that fails any gate stays CONDITIONAL. Legacy candidate
 * fields keep their old labels.
 */
class TemplateCandidateDualAxisTest
{
    private static TemplateCandidate candidateFor(ProposalEngine engine, String templateId)
    {
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find(templateId).orElseThrow();
        String product = template.products().get(0).id();
        return engine.templateCandidates(product).stream()
                .filter(candidate -> candidate.id().equals(template.id()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no candidate for " + template.id()));
    }

    @Test
    void everyBundledTemplateCarriesNonUnknownFourClassEvidence()
    {
        ProposalEngine engine = ProposalEngine.load();
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            TemplateCandidate candidate = candidateFor(engine, template.id());
            TemplateConditions.Evidence expected = TemplateEvidence.classify(template);
            assertFalse(expected == TemplateConditions.Evidence.UNKNOWN, template.id());
            assertEquals(expected.token(), candidate.scientificConfidence(), template.id());
            assertEquals(template.confidence(), candidate.confidence(), template.id());
            assertEquals(ReactionFamilyTemplate.CONFIDENCE_ESTIMATED, candidate.feasibility(),
                    "legacy feasibility label stays ESTIMATED for compatibility");
            assertFalse(candidate.verified(), template.id());
            assertFalse(candidate.executable(), "no environment was supplied, so nothing is executable");
        }
    }

    @Test
    void executionAxisFollowsTheAuthoredConditionCoverage()
    {
        ProposalEngine engine = ProposalEngine.load();
        TemplateConditions.Requirement covered = TemplateConditions.all().get(0);
        TemplateCandidate conditional = candidateFor(engine, covered.templateId());
        assertEquals(TemplateConditions.Execution.CONDITIONAL.token(), conditional.executionState());
        assertFalse(conditional.executable());

        ReactionFamilyTemplate uncovered = ReactionTemplateRegistry.all().stream()
                .filter(template -> TemplateConditions.find(template.id()).isEmpty())
                .findFirst()
                .orElseThrow(() -> new AssertionError("expected at least one template without conditions"));
        TemplateCandidate unknown = candidateFor(engine, uncovered.id());
        assertEquals(TemplateConditions.Execution.UNKNOWN.token(), unknown.executionState(),
                uncovered.id() + " has no authored conditions and must stay UNKNOWN");
        assertFalse(unknown.executable(), "UNKNOWN must never be reported as executable");
    }

    @Test
    void satisfyingEnvironmentMakesTheCandidateExecutable()
    {
        ProposalEngine engine = ProposalEngine.load();
        Environment environment = new Environment(360.0, 120.0, List.of("sulfuric_acid"), false);
        List<TemplateCandidate> candidates = engine.templateCandidates("ethyl_acetate", environment);
        TemplateCandidate match = candidates.stream()
                .filter(candidate -> candidate.id().equals("tpl_esterification"))
                .findFirst()
                .orElseThrow();
        assertEquals(TemplateConditions.Execution.EXECUTABLE.token(), match.executionState());
        assertTrue(match.executable());
        ReactionFamilyTemplate esterification = ReactionTemplateRegistry.find("tpl_esterification").orElseThrow();
        assertEquals(TemplateEvidence.classify(esterification).token(), match.scientificConfidence());
        assertEquals(ReactionFamilyTemplate.CONFIDENCE_ESTIMATED, match.feasibility());

        String line = ProposalReport.lines("ethyl_acetate", List.of(), candidates, List.of(), null).stream()
                .filter(candidateLine -> candidateLine.contains("tpl_esterification "))
                .findFirst()
                .orElseThrow();
        assertTrue(line.contains("evidence=" + TemplateEvidence.classify(esterification).token()), line);
        assertTrue(line.contains("execution=EXECUTABLE"), line);
        assertTrue(line.contains("executable=true"), line);
    }

    @Test
    void failingEnvironmentStaysConditionalAndIsNeverExecutable()
    {
        ProposalEngine engine = ProposalEngine.load();
        Environment tooCold = new Environment(200.0, 120.0, List.of("sulfuric_acid"), false);
        TemplateCandidate cold = engine.templateCandidates("ethyl_acetate", tooCold).stream()
                .filter(candidate -> candidate.id().equals("tpl_esterification"))
                .findFirst()
                .orElseThrow();
        assertEquals(TemplateConditions.Execution.CONDITIONAL.token(), cold.executionState());
        assertFalse(cold.executable());

        Environment noCatalyst = new Environment(360.0, 120.0, List.of(), false);
        TemplateCandidate uncatalyzed = engine.templateCandidates("ethyl_acetate", noCatalyst).stream()
                .filter(candidate -> candidate.id().equals("tpl_esterification"))
                .findFirst()
                .orElseThrow();
        assertEquals(TemplateConditions.Execution.CONDITIONAL.token(), uncatalyzed.executionState());
        assertFalse(uncatalyzed.executable());
    }

    @Test
    void anUnknownTargetHasNoCandidateAndTheReportSaysUnknown()
    {
        ProposalEngine engine = ProposalEngine.load();
        assertTrue(engine.templateCandidates("no_such_substance",
                new Environment(360.0, 120.0, List.of(), false)).isEmpty());
        String all = String.join("\n", ProposalReport.lines("no_such_substance", List.of(),
                engine.templateCandidates("no_such_substance"), List.of(), null));
        assertTrue(all.contains("UNKNOWN"), all);
        assertFalse(all.contains("executable=true"), all);
    }

    @Test
    void legacyFieldsAndConstructorRemainCompatible()
    {
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_esterification").orElseThrow();
        TemplateCandidate legacy = new TemplateCandidate(template, template.confidence(), "ESTIMATED");
        assertEquals(template.confidence(), legacy.confidence());
        assertEquals("ESTIMATED", legacy.feasibility());
        assertEquals(TemplateEvidence.classify(template).token(), legacy.scientificConfidence());
        assertEquals(TemplateConditions.Execution.CONDITIONAL.token(), legacy.executionState());
        assertFalse(legacy.executable());
        assertEquals(template.id(), legacy.id());
        assertEquals(template.family().token(), legacy.family());
        assertFalse(legacy.verified());
    }

    @Test
    void unknownEvidenceAndExecutionTokensNeverBecomeFeasible()
    {
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_esterification").orElseThrow();
        TemplateCandidate unknown = new TemplateCandidate(template, "UNKNOWN", "UNKNOWN", "UNKNOWN", "UNKNOWN");
        assertEquals(TemplateConditions.Evidence.UNKNOWN.token(), unknown.scientificConfidence());
        assertEquals(TemplateConditions.Execution.UNKNOWN.token(), unknown.executionState());
        assertFalse(unknown.executable());

        TemplateCandidate literature = new TemplateCandidate(template, "LITERATURE", "LITERATURE",
                "LITERATURE", "UNKNOWN");
        assertEquals(TemplateConditions.Evidence.LITERATURE.token(), literature.scientificConfidence());
        assertFalse(literature.executable(), "a scientific axis alone must not make a candidate executable");
    }

    @Test
    void invalidAxisTokensAreRejected()
    {
        ReactionFamilyTemplate template = ReactionTemplateRegistry.find("tpl_esterification").orElseThrow();
        assertThrows(IllegalArgumentException.class,
                () -> new TemplateCandidate(template, "ESTIMATED", "ESTIMATED", "MAYBE", "UNKNOWN"));
        assertThrows(IllegalArgumentException.class,
                () -> new TemplateCandidate(template, "ESTIMATED", "ESTIMATED", "ESTIMATED", "MAYBE"));
        assertThrows(IllegalArgumentException.class,
                () -> new TemplateCandidate(template, "ESTIMATED", "ESTIMATED", "VERIFIED", "UNKNOWN"));
    }

    @Test
    void reportKeepsTheAxesSeparateFromTheLegacyFeasibilityLabel()
    {
        ProposalEngine engine = ProposalEngine.load();
        ReactionFamilyTemplate uncovered = ReactionTemplateRegistry.all().stream()
                .filter(template -> TemplateConditions.find(template.id()).isEmpty())
                .findFirst()
                .orElseThrow();
        String product = uncovered.products().get(0).id();
        List<TemplateCandidate> candidates = engine.templateCandidates(product);
        String line = ProposalReport.lines(product, List.of(), candidates, List.of(), null).stream()
                .filter(candidateLine -> candidateLine.contains(uncovered.id() + " "))
                .findFirst()
                .orElseThrow();
        assertTrue(line.contains("confidence=ESTIMATED"), line);
        assertTrue(line.contains("feasibility=ESTIMATED"), line);
        assertTrue(line.contains("evidence=" + TemplateEvidence.classify(uncovered).token()), line);
        assertTrue(line.contains("execution=UNKNOWN"), line);
        assertTrue(line.contains("executable=false"), line);
        assertFalse(line.contains("executable=true"), line);
    }
}
