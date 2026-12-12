package com.chemical.debug;

import com.chemical.ChemicalMod;
import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.HazardRegistry;
import com.chemical.chemistry.hazard.Confidence;
import com.chemical.chemistry.hazard.HazardAssessment;
import com.chemical.chemistry.hazard.HazardClassifier;
import com.chemical.chemistry.hazard.Route;
import com.chemical.chemistry.hazard.ToxicClass;
import com.chemical.reaction.Reaction;
import com.chemical.reaction.ReactionRegistry;

import java.util.Set;

/**
 * SELFTEST guard for the shipped bleach + acid accident data and the V1.1
 * hazard classifier anchors. The JUnit HazardSelfTest / HazardClassifierTest
 * already drive the same behaviour in a pure JVM; this check runs in the real
 * server data pack so a deleted/misnamed JSON cannot pass CI.
 */
public final class BleachDataSelfTest
{
    private BleachDataSelfTest()
    {
    }

    private static int failures;

    private static void check(String name, boolean ok)
    {
        if (ok) ChemicalMod.LOGGER.info("[PASS] {}", name);
        else
        {
            failures++;
            ChemicalMod.LOGGER.error("[FAIL] {}", name);
        }
    }

    public static int run()
    {
        Reaction reaction = ReactionRegistry.get("bleach_acid_chlorine").orElse(null);
        check("shipped bleach_acid_chlorine reaction is registered", reaction != null);
        if (reaction != null)
        {
            boolean chlorine = reaction.outputs().stream()
                    .anyMatch(o -> "chlorine".equals(o.id()));
            check("bleach_acid_chlorine declares chlorine output", chlorine);
        }
        check("chlorine is TOXIC level 5 in hazard registry",
                HazardRegistry.level("chlorine", HazardRegistry.Dimension.TOXIC) >= 5);
        hazardAnchors();
        return failures;
    }

    /**
     * V1.1: 20 textbook anchors, one check each, pinning the four-level sum,
     * the toxic class and the route. HF and phosgene are not in the shipped
     * 208 catalog, so their anchors use the classifier API directly.
     */
    private static void hazardAnchors()
    {
        anchor("Cl2", HazardRegistry.assessment("chlorine"), 9, ToxicClass.CORROSIVE_GAS, Route.INHALE);
        anchor("HCl", HazardRegistry.assessment("hydrogen_chloride"), 8, ToxicClass.CORROSIVE_GAS, Route.INHALE);
        anchor("NaOH", HazardRegistry.assessment("sodium_hydroxide"), 5, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("H2SO4", HazardRegistry.assessment("sulfuric_acid"), 8, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("HNO3", HazardRegistry.assessment("nitric_acid"), 10, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("HF", HazardClassifier.classify(substance("hydrofluoric_acid", "HF",
                SubstanceState.GAS, "toxic", "corrosive")), 10, ToxicClass.FLUORIDE, Route.INHALE);
        anchor("HCN", HazardRegistry.assessment("hydrogen_cyanide"), 9, ToxicClass.ASPHYXIANT, Route.INHALE);
        anchor("CO", HazardRegistry.assessment("carbon_monoxide"), 9, ToxicClass.ASPHYXIANT, Route.INHALE);
        anchor("SO2", HazardRegistry.assessment("sulfur_dioxide"), 6, ToxicClass.PULMONARY_IRRITANT, Route.INHALE);
        anchor("NH3", HazardRegistry.assessment("ammonia"), 7, ToxicClass.PULMONARY_IRRITANT, Route.INHALE);
        anchor("H2O2", HazardRegistry.assessment("hydrogen_peroxide"), 9, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("CH4", HazardRegistry.assessment("methane"), 6, ToxicClass.UNKNOWN, Route.INHALE);
        anchor("H2", HazardRegistry.assessment("hydrogen"), 7, ToxicClass.UNKNOWN, Route.INHALE);
        anchor("ethanol", HazardRegistry.assessment("ethanol"), 4, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("acetone", HazardRegistry.assessment("acetone"), 4, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("benzene", HazardRegistry.assessment("benzene"), 7, ToxicClass.SYSTEMIC_POISON, Route.INHALE);
        anchor("toluene", HazardRegistry.assessment("toluene"), 5, ToxicClass.SYSTEMIC_POISON, Route.INHALE);
        anchor("methanol", HazardRegistry.assessment("methanol"), 6, ToxicClass.SYSTEMIC_POISON, Route.INGEST);
        anchor("NaClO", HazardRegistry.assessment("sodium_hypochlorite"), 9, ToxicClass.UNKNOWN, Route.CONTACT);
        anchor("phosgene", HazardClassifier.classify(substance("phosgene", "COCl2",
                SubstanceState.GAS, "toxic")), 5, ToxicClass.PULMONARY_IRRITANT, Route.INHALE);
    }

    private static void anchor(String label, HazardAssessment assessment, int levelSum,
                               ToxicClass toxicClass, Route route)
    {
        check(label + " hazard anchor (sum=" + assessment.levelSum()
                        + ", " + assessment.toxicClassKey() + "/" + assessment.routeKey() + ")",
                assessment.confidence() != Confidence.UNKNOWN
                        && assessment.levelSum() == levelSum
                        && assessment.toxicClass() == toxicClass
                        && assessment.route() == route);
    }

    private static Substance substance(String id, String formula, SubstanceState state, String... flags)
    {
        return new Substance(id, formula, id, id, state, 0xFFFFFFFF, 1.0, 100.0,
                -100.0, 200.0, Set.of(flags));
    }
}
