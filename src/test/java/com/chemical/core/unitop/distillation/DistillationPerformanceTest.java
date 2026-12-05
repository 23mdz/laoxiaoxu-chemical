package com.chemical.core.unitop.distillation;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi;
import com.chemical.core.thermo.impl.GammaPhiVleModel;
import com.chemical.core.thermo.impl.IdealEnthalpyService;
import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Micro-benchmark and determinism evidence for the P3.5-7 distillation solver
 * optimization.
 *
 * <p>Workload: the frozen 10-stage standard case (ethanol-water, 101325 Pa,
 * N=10, feed stage 5, R=2, D=0.154 mol/s) solved repeatedly on one solver, i.e.
 * the steady fixed-step workload of the dedicated-server rig. The measured
 * number is the core {@link DistillationSolver#solve} call (the flowsheet
 * wrapper adds stream copying only). Cold start (first call, JIT cold) and the
 * warm steady sequence are reported separately; the target (P95 &le; 2 ms)
 * applies to the steady fixed-step sequence.</p>
 *
 * <p>The benchmark is not a correctness test by itself; the correctness gate is
 * the rest of the distillation suite. The result is asserted against the frozen
 * top/bottom compositions so a performance change cannot silently change the
 * physics, and the cold/warm bitwise/deterministic comparisons below pin the
 * warm-start behaviour.</p>
 */
class DistillationPerformanceTest
{
    private static final SpeciesId ETHANOL = StandardDistillationCase.ETHANOL;
    private static final SpeciesId WATER = StandardDistillationCase.WATER;
    private static final double PRESSURE_PA = StandardDistillationCase.PRESSURE_PA;
    private static final int SAMPLES = 120;
    private static final int WARMUP = 30;
    private static final double P95_TARGET_MS = 2.0;

    private static final GammaPhiVleModel VLE = GammaPhiVleModel.bundled();
    private static final IdealEnthalpyService ENTHALPY = new IdealEnthalpyService(VLE.properties());

    private static DistillationInput input()
    {
        double bubbleTemperature = VLE.bubblePoint(StandardDistillationCase.feedComposition(), PRESSURE_PA)
                .temperatureK();
        return StandardDistillationCase.interimInput(bubbleTemperature)
                .activityFitMoleFractionRange(0.0190, 0.7472)
                .build();
    }

    private static DistillationResult solve(DistillationSolver solver, DistillationInput input)
    {
        DistillationResult result = solver.solve(input);
        assertTrue(result.converged(), result.code() + " " + result.message());
        return result;
    }

    private static long allocatedBytes()
    {
        try
        {
            com.sun.management.ThreadMXBean bean =
                    (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
            return bean.getCurrentThreadAllocatedBytes();
        }
        catch (Throwable unavailable)
        {
            return -1L;
        }
    }

    private static long gcCollections()
    {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean bean
                : ManagementFactory.getGarbageCollectorMXBeans())
        {
            long count = bean.getCollectionCount();
            if (count > 0) total += count;
        }
        return total;
    }

    private static long gcTimeMillis()
    {
        long total = 0;
        for (java.lang.management.GarbageCollectorMXBean bean
                : ManagementFactory.getGarbageCollectorMXBeans())
        {
            long time = bean.getCollectionTime();
            if (time > 0) total += time;
        }
        return total;
    }

    private static double percentile(double[] sorted, double fraction)
    {
        int index = (int) Math.ceil(fraction * sorted.length) - 1;
        if (index < 0) index = 0;
        if (index >= sorted.length) index = sorted.length - 1;
        return sorted[index];
    }

