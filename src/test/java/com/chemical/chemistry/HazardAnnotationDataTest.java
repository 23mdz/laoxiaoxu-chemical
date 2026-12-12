package com.chemical.chemistry;

import com.chemical.chemistry.hazard.Confidence;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.chemistry.hazard.Route;
import com.chemical.chemistry.hazard.ToxicClass;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * V1.1: the optional hand-written annotation carried by
 * {@code data/chemical/hazards.json} may now include {@code toxic_class} and
 * {@code route} (or {@code class}). This test drives the registry parser with
 * an in-memory document, because the shipped 40 seed entries carry levels only
 * (their class/route intentionally fall back to the rule classifier).
 */
class HazardAnnotationDataTest
{
    private static final String TEST_WHERE = "handwritten-annotation-test";

    @AfterEach
    void restoreShippedTable()
    {
        HazardRegistry.reload();
    }

    @Test
    void handwrittenClassRouteAndLevelsWinOverRules()
    {
        HazardRegistry.applyJson("""
                {"substances": [
                  {"id": "chlorine", "source": "GHS05/GHS06 test fixture", "confidence": 0.9,
                   "levels": {"corrosive": 1, "flammable": 2, "toxic": 3, "reactive": 4},
                   "toxic_class": "systemic_poison",
                   "route": "ingest"}
                ]}
                """, TEST_WHERE);

        HazardAssessment assessment = HazardRegistry.assessment("chlorine");
        assertEquals(1, assessment.corrosiveLevel());
        assertEquals(2, assessment.flammableLevel());
        assertEquals(3, assessment.toxicLevel());
        assertEquals(4, assessment.reactiveLevel());
        assertEquals(10, assessment.levelSum());
        assertEquals(ToxicClass.SYSTEMIC_POISON, assessment.toxicClass());
        assertEquals(Route.INGEST, assessment.route());
        assertEquals(Confidence.LITERATURE, assessment.confidence());
    }

    @Test
    void missingHandwrittenFieldsFallBackToRulesOneByOne()
    {
        HazardRegistry.applyJson("""
                {"substances": [
                  {"id": "chlorine", "source": "ESTIMATED test fixture", "confidence": 0.4,
                   "levels": {"toxic": 2}}
                ]}
                """, TEST_WHERE);

        HazardAssessment assessment = HazardRegistry.assessment("chlorine");
        assertEquals(2, assessment.toxicLevel(), "the handwritten toxic level must win");
        assertEquals(3, assessment.corrosiveLevel(),
                "a field the handwritten entry omits falls back to the halogen rule");
        assertEquals(ToxicClass.CORROSIVE_GAS, assessment.toxicClass());
        assertEquals(Route.INHALE, assessment.route());
        assertEquals(Confidence.LITERATURE, assessment.confidence());
    }
}
