package com.chemical.core.unitop.distillation;

import com.chemical.core.thermo.ThermoApi;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.chemical.core.unitop.distillation.DistillationTestFixtures.ETHANOL;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.WATER;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticEnthalpy;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticInput;
import static com.chemical.core.unitop.distillation.DistillationTestFixtures.syntheticVle;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Solver-level tests of the P3.5 CMO column.
 *
 * <p>The primary reference is the synthetic constant-relative-volatility vector
 * of specification appendix B (alpha = 2.5, independently verified by three
 * methods in the specification), which validates the tridiagonal assembly, the
 * stage numbering, the total-condenser merge, the feed-stage switch and the
 * independent reboiler row without depending on any thermodynamic data.</p>
 */
class DistillationSolverTest
{
    private static final double[] APPENDIX_B_X = {
            0.630531, 0.471449, 0.359927, 0.293941, 0.258745,
            0.212780, 0.163860, 0.117438, 0.077944, 0.047348};
    private static final double[] APPENDIX_B_Y = {
            0.810119, 0.690394, 0.584339, 0.509991, 0.466000,
            0.403247, 0.328827, 0.249622, 0.174463, 0.110521};

    private DistillationResult solveSynthetic(int feedStage, double distillateFlow, double refluxRatio)
    {
        DistillationInput input = syntheticInput()
                .feedStage(feedStage)
                .distillateFlow(distillateFlow)
                .refluxRatio(refluxRatio)
                .build();
        DistillationSolver solver = new DistillationSolver(syntheticVle(), syntheticEnthalpy());
        return solver.solve(input);
    }

    @Test
    void syntheticAlphaReproducesAppendixBProfile()
    {
        DistillationResult result = solveSynthetic(5, 0.35, 2.0);
        assertTrue(result.converged(), "solver must converge on the appendix-B synthetic case: "
                + result.code() + " " + result.message());
        assertEquals(10, result.stageCount());
        assertEquals(11, result.balanceBoundaryCount(), "N stages + independent reboiler = 11 VLE boundaries");
        assertEquals(0.810119, result.distillateComposition().get(ETHANOL), 1.0e-5, "x_D");
        assertEquals(0.025320, result.bottomsComposition().get(ETHANOL), 1.0e-5, "x_B");
        assertEquals(0.060985, result.reboilerVapourComposition().get(ETHANOL), 1.0e-5, "y_B");
        List<DistillationResult.Stage> stages = result.stages();
        for (int index = 0; index < 10; index++)
        {
            assertEquals(APPENDIX_B_X[index], stages.get(index).liquidMoleFractions().get(ETHANOL), 1.0e-5,
                    "stage " + (index + 1) + " x");
            assertEquals(APPENDIX_B_Y[index], stages.get(index).vapourMoleFractions().get(ETHANOL), 1.0e-5,
                    "stage " + (index + 1) + " y");
        }
        assertEquals(0.35, result.distillateFlow(), 1e-15);
        assertEquals(0.65, result.bottomsFlow(), 1e-15);
        assertEquals(0.70, result.refluxLiquidFlow(), 1e-15);
        assertEquals(1.05, result.rectifyingVapourFlow(), 1e-15);
        assertEquals(1.70, result.strippingLiquidFlow(), 1e-15);
        assertEquals(1.05, result.strippingVapourFlow(), 1e-15);
        assertEquals(1.0, result.q(), 1e-12);
        assertTrue(result.overallMaterialResidual() <= 1.0e-6, "material closure");
        assertTrue(result.normalisationResidual() <= 1.0e-9);
    }

    @Test
    void feedStageBoundariesMatchAppendixB()
    {
        double[][] expected = {
                {1, 0.674155, 0.098532},
                {2, 0.759357, 0.052654},
                {9, 0.726448, 0.070374},
                {10, 0.674756, 0.098208}};
        for (double[] row : expected)
        {
            DistillationResult result = solveSynthetic((int) row[0], 0.35, 2.0);
            assertTrue(result.converged(), "f=" + (int) row[0] + ": " + result.message());
            assertEquals(row[1], result.distillateComposition().get(ETHANOL), 1.0e-5,
                    "f=" + (int) row[0] + " x_D");
            assertEquals(row[2], result.bottomsComposition().get(ETHANOL), 1.0e-5,
                    "f=" + (int) row[0] + " x_B");
        }
    }

