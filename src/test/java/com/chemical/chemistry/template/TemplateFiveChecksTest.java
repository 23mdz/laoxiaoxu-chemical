package com.chemical.chemistry.template;

import com.chemical.chemistry.template.ReactionFamilyTemplate.Amount;
import com.chemical.chemistry.template.TemplateConditions.Environment;
import com.chemical.chemistry.template.TemplateConditions.Requirement;
import com.chemical.core.species.impl.ConservationValidator.Kind;
import com.chemical.core.species.impl.ConservationValidator.Report;
import com.chemical.reaction.generator.ProposalEngine;
import com.chemical.reaction.generator.ProposalEngine.TemplateCandidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the five checks of the design plan applied to candidates: element
 * conservation, charge conservation, applicable conditions, reaction type and
 * credibility marking. The first two also have negative probes so a broken
 * gate cannot pass silently.
 */
class TemplateFiveChecksTest
{
    private static final ReactionTemplateRegistry.SpeciesLookup SPECIES =
            TemplateTestData.speciesLookup();

    @Test
    void check1ElementsAreConservedForEveryTemplate()
    {
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            Report report = ReactionTemplateRegistry.validateConservation(template, SPECIES);
            assertTrue(report.conserved(), template.id() + ": " + report.summary());
            assertFalse(report.has(Kind.ELEMENT), template.id() + ": " + report.summary());
            assertFalse(report.has(Kind.UNKNOWN_SPECIES), template.id() + ": " + report.summary());
        }
        ReactionFamilyTemplate probe = probe("tpl_element_probe",
                List.of(new Amount("water", 1)), List.of(new Amount("hydrogen", 1)),
                ReactionFamilyTemplate.Family.CRACKING);
        Report broken = ReactionTemplateRegistry.validateConservation(probe, SPECIES);
        assertFalse(broken.conserved(), "a broken formula balance must fail");
        assertTrue(broken.has(Kind.ELEMENT), broken.summary());
    }

    @Test
    void check2ChargeIsConservedForEveryTemplate()
    {
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            Report report = ReactionTemplateRegistry.validateConservation(template, SPECIES);
            assertTrue(report.conserved(), template.id() + ": " + report.summary());
            assertFalse(report.has(Kind.CHARGE), template.id() + ": " + report.summary());
        }
        ReactionFamilyTemplate probe = probe("tpl_charge_probe",
                List.of(new Amount("sodium_ion", 1)), List.of(new Amount("sodium", 1)),
                ReactionFamilyTemplate.Family.PRECIPITATION);
        ReactionTemplateRegistry.SpeciesLookup charged = id -> SPECIES.find(id).map(facts ->
        {
            if (id.equals("sodium_ion"))
                return new ReactionTemplateRegistry.SpeciesFacts(facts.id(), facts.formula(), facts.molarMass(), 1);
            if (id.equals("sodium"))
                return new ReactionTemplateRegistry.SpeciesFacts(facts.id(), facts.formula(), facts.molarMass(), 0);
            return facts;
        });
        Report broken = ReactionTemplateRegistry.validateConservation(probe, charged);
        assertFalse(broken.conserved(), "a formal-charge imbalance must fail");
        assertTrue(broken.has(Kind.CHARGE), broken.summary());
    }

    @Test
    void check3ApplicableConditionsAreEvaluatedForEveryTemplate()
    {
        ProposalEngine engine = ProposalEngine.load();
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            TemplateCandidate candidate = candidateFor(engine, template);
            Requirement requirement = TemplateConditions.find(template.id()).orElse(null);
            if (requirement == null)
            {
                assertEquals(TemplateConditions.Execution.UNKNOWN.token(), candidate.executionState(),
                        template.id() + " has no conditions and must stay UNKNOWN");
                assertFalse(candidate.executable(), template.id());
                continue;
            }
            Environment midpoint = midpoint(requirement);
            assertEquals(TemplateConditions.Execution.EXECUTABLE,
                    TemplateConditions.evaluate(template.id(), midpoint).execution(), template.id());
            assertEquals(TemplateConditions.Execution.CONDITIONAL,
                    TemplateConditions.evaluate(template.id(), null).execution(), template.id());
            assertEquals(TemplateConditions.Execution.CONDITIONAL.token(), candidate.executionState(),
                    template.id() + " without an environment is CONDITIONAL");
            assertFalse(candidate.executable(), template.id());
        }
    }

    @Test
    void check4ReactionTypeIsAnAuthoredFamilyForEveryTemplate()
    {
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            assertNotNull(ReactionFamilyTemplate.Family.byToken(template.family().token()), template.id());
            assertEquals(template.family(), ReactionFamilyTemplate.Family.byToken(template.family().token()),
                    template.id());
            assertTrue(ReactionFamilyTemplate.Family.tokens().contains(template.family().token()),
                    template.id());
        }
    }

    @Test
    void check5CredibilityIsMarkedAndMatchesTheCandidateAxis()
    {
        ProposalEngine engine = ProposalEngine.load();
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            TemplateEvidence.Classification classification = TemplateEvidence.explain(template);
            assertFalse(classification.evidence() == TemplateConditions.Evidence.UNKNOWN,
                    template.id() + " must have evidence: " + classification.reason());
            TemplateCandidate candidate = candidateFor(engine, template);
            assertEquals(classification.evidence().token(), candidate.scientificConfidence(), template.id());
            assertTrue(classification.reason() != null && !classification.reason().isBlank(), template.id());
        }
    }

    private static TemplateCandidate candidateFor(ProposalEngine engine, ReactionFamilyTemplate template)
    {
        String product = template.products().get(0).id();
        return engine.templateCandidates(product).stream()
                .filter(candidate -> candidate.id().equals(template.id()))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no candidate for " + template.id()));
    }

    private static Environment midpoint(Requirement requirement)
    {
        List<String> catalysts = requirement.catalysts().isEmpty()
                ? List.of()
                : List.of(requirement.catalysts().get(0));
        return new Environment((requirement.minTempK() + requirement.maxTempK()) / 2.0,
                (requirement.minPressureKpa() + requirement.maxPressureKpa()) / 2.0,
                catalysts, requirement.uv());
    }

    private static ReactionFamilyTemplate probe(String id, List<Amount> reactants, List<Amount> products,
                                                ReactionFamilyTemplate.Family family)
    {
        return new ReactionFamilyTemplate(1, id, "Probe", "探针", family,
                reactants, products, 0.0, ReactionFamilyTemplate.CONFIDENCE_ESTIMATED,
                ReactionFamilyTemplate.SOURCE_GROUP_CONTRIBUTION, "Game estimate probe.");
    }
}
