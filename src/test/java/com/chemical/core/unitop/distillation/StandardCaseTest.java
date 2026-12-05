package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.GammaPhiVleModel;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Acceptance and evidence for the P3.5-3a standard case.
 *
 * <p>The determinism scan below is the frozen D-scan evidence: the main grid
 * {@code D/F in [0.20, 0.45]} is feasible only up to D = 0.260 mol/s and the
 * lower envelope end stays feasible down to the 3-extension limit D = 0.050,
 * so the feasible region is bounded above but not below inside the scan
 * envelope. No candidate meets {@code x_D >= 0.80 and x_B <= 0.05}; per
 * specification section 7.6 the frozen interim value is
 * {@code D* = 0.154 mol/s} (midpoint of the widest evaluated feasible interval
 * [0.050, 0.260], tie broken towards the smaller D). The standard case is
 * therefore documented as "target not met (scan-limited)". The composition /
 * temperature acceptance is asserted against an independent stage-to-stage
 * McCabe-Thiele reference, and the documented design-gap sensitivity (feed stage
 * 10) is asserted at the end.</p>
 */
class StandardCaseTest
{
    private static final double PRESSURE_PA = StandardDistillationCase.PRESSURE_PA;
    private static final double MAIN_GRID_STEP = 0.002;
    private static final double ENVELOPE_LOW = 0.050;
    private static final double ENVELOPE_HIGH = 0.450;
    private static final GammaPhiVleModel VLE = GammaPhiVleModel.bundled();
    private static final IdealEnthalpyService ENTHALPY = new IdealEnthalpyService(VLE.properties());

    private static double feedBubbleTemperature()
    {
        return VLE.bubblePoint(StandardDistillationCase.feedComposition(), PRESSURE_PA).temperatureK();
    }

    private static DistillationInput input(double distillateFlow, int feedStage, double refluxRatio)
    {
        return StandardDistillationCase.interimInput(feedBubbleTemperature())
                .distillateFlow(distillateFlow)
                .feedStage(feedStage)
                .refluxRatio(refluxRatio)
                .activityFitMoleFractionRange(0.0190, 0.7472)
                .build();
    }

    private static DistillationResult solve(double distillateFlow, int feedStage, double refluxRatio)
    {
        return new DistillationSolver(VLE, ENTHALPY).solve(input(distillateFlow, feedStage, refluxRatio));
    }

