package com.chemical.core.thermo;

import com.chemical.core.species.SpeciesApi.SpeciesId;
import com.chemical.core.thermo.ThermoApi.VleResult;
import com.chemical.core.thermo.impl.BinaryVleDataLoader;
import com.chemical.core.thermo.impl.BinaryVleDataset;
import com.chemical.core.thermo.impl.GammaPhiVleModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Independent-validation regression: the declared validation points in
 * {@code data/chemical/properties/binary/*.json} are reproduced within their
 * own declared tolerances. Errors are printed so a failing run names the case.
 */
class ThermoValidationTest
{
    @Test
    void everyIndependentValidationPointIsReproducedWithinItsDeclaredTolerance()
    {
        BinaryVleDataset data = BinaryVleDataLoader.loadBundled();
        GammaPhiVleModel vle = new GammaPhiVleModel(ThermoTestFixtures.properties(), data);
        List<BinaryVleDataset.ValidationPoint> points = data.independentValidationPoints();
        assertFalse(points.isEmpty(), "the dataset must declare independent validation points");
        double worstTemperatureError = 0.0;
        double worstCompositionError = 0.0;
        for (BinaryVleDataset.ValidationPoint point : points)
        {
            SpeciesId first = point.pair().first();
            SpeciesId second = point.pair().second();
            if (point.kind() == BinaryVleDataset.ValidationPoint.Kind.AZEOTROPE)
            {
                Optional<GammaPhiVleModel.Azeotrope> result = vle.azeotrope(first, second, point.pressurePa());
                assertTrue(result.isPresent(), "declared azeotrope was not detected for " + point.pair().label());
                GammaPhiVleModel.Azeotrope azeotrope = result.orElseThrow();
                double temperatureError = Math.abs(azeotrope.temperatureK() - point.temperatureK());
                worstTemperatureError = Math.max(worstTemperatureError, temperatureError);
                System.out.printf(java.util.Locale.ROOT,
                        "VALIDATION azeotrope %s: T=%.4f K (ref %.4f, dT=%.4f K), x_%s=%.5f (ref %.5f, dx=%.5f)%n",
                        point.pair().label(), azeotrope.temperatureK(), point.temperatureK(),
                        azeotrope.temperatureK() - point.temperatureK(), first.value(),
                        azeotrope.liquidMoleFractions().getOrDefault(first, Double.NaN),
                        point.liquidMoleFractions().getOrDefault(first, Double.NaN),
                        azeotrope.liquidMoleFractions().getOrDefault(first, Double.NaN)
                                - point.liquidMoleFractions().getOrDefault(first, Double.NaN));
                assertTrue(temperatureError <= point.temperatureToleranceK(),
                        "azeotrope " + point.pair().label() + " temperature error " + temperatureError
                                + " K exceeds declared " + point.temperatureToleranceK() + " K");
                for (Map.Entry<SpeciesId, Double> entry : point.liquidMoleFractions().entrySet())
                {
                    double compositionError = Math.abs(
                            azeotrope.liquidMoleFractions().getOrDefault(entry.getKey(), Double.NaN)
                                    - entry.getValue());
                    worstCompositionError = Math.max(worstCompositionError, compositionError);
                    assertTrue(compositionError <= point.compositionTolerance(),
                            "azeotrope " + entry.getKey() + " composition error " + compositionError
                                    + " exceeds declared " + point.compositionTolerance());
                }
            }
            else
            {
                VleResult result = vle.bubblePoint(point.liquidMoleFractions(), point.pressurePa());
                double temperatureError = Math.abs(result.temperatureK() - point.temperatureK());
                worstTemperatureError = Math.max(worstTemperatureError, temperatureError);
                System.out.printf(java.util.Locale.ROOT,
                        "VALIDATION vle_point %s at x=%s: T=%.4f K (ref %.4f, dT=%+.4f K), y=%.5f (ref %.5f, dy=%+.5f)%n",
                        point.pair().label(), point.liquidMoleFractions(), result.temperatureK(),
                        point.temperatureK(), result.temperatureK() - point.temperatureK(),
                        result.vapourMoleFractions().getOrDefault(first, Double.NaN),
                        point.vapourMoleFractions().getOrDefault(first, Double.NaN),
                        result.vapourMoleFractions().getOrDefault(first, Double.NaN)
                                - point.vapourMoleFractions().getOrDefault(first, Double.NaN));
                assertTrue(temperatureError <= point.temperatureToleranceK(),
                        "VLE point " + point.pair().label() + " at x = " + point.liquidMoleFractions()
                                + ": temperature error " + temperatureError + " K exceeds declared "
                                + point.temperatureToleranceK() + " K");
                for (Map.Entry<SpeciesId, Double> entry : point.vapourMoleFractions().entrySet())
                {
                    double compositionError = Math.abs(
                            result.vapourMoleFractions().getOrDefault(entry.getKey(), Double.NaN)
                                    - entry.getValue());
                    worstCompositionError = Math.max(worstCompositionError, compositionError);
                    assertTrue(compositionError <= point.compositionTolerance(),
                            "VLE point " + entry.getKey() + " composition error " + compositionError
                                    + " exceeds declared " + point.compositionTolerance());
                }
            }
        }
        // Declared bounds are 0.5 K / 0.03 for the azeotrope and 1 K / 0.02 for the held-out points.
        assertTrue(worstTemperatureError <= 1.0,
                "worst independent temperature error " + worstTemperatureError + " K");
        assertTrue(worstCompositionError <= 0.03,
                "worst independent composition error " + worstCompositionError);
    }

    @Test
    void ethanolWaterCarriesOneAzeotropeAndThreeHeldOutPoints()
    {
        BinaryVleDataset data = BinaryVleDataLoader.loadBundled();
        List<BinaryVleDataset.ValidationPoint> points = data.independentValidationPoints();
        assertEquals(4, points.size());
        assertTrue(points.stream().allMatch(point ->
                point.pair().equals(BinaryVleDataset.PairKey.of(
                        new SpeciesId("ethanol"), new SpeciesId("water")))));
        assertEquals(1, points.stream()
                .filter(point -> point.kind() == BinaryVleDataset.ValidationPoint.Kind.AZEOTROPE).count());
        assertEquals(3, points.stream()
                .filter(point -> point.kind() == BinaryVleDataset.ValidationPoint.Kind.VLE_POINT).count());
    }

    @Test
    void calibrationAnchorsAreNotCountedAsIndependentValidation()
    {
        BinaryVleDataset data = BinaryVleDataLoader.loadBundled();
        List<BinaryVleDataset.ValidationPoint> all = data.validationPoints();
        List<BinaryVleDataset.ValidationPoint> independent = data.independentValidationPoints();
        assertTrue(all.size() > independent.size(), "the ester anchor must be tagged non-independent");
        assertTrue(all.stream().anyMatch(point -> !point.independent()
                && point.pair().equals(BinaryVleDataset.PairKey.of(
                        new SpeciesId("ethyl_acetate"), new SpeciesId("ethanol")))));
        assertFalse(all.stream().anyMatch(point -> point.pair().equals(BinaryVleDataset.PairKey.of(
                        new SpeciesId("benzene"), new SpeciesId("toluene")))
                && point.independent()), "the ideal baseline declares no independent point");
    }
}
