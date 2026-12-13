package com.chemical.chemistry;

import com.chemical.api.Substance;
import com.chemical.api.SubstanceState;
import com.chemical.chemistry.FertilizerInference.CropUse;
import com.chemical.chemistry.FertilizerInference.Grade;
import com.chemical.chemistry.FertilizerInference.Nutrient;
import com.chemical.chemistry.FertilizerInference.Profile;
import com.chemical.chemistry.hazard.Confidence;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * V7.2 fertiliser inference: elemental N/P/K mass fractions, the 0..5 strength
 * tiers, the grade/crop mapping and the UNKNOWN discipline.
 *
 * <p>Every fixture is built from a formula, so the assertions are arithmetic
 * on {@link FormulaParser#MASSES} rather than on the shipped catalog. The
 * reference percentages are the textbook elemental contents of the same
 * formulas (rounded to 0.1 wt%).</p>
 */
class FertilizerInferenceTest
{
    @Test
    void ureaIsNitrogenDominant()
    {
        Profile urea = FertilizerInference.infer(substance("urea", "CH4N2O"));
        assertTrue(urea.known());
        assertEquals(Grade.N_DOMINANT, urea.grade());
        assertEquals(46.6466, urea.nitrogenPercent(), 0.01);
        assertEquals(0.0, urea.phosphorusPercent(), 1e-9);
        assertEquals(0.0, urea.potassiumPercent(), 1e-9);
        assertEquals(46.6466, urea.totalNutrientPercent(), 0.01);
        assertEquals(5, urea.strength());
        assertEquals(List.of(Nutrient.N), urea.majorNutrients());
        assertEquals(List.of(CropUse.LEAFY), urea.cropUses());
        assertEquals(Confidence.ESTIMATED, urea.confidence());
    }

    @Test
    void ammoniumNitrateIsTierFour()
    {
        Profile nitrate = FertilizerInference.infer(substance("ammonium_nitrate", "NH4NO3"));
        assertEquals(Grade.N_DOMINANT, nitrate.grade());
        assertEquals(34.9989, nitrate.nitrogenPercent(), 0.01);
        assertEquals(4, nitrate.strength());
    }

    @Test
    void ammoniumChlorideIsTierThree()
    {
        Profile chloride = FertilizerInference.infer(substance("ammonium_chloride", "NH4Cl"));
        assertEquals(Grade.N_DOMINANT, chloride.grade());
        assertEquals(26.1843, chloride.nitrogenPercent(), 0.01);
        assertEquals(3, chloride.strength());
    }

    @Test
    void glycineIsTierTwo()
    {
        Profile glycine = FertilizerInference.infer(substance("glycine", "C2H5NO2"));
        assertEquals(Grade.N_DOMINANT, glycine.grade());
        assertEquals(18.6592, glycine.nitrogenPercent(), 0.01);
        assertEquals(2, glycine.strength());
    }

    @Test
    void largeNitrogenMoleculeIsTierOne()
    {
        Profile trace = FertilizerInference.infer(substance("v72_trace_n", "C60H120N"));
        assertTrue(trace.known());
        assertEquals(Grade.N_DOMINANT, trace.grade());
        assertEquals(1.6370, trace.nitrogenPercent(), 0.01);
        assertEquals(1, trace.strength());
    }

    @Test
    void veryDiluteNitrogenIsTierZeroWithoutAGrade()
    {
        Profile trace = FertilizerInference.infer(substance("v72_dilute_n", "C200H400N"));
        assertTrue(trace.known(), "a formula with trace N is still inferred");
        assertEquals(Grade.NONE, trace.grade(), "nothing reaches the 1 wt% major threshold");
        assertEquals(0.4968, trace.nitrogenPercent(), 0.01);
        assertEquals(0, trace.strength());
        assertTrue(trace.cropUses().isEmpty());
    }

    @Test
    void phosphoricAcidFeedsRootsAndFlowers()
    {
        Profile acid = FertilizerInference.infer(substance("phosphoric_acid", "H3PO4"));
        assertEquals(Grade.P_DOMINANT, acid.grade());
        assertEquals(31.6082, acid.phosphorusPercent(), 0.01);
        assertEquals(4, acid.strength());
        assertEquals(List.of(CropUse.ROOT, CropUse.FLOWER_FRUIT), acid.cropUses());
    }

    @Test
    void potassiumNitrateIsCompound()
    {
        Profile salt = FertilizerInference.infer(substance("potassium_nitrate", "KNO3"));
        assertEquals(Grade.COMPOUND, salt.grade());
        assertEquals(13.8541, salt.nitrogenPercent(), 0.01);
        assertEquals(38.6714, salt.potassiumPercent(), 0.01);
        assertEquals(52.5255, salt.totalNutrientPercent(), 0.01);
        assertEquals(5, salt.strength());
        assertEquals(List.of(Nutrient.K, Nutrient.N), salt.majorNutrients(),
                "major nutrients are listed strongest first");
        assertTrue(salt.cropUses().containsAll(List.of(
                CropUse.LEAFY, CropUse.FRUIT, CropUse.STRESS)));
    }

    @Test
    void potassiumPermanganateIsPotassiumDominant()
    {
        // The inference is elemental: KMnO4 carries 24.7 wt% K even though it is
        // an oxidizer, not a fertiliser. The command marks it read-only info.
        Profile permanganate = FertilizerInference.infer(substance("potassium_permanganate", "KMnO4"));
        assertEquals(Grade.K_DOMINANT, permanganate.grade());
        assertEquals(24.7403, permanganate.potassiumPercent(), 0.01);
        assertEquals(3, permanganate.strength());
        assertEquals(List.of(CropUse.FRUIT, CropUse.STRESS), permanganate.cropUses());
    }

    @Test
    void potassiumDihydrogenPhosphateIsCompound()
    {
        Profile salt = FertilizerInference.infer(substance("v72_mkp", "KH2PO4"));
        assertEquals(Grade.COMPOUND, salt.grade());
        assertEquals(28.7300, salt.potassiumPercent(), 0.01);
        assertEquals(22.7614, salt.phosphorusPercent(), 0.01);
        assertEquals(5, salt.strength());
    }

    @Test
    void totalIsTheSumOfTheThreeNutrients()
    {
        Profile salt = FertilizerInference.infer(substance("potassium_nitrate", "KNO3"));
        assertEquals(salt.nitrogenPercent() + salt.phosphorusPercent() + salt.potassiumPercent(),
                salt.totalNutrientPercent(), 1e-9);
        assertEquals(salt.nitrogenPercent(), salt.percentOf(Nutrient.N), 1e-9);
    }

    @Test
    void strengthThresholdsCoverZeroThroughFive()
    {
        assertEquals(0, FertilizerInference.strengthOf(0.0));
        assertEquals(0, FertilizerInference.strengthOf(0.5));
        assertEquals(1, FertilizerInference.strengthOf(1.0));
        assertEquals(2, FertilizerInference.strengthOf(10.0));
        assertEquals(3, FertilizerInference.strengthOf(20.0));
        assertEquals(4, FertilizerInference.strengthOf(30.0));
        assertEquals(5, FertilizerInference.strengthOf(40.0));
        assertEquals(5, FertilizerInference.strengthOf(100.0));
    }

    @Test
    void formulaWithoutNpkIsUnknown()
    {
        for (String formula : List.of("NaCl", "H2O", "CO2", "Fe2O3"))
        {
            Profile profile = FertilizerInference.infer(substance("v72_inert", formula));
            assertFalse(profile.known(), formula + " must be UNKNOWN");
            assertEquals(Grade.NONE, profile.grade());
            assertEquals(0, profile.strength());
            assertEquals(0.0, profile.totalNutrientPercent(), 1e-9);
            assertTrue(profile.majorNutrients().isEmpty());
            assertTrue(profile.cropUses().isEmpty());
            assertEquals(Confidence.UNKNOWN, profile.confidence());
        }
    }

    @Test
    void missingOrUnparseableFormulaIsUnknown()
    {
        Profile blank = FertilizerInference.infer("v72_blank", "  ");
        assertFalse(blank.known());
        assertEquals(Confidence.UNKNOWN, blank.confidence());

        Profile bad = FertilizerInference.infer("v72_bad", "Zz9");
        assertFalse(bad.known(), "an element outside the mass table must not throw");

        Profile nullSubstance = FertilizerInference.infer((Substance) null);
        assertFalse(nullSubstance.known());
        assertEquals(Confidence.UNKNOWN, nullSubstance.confidence());
        assertEquals("", nullSubstance.substanceId());
    }

    @Test
    void hydratesAndParenthesesAreFoldedIntoTheFormula()
    {
        // CuSO4·5H2O has no N/P/K except the sulfate, so it stays UNKNOWN; the
        // point is that the parser accepts the formula instead of throwing.
        assertFalse(FertilizerInference.infer(substance("v72_hydrate", "CuSO4·5H2O")).known());
        Profile ammoniumSulfate = FertilizerInference.infer(substance("v72_amsulf", "(NH4)2SO4"));
        assertEquals(Grade.N_DOMINANT, ammoniumSulfate.grade());
        assertEquals(21.1986, ammoniumSulfate.nitrogenPercent(), 0.01);
        assertEquals(3, ammoniumSulfate.strength());
    }

    private static Substance substance(String id, String formula)
    {
        return new Substance(id, formula, id, id, SubstanceState.SOLID, 0xFFFFFFFF,
                1.0, 100.0, 0.0, 100.0, Set.of());
    }
}