    @Test
    void cmoFlowIdentitiesHoldExactly()
    {
        DistillationResult result = solveSynthetic(5, 0.35, 2.0);
        assertTrue(result.converged());
        double f = result.feedMolarFlow();
        assertEquals(f, result.distillateFlow() + result.bottomsFlow(), 1e-15, "F = D + B");
        assertEquals(2.0 * result.distillateFlow(), result.refluxLiquidFlow(), 1e-15, "L_r = R D");
        assertEquals(3.0 * result.distillateFlow(), result.rectifyingVapourFlow(), 1e-15, "V_r = (R+1) D");
        assertEquals(result.refluxLiquidFlow() + f, result.strippingLiquidFlow(), 1e-14, "L_s = L_r + q F");
        assertEquals(result.rectifyingVapourFlow(), result.strippingVapourFlow(), 1e-14, "V_s = V_r (q=1)");
    }

    @Test
    void repeatedSolveIsBitwiseDeterministic()
    {
        DistillationResult first = solveSynthetic(5, 0.35, 2.0);
        DistillationResult second = solveSynthetic(5, 0.35, 2.0);
        assertTrue(first.converged() && second.converged());
        assertEquals(first.iterations(), second.iterations());
        assertEquals(first.distillateTemperatureK(), second.distillateTemperatureK(), 0.0);
        assertEquals(first.bottomsTemperatureK(), second.bottomsTemperatureK(), 0.0);
        assertEquals(first.materialResidual(), second.materialResidual(), 0.0);
        assertEquals(first.condenserDutyW(), second.condenserDutyW(), 0.0);
        assertEquals(first.reboilerDutyW(), second.reboilerDutyW(), 0.0);
        for (int stage = 0; stage < first.stageCount(); stage++)
        {
            assertEquals(first.stages().get(stage).temperatureK(), second.stages().get(stage).temperatureK(), 0.0);
            assertEquals(first.stages().get(stage).liquidMoleFractions().get(ETHANOL),
                    second.stages().get(stage).liquidMoleFractions().get(ETHANOL), 0.0);
        }
    }

    @Test
    void refluxRatioIsTheOnlyVariableThatRaisesTopComposition()
    {
        double previousTop = 0.0;
        double previousBottom = 1.0;
        for (double reflux : new double[] {1.0, 1.5, 2.0, 2.5, 3.0})
        {
            DistillationResult result = solveSynthetic(5, 0.35, reflux);
            assertTrue(result.converged(), "R=" + reflux + ": " + result.message());
            double top = result.distillateComposition().get(ETHANOL);
            double bottom = result.bottomsComposition().get(ETHANOL);
            assertTrue(top >= previousTop - 1e-9, "x_D must not fall when R rises (R=" + reflux + ")");
            assertTrue(bottom <= previousBottom + 1e-9, "x_B must not rise when R rises (R=" + reflux + ")");
            previousTop = top;
            previousBottom = bottom;
        }
        assertTrue(previousTop > 0.82, "higher reflux must improve the top composition, got " + previousTop);
    }

    @Test
    void energyBoundariesArePostSolveAndConsistent()
    {
        DistillationResult result = solveSynthetic(5, 0.35, 2.0);
        assertTrue(result.converged());
        assertTrue(result.energyAvailable(), "synthetic enthalpy service must make energy available");
        assertTrue(result.condenserDutyW() < 0.0, "Qc must be negative (heat removed), got "
                + result.condenserDutyW());
        assertTrue(result.reboilerDutyW() > 0.0, "Qr must be positive (heat added), got "
                + result.reboilerDutyW());
        assertTrue(result.relativeEnergyResidual() <= 0.05,
                "CMO energy residual must stay within the 5% consistency threshold, got "
                        + result.relativeEnergyResidual());
    }

    @Test
    void missingEnthalpyServiceGivesN_A_UnlessEnergyIsRequired()
    {
        DistillationInput input = syntheticInput().build();
        DistillationSolver withoutEnergy = new DistillationSolver(syntheticVle(), null);
        DistillationResult result = withoutEnergy.solve(input);
        assertTrue(result.converged(), "composition-only solve must succeed without an enthalpy service");
        assertFalse(result.energyAvailable());
        assertTrue(Double.isNaN(result.condenserDutyW()));
        assertTrue(result.warnings().stream().anyMatch(w -> w.contains("N/A (enthalpy data)")));

        DistillationInput required = syntheticInput().requireEnergy(true).build();
        DistillationResult failed = withoutEnergy.solve(required);
        assertFalse(failed.converged());
        assertEquals(DistillationDiagnostics.DIST_ENTHALPY_UNAVAILABLE, failed.code());
    }