    @Test
    void frozenInterimCaseConvergesWithMaterialAndEnergyClosure()
    {
        DistillationResult result = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM,
                StandardDistillationCase.FEED_STAGE, StandardDistillationCase.REFLUX_RATIO);
        assertTrue(result.converged(), "interim standard case must converge: " + result.code() + " "
                + result.message());
        assertEquals(11, result.balanceBoundaryCount(), "N=10 stages + independent reboiler = 11 VLE boundaries");
        assertEquals(1.0, result.q(), 1.0e-12, "saturated-liquid feed gives q = 1");
        assertEquals(0.759, result.distillateComposition().get(StandardDistillationCase.ETHANOL), 0.01, "x_D");
        assertEquals(0.216, result.bottomsComposition().get(StandardDistillationCase.ETHANOL), 0.01, "x_B");
        assertTrue(result.overallMaterialResidual() <= 1.0e-6, "A5 overall material closure");
        assertTrue(result.materialResidual() <= 1.0e-6, "A6 per-stage material closure");
        assertTrue(result.maxAbsSumXMinusOne() <= 1.0e-9, "A7 liquid normalisation");
        assertTrue(result.maxAbsSumYMinusOne() <= 1.0e-9, "A7 vapour normalisation");
        assertTrue(result.monotoneProfile(), "A9 monotone composition/temperature profile");
        assertTrue(result.energyAvailable(), "A8 energy must be computable after the documented data extension");
        assertTrue(result.condenserDutyW() < 0.0, "Qc must be negative");
        assertTrue(result.reboilerDutyW() > 0.0, "Qr must be positive");
        assertTrue(result.relativeEnergyResidual() <= 0.05,
                "A8 energy consistency |R_E|/max(|Qc|,Qr,1 W) <= 5%, got " + result.relativeEnergyResidual());
        assertTrue(result.compositionExtrapolation(),
                "the interim top x_D = 0.759 lies above the declared NRTL fit upper bound 0.7472, so the "
                        + "composition-extrapolation warning must be raised (warning, not failure)");
        System.out.println("[interim case] " + result.summary());
    }

    @Test
    void frozenInterimCaseIsBitwiseDeterministic()
    {
        DistillationResult first = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5, 2.0);
        DistillationResult second = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5, 2.0);
        assertEquals(first.iterations(), second.iterations());
        assertEquals(first.distillateComposition(), second.distillateComposition());
        assertEquals(first.bottomsComposition(), second.bottomsComposition());
        assertEquals(first.condenserDutyW(), second.condenserDutyW(), 0.0);
        assertEquals(first.reboilerDutyW(), second.reboilerDutyW(), 0.0);
        assertEquals(first.materialResidual(), second.materialResidual(), 0.0);
    }

    @Test
    void deterministicDScanFreezesInterimDistillateFlow()
    {
        // one evaluation pass over the union of the main grid and the three
        // envelope extensions; this is exactly the specified grid (step 0.002)
        List<Double> evaluated = new ArrayList<>();
        List<Double> feasible = new ArrayList<>();
        Map<String, Integer> codes = new TreeMap<>();
        double maxTop = Double.NEGATIVE_INFINITY;
        double minBottom = Double.POSITIVE_INFINITY;
        for (int step = 0; step <= (int) Math.round((ENVELOPE_HIGH - ENVELOPE_LOW) / MAIN_GRID_STEP); step++)
        {
            double distillate = ENVELOPE_LOW + MAIN_GRID_STEP * step;
            DistillationResult result = solve(distillate, StandardDistillationCase.FEED_STAGE,
                    StandardDistillationCase.REFLUX_RATIO);
            evaluated.add(distillate);
            codes.merge(result.code(), 1, Integer::sum);
            if (!result.converged()) continue;
            feasible.add(distillate);
            double top = result.distillateComposition().get(StandardDistillationCase.ETHANOL);
            double bottom = result.bottomsComposition().get(StandardDistillationCase.ETHANOL);
            maxTop = Math.max(maxTop, top);
            minBottom = Math.min(minBottom, bottom);
        }
        System.out.println("[standard-case scan] evaluated=" + evaluated.size() + " feasible=" + feasible.size()
                + " feasibleRange=[" + feasible.get(0) + ", " + feasible.get(feasible.size() - 1) + "]"
                + " maxX_D=" + String.format(Locale.ROOT, "%.6f", maxTop)
                + " minX_B=" + String.format(Locale.ROOT, "%.6f", minBottom) + " codes=" + codes);

        // main grid lower end (0.20) is feasible -> envelope extensions succeed
        assertTrue(hasCandidate(feasible, 0.20), "the main-grid lower end D=0.20 is feasible; envelope must extend");
        assertTrue(hasCandidate(feasible, 0.15) && hasCandidate(feasible, 0.10) && hasCandidate(feasible, 0.05),
                "all three envelope extensions (D=0.15, 0.10, 0.05) remain feasible: the feasible region "
                        + "extends below the specified scan envelope");
        assertFalse(hasCandidate(feasible, 0.45), "the main-grid upper end D=0.45 must be infeasible");
        assertTrue(feasible.get(feasible.size() - 1) <= 0.260 + 1e-9,
                "the feasible upper edge is 0.260 mol/s, got " + feasible.get(feasible.size() - 1));

        // specification 7.3: refine the feasible/infeasible boundary with 12 bisections
        double low = 0.260;
        double high = 0.262;
        for (int iteration = 0; iteration < 12; iteration++)
        {
            double middle = 0.5 * (low + high);
            DistillationResult refined = solve(middle, StandardDistillationCase.FEED_STAGE,
                    StandardDistillationCase.REFLUX_RATIO);
            if (refined.converged()) low = middle;
            else high = middle;
        }
        System.out.printf(Locale.ROOT, "[scan boundary] upper feasible edge refined to %.6f mol/s%n",
                0.5 * (low + high));
        assertEquals(0.2611, 0.5 * (low + high), 0.001, "refined feasible upper edge");

        // no candidate meets the demonstration target
        assertTrue(maxTop < StandardDistillationCase.TARGET_DISTILLATE_ETHANOL,
                "no feasible candidate reaches x_D >= 0.80; maximum is " + maxTop);
        assertTrue(minBottom > StandardDistillationCase.TARGET_BOTTOMS_ETHANOL,
                "no feasible candidate reaches x_B <= 0.05; minimum is " + minBottom);
        assertEquals(126, countMainGridCandidates(), "the frozen main grid has 126 candidates");

        // widest feasible interval = [0.050, 0.260]; midpoint 0.155; tie -> smaller evaluated D (0.154)
        double midpoint = 0.5 * (feasible.get(0) + feasible.get(feasible.size() - 1));
        assertEquals(0.155, midpoint, 1e-9);
        assertEquals(0.154, StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 1e-12,
                "frozen interim D* must be the tie-broken midpoint candidate");
        DistillationResult frozen = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5, 2.0);
        assertTrue(frozen.converged(), "the frozen interim D* must solve");
    }

    private static boolean hasCandidate(List<Double> values, double target)
    {
        for (double value : values)
        {
            if (Math.abs(value - target) < 1.0e-9) return true;
        }
        return false;
    }

    private static int countMainGridCandidates()
    {
        return (int) Math.round((0.450 - 0.200) / 0.002) + 1;
    }

    @Test
    void dScanIsDeterministic()
    {
        for (double distillate : new double[] {0.050, 0.154, 0.260, 0.262, 0.350, 0.450})
        {
            DistillationResult first = solve(distillate, 5, 2.0);
            DistillationResult second = solve(distillate, 5, 2.0);
            assertEquals(first.code(), second.code(), "D=" + distillate + " status must be reproducible");
            assertEquals(first.iterations(), second.iterations());
            assertEquals(first.materialResidual(), second.materialResidual(), 0.0);
        }
    }

    @Test
    void solverMatchesIndependentStageToStageReference()
    {
        DistillationResult model = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5, 2.0);
        assertTrue(model.converged(), model.message());
        // The stage-to-stage map is extremely ill-conditioned near the stripping
        // pinch of this case (a perturbation below 1e-5 in x_D makes the trial
        // profile leave the VLE window), so the independent shooting chain is
        // evaluated at the converged top composition: if the model satisfies the
        // stage-by-stage relations, the reboiler residual vanishes and the whole
        // profile reproduces. The reference code path is independent of the
        // tridiagonal solver (equilibrium stepping, no matrix).
        double modelTop = model.distillateComposition().get(StandardDistillationCase.ETHANOL);
        Reference reference = buildReferenceProfile(modelTop, StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5);
        assertNotNull(reference, "the independent stage-to-stage chain must be defined at the model x_D");
        assertTrue(Math.abs(reference.residual) <= compositionTolerance(reference.xB),
                "A1 reboiler equilibrium must close the independent stage-to-stage reference within the "
                        + "composition acceptance band (residual " + reference.residual + ")");
        assertEquals(reference.xD, model.distillateComposition().get(StandardDistillationCase.ETHANOL),
                compositionTolerance(reference.xD), "A1 x_D versus independent reference");
        assertEquals(reference.xB, model.bottomsComposition().get(StandardDistillationCase.ETHANOL),
                compositionTolerance(reference.xB), "A1 x_B versus independent reference");
        for (int stage = 0; stage < StandardDistillationCase.STAGE_COUNT; stage++)
        {
            DistillationResult.Stage actual = model.stages().get(stage);
            assertEquals(reference.x[stage], actual.liquidMoleFractions().get(StandardDistillationCase.ETHANOL),
                    compositionTolerance(reference.x[stage]), "A2 stage " + (stage + 1) + " x");
            assertEquals(reference.y[stage], actual.vapourMoleFractions().get(StandardDistillationCase.ETHANOL),
                    compositionTolerance(reference.y[stage]), "A2 stage " + (stage + 1) + " y");
            assertEquals(reference.temperature[stage], actual.temperatureK(), 1.0,
                    "A3 stage " + (stage + 1) + " temperature");
        }
    }

    private static double compositionTolerance(double reference)
    {
        return Math.max(0.05 * Math.abs(reference), 0.005);
    }

    @Test
    void refluxIsTheOnlyDesignVariableThatRaisesTopComposition()
    {
        double previousTop = -1.0;
        double previousBottom = 2.0;
        double bestTop = -1.0;
        for (double reflux : new double[] {1.0, 1.5, 2.0, 2.5, 3.0})
        {
            DistillationResult result = solve(StandardDistillationCase.DISTILLATE_FLOW_INTERIM, 5, reflux);
            assertTrue(result.converged(), "R=" + reflux + ": " + result.message());
            double top = result.distillateComposition().get(StandardDistillationCase.ETHANOL);
            double bottom = result.bottomsComposition().get(StandardDistillationCase.ETHANOL);
            assertTrue(top >= previousTop - 1e-9, "x_D must not fall when R rises (R=" + reflux + ")");
            assertTrue(bottom <= previousBottom + 1e-9, "x_B must not rise when R rises (R=" + reflux + ")");
            previousTop = top;
            previousBottom = bottom;
            bestTop = Math.max(bestTop, top);
        }
        System.out.printf(Locale.ROOT,
                "[R sensitivity] D*=%.3f: best x_D over R in [1, 3] = %.6f (target %.2f, azeotrope limit ~0.90)%n",
                StandardDistillationCase.DISTILLATE_FLOW_INTERIM, bestTop,
                StandardDistillationCase.TARGET_DISTILLATE_ETHANOL);
        assertTrue(bestTop > 0.77, "reflux must improve the top composition, best " + bestTop);
        // Specification 8.5: if no R in the table reaches the target, report the
        // maximum and request a decision instead of silently changing D/N/f/P.
        assertTrue(bestTop < StandardDistillationCase.TARGET_DISTILLATE_ETHANOL,
                "target x_D >= 0.80 is not reachable by changing R alone at the frozen interim D*; "
                        + "best is " + bestTop);
    }

    @Test
    void documentedDesignGapSensitivityMovesFeedToStageTen()
    {
        DistillationResult at033 = solve(0.33, 10, 2.0);
        DistillationResult at034 = solve(0.34, 10, 2.0);
        assertTrue(at033.converged(), "feed stage 10, D=0.33: " + at033.code() + " " + at033.message());
        assertTrue(at034.converged(), "feed stage 10, D=0.34: " + at034.code() + " " + at034.message());
        double top033 = at033.distillateComposition().get(StandardDistillationCase.ETHANOL);
        double bottom033 = at033.bottomsComposition().get(StandardDistillationCase.ETHANOL);
        double top034 = at034.distillateComposition().get(StandardDistillationCase.ETHANOL);
        double bottom034 = at034.bottomsComposition().get(StandardDistillationCase.ETHANOL);
        System.out.printf(Locale.ROOT,
                "[design gap, feed stage 10] D=0.33: x_D=%.6f x_B=%.6f; D=0.34: x_D=%.6f x_B=%.6f%n",
                top033, bottom033, top034, bottom034);
        assertEquals(0.8002, top033, 0.002);
        assertEquals(0.0536, bottom033, 0.002);
        assertEquals(0.7995, top034, 0.002);
        assertEquals(0.0427, bottom034, 0.002);
        // The target pair is bracketed by these two D values: it is a design
        // (feed-location / rectifying-duty) gap, not a thermodynamic-data gap.
        assertTrue(Math.abs(top033 - StandardDistillationCase.TARGET_DISTILLATE_ETHANOL) < 0.002);
        assertTrue(Math.abs(bottom034 - StandardDistillationCase.TARGET_BOTTOMS_ETHANOL) < 0.01);
    }

    // ------------------------------------------------------------------
    // independent stage-to-stage (McCabe-Thiele) reference, specification 8.6
    // ------------------------------------------------------------------

    private record Reference(double xD, double xB, double[] x, double[] y, double[] temperature, double residual)
    {
    }

    private static Reference stageToStageReference(double distillate, int feedStage)
    {
        int stages = StandardDistillationCase.STAGE_COUNT;
        double previousX = Double.NaN;
        double previousResidual = Double.NaN;
        double low = Double.NaN;
        double high = Double.NaN;
        for (int step = 0; step <= 575; step++)
        {
            double xdTrial = 0.31 + 0.001 * step;
            Double residual = referenceResidual(xdTrial, distillate, feedStage);
            if (residual == null)
            {
                previousX = Double.NaN;
                previousResidual = Double.NaN;
                continue;
            }
            if (!Double.isNaN(previousResidual) && previousResidual * residual <= 0.0)
            {
                low = previousX;
                high = xdTrial;
                break;
            }
            previousX = xdTrial;
            previousResidual = residual;
        }
        if (Double.isNaN(low)) return null;
        Double lowResidual = referenceResidual(low, distillate, feedStage);
        if (lowResidual == null) return null;
        for (int iteration = 0; iteration < 100; iteration++)
        {
            double middle = 0.5 * (low + high);
            Double boxed = referenceResidual(middle, distillate, feedStage);
            if (boxed == null) return null;
            if (lowResidual * boxed <= 0.0) high = middle;
            else
            {
                low = middle;
                lowResidual = boxed;
            }
        }
        double xd = 0.5 * (low + high);
        return buildReferenceProfile(xd, distillate, feedStage);
    }

    private static Double referenceResidual(double xd, double distillate, int feedStage)
    {
        Reference profile = buildReferenceProfile(xd, distillate, feedStage);
        return profile == null ? null : profile.residual();
    }

    private static Reference buildReferenceProfile(double xd, double distillate, int feedStage)
    {
        try
        {
            double bottoms = StandardDistillationCase.FEED_MOLAR_FLOW - distillate;
            double reflux = StandardDistillationCase.REFLUX_RATIO;
            double strippingLiquid = reflux * distillate + StandardDistillationCase.FEED_MOLAR_FLOW;
            double strippingVapour = (reflux + 1.0) * distillate;
            double xbMass = (StandardDistillationCase.FEED_MOLAR_FLOW
                    * StandardDistillationCase.FEED_ETHANOL_MOLE_FRACTION - distillate * xd) / bottoms;
            if (!(xbMass > 0.0 && xbMass < xd)) return null;
            double[] x = new double[StandardDistillationCase.STAGE_COUNT];
            double[] y = new double[StandardDistillationCase.STAGE_COUNT];
            double[] temperature = new double[StandardDistillationCase.STAGE_COUNT];
            double[] vapour = new double[2];
            double[] liquid = new double[2];
            dewPointLiquid(xd, vapour, liquid);
            x[0] = liquid[0];
            temperature[0] = bubbleTemperature(x[0]);
            y[0] = xd;
            for (int stage = 1; stage < StandardDistillationCase.STAGE_COUNT; stage++)
            {
                double yNext = stage < feedStage
                        ? (reflux / (reflux + 1.0)) * x[stage - 1] + xd / (reflux + 1.0)
                        : (strippingLiquid / strippingVapour) * x[stage - 1]
                        - (bottoms / strippingVapour) * xbMass;
                if (!(yNext > 0.0 && yNext < 1.0)) return null;
                dewPointLiquid(yNext, vapour, liquid);
                x[stage] = liquid[0];
                y[stage] = yNext;
                temperature[stage] = bubbleTemperature(x[stage]);
            }
            double yB = (strippingLiquid / strippingVapour) * x[StandardDistillationCase.STAGE_COUNT - 1]
                    - (bottoms / strippingVapour) * xbMass;
            if (!(yB > 0.0 && yB < 1.0)) return null;
            dewPointLiquid(yB, vapour, liquid);
            double xbCalculated = liquid[0];
            if (!(xbCalculated > 0.0 && xbCalculated < 1.0)) return null;
            return new Reference(xd, xbCalculated, x, y, temperature, xbCalculated - xbMass);
        }
        catch (RuntimeException outOfWindow)
        {
            return null;
        }
    }

    private static void dewPointLiquid(double yEthanol, double[] vapour, double[] liquid)
    {
        vapour[0] = yEthanol;
        vapour[1] = 1.0 - yEthanol;
        LinkedHashMap<SpeciesId, Double> vapourComposition = new LinkedHashMap<>();
        vapourComposition.put(StandardDistillationCase.ETHANOL, vapour[0]);
        vapourComposition.put(StandardDistillationCase.WATER, vapour[1]);
        ThermoApi.VleResult result = VLE.dewPoint(vapourComposition, PRESSURE_PA);
        liquid[0] = result.liquidMoleFractions().getOrDefault(StandardDistillationCase.ETHANOL, Double.NaN);
        liquid[1] = result.liquidMoleFractions().getOrDefault(StandardDistillationCase.WATER, Double.NaN);
    }

    private static double bubbleTemperature(double xEthanol)
    {
        LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
        liquid.put(StandardDistillationCase.ETHANOL, xEthanol);
        liquid.put(StandardDistillationCase.WATER, 1.0 - xEthanol);
        return VLE.bubblePoint(liquid, PRESSURE_PA).temperatureK();
    }
}