    @Test
    void steadyFixedStepBenchmarkMeetsTheTwoMillisecondTarget()
    {
        DistillationInput input = input();
        DistillationSolver solver = new DistillationSolver(VLE, ENTHALPY);
        long coldStart = System.nanoTime();
        DistillationResult cold = solve(solver, input);
        long coldNanos = System.nanoTime() - coldStart;
        for (int i = 0; i < WARMUP; i++) solve(solver, input);

        long allocationBefore = allocatedBytes();
        long gcCollectionsBefore = gcCollections();
        long gcTimeBefore = gcTimeMillis();
        double[] samples = new double[SAMPLES];
        long iterations = 0;
        for (int i = 0; i < SAMPLES; i++)
        {
            long start = System.nanoTime();
            DistillationResult result = solve(solver, input);
            samples[i] = (System.nanoTime() - start) / 1.0e6;
            iterations += result.iterations();
        }
        long allocationAfter = allocatedBytes();
        long gcCollections = gcCollections() - gcCollectionsBefore;
        long gcTime = gcTimeMillis() - gcTimeBefore;
        double[] sorted = samples.clone();
        Arrays.sort(sorted);
        double sum = 0.0;
        for (double sample : samples) sum += sample;
        double average = sum / SAMPLES;
        double p95 = percentile(sorted, 0.95);
        double p99 = percentile(sorted, 0.99);
        double allocationKiB = allocationBefore < 0
                ? -1.0
                : (allocationAfter - allocationBefore) / (double) SAMPLES / 1024.0;
        System.out.printf(Locale.ROOT,
                "[distillation benchmark] workload=standard-case N=10 f=5 R=2 D=0.154, samples=%d%n"
                        + "[distillation benchmark] cold first solve: %.3f ms, iterations=%d%n"
                        + "[distillation benchmark] steady: avg=%.4f ms P95=%.4f ms P99=%.4f ms max=%.4f ms, "
                        + "iterations/solve=%.1f, allocation=%.1f KiB/solve, GC collections=%d (%d ms), "
                        + "target P95<=%.1f ms%n",
                SAMPLES, coldNanos / 1.0e6, cold.iterations(), average, p95, p99, sorted[sorted.length - 1],
                iterations / (double) SAMPLES, allocationKiB, gcCollections, gcTime, P95_TARGET_MS);
        assertEquals(0.759, cold.distillateComposition().get(ETHANOL), 0.01,
                "cold solve must stay on the frozen standard-case solution");
        assertEquals(0.216, cold.bottomsComposition().get(ETHANOL), 0.01);
        assertTrue(p95 <= P95_TARGET_MS,
                "steady P95 " + p95 + " ms exceeds the target " + P95_TARGET_MS + " ms");
    }

    @Test
    void coldAndWarmSolvesAgreeOnTheSameFixedPoint()
    {
        DistillationInput input = input();
        DistillationSolver coldSolver = new DistillationSolver(VLE, ENTHALPY);
        DistillationResult cold = solve(coldSolver, input);
        DistillationResult warm = solve(coldSolver, input);
        assertEquals(cold.distillateComposition().get(ETHANOL), warm.distillateComposition().get(ETHANOL),
                1.0e-9, "cold vs warm top composition");
        assertEquals(cold.bottomsComposition().get(ETHANOL), warm.bottomsComposition().get(ETHANOL),
                1.0e-9, "cold vs warm bottom composition");
        assertTrue(warm.temperatureResidual() <= 1.0e-6 && warm.compositionResidual() <= 1.0e-8);
        assertTrue(warm.overallMaterialResidual() <= 1.0e-6);
        assertTrue(warm.relativeEnergyResidual() <= 0.05);
    }

    @Test
    void twoFreshSolversAreBitwiseIdentical()
    {
        DistillationInput input = input();
        DistillationResult first = solve(new DistillationSolver(VLE, ENTHALPY), input);
        DistillationResult second = solve(new DistillationSolver(VLE, ENTHALPY), input);
        assertEquals(first.distillateComposition(), second.distillateComposition());
        assertEquals(first.bottomsComposition(), second.bottomsComposition());
        assertEquals(first.distillateTemperatureK(), second.distillateTemperatureK(), 0.0);
        assertEquals(first.bottomsTemperatureK(), second.bottomsTemperatureK(), 0.0);
        assertEquals(first.condenserDutyW(), second.condenserDutyW(), 0.0);
        assertEquals(first.reboilerDutyW(), second.reboilerDutyW(), 0.0);
    }

    @Test
    void fastBubblePathMatchesTheInjectedBundledModel()
    {
        DistillationFastVle fast = DistillationFastVle.create(VLE, ETHANOL, WATER, PRESSURE_PA);
        assertTrue(fast != null, "bundled gamma-phi model must enable the fast bubble path");
        double[] out = new double[5];
        for (double x : new double[] {0.05, 0.10, 0.30, 0.50, 0.70, 0.85, 0.90, 0.99})
        {
            fast.bubble(x, Double.NaN, out, "fast-vs-model check");
            LinkedHashMap<SpeciesId, Double> liquid = new LinkedHashMap<>();
            liquid.put(ETHANOL, x);
            liquid.put(WATER, 1.0 - x);
            ThermoApi.VleResult reference = VLE.bubblePoint(liquid, PRESSURE_PA);
            assertEquals(reference.temperatureK(), out[0], 1.0e-6, "bubble T at x=" + x);
            assertEquals(reference.vapourMoleFractions().get(ETHANOL), out[1], 1.0e-9, "vapour y at x=" + x);
        }
        assertNull(DistillationFastVle.create(
                new DistillationTestFixtures.ConstantAlphaVleModel(2.5), ETHANOL, WATER, PRESSURE_PA),
                "the fast path must not engage for a non-bundled VLE model");
    }
}