    @Test
    void invalidInputsAreRejectedWithStableCodes()
    {
        assertCode(DistillationDiagnostics.DIST_NO_FEED, syntheticInput().feed(0.0,
                DistillationTestFixtures.flows(ETHANOL, 0.3, WATER, 0.7)));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().distillateFlow(1.0));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().distillateFlow(-0.1));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().refluxRatio(-1.0));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().feedStage(0));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().feedStage(11));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().stageCount(0));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT, syntheticInput().pressurePa(0.0));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT,
                syntheticInput().temperatureToleranceK(1.0e-3));
        assertCode(DistillationDiagnostics.DIST_INVALID_INPUT,
                syntheticInput().maxOuterIterations(301));
    }

    @Test
    void dryRefluxStageAndNoVapourAreDetectedBeforeIteration()
    {
        DistillationResult dry = new DistillationSolver(syntheticVle(), syntheticEnthalpy())
                .solve(syntheticInput().refluxRatio(0.0).feedStage(5).build());
        assertFalse(dry.converged());
        assertEquals(DistillationDiagnostics.DIST_DRY_STAGE, dry.code());

        // superheated feed removes the stripping-section vapour by CMO
        DistillationInput superheated = syntheticInput()
                .feedTemperatureK(500.0)
                .build();
        DistillationResult noVapour = new DistillationSolver(syntheticVle(), syntheticEnthalpy())
                .solve(superheated);
        assertFalse(noVapour.converged());
        assertEquals(DistillationDiagnostics.DIST_NO_VAPOR_FLOW, noVapour.code());
    }

    @Test
    void vleWindowAndMissingDataFailuresAreDistinguished()
    {
        DistillationInput input = syntheticInput().build();
        DistillationResult window = new DistillationSolver(new DistillationTestFixtures.WindowFailureVleModel(),
                syntheticEnthalpy()).solve(input);
        assertFalse(window.converged());
        assertEquals(DistillationDiagnostics.DIST_TEMPERATURE_OUT_OF_RANGE, window.code());

        DistillationResult missing = new DistillationSolver(new DistillationTestFixtures.MissingDataVleModel(),
                syntheticEnthalpy()).solve(input);
        assertFalse(missing.converged());
        assertEquals(DistillationDiagnostics.DIST_VLE_UNAVAILABLE, missing.code());
    }

    @Test
    void symmetricAzeotropeTriggersAzeotropeLimit()
    {
        DistillationSolver solver = new DistillationSolver(
                new DistillationTestFixtures.SymmetricAzeotropeVleModel(), syntheticEnthalpy());
        DistillationResult result = solver.solve(syntheticInput().build());
        assertFalse(result.converged(),
                "the symmetric x=0.5 azeotrope must stop the solve; it instead converged to "
                        + result.distillateComposition());
        assertEquals(DistillationDiagnostics.DIST_AZEOTROPE_LIMIT, result.code());
        assertNotNull(result.message());
    }

    @Test
    void compositionOutsideDeclaredFitRangeOnlyWarns()
    {
        DistillationResult result = new DistillationSolver(syntheticVle(), syntheticEnthalpy())
                .solve(syntheticInput().activityFitMoleFractionRange(0.2, 0.6).build());
        assertTrue(result.converged(), result.message());
        assertTrue(result.compositionExtrapolation());
        assertTrue(result.warnings().stream().anyMatch(w ->
                w.contains(DistillationDiagnostics.DIST_COMPOSITION_EXTRAPOLATION)));
    }

    @Test
    void resultReportsResidualsAndElevenBoundaries()
    {
        DistillationResult result = solveSynthetic(5, 0.35, 2.0);
        assertTrue(result.converged());
        assertEquals("OK", result.code());
        assertNull(result.azeotropeLightMoleFraction(), "constant-alpha system has no interior azeotrope");
        assertTrue(result.materialResidual() <= 1.0e-8);
        assertTrue(result.overallMaterialResidual() <= 1.0e-8);
        assertTrue(result.bubbleResidual() <= 1.0e-9);
        assertTrue(result.monotoneProfile());
        assertTrue(result.iterations() > 0);
    }

    private static void assertCode(String expected, DistillationInput.Builder builder)
    {
        DistillationResult result = new DistillationSolver(syntheticVle(), syntheticEnthalpy())
                .solve(builder.build());
        assertFalse(result.converged(), "expected failure " + expected + " but the solve converged");
        assertEquals(expected, result.code());
        assertTrue(result.message() != null && !result.message().isBlank());
    }
}
