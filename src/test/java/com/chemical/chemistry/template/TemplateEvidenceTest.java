package com.chemical.chemistry.template;

import com.chemical.chemistry.template.ReactionFamilyTemplate.Amount;
import com.chemical.chemistry.template.TemplateConditions.Evidence;
import com.chemical.chemistry.template.TemplateEvidence.Classification;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V15: the four-class evidence classifier. LITERATURE needs a full Gibbs
 * literature match; DATA_SUPPORTED needs authored reaction data or sourced
 * property data; ESTIMATED is the template rule alone; missing substance data
 * stays UNKNOWN.
 */
class TemplateEvidenceTest
{
    private static ReactionFamilyTemplate template(String id)
    {
        return ReactionTemplateRegistry.find(id).orElseThrow();
    }

    @Test
    void literatureRequiresEveryParticipantInTheGibbsTable()
    {
        assertEquals(Evidence.LITERATURE, TemplateEvidence.classify(template("tpl_combustion")));
        assertEquals(Evidence.LITERATURE, TemplateEvidence.classify(template("tpl_oxidation")));
        // Ethyl acetate has no LITERATURE Gibbs value, so esterification cannot be LITERATURE.
        assertFalse(TemplateEvidence.classify(template("tpl_esterification")) == Evidence.LITERATURE);
        assertTrue(TemplateEvidence.explain(template("tpl_combustion")).reason().contains("LITERATURE Gibbs"),
                TemplateEvidence.explain(template("tpl_combustion")).reason());
    }

    @Test
    void authoredReactionMatchWithoutFullLiteratureIsDataSupported()
    {
        Classification classification = TemplateEvidence.explain(template("tpl_esterification"));
        assertEquals(Evidence.DATA_SUPPORTED, classification.evidence(), classification.reason());
        assertTrue(classification.reason().contains("authored reaction data"), classification.reason());
    }

    @Test
    void sourcedSubstancePropertiesAloneAreDataSupported()
    {
        Classification classification = TemplateEvidence.explain(template("tpl_hydrolysis"));
        assertEquals(Evidence.DATA_SUPPORTED, classification.evidence(), classification.reason());
        assertTrue(classification.reason().contains("substance properties"), classification.reason());
    }

    @Test
    void templateRuleOnlyIsEstimated()
    {
        Classification classification = TemplateEvidence.explain(template("tpl_cracking"));
        assertEquals(Evidence.ESTIMATED, classification.evidence(), classification.reason());
        assertTrue(classification.reason().contains("template rule only"), classification.reason());
    }

    @Test
    void missingSubstanceDataIsUnknown()
    {
        ReactionFamilyTemplate probe = new ReactionFamilyTemplate(
                1, "tpl_missing_probe", "Missing Probe", "缺失探针",
                ReactionFamilyTemplate.Family.CRACKING,
                List.of(new Amount("unobtainium", 1)), List.of(new Amount("unobtainium", 1)),
                0.0, ReactionFamilyTemplate.CONFIDENCE_ESTIMATED,
                ReactionFamilyTemplate.SOURCE_GROUP_CONTRIBUTION, "Game estimate probe.");
        Classification classification = TemplateEvidence.explain(probe);
        assertEquals(Evidence.UNKNOWN, classification.evidence(), classification.reason());
        assertFalse(classification.known());
        assertTrue(classification.reason().contains("missing substance data"), classification.reason());
    }

    @Test
    void everyShippedTemplateGetsANonUnknownFourClassDecision()
    {
        Map<Evidence, Integer> counts = new EnumMap<>(Evidence.class);
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            Classification classification = TemplateEvidence.explain(template);
            assertFalse(classification.evidence() == Evidence.UNKNOWN,
                    template.id() + " must not be UNKNOWN: " + classification.reason());
            assertFalse(classification.reason().isBlank(), template.id());
            counts.merge(classification.evidence(), 1, Integer::sum);
        }
        assertEquals(40, counts.values().stream().mapToInt(Integer::intValue).sum());
        assertEquals(5, counts.getOrDefault(Evidence.LITERATURE, 0),
                "LITERATURE: combustion base/v1/v2 and oxidation base/v1");
        assertEquals(32, counts.getOrDefault(Evidence.DATA_SUPPORTED, 0));
        assertEquals(3, counts.getOrDefault(Evidence.ESTIMATED, 0),
                "ESTIMATED: the three cracking templates");
        assertEquals(0, counts.getOrDefault(Evidence.UNKNOWN, 0), "shipped templates must have data");
    }

    @Test
    void classificationDoesNotHideTheReason()
    {
        for (ReactionFamilyTemplate template : ReactionTemplateRegistry.all())
        {
            Classification classification = TemplateEvidence.explain(template);
            assertFalse(classification.reason().isBlank(), template.id());
            assertEquals(classification.evidence(), TemplateEvidence.classify(template), template.id());
        }
    }
}
